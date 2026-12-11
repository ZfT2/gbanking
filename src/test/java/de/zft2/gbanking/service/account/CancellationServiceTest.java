package de.zft2.gbanking.service.account;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import de.zft2.gbanking.db.DBController;
import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.BookingAdditionalDetails;
import de.zft2.gbanking.db.dao.BookingForeignCurrencyDetails;
import de.zft2.gbanking.db.dao.Setting;
import de.zft2.gbanking.db.dao.enu.BookingType;
import de.zft2.gbanking.db.dao.enu.Currency;
import de.zft2.gbanking.db.dao.enu.DataType;
import de.zft2.gbanking.db.dao.enu.Source;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.service.settings.SettingsStore;
import de.zft2.gbanking.testdata.TestDataFactory;

class CancellationServiceTest {

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();
	private final DBController db = database.controller();
	private final CancellationService service = new CancellationService();
	private final LocalDate date = LocalDate.of(2026, 4, 10);

	@ParameterizedTest
	@NullSource
	@ValueSource(booleans = {false, true})
	void technicalFlagShouldWinOtherwisePatternsMarkBothWithoutLinks(Boolean technical) {
		BankAccount account = account();
		Booking original = booking(account, date, "-10", "Payment");
		original.setCrossAccountId(account.getId());
		db.insertOrUpdate(original);
		Booking reversal = booking(account, date, "10", "Storno Payment");
		BookingAdditionalDetails details = new BookingAdditionalDetails();
		details.setStorno(technical);
		reversal.setAdditionalDetails(details);
		db.insertOrUpdate(reversal);
		var preview = service.detect(date, date, List.of(account));
		assertEquals(Boolean.TRUE.equals(technical) ? 0 : 1, preview.pairCount());
		assertEquals(BookingType.DEPOSIT, stored(reversal).getBookingType());
		assertEquals(Boolean.TRUE.equals(technical) ? 1 : 2, service.persist(preview));
		assertEquals(BookingType.CANCEL, stored(reversal).getBookingType());
		assertEquals(Boolean.TRUE.equals(technical) ? BookingType.REMOVAL : BookingType.CANCEL, stored(original).getBookingType());
		assertEquals(account.getId(), stored(original).getCrossAccountId());
		assertNull(stored(original).getCrossBookingId());
		assertNull(stored(reversal).getCrossBookingId());
		BookingAdditionalDetails storedDetails = stored(reversal).getAdditionalDetails();
		assertEquals(technical, storedDetails == null ? null : storedDetails.getStorno());
		assertTrue(service.detect(date, date, List.of(account)).matches().isEmpty());
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void shouldChooseOldestBookingDateThenIdAndNotReuseOriginals(boolean differentDates) {
		BankAccount account = account();
		Booking first = booking(account, date, "-10", "Payment");
		Booking second = booking(account, differentDates ? date.minusDays(1) : date, "-10", "Payment");
		Booking third = booking(account, date, "-10", "Payment");
		Booking cancellation = booking(account, date, "10", "Storno Payment");
		assertEquals(1, service.applyToNewBookings(List.of(cancellation)).pairCount());
		assertEquals(BookingType.CANCEL, stored(differentDates ? second : first).getBookingType());
		assertEquals(BookingType.REMOVAL, stored(differentDates ? first : second).getBookingType());
		Booking another = booking(account, date, "10", "Storno Payment");
		service.applyToNewBookings(List.of(another));
		assertEquals(BookingType.CANCEL, stored(first).getBookingType());
		assertEquals(BookingType.CANCEL, stored(second).getBookingType());
		assertEquals(BookingType.REMOVAL, stored(third).getBookingType());
	}

	@ParameterizedTest
	@CsvSource({"3,1", "4,0"})
	void shouldLimitMatchingToThreeDaysButIncludeOriginalsOutsideSelectedRange(int days, int pairs) {
		BankAccount account = account();
		booking(account, date.minusDays(days), "-10", "Payment");
		booking(account, date, "10", "Storno Payment");
		BankAccount other = account();
		booking(other, date, "-10", "Payment");
		assertEquals(pairs, service.detect(date, date, List.of(account)).pairCount());
	}

	@ParameterizedTest
	@ValueSource(strings = {"outgoing", "incoming", "split", "pending", "foreign currency"})
	void shouldProtectLinkedSplitAndPendingBookings(String protection) {
		BankAccount account = account();
		Booking original = booking(account, date, "-10", "Payment");
		Booking cancellation = booking(account, date, "10", "Storno Payment");
		Booking related = booking(account, date, "20", "Unrelated");
		switch (protection) {
		case "outgoing" -> {
			original.setCrossAccountId(account.getId());
			original.setCrossBookingId(related.getId());
		}
		case "incoming" -> {
			related.setCrossAccountId(account.getId());
			related.setCrossBookingId(original.getId());
		}
		case "split" -> related.setParentBookingId(original.getId());
		case "pending" -> cancellation.setSource(Source.ONLINE_PRENO_NEW);
		case "foreign currency" -> {
			BookingForeignCurrencyDetails details = new BookingForeignCurrencyDetails();
			details.setForeignCurrency(Currency.USD);
			details.setForeignAmount(original.getAmount());
			details.setExchangeRateToBaseCurrency(BigDecimal.ONE);
			original.setForeignCurrencyDetails(details);
		}
		default -> throw new IllegalArgumentException(protection);
		}
		db.insertOrUpdate(original);
		db.insertOrUpdate(related);
		db.insertOrUpdate(cancellation);
		var preview = service.detect(date, date, List.of(account));
		assertTrue(preview.matches().isEmpty());
		assertEquals(protection.equals("pending") ? 0 : 1, preview.protectedIds().size());
		assertEquals(BookingType.REMOVAL, stored(original).getBookingType());
	}

	@Test
	void shouldRejectStalePreviewWithoutPartialChanges() {
		BankAccount account = account();
		Booking original = booking(account, date, "-10", "Payment");
		Booking reversal = booking(account, date, "10", "Storno Payment");
		var preview = service.detect(date, date, List.of(account));
		original.setPurpose("Changed");
		db.insertOrUpdate(original);
		assertThrows(GBankingException.class, () -> service.persist(preview));
		assertEquals(BookingType.DEPOSIT, stored(reversal).getBookingType());
		assertFalse(service.detect(date, date, List.of(account)).protectedIds().contains(original.getId()));
	}

	@ParameterizedTest
	@ValueSource(strings = {"(", "Storno"})
	void shouldReportInvalidPatterns(String expression) {
		BankAccount account = account();
		setPattern(expression);
		booking(account, date, "10", "Storno Payment");
		assertThrows(GBankingException.class, () -> service.detect(date, date, List.of(account)));
	}

	@Test
	void technicalCancellationShouldNotEvaluatePatternsOrRequireAnOriginal() {
		BankAccount account = account();
		setPattern("(");
		Booking cancellation = booking(account, date, "10", "Bank reversal");
		BookingAdditionalDetails details = new BookingAdditionalDetails();
		details.setStorno(true);
		cancellation.setAdditionalDetails(details);
		db.insertOrUpdate(cancellation);
		assertEquals(1, service.applyToNewBookings(List.of(cancellation)).technicalCount());
		assertEquals(BookingType.CANCEL, stored(cancellation).getBookingType());
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void shouldUseBothAccountSpecificAndDefaultPatterns(boolean specificMatches) {
		BankAccount account = account();
		setPattern(specificMatches ? "Other (.*)" : "Storno (.*)");
		Setting specific = new Setting();
		specific.setAttribute("pattern.accountCancel." + account.getAccountName());
		specific.setValue(specificMatches ? "Storno (.*)" : "Other (.*)");
		specific.setDataType(DataType.STRING);
		db.insertOrUpdate(specific);
		booking(account, date, "-10", "Payment");
		booking(account, date, "10", "Storno Payment");
		assertEquals(1, service.detect(date, date, List.of(account)).pairCount());
	}

	private BankAccount account() {
		BankAccount account = TestDataFactory.createSampleAccount(null);
		account.setAccountName("Cancellations");
		db.insertOrUpdate(account);
		setPattern("Storno (.*)");
		return account;
	}

	private void setPattern(String expression) {
		Setting setting = SettingsStore.current().find("pattern.accountCancel.DEFAULT").orElseGet(() -> new Setting());
		setting.setAttribute("pattern.accountCancel.DEFAULT");
		setting.setValue(expression);
		setting.setDataType(DataType.STRING);
		db.insertOrUpdate(setting);
	}

	private Booking booking(BankAccount account, LocalDate booked, String amount, String purpose) {
		BigDecimal value = new BigDecimal(amount);
		Booking booking = new Booking(account.getId(), booked, booked, purpose, value, BookingType.fromAmount(value), 0);
		booking.setSource(Source.MANUELL);
		return db.insertOrUpdate(booking);
	}

	private Booking stored(Booking booking) {
		return db.getById(Booking.class, booking.getId());
	}
}
