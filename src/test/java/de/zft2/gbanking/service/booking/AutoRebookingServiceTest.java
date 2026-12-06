package de.zft2.gbanking.service.booking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Month;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import de.zft2.gbanking.db.DBController;
import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.db.dao.AutoRebookingRule;
import de.zft2.gbanking.db.dao.BankAccess;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.BookingAdditionalDetails;
import de.zft2.gbanking.db.dao.BookingForeignCurrencyDetails;
import de.zft2.gbanking.db.dao.BookingRule;
import de.zft2.gbanking.db.dao.enu.AccountState;
import de.zft2.gbanking.db.dao.enu.AccountType;
import de.zft2.gbanking.db.dao.enu.BookingType;
import de.zft2.gbanking.db.dao.enu.Currency;
import de.zft2.gbanking.db.dao.enu.Source;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.service.BankingCapabilityService;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.testdata.TestDataFactory;

class AutoRebookingServiceTest {

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();

	private final DBController db = database.controller();
	private final AutoRebookingService service = new AutoRebookingService();
	private static final LocalDate DATE = LocalDate.of(2026, Month.JUNE, 12);

	@AfterEach
	void resetCapabilities() {
		ServiceRegistry.removeService(BankingCapabilityService.class);
	}

	@Test
	void persistsIndependentAssignmentAndPreservesGenericConditionsOnDelete() {
		db.insertOrUpdate(new BookingRule());
		BankAccount source = account("Source");
		AutoRebookingRule rule = rule(source, account("Target"));
		assertNotEquals(rule.getId(), rule.getBookingRule().getId());
		AutoRebookingRule loaded = db.getByIdFull(AutoRebookingRule.class, rule.getId());
		assertEquals(List.of("Savings"), loaded.getBookingRule().getFilterPurposes());
		assertEquals(source.getId(), loaded.getBookingRule().getBankAccountList().get(0).getId());
		assertTrue(loaded.isActive());
		loaded.setActive(false);
		service.saveRule(loaded);
		assertFalse(db.getAllFull(AutoRebookingRule.class).get(0).isActive());
		db.delete(loaded, null);
		assertNotNull(db.getByIdFull(BookingRule.class, loaded.getBookingRule().getId()));
		assertTrue(db.getAll(AutoRebookingRule.class).isEmpty());
	}

	@ParameterizedTest
	@CsvSource({"-42.50,REBOOKING_OUT,AUTO_REBOOKING_IN", "42.50,REBOOKING_IN,AUTO_REBOOKING_OUT"})
	void createsReciprocalPairsOnce(String amount, BookingType sourceType, BookingType targetType) {
		db.insertOrUpdate(new BookingRule());
		BankAccount source = account("Source");
		BankAccount target = account("Target");
		AutoRebookingRule rule = rule(source, target);
		assertNotEquals(rule.getId(), rule.getBookingRule().getId());
		Booking original = booking(source, amount);
		assertEquals(1, service.applyToNewBookings(List.of(original)).created());
		Booking linked = db.getByIdFull(Booking.class, original.getId());
		Booking counter = db.getByIdFull(Booking.class, linked.getCrossBookingId());
		assertNull(linked.getAutoRebookingRuleId());
		assertEquals(rule.getId(), counter.getAutoRebookingRuleId());
		assertNull(counter.getSplitRuleId());
		assertEquals(sourceType, linked.getBookingType());
		assertEquals(targetType, counter.getBookingType());
		assertEquals(original.getSource(), linked.getSource());
		assertEquals(Source.REBOOKING_NEW, counter.getSource());
		assertTrue(BookingType.isRebooking(counter.getBookingType()));
		assertEquals(Booking.toCoreTyp(BookingType.rebookingFromAmount(counter.getAmount())), counter.getTyp());
		assertEquals(target.getId(), linked.getCrossAccountId());
		assertEquals(source.getId(), counter.getCrossAccountId());
		assertEquals(linked.getId(), counter.getCrossBookingId());
		assertEquals(new BigDecimal(amount).negate(), counter.getAmount());
		assertEquals(DATE, counter.getDateBooking());
		assertEquals(original.getPurpose(), counter.getPurpose());
		assertEquals(0, service.applyToNewBookings(List.of(original, counter)).created());
		db.delete(rule, null);
		assertNull(db.getById(Booking.class, counter.getId()).getAutoRebookingRuleId());
		assertEquals(Source.REBOOKING_NEW, db.getById(Booking.class, counter.getId()).getSource());
		assertEquals(2, db.getAll(Booking.class).size());
	}

