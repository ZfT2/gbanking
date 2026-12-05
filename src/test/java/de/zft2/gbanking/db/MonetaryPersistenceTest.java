package de.zft2.gbanking.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import de.zft2.gbanking.db.dao.AutoSplitRule;
import de.zft2.gbanking.db.dao.AutoSplitRule.AmountType;
import de.zft2.gbanking.db.dao.AutoSplitRule.Item;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.BookingAdditionalDetails;
import de.zft2.gbanking.db.dao.BookingFee;
import de.zft2.gbanking.db.dao.BookingForeignCurrencyDetails;
import de.zft2.gbanking.db.dao.BookingRule;
import de.zft2.gbanking.db.dao.Recipient;
import de.zft2.gbanking.db.dao.enu.Currency;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.testdata.TestDataFactory;

class MonetaryPersistenceTest extends DBControllerIntegrationBaseTest {

	@ParameterizedTest
	@CsvSource({"EUR, 92233720368547758.07", "JPY, -9223372036854775808"})
	void preservesMoneyAtIntegerLimitsAndDistinguishesMissingBalance(Currency currency, String value) throws Exception {
		BankAccount account = account(currency);
		assertNull(db.getById(BankAccount.class, account.getId()).getBalance());
		account.setBalance(BigDecimal.ZERO);
		db.insertOrUpdate(account);
		assertEquals(0, db.getById(BankAccount.class, account.getId()).getBalance().signum());
		BigDecimal amount = new BigDecimal(value);
		account.setBalance(amount);
		db.insertOrUpdate(account);
		Booking booking = TestDataFactory.createSampleBooking(account.getId());
		booking.setAmount(amount);
		BookingAdditionalDetails details = new BookingAdditionalDetails();
		details.setBankSaldo(amount);
		booking.setAdditionalDetails(details);
		db.insertOrUpdate(booking);

		assertEquals(amount, db.getById(BankAccount.class, account.getId()).getBalance());
		Booking stored = db.getById(Booking.class, booking.getId());
		assertEquals(amount, stored.getAmount());
		assertEquals(amount, stored.getAdditionalDetails().getBankSaldo());
		try (var statement = DBController.getConnection().createStatement()) {
			assertThrows(SQLException.class,
					() -> statement.executeUpdate("UPDATE booking SET amountMinor = 1.5"));
			assertThrows(SQLException.class,
					() -> statement.executeUpdate("UPDATE bankAccount SET balanceMinor = 1.5"));
		}
	}

	@ParameterizedTest
	@CsvSource({"EUR, 0.001", "JPY, 0.01", "EUR, 92233720368547758.08", "JPY, 9223372036854775808"})
	void rejectsFractionalMinorUnitsAndOverflowWithoutWriting(Currency currency, String value) {
		BankAccount account = account(currency);
		account.setBalance(new BigDecimal(value));
		assertThrows(GBankingException.class, () -> db.insertOrUpdate(account));
		assertNull(db.getById(BankAccount.class, account.getId()).getBalance());
		Booking booking = TestDataFactory.createSampleBooking(account.getId());
		booking.setAmount(new BigDecimal(value));
		assertThrows(GBankingException.class, () -> db.insertOrUpdate(booking));
		assertTrue(db.getAll(Booking.class).isEmpty());
	}

	@ParameterizedTest
	@CsvSource({"EUR, -12.34, JPY", "JPY, -9223372036854775808, EUR"})
	void skipsCounterpartsNotRepresentableInTargetCurrency(Currency sourceCurrency, String value, Currency targetCurrency) {
		Recipient recipient = db.insertOrUpdate(TestDataFactory.createSampleRecipient01());
		BankAccount target = account(targetCurrency);
		target.setIban(recipient.getIban());
		db.insertOrUpdate(target);
		Booking candidate = TestDataFactory.createSampleBooking(target.getId());
		candidate.setAmount(new BigDecimal("12"));
		db.insertOrUpdate(candidate);
		Booking source = TestDataFactory.createSampleBookingWithRecipient(account(sourceCurrency).getId(), recipient.getId());
		source.setAmount(new BigDecimal(value));
		db.insertOrUpdate(source);

		assertNull(db.findCrossBooking(db.getByIdFull(Booking.class, source.getId())));
	}

	@Test
	void preservesForeignMoneyFeesAndHighPrecisionRate() {
		BankAccount account = account(Currency.EUR);
		Booking booking = TestDataFactory.createSampleBooking(account.getId());
		booking.setAmount(new BigDecimal("10.0000"));
		BookingForeignCurrencyDetails foreign = new BookingForeignCurrencyDetails();
		foreign.setForeignCurrency(Currency.USD);
		foreign.setForeignAmount(new BigDecimal("20.0000"));
		BigDecimal rate = new BigDecimal("0.50000000000000000001");
		foreign.setExchangeRateToBaseCurrency(rate);
		booking.setForeignCurrencyDetails(foreign);
		BookingFee fee = new BookingFee();
		fee.setCurrency(Currency.JPY);
		fee.setAmount(BigDecimal.ONE);
		booking.setFee(fee);
		db.insertOrUpdate(booking);

		Booking stored = db.getById(Booking.class, booking.getId());
		assertEquals(new BigDecimal("10.00"), stored.getAmount());
		assertEquals(new BigDecimal("20.00"), stored.getForeignCurrencyDetails().getForeignAmount());
		assertEquals(rate, stored.getForeignCurrencyDetails().getExchangeRateToBaseCurrency());
		assertEquals(BigDecimal.ONE, stored.getFee().getAmount());
		fee.setAmount(new BigDecimal("0.01"));
		booking.setFee(fee);
		booking.setAmount(new BigDecimal("11.00"));
		assertThrows(GBankingException.class, () -> db.insertOrUpdate(booking));
		stored = db.getById(Booking.class, booking.getId());
		assertEquals(new BigDecimal("10.00"), stored.getAmount());
		assertEquals(BigDecimal.ONE, stored.getFee().getAmount());
	}

	@Test
	void preservesRuleDecimalsAndComparesBoundsNumerically() throws Exception {
		BookingRule filter = new BookingRule();
		BigDecimal lower = new BigDecimal("2.00000000000000000001");
		filter.setFilterAmountFrom(lower);
		filter.setFilterAmountTo(BigDecimal.TEN);
		AutoSplitRule rule = new AutoSplitRule();
		rule.setBookingRule(filter);
		BigDecimal percentage = new BigDecimal("12.345678901234567890123");
		rule.setItems(List.of(new Item(AmountType.PERCENTAGE, percentage, null, null, null),
				new Item(AmountType.REMAINDER, null, null, null, null)));
		db.insertOrUpdate(rule);

		AutoSplitRule stored = db.getById(AutoSplitRule.class, rule.getId());
		assertEquals(lower, stored.getBookingRule().getFilterAmountFrom());
		assertEquals(percentage, stored.getItems().get(0).amountValue());
		try (var statement = DBController.getConnection().createStatement()) {
			assertThrows(SQLException.class,
					() -> statement.executeUpdate("UPDATE ruleBooking SET filterAmountFrom = '11'"));
			assertThrows(SQLException.class,
					() -> statement.executeUpdate("UPDATE ruleBooking SET filterAmountFrom = '2.0'"));
		}
	}

	private BankAccount account(Currency currency) {
		BankAccount account = TestDataFactory.createImportedAccount(null, "Exact money");
		account.setBaseCurrency(currency);
		account.setOfflineAccount(true);
		return db.insertOrUpdate(account);
	}
}
