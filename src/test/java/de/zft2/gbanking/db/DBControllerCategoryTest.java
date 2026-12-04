package de.zft2.gbanking.db;

import static de.zft2.gbanking.testdata.DateAssertions.assertToday;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.Month;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import de.zft2.gbanking.db.dao.BankAccess;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.BookingRule;
import de.zft2.gbanking.db.dao.Category;
import de.zft2.gbanking.db.dao.CategoryRule;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.testdata.TestDataFactory;

class DBControllerCategoryTest extends DBControllerIntegrationBaseTest {

	// ------------------------------------------------------------
	// Tests - Booking insertion
	// ------------------------------------------------------------

	@Test
	void insertSingleCategory_shouldWork() {
		LocalDate before = LocalDate.now(ZoneId.systemDefault());

		Category cg = TestDataFactory.createSampleCategory("Auto");
		db.insertOrUpdate(cg);
		assertTrue(cg.getId() > 0);
		
		cg = db.getById(Category.class, cg.getId());

		assertEquals("Auto", cg.getName());
		assertEquals("Auto", cg.getFullName());
		assertToday(before, cg.getUpdatedAt());
	}

	@ParameterizedTest
	@CsvSource({
			"Ärztliches,ärztliches",
			"A\u0308rztliches,ÄRZTLICHES",
			"Maße,MA\u1E9EE",
			"\u039F\u03A3,\u03BF\u03C2",
			"\uD801\uDC00,\uD801\uDC28"
	})
	void equivalentNamesShouldReuseIdsInSingleAndBatchInserts(String name, String equivalentName) {
		Category root = db.insertOrUpdate(new Category(name));
		Category child = db.insertOrUpdate(new Category(name, root.getId()));
		assertEquals(root.getId(), db.insertOrUpdate(new Category(" \t" + equivalentName + "\u2003")).getId());
		assertEquals(child.getId(), db.insertOrUpdate(new Category(equivalentName, root.getId())).getId());
		assertEquals(child.getId(), db.insertOrUpdate(new Category(equivalentName + ":" + equivalentName)).getId());

		Category batchRoot = new Category(equivalentName);
		Category batchChild = new Category(equivalentName + ":" + equivalentName);
		Category newChild = new Category(name + ":Neu");
		Category equivalentNewChild = new Category(equivalentName + ":NEU");
		db.insertAll(Set.of(batchRoot, batchChild, newChild, equivalentNewChild));

		assertEquals(root.getId(), batchRoot.getId());
		assertEquals(child.getId(), batchChild.getId());
		assertEquals(newChild.getId(), equivalentNewChild.getId());
		assertEquals(3, db.getAll(Category.class).size());
		assertEquals(name, db.getById(Category.class, root.getId()).getName());
		assertEquals(name, db.getById(Category.class, child.getId()).getName());
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void schemaShouldRejectNameCollisionsOnInsertRenameAndReparent(boolean nested) throws Exception {
		Integer parentId = nested ? db.insertOrUpdate(new Category("Gesundheit")).getId() : null;
		Category original = db.insertOrUpdate(new Category("Ärztliches", parentId));
		try (var statement = DBController.getConnection().prepareStatement(
				"INSERT INTO category(name, parent_id, updatedAt) VALUES (?, ?, datetime())")) {
			statement.setString(1, "\u2003a\u0308RZTLICHES\t");
			statement.setObject(2, parentId);
			assertThrows(SQLException.class, () -> statement.executeUpdate());
		}

		Category renamed = db.insertOrUpdate(new Category("Versicherung", parentId));
		renamed.setName("A\u0308rztliches");
		assertThrows(GBankingException.class, () -> db.insertOrUpdate(renamed));
		assertEquals("Versicherung", db.getById(Category.class, renamed.getId()).getName());

		Category otherParent = db.insertOrUpdate(new Category("Privat"));
		Category moved = db.insertOrUpdate(new Category("ärztliches", otherParent.getId()));
		assertNotEquals(original.getId(), moved.getId());
		moved.setParentId(parentId);
		assertThrows(GBankingException.class, () -> db.insertOrUpdate(moved));
		assertEquals(otherParent.getId(), db.getById(Category.class, moved.getId()).getParentId());
	}

	@ParameterizedTest
	@CsvSource({ "Ärztliches,Aerztliches", "Maße,Masse", "'Kfz Steuer','Kfz  Steuer'" })
	void differentNamesShouldRemainDistinct(String name, String differentName) {
		Category first = db.insertOrUpdate(new Category(name));
		Category second = db.insertOrUpdate(new Category(differentName));
		assertNotEquals(first.getId(), second.getId());
		db.insertAll(Set.of(new Category(name), new Category(differentName)));
		assertEquals(2, db.getAll(Category.class).size());
	}

	@ParameterizedTest
	@ValueSource(strings = { "", " ", "\t", "\u2003" })
	void schemaShouldRejectBlankNormalizedNames(String name) throws Exception {
		try (var statement = DBController.getConnection().prepareStatement(
				"INSERT INTO category(name, updatedAt) VALUES (?, datetime())")) {
			statement.setString(1, name);
			assertThrows(SQLException.class, () -> statement.executeUpdate());
		}
		assertThrows(GBankingException.class, () -> db.insertOrUpdate(new Category(name)));
		assertThrows(GBankingException.class, () -> db.insertAll(Set.of(new Category(name))));
		assertTrue(db.getAll(Category.class).isEmpty());
	}

	@Test
	void deleteCategory_shouldUseCategoryTableInsteadOfView() {

		Category category = db.insertOrUpdate(TestDataFactory.createSampleCategory("Loeschtest"));

		assertTrue(db.delete(category, null));
		assertFalse(db.getAll(Category.class).stream().anyMatch(existingCategory -> existingCategory.getId() == category.getId()));
	}

	@Test
	void deleteCategoryShouldClearBookingCategoryAndDeleteCategoryRules() {
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		Category category = db.insertOrUpdate(TestDataFactory.createSampleCategory("Loeschtest"));

		Booking booking = TestDataFactory.createSampleBooking(account.getId());
		booking.setCategory(category);
		booking = db.insertOrUpdate(booking);

		CategoryRule categoryRule = new CategoryRule();
		categoryRule.setCategory(category);
		categoryRule.setFilterPurposes(List.of("Ticket"));
		categoryRule.setBankAccountList(List.of(account));
		db.insertOrUpdate(categoryRule);

		assertTrue(db.delete(category, null));

		Booking storedBooking = db.getByIdFull(Booking.class, booking.getId());
		assertNull(storedBooking.getCategory());
		assertEquals(0, storedBooking.getCategoryId());
		assertTrue(db.getAll(CategoryRule.class).isEmpty());
		BookingRule retainedRule = db.getByIdFull(BookingRule.class, categoryRule.getBookingRule().getId());
		assertEquals(List.of("Ticket"), retainedRule.getFilterPurposes());
		assertEquals(account.getId(), retainedRule.getBankAccountList().get(0).getId());
	}
	
	@Test
	void insertCategories_shouldWork() {

		Category cat1 = new Category("Miete");
		Category cat2 = new Category("Miete:Wohnung");
		Category cat3 = new Category("Miete:Büro");
		Category cat4 = new Category("Bargeldauszahlung");
		Category cat5 = new Category("Freizeit:Sport:Fitness");
		Category cat6 = new Category("Freizeit:Sport:Schwimmbad");
		Category cat7 = new Category("Freizeit:Sport:Freibad");
		Category cat8 = new Category("Freizeit:Sport:Freibad:Pommes");
		Category cat9 = new Category("Lebensmittel:Pommes");

		Set<Category> categories = new HashSet<Category>();
		categories.add(cat1);
		categories.add(cat2);
		categories.add(cat3);
		categories.add(cat4);
		categories.add(cat5);
		categories.add(cat6);
		categories.add(cat7);
		categories.add(cat8);
		categories.add(cat9);

		db.insertAll(categories);

		List<Category> all = db.getAll(Category.class);

		assertEquals(12, all.size(), "12 Kategorien erwartet");
		List<String> values = all.stream().map(Category::getFullName).distinct().toList();
		assertEquals(12, values.size(), "12 Kategorien erwartet");
		assertTrue(values.contains("Bargeldauszahlung"));
		assertTrue(values.contains("Freizeit"));
		assertTrue(values.contains("Miete"));
		assertTrue(values.contains("Freizeit:Sport"));
		assertTrue(values.contains("Miete:Büro"));
		assertTrue(values.contains("Miete:Wohnung"));
		assertTrue(values.contains("Freizeit:Sport:Fitness"));
		assertTrue(values.contains("Freizeit:Sport:Freibad"));
		assertTrue(values.contains("Freizeit:Sport:Schwimmbad"));
		assertTrue(values.contains("Freizeit:Sport:Freibad:Pommes"));
		assertTrue(values.contains("Lebensmittel"));
		assertTrue(values.contains("Lebensmittel:Pommes"));
		assertFalse(values.contains("blahBlah"));
		
		values = all.stream().map(Category::getName).distinct().toList();
		assertEquals(11, values.size(), "11 Kategorien erwartet");
	}
	
	@Test
	void insertCategoryRule_shouldWork() {
		LocalDate before = LocalDate.now(ZoneId.systemDefault());
		
		Category cg = TestDataFactory.createSampleCategory("Bahn");
		cg = db.insertOrUpdate(cg);
		
		CategoryRule cr = new CategoryRule();
		
		cr.setCategory(cg);
		cr.setFilterPurposes(List.of("Fahrkarte"));
		
		db.insertOrUpdate(cr);
		assertTrue(cr.getId() > 0);
		
		cr = db.getById(CategoryRule.class, cr.getId());

		assertTrue(cr.getId() > 0);
		assertNotNull(cr.getName());
		assertTrue(cr.getName().startsWith("Regel:"));
		assertTrue(cr.getName().length() <= 40);
		assertEquals(cg.getId(), cr.getCategory().getId());
		assertEquals(List.of("Fahrkarte"), cr.getFilterPurposes());
		assertTrue(cr.isOverwriteExistingCategories());

		cr.setOverwriteExistingCategories(false);
		db.insertOrUpdate(cr);
		assertFalse(db.getById(CategoryRule.class, cr.getId()).isOverwriteExistingCategories());
		assertToday(before, cr.getUpdatedAt());
	}

	@Test
	void purposeConditionsShouldRoundTripReplaceClearAndCascade() throws Exception {
		Category category = db.insertOrUpdate(TestDataFactory.createSampleCategory("Bahn"));
		CategoryRule rule = new CategoryRule();
		rule.setCategory(category);
		rule.setFilterPurposes(java.util.Arrays.asList(" Ticket ", "", null, " München ", "Ticket"));
		rule.setJoinTypePurpose(BookingRule.JoinType.AND);
		db.insertOrUpdate(rule);
		assertEquals(List.of("Ticket", "München", "Ticket"), db.getById(CategoryRule.class, rule.getId()).getFilterPurposes());
		CategoryRule stored = findById(db.getAll(CategoryRule.class), rule.getId());
		assertEquals(rule.getFilterPurposes(), stored.getFilterPurposes());
		assertEquals(BookingRule.JoinType.AND, stored.getJoinTypePurpose());
		rule.setFilterPurposes(List.of("Berlin"));
		rule.setJoinTypePurpose(BookingRule.JoinType.OR);
		db.insertOrUpdate(rule);
		stored = db.getByIdFull(CategoryRule.class, rule.getId());
		assertEquals(List.of("Berlin"), stored.getFilterPurposes());
		assertEquals(BookingRule.JoinType.OR, stored.getJoinTypePurpose());
		rule.setFilterPurposes(List.of(" "));
		db.insertOrUpdate(rule);
		assertTrue(db.getById(CategoryRule.class, rule.getId()).getFilterPurposes().isEmpty());
		rule.setFilterPurposes(List.of("Fahrkarte"));
		db.insertOrUpdate(rule);
		assertTrue(db.delete(rule, null));
		BookingRule retainedRule = db.getById(BookingRule.class, rule.getBookingRule().getId());
		assertEquals(List.of("Fahrkarte"), retainedRule.getFilterPurposes());
		assertTrue(db.delete(retainedRule, null));
		try (var statement = DBController.getConnection().createStatement();
				var rows = statement.executeQuery("SELECT COUNT(*) FROM ruleBookingAdditionalPurpose")) {
			assertTrue(rows.next());
			assertEquals(0, rows.getInt(1));
		}
	}

	@Test
	void insertCategoryRulesWithBlankNames_shouldGenerateUniqueNames() {

		Category category = db.insertOrUpdate(TestDataFactory.createSampleCategory("Bahn"));

		CategoryRule firstRule = new CategoryRule();
		firstRule.setCategory(category);
		firstRule.setFilterPurposes(List.of("Ticket"));

		CategoryRule secondRule = new CategoryRule();
		secondRule.setCategory(category);
		secondRule.setFilterPurposes(List.of("Ticket"));

		CategoryRule thirdRule = new CategoryRule();
		thirdRule.setCategory(category);
		thirdRule.setFilterPurposes(List.of("Ticket"));

		db.insertOrUpdate(firstRule);
		db.insertOrUpdate(secondRule);
		db.insertOrUpdate(thirdRule);

		firstRule = db.getById(CategoryRule.class, firstRule.getId());
		secondRule = db.getById(CategoryRule.class, secondRule.getId());

		assertNotNull(firstRule.getName());
		assertNotNull(secondRule.getName());
		assertNotEquals(firstRule.getName(), secondRule.getName());
		assertTrue(secondRule.getName().endsWith("(2)"));
		assertTrue(secondRule.getName().length() <= 40);
		assertTrue(db.getById(CategoryRule.class, thirdRule.getId()).getName().endsWith("(3)"));
	}

	@Test
	void deleteCategoryRuleShouldClearRuleReferenceAndKeepBookingCategory() {
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		Category category = db.insertOrUpdate(TestDataFactory.createSampleCategory("Bahn"));

		Booking booking = TestDataFactory.createSampleBooking(account.getId());
		booking = db.insertOrUpdate(booking);

		CategoryRule categoryRule = new CategoryRule();
		categoryRule.setCategory(category);
		categoryRule.setFilterPurposes(List.of("Ticket"));
		categoryRule.setBankAccountList(List.of(account));
		categoryRule = db.insertOrUpdate(categoryRule);

		assertTrue(db.updateBookingsWithCategoryRule(categoryRule, Set.of(booking.getId())));

		Booking storedBooking = db.getByIdFull(Booking.class, booking.getId());
		assertEquals(category.getId(), storedBooking.getCategory().getId());
		assertEquals(categoryRule.getId(), storedBooking.getCategoryRuleId());
		assertEquals(categoryRule.getName(), storedBooking.getCategoryRuleName());

		assertTrue(db.delete(categoryRule, null));

		storedBooking = db.getByIdFull(Booking.class, booking.getId());
		assertEquals(category.getId(), storedBooking.getCategory().getId());
		assertNull(storedBooking.getCategoryRuleId());
		assertNull(storedBooking.getCategoryRuleName());
		BookingRule retainedRule = db.getByIdFull(BookingRule.class, categoryRule.getBookingRule().getId());
		assertEquals(List.of("Ticket"), retainedRule.getFilterPurposes());
		assertEquals(account.getId(), retainedRule.getBankAccountList().get(0).getId());
	}

	@Test
	void bookingRuleShouldPersistConditionsWithoutCategoryAssignment() {
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		BookingRule search = createBookingSearch(account);
		assertTrue(db.getAll(CategoryRule.class).isEmpty());

		BookingRule stored = db.getByIdFull(BookingRule.class, search.getId());
		assertEquals(search.getName(), stored.getName());
		assertEquals(search.getFilterDateFrom(), stored.getFilterDateFrom());
		assertEquals(search.getFilterDateTo(), stored.getFilterDateTo());
		assertEquals(0, search.getFilterAmountFrom().compareTo(stored.getFilterAmountFrom()));
		assertEquals(0, search.getFilterAmountTo().compareTo(stored.getFilterAmountTo()));
		assertEquals("Rail", stored.getFilterRecipientName());
		assertEquals("DE123", stored.getFilterRecipientIban());
		assertEquals("123", stored.getFilterRecipientAccountNumber());
		assertTrue(stored.isFilterRecipientIsRegex());
		assertTrue(stored.isFilterPurposeIsRegex());
		assertEquals(BookingRule.JoinType.AND, stored.getJoinType());
		assertEquals(BookingRule.JoinType.AND, stored.getJoinTypePurpose());
		assertEquals(List.of("Ticket"), stored.getFilterPurposes());
		assertEquals(account.getId(), stored.getBankAccountList().get(0).getId());
	}

	@Test
	void bookingRuleShouldCascadeOnlyTowardsCategoryAssignment() {
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		BookingRule unrelated = db.insertOrUpdate(new BookingRule());
		BookingRule stored = db.getByIdFull(BookingRule.class, createBookingSearch(account).getId());
		Category category = db.insertOrUpdate(new Category("Rail"));
		CategoryRule assignment = new CategoryRule();
		assignment.setBookingRule(stored);
		assignment.setCategory(category);
		db.insertOrUpdate(assignment);
		assertNotEquals(stored.getId(), assignment.getId());
		CategoryRule storedAssignment = db.getByIdFull(CategoryRule.class, assignment.getId());
		assertEquals(stored.getId(), storedAssignment.getBookingRule().getId());
		assertEquals(stored.getFilterPurposes(), storedAssignment.getFilterPurposes());
		assertEquals(account.getId(), storedAssignment.getBankAccountList().get(0).getId());
		Booking booking = db.insertOrUpdate(TestDataFactory.createSampleBooking(account.getId()));
		assertTrue(db.updateBookingsWithCategoryRule(assignment, Set.of(booking.getId())));
		assertEquals(stored.getName(), db.getByIdFull(Booking.class, booking.getId()).getCategoryRuleName());
		CategoryRule duplicate = new CategoryRule();
		duplicate.setBookingRule(stored);
		duplicate.setCategory(category);
		assertThrows(GBankingException.class, () -> db.insertOrUpdate(duplicate));
		assertEquals(0, duplicate.getId());
		assertEquals(1, db.getAll(CategoryRule.class).size());

		assertTrue(db.delete(stored, null));
		assertNull(db.getById(BookingRule.class, stored.getId()));
		assertNotNull(db.getById(BookingRule.class, unrelated.getId()));
		assertTrue(db.getAll(CategoryRule.class).isEmpty());
		Booking storedBooking = db.getByIdFull(Booking.class, booking.getId());
		assertNull(storedBooking.getCategoryRuleId());
		assertEquals(category.getId(), storedBooking.getCategoryId());
	}

	private BookingRule createBookingSearch(BankAccount account) {
		BookingRule search = new BookingRule();
		search.setName("Ticket search");
		search.setFilterPurposes(List.of("Ticket"));
		search.setFilterDateFrom(LocalDate.of(2026, Month.JANUARY, 1));
		search.setFilterDateTo(LocalDate.of(2026, Month.DECEMBER, 31));
		search.setFilterAmountFrom(new BigDecimal("-100"));
		search.setFilterAmountTo(new BigDecimal("-1"));
		search.setFilterRecipientName("Rail");
		search.setFilterRecipientIban("DE123");
		search.setFilterRecipientAccountNumber("123");
		search.setFilterRecipientIsRegex(true);
		search.setFilterPurposeIsRegex(true);
		search.setJoinType(BookingRule.JoinType.AND);
		search.setJoinTypePurpose(BookingRule.JoinType.AND);
		search.setBankAccountList(List.of(account));
		return db.insertOrUpdate(search);
	}

	@Test
	void getAllCategoryRules_shouldIncludeCategoryDetails() {

		Category cg = db.insertOrUpdate(TestDataFactory.createSampleCategory("Mobilitaet:Bahn"));

		CategoryRule cr = new CategoryRule();
		cr.setCategory(cg);
		cr.setFilterPurposes(List.of("Ticket"));
		db.insertOrUpdate(cr);

		List<CategoryRule> categoryRules = db.getAll(CategoryRule.class);

		assertEquals(1, categoryRules.size());
		assertEquals(cg.getId(), categoryRules.get(0).getCategory().getId());
		assertEquals("Mobilitaet:Bahn", categoryRules.get(0).getCategory().getFullName());
	}

	@Test
	void insertCategoryRule_shouldPersistBankAccounts() {

		BankAccess bankAccess = db.insertOrUpdate(TestDataFactory.createSampleBankAccess("12345678"));
		BankAccount account01 = db.insertOrUpdate(TestDataFactory.createSampleAccount(bankAccess.getId()));
		BankAccount account02 = db.insertOrUpdate(TestDataFactory.createSampleAccount(bankAccess.getId()));
		Category category = db.insertOrUpdate(TestDataFactory.createSampleCategory("Mobilitaet:Bahn"));

		CategoryRule categoryRule = new CategoryRule();
		categoryRule.setCategory(category);
		categoryRule.setFilterPurposes(List.of("Ticket"));
		categoryRule.setBankAccountList(List.of(account01, account02));

		db.insertOrUpdate(categoryRule);

		CategoryRule storedRule = findById(db.getAllFull(CategoryRule.class), categoryRule.getId());
		assertEquals(Set.of(account01.getId(), account02.getId()), accountIds(storedRule));

		categoryRule.setBankAccountList(List.of(account02));
		db.insertOrUpdate(categoryRule);

		storedRule = findById(db.getAllFull(CategoryRule.class), categoryRule.getId());
		assertEquals(Set.of(account02.getId()), accountIds(storedRule));

		categoryRule.setBankAccountList(List.of());
		db.insertOrUpdate(categoryRule);

		storedRule = findById(db.getAllFull(CategoryRule.class), categoryRule.getId());
		assertTrue(storedRule.getBankAccountList().isEmpty());
	}

	private Set<Integer> accountIds(CategoryRule categoryRule) {
		return categoryRule.getBankAccountList().stream().map(BankAccount::getId).collect(Collectors.toSet());
	}

}