	@Test
	void reportsOverlappingRulesEvenWithTheSameTargetAndIgnoresInactiveRules() {
		BankAccount source = account("Source");
		BankAccount target = account("Target");
		rule(source, target);
		AutoRebookingRule second = rule(source, target);
		Booking original = booking(source, "-10");
		assertEquals(List.of(original.getId()), service.applyToNewBookings(List.of(original)).conflicts());
		assertNull(db.getById(Booking.class, original.getId()).getCrossBookingId());
		second.setActive(false);
		service.saveRule(second);
		assertEquals(1, service.applyToNewBookings(List.of(original)).created());
	}

	@ParameterizedTest
	@ValueSource(strings = {"assigned", "transfer", "autoTransferIn", "autoTransferOut", "pending", "automatic", "cancel", "storno", "splitChild", "splitParent", "foreign"})
	void leavesProtectedBookingsUntouched(String protection) {
		BankAccount source = account("Source");
		BankAccount target = account("Target");
		rule(source, target);
		Booking original = booking(source, "-10");
		switch (protection) {
		case "assigned" -> original.setCrossAccountId(target.getId());
		case "transfer" -> original.setBookingType(BookingType.REBOOKING_OUT);
		case "autoTransferIn" -> original.setBookingType(BookingType.AUTO_REBOOKING_IN);
		case "autoTransferOut" -> original.setBookingType(BookingType.AUTO_REBOOKING_OUT);
		case "pending" -> original.setSource(Source.ONLINE_PRENO);
		case "automatic" -> original.setSource(Source.AUTO_ADJUSTING);
		case "cancel" -> original.setBookingType(BookingType.CANCEL);
		case "storno" -> {
			BookingAdditionalDetails details = new BookingAdditionalDetails();
			details.setStorno(true);
			original.setAdditionalDetails(details);
		}
		case "splitChild" -> original.setParentBookingId(booking(source, "-20").getId());
		case "splitParent" -> {
			Booking child = booking(source, "-5");
			child.setParentBookingId(original.getId());
			db.insertOrUpdate(child);
		}
		case "foreign" -> {
			BookingForeignCurrencyDetails details = new BookingForeignCurrencyDetails();
			details.setForeignAmount(new BigDecimal("-11"));
			details.setForeignCurrency(Currency.USD);
			details.setExchangeRateToBaseCurrency(BigDecimal.ONE);
			original.setForeignCurrencyDetails(details);
		}
		default -> throw new IllegalArgumentException(protection);
		}
		db.insertOrUpdate(original);
		int count = db.getAll(Booking.class).size();
		assertFalse(service.applyToNewBookings(List.of(original)).hasActivity());
		assertEquals(count, db.getAll(Booking.class).size());
	}

