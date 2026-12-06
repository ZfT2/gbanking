package de.zft2.gbanking.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.LinkedHashSet;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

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
	@ValueSource(strings = { "999", "invalid" })
	void translatesInvalidCurrencyIdsToSqlErrors(String currencyId) throws Exception {
		for (String function : List.of("gb_money_minor", "gb_money_match_minor", "gb_money_decimal")) {
			try (var statement = DBController.getConnection().prepareStatement("SELECT " + function + "('1', ?)")) {
				statement.setString(1, currencyId);
				SQLException exception = assertThrows(SQLException.class, () -> statement.executeQuery());
				assertTrue(exception.getMessage().contains("Ungültiger oder nicht exakt darstellbarer Geldwert."));
			}
		}
	}

	@ParameterizedTest
	@CsvSource({"EUR, 92233720368547758.07", "EUR, -92233720368547758.08", "EUR, -0.01", "JPY, -9223372036854775808"})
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
		BookingForeignCurrencyDetails foreign = new BookingForeignCurrencyDetails();
		foreign.setForeignCurrency(currency);
		foreign.setForeignAmount(amount);
		foreign.setExchangeRateToBaseCurrency(BigDecimal.ONE);
		booking.setForeignCurrencyDetails(foreign);
		BookingFee fee = new BookingFee();
		fee.setCurrency(currency);
		fee.setAmount(amount);
		booking.setFee(fee);
		db.insertOrUpdate(booking);

		assertEquals(amount, db.getById(BankAccount.class, account.getId()).getBalance());
		Booking stored = db.getById(Booking.class, booking.getId());
		assertEquals(amount, stored.getAmount());
		assertEquals(amount, stored.getAdditionalDetails().getBankSaldo());
		try (var external = DriverManager.getConnection(DBController.getConnection().getMetaData().getURL());
				var statement = external.createStatement()) {
			try (var rows = statement.executeQuery("SELECT amount, addBankSaldo, foreignAmount, feeAmount FROM bookingFull")) {
				assertTrue(rows.next());
				for (int column = 1; column <= 4; column++) {
					assertEquals(value, rows.getString(column));
				}
			}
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
	void preservesForeignMoneyFeesAndHighPrecisionRate() throws Exception {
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
		try (var statement = DBController.getConnection().createStatement()) {
			statement.executeUpdate("UPDATE bookingAdditionalForeigncurrency"
					+ " SET exchangeRateToBaseCurrency = '5.0000000000000000001e-1'");
		}

		Booking stored = db.getById(Booking.class, booking.getId());
		assertEquals(new BigDecimal("10.00"), stored.getAmount());
		assertEquals(new BigDecimal("20.00"), stored.getForeignCurrencyDetails().getForeignAmount());
		assertEquals(rate, stored.getForeignCurrencyDetails().getExchangeRateToBaseCurrency());
		assertEquals(BigDecimal.ONE, stored.getFee().getAmount());
		assertEquals("5.0000000000000000001e-1",
				decimalText("bookingAdditionalForeigncurrency", "exchangeRateToBaseCurrency"));
		db.insertOrUpdate(stored);
		assertEquals(rate.toPlainString(), decimalText("bookingAdditionalForeigncurrency", "exchangeRateToBaseCurrency"));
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
			statement.executeUpdate("UPDATE ruleBooking SET filterAmountFrom = '11'");
			assertThrows(GBankingException.class, () -> db.getById(AutoSplitRule.class, rule.getId()));
			statement.executeUpdate("UPDATE ruleBooking SET filterAmountFrom = '2.0', filterAmountTo = '+1e1'");
			statement.executeUpdate("UPDATE ruleAutoSplitItem SET amountValue = '1.2345678901234567890123e1' WHERE amountType = 1");
		}
		stored = db.getById(AutoSplitRule.class, rule.getId());
		assertEquals(percentage, stored.getItems().get(0).amountValue());
		assertEquals("2.0", decimalText("ruleBooking", "filterAmountFrom"));
		db.insertOrUpdate(stored);
		assertEquals("2", decimalText("ruleBooking", "filterAmountFrom"));
		assertEquals("10", decimalText("ruleBooking", "filterAmountTo"));
		assertEquals(percentage.toPlainString(), decimalText("ruleAutoSplitItem WHERE amountType = 1", "amountValue"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"", " ", "1..2", "1-2", "1\0x", "1,5", "NaN"})
	void rejectsMalformedExternalFilterTextOnSingleAndListReads(String value) throws Exception {
		BookingRule rule = db.insertOrUpdate(new BookingRule());
		for (String column : List.of("filterAmountFrom", "filterAmountTo")) {
			try (var statement = DBController.getConnection().prepareStatement("UPDATE ruleBooking SET " + column + " = ?")) {
				statement.setString(1, value);
				statement.executeUpdate();
				assertThrows(GBankingException.class, () -> db.getById(BookingRule.class, rule.getId()));
				assertThrows(GBankingException.class, () -> db.getAll(BookingRule.class));
				statement.setString(1, null);
				statement.executeUpdate();
			}
		}
	}

	@ParameterizedTest
	@ValueSource(strings = {"0", "-0.1", "", "1..2", "1\0x"})
	void rejectsInvalidExternalSplitValuesAndExchangeRates(String value) throws Exception {
		AutoSplitRule rule = new AutoSplitRule();
		rule.setItems(List.of(new Item(AmountType.FIXED, BigDecimal.ONE, null, null, null)));
		db.insertOrUpdate(rule);
		Booking booking = foreignBooking();
		db.insertOrUpdate(booking);
		try (var statement = DBController.getConnection().prepareStatement("UPDATE ruleAutoSplitItem SET amountValue = ?")) {
			statement.setString(1, value);
			statement.executeUpdate();
			assertThrows(GBankingException.class, () -> db.getById(AutoSplitRule.class, rule.getId()));
			assertThrows(GBankingException.class, () -> db.getAll(AutoSplitRule.class));
		}
		try (var statement = DBController.getConnection().prepareStatement(
				"UPDATE bookingAdditionalForeigncurrency SET exchangeRateToBaseCurrency = ?")) {
			statement.setString(1, value);
			statement.executeUpdate();
			assertThrows(GBankingException.class, () -> db.getById(Booking.class, booking.getId()));
			assertThrows(GBankingException.class, () -> db.getAll(Booking.class));
		}
	}

	@ParameterizedTest
	@CsvSource({"FIXED, 0", "PERCENTAGE, -0.1"})
	void rejectsNonpositiveDecimalsWithoutPartialSingleOrBatchWrites(AmountType type, BigDecimal value) {
		AutoSplitRule rule = new AutoSplitRule();
		rule.setItems(List.of(new Item(type, value, null, null, null)));
		assertThrows(GBankingException.class, () -> db.insertOrUpdate(rule));
		assertTrue(db.getAll(BookingRule.class).isEmpty());
		Booking invalid = foreignBooking();
		BookingForeignCurrencyDetails foreign = invalid.getForeignCurrencyDetails();
		foreign.setExchangeRateToBaseCurrency(value);
		invalid.setForeignCurrencyDetails(foreign);
		assertThrows(GBankingException.class, () -> db.insertOrUpdate(invalid));
		assertTrue(db.getAll(Booking.class).isEmpty());
		Booking valid = TestDataFactory.createSampleBooking(invalid.getAccountId());
		valid.setPurpose("Valid first");
		assertThrows(GBankingException.class, () -> db.insertAll(new LinkedHashSet<>(List.of(valid, invalid))));
		assertTrue(db.getAll(Booking.class).isEmpty());
		BookingRule validFilter = new BookingRule();
		validFilter.setName("Valid first");
		BookingRule invalidFilter = new BookingRule();
		invalidFilter.setName("Reversed second");
		invalidFilter.setFilterAmountFrom(BigDecimal.TEN);
		invalidFilter.setFilterAmountTo(BigDecimal.ONE);
		assertThrows(GBankingException.class,
				() -> db.insertAll(new LinkedHashSet<>(List.of(validFilter, invalidFilter))));
		assertTrue(db.getAll(BookingRule.class).isEmpty());
	}

	private Booking foreignBooking() {
		Booking booking = TestDataFactory.createSampleBooking(account(Currency.EUR).getId());
		BookingForeignCurrencyDetails foreign = new BookingForeignCurrencyDetails();
		foreign.setForeignCurrency(Currency.USD);
		foreign.setForeignAmount(BigDecimal.ONE);
		foreign.setExchangeRateToBaseCurrency(BigDecimal.ONE);
		booking.setForeignCurrencyDetails(foreign);
		return booking;
	}

	private String decimalText(String table, String column) throws SQLException {
		try (var statement = DBController.getConnection().createStatement();
				var rows = statement.executeQuery("SELECT " + column + " FROM " + table)) {
			assertTrue(rows.next());
			return rows.getString(1);
		}
	}

	private BankAccount account(Currency currency) {
		BankAccount account = TestDataFactory.createImportedAccount(null, "Exact money");
		account.setBaseCurrency(currency);
		account.setOfflineAccount(true);
		return db.insertOrUpdate(account);
	}
}
