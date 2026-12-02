package de.zft2.gbanking.service.booking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.sql.Statement;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.Month;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import de.zft2.gbanking.db.DBController;
import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.db.dao.AutoRebookingRule;
import de.zft2.gbanking.db.dao.AutoSplitRule;
import de.zft2.gbanking.db.dao.AutoSplitRule.AmountType;
import de.zft2.gbanking.db.dao.AutoSplitRule.Item;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.BookingRule;
import de.zft2.gbanking.db.dao.Category;
import de.zft2.gbanking.db.dao.enu.BookingType;
import de.zft2.gbanking.db.dao.enu.Source;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.testdata.TestDataFactory;

class AutoSplitServiceTest {

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();
	private static final LocalDate DATE = LocalDate.of(2026, Month.JUNE, 12);
	private final DBController db = database.controller();
	private final AutoSplitService service = new AutoSplitService();
	private final AutoRebookingService rules = new AutoRebookingService();

	@Test
	void persistsOrderedDefinitionsAndClearsRuleReferenceOnlyWhenRuleIsDeleted() {
		db.insertOrUpdate(new BookingRule());
		BankAccount account = account();
		AutoSplitRule rule = rule(List.of(fixed("12.34"), remainder()));
		assertNotEquals(rule.getId(), rule.getBookingRule().getId());
		AutoSplitRule loaded = db.getByIdFull(AutoSplitRule.class, rule.getId());
		assertEquals(rule.getItems(), loaded.getItems());
		assertTrue(loaded.isActive());
		Booking parent = booking(account, "-100.00", "Payment");
		assertEquals(1, rules.applyToNewBookings(List.of(parent)).splitBookings());
		List<Booking> children = db.getSplitBookings(parent.getId());
		assertEquals(List.of(new BigDecimal("-12.34"), new BigDecimal("-87.66")), children.stream().map(child -> child.getAmount()).toList());
		assertTrue(children.stream().allMatch(child -> Integer.valueOf(rule.getId()).equals(child.getSplitRuleId())));
		assertNull(db.getById(Booking.class, parent.getId()).getSplitRuleId());
		Booking edited = new Booking(children.get(0));
		edited.setId(children.get(0).getId());
		edited.setPurpose("Edited");
		new BookingSplitService().saveSplitBookings(parent, List.of(edited), Map.of());
		assertEquals(rule.getId(), db.getById(Booking.class, edited.getId()).getSplitRuleId());
		db.delete(loaded, null);
		assertNotNull(db.getByIdFull(BookingRule.class, rule.getBookingRule().getId()));
		assertTrue(db.getSplitBookings(parent.getId()).stream().allMatch(child -> child.getSplitRuleId() == null));
		assertEquals("Edited", db.getById(Booking.class, edited.getId()).getPurpose());
		assertEquals(2, db.getSplitBookings(parent.getId()).size());
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void neverResplitsManualOrAutomaticSplitsWithoutRuleReferences(boolean automatic) {
		BankAccount account = account();
		AutoSplitRule rule = rule(List.of(fixed("10"), remainder()));
		Booking parent = booking(account, "100", "Payment");
		if (automatic) {
			assertEquals(1, rules.applyToNewBookings(List.of(parent)).splitBookings());
			db.delete(rule, null);
			rule(List.of(fixed("10"), remainder()));
		} else {
			Booking first = new Booking(parent);
			first.setAmount(new BigDecimal("25"));
			Booking second = new Booking(parent);
			second.setAmount(new BigDecimal("75"));
			new BookingSplitService().saveSplitBookings(parent, List.of(first, second), Map.of());
		}
		List<Booking> children = db.getSplitBookings(parent.getId());
		assertTrue(children.stream().allMatch(child -> child.getSplitRuleId() == null && child.getAutoRebookingRuleId() == null));
		assertFalse(rules.applyToNewBookings(List.of(parent, children.get(0), children.get(1))).hasActivity());
		assertFalse(service.apply(DATE, DATE, List.of(account)).hasActivity());
		assertEquals(2, db.getSplitBookings(parent.getId()).size());
		assertTrue(children.stream().allMatch(child -> db.getSplitBookings(child.getId()).isEmpty()));
	}

	@ParameterizedTest
	@CsvSource({"100.01,33.33,66.68", "-100.01,-33.33,-66.68"})
	void percentagesUseOriginalAmountAndRemainderAbsorbsRounding(String total, String first, String last) {
		BankAccount account = account();
		rule(List.of(new Item(AmountType.PERCENTAGE, new BigDecimal("33.33"), null, null, null), remainder()));
		Booking parent = booking(account, total, "Payment");
		assertEquals(1, service.apply(DATE, DATE, List.of(account)).splitBookings());
		assertEquals(List.of(new BigDecimal(first), new BigDecimal(last)),
				db.getSplitBookings(parent.getId()).stream().map(child -> child.getAmount()).toList());
		assertEquals(0, rules.applyToNewBookings(List.of(parent)).splitBookings());
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void supportsSeveralItemsWithAnExactSumOrARemainder(boolean remaining) {
		rule(List.of(fixed("10"), new Item(AmountType.PERCENTAGE, new BigDecimal("50"), null, null, null),
				remaining ? remainder() : fixed("40")));
		Booking parent = booking(account(), "100", "Payment");
		assertEquals(1, rules.applyToNewBookings(List.of(parent)).splitBookings());
		assertEquals(List.of(new BigDecimal("10.00"), new BigDecimal("50.00"), new BigDecimal("40.00")),
				db.getSplitBookings(parent.getId()).stream().map(child -> child.getAmount()).toList());
	}

	@ParameterizedTest
	@ValueSource(ints = {0, 1, 2})
	void schemaRejectsNullRequiredValuesEvenWhenBypassingTheService(int amountType) throws Exception {
		AutoSplitRule rule = rule(List.of(fixed("10"), remainder()));
		String sql = "INSERT INTO ruleAutoSplitItem (ruleAutoSplit_id,position,amountType,updatedAt) VALUES ("
				+ rule.getId() + ",3," + amountType + ",'2026-06-12')";
		try (Statement statement = DBController.getConnection().createStatement()) {
			assertThrows(SQLException.class, () -> statement.execute(sql));
		}
		assertEquals(2, db.getById(AutoSplitRule.class, rule.getId()).getItems().size());
	}

	@Test
	void leavesCategoryUnsetUnlessConfiguredAndDoesNotSplitChildren() {
		Category inherited = new Category("Inherited");
		db.insertOrUpdate(inherited);
		Category override = new Category("Override");
		db.insertOrUpdate(override);
		rule(List.of(new Item(AmountType.FIXED, new BigDecimal("10"), null, override.getId(), "Fee"), remainder()));
		Booking parent = booking(account(), "50", "Payment");
		parent.setCategory(inherited);
		db.insertOrUpdate(parent);
		assertEquals(1, rules.applyToNewBookings(List.of(parent)).splitBookings());
		List<Booking> children = db.getSplitBookings(parent.getId());
		assertEquals(override.getId(), children.get(0).getCategoryId());
		assertEquals("Fee", children.get(0).getPurpose());
		assertEquals(0, children.get(1).getCategoryId());
		assertEquals("Payment", children.get(1).getPurpose());
		assertEquals(0, rules.applyToNewBookings(children).splitBookings());
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "Custom purpose"})
	void preservesExplicitEmptyAndCustomPurposesAfterReloadingTheRule(String purpose) {
		AutoSplitRule configured = rule(List.of(new Item(AmountType.FIXED, BigDecimal.TEN, null, null, purpose), remainder()));
		assertEquals(purpose, db.getByIdFull(AutoSplitRule.class, configured.getId()).getItems().get(0).purpose());
		Booking parent = booking(account(), "50", "Payment");
		assertEquals(1, rules.applyToNewBookings(List.of(parent)).splitBookings());
		List<Booking> children = db.getSplitBookings(parent.getId());
		assertEquals(purpose, children.get(0).getPurpose());
		assertEquals("Payment", children.get(1).getPurpose());
	}

	@ParameterizedTest
	@ValueSource(strings = {"12,34", "1.234,56"})
	void extractsStrictGermanAmountsFromNamedGroups(String capture) {
		AutoSplitRule rule = regexRule("Fee (?<fee>[0-9.,]+)");
		service.saveRule(rule);
		Booking parent = booking(account(), "-2000", "Payment Fee " + capture);
		assertEquals(1, rules.applyToNewBookings(List.of(parent)).splitBookings());
		BigDecimal expected = new BigDecimal(capture.replace(".", "").replace(',', '.')).negate();
		assertEquals(0, expected.compareTo(db.getSplitBookings(parent.getId()).get(0).getAmount()));
	}

	@ParameterizedTest
	@ValueSource(strings = {"12.34", "1,234.56", "1.23,45", "-12,34", "0", "12,345", "12,34 Fee 12,34", ""})
	void rejectsMissingMalformedAndAmbiguousCapturesWithoutPartialWrites(String capture) {
		AutoSplitRule rule = regexRule("Fee (?<fee>[^ ]*)");
		service.saveRule(rule);
		Booking parent = booking(account(), "2000", "Payment Fee " + capture);
		AutoRebookingService.Result result = rules.applyToNewBookings(List.of(parent));
		assertEquals(List.of(parent.getId()), result.failedSplits());
		assertTrue(result.hasActivity());
		assertTrue(db.getSplitBookings(parent.getId()).isEmpty());
	}

	@Test
	void nonMatchingPurposeInAnOrRuleCannotSupplyARequiredCapture() {
		AutoSplitRule rule = regexRule("Fee (?<fee>[0-9,]+)");
		rule.getBookingRule().setFilterAmountFrom(BigDecimal.ONE);
		rule.getBookingRule().setJoinType(BookingRule.JoinType.OR);
		service.saveRule(rule);
		Booking parent = booking(account(), "100", "Payment");
		assertEquals(List.of(parent.getId()), rules.applyToNewBookings(List.of(parent)).failedSplits());
		assertTrue(db.getSplitBookings(parent.getId()).isEmpty());
	}

	@ParameterizedTest
	@ValueSource(strings = {"tooFew", "middleRemainder", "negative", "tooManyPercent", "missingValue", "noRegex"})
	void validatesWholeRuleBeforeWriting(String invalid) {
		AutoSplitRule rule = new AutoSplitRule();
		rule.setItems(switch (invalid) {
		case "tooFew" -> List.of(fixed("1"));
		case "middleRemainder" -> List.of(remainder(), fixed("1"));
		case "negative" -> List.of(fixed("-1"), remainder());
		case "tooManyPercent" -> List.of(new Item(AmountType.PERCENTAGE, new BigDecimal("101"), null, null, null), remainder());
		case "missingValue" -> List.of(new Item(AmountType.FIXED, null, null, null, null), remainder());
		case "noRegex" -> List.of(new Item(AmountType.REGEX, null, "fee", null, null), remainder());
		default -> throw new IllegalArgumentException(invalid);
		});
		assertThrows(GBankingException.class, () -> service.saveRule(rule));
		assertTrue(db.getAll(AutoSplitRule.class).isEmpty());
		assertTrue(db.getAll(BookingRule.class).isEmpty());
	}

	@ParameterizedTest
	@ValueSource(strings = {"9", "10.001", "11"})
	void rejectsIncorrectSumAndFractionalMinorUnits(String amount) {
		rule(List.of(fixed(amount), fixed("90")));
		Booking parent = booking(account(), "100", "Payment");
		assertEquals(List.of(parent.getId()), rules.applyToNewBookings(List.of(parent)).failedSplits());
		assertTrue(db.getSplitBookings(parent.getId()).isEmpty());
	}

	@Test
	void detectsCrossTypeConflictsForAutomaticAndBothRetrospectiveCommands() {
		BankAccount source = account();
		BankAccount target = account();
		rule(List.of(fixed("10"), remainder()));
		AutoRebookingRule transfer = new AutoRebookingRule();
		transfer.setTargetAccountId(target.getId());
		new AutoRebookingService().saveRule(transfer);
		Booking parent = booking(source, "100", "Payment");
		assertEquals(List.of(parent.getId()), rules.applyToNewBookings(List.of(parent)).conflicts());
		assertEquals(List.of(parent.getId()), rules.apply(DATE, DATE, List.of(source)).conflicts());
		assertEquals(List.of(parent.getId()), service.apply(DATE, DATE, List.of(source)).conflicts());
		assertTrue(db.getSplitBookings(parent.getId()).isEmpty());
		assertNull(db.getById(Booking.class, parent.getId()).getCrossBookingId());
		transfer.setActive(false);
		rules.saveRule(transfer);
		assertEquals(1, rules.applyToNewBookings(List.of(parent)).splitBookings());
	}

	@Test
	void reportsOverlappingSplitRulesAndHonorsInactiveRules() {
		AutoSplitRule first = rule(List.of(fixed("10"), remainder()));
		rule(List.of(fixed("20"), remainder()));
		Booking parent = booking(account(), "100", "Payment");
		assertEquals(List.of(parent.getId()), rules.applyToNewBookings(List.of(parent)).conflicts());
		first.setActive(false);
		service.saveRule(first);
		assertEquals(1, rules.applyToNewBookings(List.of(parent)).splitBookings());
		assertEquals(new BigDecimal("20.00"), db.getSplitBookings(parent.getId()).get(0).getAmount());
	}

	@Test
	void rollsBackTheEntireSplitSetOnDatabaseFailure() throws Exception {
		rule(List.of(fixed("10"), remainder()));
		Booking parent = booking(account(), "100", "Payment");
		try (Statement statement = DBController.getConnection().createStatement()) {
			statement.execute("CREATE TRIGGER test_fail_split BEFORE INSERT ON booking "
					+ "WHEN NEW.parentBooking_id IS NOT NULL AND NEW.amount = 90 "
					+ "BEGIN SELECT RAISE(ABORT, 'split failure'); END");
			List<Booking> bookings = List.of(parent);
			try {
				assertThrows(GBankingException.class, () -> rules.applyToNewBookings(bookings));
				assertTrue(db.getSplitBookings(parent.getId()).isEmpty());
			} finally {
				statement.execute("DROP TRIGGER test_fail_split");
			}
		}
	}

	private AutoSplitRule regexRule(String pattern) {
		AutoSplitRule rule = new AutoSplitRule();
		rule.getBookingRule().setFilterPurposeIsRegex(true);
		rule.getBookingRule().setFilterPurposes(List.of(pattern));
		rule.setItems(List.of(new Item(AmountType.REGEX, null, "fee", null, null), remainder()));
		return rule;
	}

	private AutoSplitRule rule(List<Item> items) {
		AutoSplitRule rule = new AutoSplitRule();
		rule.setItems(items);
		service.saveRule(rule);
		return rule;
	}

	private Item fixed(String amount) {
		return new Item(AmountType.FIXED, new BigDecimal(amount), null, null, null);
	}

	private Item remainder() {
		return new Item(AmountType.REMAINDER, null, null, null, null);
	}

	private BankAccount account() {
		BankAccount account = TestDataFactory.createImportedAccount(null, "Split account");
		account.setOfflineAccount(true);
		return db.insertOrUpdate(account);
	}

	private Booking booking(BankAccount account, String amount, String purpose) {
		Booking booking = new Booking(account.getId(), DATE, DATE, purpose, new BigDecimal(amount),
				BookingType.fromAmount(new BigDecimal(amount)), 0);
		booking.setSource(Source.IMPORT_NEW);
		return db.insertOrUpdate(booking);
	}
}