	@ParameterizedTest
	@ValueSource(strings = {"currency", "closed", "inactive", "ignored"})
	void rechecksTargetAndCurrencyAndKeepsSourceUnchanged(String change) {
		BankAccount source = account("Source");
		BankAccount target = account("Target");
		AutoRebookingRule rule = rule(source, target);
		Booking original = booking(source, "-10");
		switch (change) {
		case "currency" -> target.setCurrency("USD");
		case "closed" -> target.setClosedAt(DATE);
		case "inactive" -> target.setAccountState(AccountState.INACTIVE);
		case "ignored" -> target.setAccountState(AccountState.IGNORE);
		default -> throw new IllegalArgumentException(change);
		}
		db.insertOrUpdate(target);
		assertEquals("currency".equals(change) ? List.of(rule.getId()) : List.of(),
				service.applyToNewBookings(List.of(original)).invalidRules());
		assertEquals("currency".equals(change), db.getById(AutoRebookingRule.class, rule.getId()).isActive());
		assertNull(db.getById(Booking.class, original.getId()).getCrossBookingId());
		assertThrows(GBankingException.class, () -> service.saveRule(rule));
		target.setCurrency("EUR");
		target.setClosedAt(null);
		target.setAccountState(AccountState.ACTIVE);
		db.insertOrUpdate(target);
		if (!"currency".equals(change)) {
			assertFalse(db.getById(AutoRebookingRule.class, rule.getId()).isActive());
			assertEquals(0, service.applyToNewBookings(List.of(original)).created());
		}
		service.saveRule(rule);
		assertEquals(1, service.applyToNewBookings(List.of(original)).created());
	}

	@Test
	void disablingBankAccessShouldPersistentlyDeactivateRulesForItsOnlineTargets() {
		BankAccess access = db.insertOrUpdate(TestDataFactory.createSampleBankAccess("50010517"));
		BankAccount source = account("Source");
		BankAccount target = account("Target");
		target.setBankAccessId(access.getId());
		target.setOfflineAccount(false);
		db.insertOrUpdate(target);
		BankingCapabilityService capabilities = mock(BankingCapabilityService.class);
		ServiceRegistry.setService(BankingCapabilityService.class, capabilities);
		when(capabilities.supportsAccountTransactions(any())).thenReturn(false);
		AutoRebookingRule rule = rule(source, target);
		Booking original = booking(source, "-10");
		access.setActive(false);
		db.insertOrUpdate(access);
		assertFalse(db.getById(AutoRebookingRule.class, rule.getId()).isActive());
		assertTrue(service.eligibleTargets().stream().noneMatch(account -> account.getId() == target.getId()));
		assertEquals(0, service.applyToNewBookings(List.of(original)).created());
		access.setActive(true);
		db.insertOrUpdate(access);
		assertFalse(db.getById(AutoRebookingRule.class, rule.getId()).isActive());
		assertEquals(0, service.applyToNewBookings(List.of(original)).created());
		assertNull(db.getById(Booking.class, original.getId()).getCrossBookingId());
	}

	@Test
	void deactivatingTargetAndRulesShouldRollBackTogether() {
		BankAccount target = account("Target");
		AutoRebookingRule rule = rule(account("Source"), target);
		assertThrows(GBankingException.class, () -> db.executeInTransaction(() -> {
			target.setAccountState(AccountState.INACTIVE);
			db.insertOrUpdate(target);
			assertFalse(db.getById(AutoRebookingRule.class, rule.getId()).isActive());
			throw new GBankingException("Test rollback");
		}));
		assertTrue(db.getById(AutoRebookingRule.class, rule.getId()).isActive());
		assertEquals(AccountState.ACTIVE, db.getById(BankAccount.class, target.getId()).getAccountState());
	}

	@Test
	void rejectsMalformedFiltersInsteadOfMatchingAnInvalidOrRulePartially() {
		BankAccount source = account("Source");
		AutoRebookingRule rule = rule(source, account("Target"));
		rule.getBookingRule().setFilterRecipientName("[");
		rule.getBookingRule().setFilterRecipientIsRegex(true);
		assertThrows(GBankingException.class, () -> service.saveRule(rule));
		db.insertOrUpdate(rule);
		Booking original = booking(source, "-10");
		assertEquals(List.of(rule.getId()), service.applyToNewBookings(List.of(original)).invalidRules());
		assertNull(db.getById(Booking.class, original.getId()).getCrossBookingId());
		assertEquals(1, db.getAll(Booking.class).size());
	}

	@Test
	void selectsOnlyActiveNonRetrievableTargetsAndNotDisabledBankAccesses() {
		BankAccount target = account("Target");
		assertTrue(service.isEligibleTarget(target));
		target.setAccountType(AccountType.DEPOT);
		assertFalse(service.isEligibleTarget(target));
		target.setAccountType(AccountType.CURRENT_ACCOUNT);
		target.setAccountState(AccountState.INACTIVE);
		assertFalse(service.isEligibleTarget(target));
		target.setAccountState(AccountState.ACTIVE);
		target.setOfflineAccount(false);
		BankAccess access = db.insertOrUpdate(TestDataFactory.createSampleBankAccess("50010517"));
		target.setBankAccessId(access.getId());
		db.insertOrUpdate(target);
		BankingCapabilityService capabilities = mock(BankingCapabilityService.class);
		ServiceRegistry.setService(BankingCapabilityService.class, capabilities);
		when(capabilities.supportsAccountTransactions(any())).thenReturn(false);
		assertTrue(service.isEligibleTarget(target));
		when(capabilities.supportsAccountTransactions(any())).thenReturn(true);
		assertFalse(service.isEligibleTarget(target));
		access.setActive(false);
		db.insertOrUpdate(access);
		when(capabilities.supportsAccountTransactions(any())).thenReturn(false);
		assertFalse(service.isEligibleTarget(target));
	}

	@Test
	void appliesInclusiveBookingDatesOnlyWithinRequestedAccounts() {
		BankAccount source = account("Source");
		BankAccount other = account("Other");
		AutoRebookingRule rule = rule(source, account("Target"));
		rule.getBookingRule().setBankAccountList(null);
		service.saveRule(rule);
		Booking first = booking(source, "-10");
		first.setDateValue(DATE.plusMonths(2));
		db.insertOrUpdate(first);
		Booking outside = booking(source, "-20");
		outside.setDateBooking(DATE.minusDays(1));
		db.insertOrUpdate(outside);
		Booking otherAccount = booking(other, "-30");
		assertEquals(1, service.apply(DATE, DATE, List.of(source)).created());
		assertNull(db.getById(Booking.class, outside.getId()).getCrossBookingId());
		assertNull(db.getById(Booking.class, otherAccount.getId()).getCrossBookingId());
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void rollsBackPairWhenLinkingOrAutomaticTypeUpdateFails(boolean failTypeUpdate) throws Exception {
		BankAccount source = account("Source");
		rule(source, account("Target"));
		Booking original = booking(source, "-10");
		List<Booking> newBookings = List.of(original);
		try (var statement = DBController.getConnection().createStatement()) {
			statement.execute("CREATE TRIGGER test_fail_auto_rebooking BEFORE UPDATE ON booking WHEN "
					+ (failTypeUpdate ? "NEW.bookingType IN (8, 9)" : "NEW.crossBooking_id IS NOT NULL")
					+ " BEGIN SELECT RAISE(FAIL, 'test pair failure'); END");
			try {
				assertThrows(GBankingException.class, () -> service.applyToNewBookings(newBookings));
				assertEquals(1, db.getAll(Booking.class).size());
				assertNull(db.getById(Booking.class, original.getId()).getCrossBookingId());
			} finally {
				statement.execute("DROP TRIGGER test_fail_auto_rebooking");
			}
		}
	}

	private BankAccount account(String name) {
		BankAccount account = TestDataFactory.createImportedAccount(null, name);
		account.setAccountName(name);
		account.setOfflineAccount(true);
		return db.insertOrUpdate(account);
	}

	private AutoRebookingRule rule(BankAccount source, BankAccount target) {
		AutoRebookingRule rule = new AutoRebookingRule();
		rule.setTargetAccountId(target.getId());
		rule.getBookingRule().setBankAccountList(List.of(source));
		rule.getBookingRule().setFilterPurposes(List.of("Savings"));
		service.saveRule(rule);
		return rule;
	}

	private Booking booking(BankAccount account, String amount) {
		Booking booking = new Booking(account.getId(), DATE, DATE, "Monthly savings", new BigDecimal(amount),
				BookingType.fromAmount(new BigDecimal(amount)), 0);
		booking.setSource(Source.IMPORT_NEW);
		return db.insertOrUpdate(booking);
	}
}
