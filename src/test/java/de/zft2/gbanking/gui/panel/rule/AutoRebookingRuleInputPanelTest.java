package de.zft2.gbanking.gui.panel.rule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import de.zft2.gbanking.BaseMessages;
import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.db.DBController;
import de.zft2.gbanking.db.dao.AutoRebookingRule;
import de.zft2.gbanking.db.dao.AutoSplitRule;
import de.zft2.gbanking.db.dao.AutoSplitRule.AmountType;
import de.zft2.gbanking.db.dao.AutoSplitRule.Item;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.BookingRule;
import de.zft2.gbanking.db.dao.Category;
import de.zft2.gbanking.db.dao.CategoryRule;
import de.zft2.gbanking.db.dao.enu.AccountState;
import de.zft2.gbanking.gui.JavaFxTestSupport;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.gui.panel.category.CategoryRuleInputPanel;
import de.zft2.gbanking.gui.panel.category.CategoryRuleListPanel;
import de.zft2.gbanking.gui.panel.overview.AutoRebookingOverviewPanel;
import de.zft2.gbanking.gui.panel.overview.CategoryOverviewPanel;
import de.zft2.gbanking.gui.panel.rule.AutoRebookingRuleListPanel.RuleRow;
import de.zft2.gbanking.testdata.TestDataFactory;
import javafx.scene.Scene;
import javafx.css.PseudoClass;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Alert.AlertType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;

class AutoRebookingRuleInputPanelTest {

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();

	@ParameterizedTest
	@CsvSource({ "CURRENT_ACCOUNT,false", "SELECTED_ACCOUNTS,false", "ALL_ACCOUNTS,true" })
	void emptyAccountSelectionShouldOnlyAllowAnExplicitAllAccountsScope(String scopeName, boolean valid) {
		BankAccount target = TestDataFactory.createImportedAccount(null, "Target");
		target.setOfflineAccount(true);
		database.controller().insertOrUpdate(target);
		JavaFxTestSupport.runFx(() -> {
			AutoRebookingOverviewPanel page = new AutoRebookingOverviewPanel();
			attach(page);
			AutoRebookingRuleInputPanel editor = page.getRuleInputPanel();
			editor.updatePanelFieldValues(null);
			AutoRebookingRule template = new AutoRebookingRule();
			template.setTargetAccountId(target.getId());
			template.getBookingRule().setFilterPurposes(List.of("Savings"));
			editor.showAssignment(template);
			ComboBox<?> scope = editor.lookupAll(".combo-box").stream().map(node -> (ComboBox<?>) node)
					.filter(combo -> combo.getItems().stream()
							.anyMatch(item -> item instanceof Enum<?> value && value.name().equals(scopeName)))
					.findFirst().orElseThrow();
			scope.getSelectionModel().select(scope.getItems().indexOf(scope.getItems().stream()
					.filter(item -> ((Enum<?>) item).name().equals(scopeName)).findFirst().orElseThrow()));
			page.getAccountListPanel().setCheckedAccounts(List.of(), false);
			try (var dialogs = mockStatic(DialogWindowSupport.class)) {
				button(editor, "UI_BUTTON_SAVE").fire();
				if (valid) {
					dialogs.verifyNoInteractions();
					assertTrue(database.controller().getAllFull(BookingRule.class).get(0).getBankAccountList().isEmpty());
				} else {
					String messageKey = scopeName.equals("CURRENT_ACCOUNT")
							? "ALERT_ACCOUNT_NO_SELECTION" : "ALERT_CATEGORY_RULE_NO_SELECTED_ACCOUNTS";
					dialogs.verify(() -> DialogWindowSupport.showAlert(null, AlertType.WARNING, BaseMessages.getTextStatic(messageKey)));
				}
			}
			assertEquals(valid ? 1 : 0, database.controller().getAll(AutoRebookingRule.class).size());
			assertEquals(valid ? 1 : 0, database.controller().getAll(BookingRule.class).size());
		});
	}

	@Test
	void managesComposedRulesOnATablessPageAndKeepsGenericConditionsAfterDeletion() {
		BankAccount source = database.controller().insertOrUpdate(TestDataFactory.createImportedAccount(null, "Source"));
		BankAccount target = TestDataFactory.createImportedAccount(null, "Target");
		target.setOfflineAccount(true);
		database.controller().insertOrUpdate(target);
		BankAccount inactive = TestDataFactory.createImportedAccount(null, "Inactive");
		inactive.setOfflineAccount(true);
		inactive.setAccountState(AccountState.INACTIVE);
		database.controller().insertOrUpdate(inactive);
		JavaFxTestSupport.runFx(() -> {
			AutoRebookingOverviewPanel page = new AutoRebookingOverviewPanel();
			new Scene(page, 1450, 850);
			page.applyCss();
			page.layout();
			assertTrue(page.lookupAll(".tab-pane").isEmpty());
			AutoRebookingRuleInputPanel editor = page.getRuleInputPanel();
			ComboBox<?> targets = editor.lookupAll(".combo-box").stream().map(node -> (ComboBox<?>) node)
					.filter(combo -> combo.getConverter() != null
							&& combo.getItems().stream().anyMatch(item -> item instanceof BankAccount)).findFirst().orElseThrow();
			assertFalse(targets.getItems().contains(inactive));
			CheckBox active = checkbox(editor, "UI_AUTO_REBOOKING_ACTIVE");
			assertTrue(active.isSelected());
			AutoRebookingRule template = new AutoRebookingRule();
			template.setTargetAccountId(target.getId());
			template.getBookingRule().setBankAccountList(List.of(source));
			template.getBookingRule().setFilterPurposes(List.of("Savings", "Monthly"));
			template.getBookingRule().setJoinTypePurpose(BookingRule.JoinType.AND);
			editor.showAssignment(template);
			active.setSelected(false);
			button(editor, "UI_BUTTON_SAVE").fire();
			AutoRebookingRule saved = database.controller().getAllFull(AutoRebookingRule.class).get(0);
			assertEquals(target.getId(), saved.getTargetAccountId());
			assertEquals(List.of("Savings", "Monthly"), saved.getBookingRule().getFilterPurposes());
			assertEquals(BookingRule.JoinType.AND, saved.getBookingRule().getJoinTypePurpose());
			assertFalse(saved.isActive());
			assertTrue(active.isSelected());
			target.setAccountState(AccountState.INACTIVE);
			database.controller().insertOrUpdate(target);
			editor.showAssignment(saved);
			assertNull(targets.getValue());
			assertFalse(targets.getItems().contains(target));
			assertFalse(targets.getItems().contains(inactive));
			editor.showAssignment(saved);
			button(editor, "UI_BUTTON_DELETE").fire();
			assertTrue(database.controller().getAll(AutoRebookingRule.class).isEmpty());
			assertNotNull(database.controller().getByIdFull(BookingRule.class, saved.getBookingRule().getId()));
		});
	}

	@Test
	void listsEveryGenericRuleOnceAndReusesSelectableCategoryRules() {
		CategoryRule shared = sharedRule();
		CategoryRule categoryOnly = new CategoryRule();
		categoryOnly.setName("Category only");
		categoryOnly.setCategory(shared.getCategory());
		database.controller().insertOrUpdate(categoryOnly);
		BookingRule unused = new BookingRule();
		unused.setName("Unused");
		database.controller().insertOrUpdate(unused);
		AutoRebookingRule autoOnly = new AutoRebookingRule();
		autoOnly.getBookingRule().setName("Auto only");
		autoOnly.setTargetAccountId(database.controller().getAll(AutoRebookingRule.class).get(0).getTargetAccountId());
		database.controller().insertOrUpdate(autoOnly);
		JavaFxTestSupport.runFx(() -> {
			AutoRebookingOverviewPanel page = new AutoRebookingOverviewPanel();
			attach(page);
			AutoRebookingRuleInputPanel editor = page.getRuleInputPanel();
			CheckBox showAll = assertShowAllRulesPlacement(editor);
			TableView<?> table = page.lookupAll(".table-view").stream().map(node -> (TableView<?>) node)
					.filter(view -> view.getItems().stream().anyMatch(item -> item instanceof RuleRow)).findFirst().orElseThrow();
			assertEquals(2, table.getItems().size());
			showAll.fire();
			assertEquals(4, table.getItems().size());
			assertEquals(4, table.getItems().stream().map(item -> ((RuleRow) item).rule().getId()).distinct().count());
			int index = table.getItems().indexOf(table.getItems().stream()
					.filter(item -> ((RuleRow) item).rule().getId() == categoryOnly.getBookingRule().getId()).findFirst().orElseThrow());
			RuleRow entry = (RuleRow) table.getItems().get(index);
			assertNull(entry.assignment());
			assertTrue(entry.categoryUsed());
			assertEquals("", table.getColumns().get(1).getCellObservableValue(index).getValue());
			assertEquals("", table.getColumns().get(3).getCellObservableValue(index).getValue());
			int unusedIndex = table.getItems().indexOf(table.getItems().stream()
					.filter(item -> ((RuleRow) item).rule().getId() == unused.getId()).findFirst().orElseThrow());
			assertSharedRowStyle(page, table, index, unusedIndex, "category-rule");
			ComboBox<?> targets = editor.lookupAll(".combo-box").stream().map(node -> (ComboBox<?>) node)
					.filter(combo -> combo.getItems().stream().anyMatch(item -> item instanceof BankAccount)).findFirst().orElseThrow();
			assertNull(targets.getValue());
			assertTrue(checkbox(editor, "UI_AUTO_REBOOKING_ACTIVE").isSelected());
			button(editor, "UI_BUTTON_DELETE").fire();
			assertEquals(1, database.controller().getAll(CategoryRule.class).stream()
					.filter(rule -> rule.getId() == categoryOnly.getId()).count());
			targets.getSelectionModel().selectFirst();
			try (var dialogs = mockStatic(DialogWindowSupport.class)) {
				button(editor, "UI_BUTTON_SAVE").fire();
				dialogs.verifyNoInteractions();
			}
			AutoRebookingRule saved = database.controller().getAllFull(AutoRebookingRule.class).stream()
					.filter(rule -> rule.getBookingRule().getId() == categoryOnly.getBookingRule().getId()).findFirst().orElseThrow();
			assertEquals(3, database.controller().getAll(AutoRebookingRule.class).size());
			assertEquals(4, database.controller().getAll(BookingRule.class).size());
			editor.showAssignment(saved);
			button(editor, "UI_BUTTON_SAVE").fire();
			assertEquals(3, database.controller().getAll(AutoRebookingRule.class).size());
			assertTrue(showAll.isSelected());
			showAll.fire();
			assertEquals(3, table.getItems().size());
		});
	}

	@Test
	void listsTransferRulesOnTheCategoryPageAndReusesTheirConditions() {
		CategoryRule shared = sharedRule();
		AutoRebookingRule auto = database.controller().getAllFull(AutoRebookingRule.class).get(0);
		database.controller().delete(shared, null);
		CategoryRule categoryOnly = new CategoryRule();
		categoryOnly.setName("Category only");
		categoryOnly.setCategory(shared.getCategory());
		database.controller().insertOrUpdate(categoryOnly);
		BookingRule unused = new BookingRule();
		unused.setName("Unused");
		database.controller().insertOrUpdate(unused);
		JavaFxTestSupport.runFx(() -> {
			CategoryOverviewPanel page = new CategoryOverviewPanel();
			attach(page);
			CategoryRuleInputPanel editor = page.getCategoryRuleInputPanel();
			CheckBox showAll = assertShowAllRulesPlacement(editor);
			TableView<?> table = page.getCategoryRuleListPanel().lookupAll(".table-view").stream()
					.map(node -> (TableView<?>) node).findFirst().orElseThrow();
			assertEquals(1, table.getItems().size());
			showAll.fire();
			assertEquals(3, table.getItems().size());
			int index = table.getItems().indexOf(table.getItems().stream()
					.filter(item -> ((CategoryRuleListPanel.RuleRow) item).rule().getId() == auto.getBookingRule().getId())
					.findFirst().orElseThrow());
			CategoryRuleListPanel.RuleRow entry = (CategoryRuleListPanel.RuleRow) table.getItems().get(index);
			assertNull(entry.assignment());
			assertTrue(entry.rebookingUsed());
			assertEquals("", table.getColumns().get(2).getCellObservableValue(index).getValue());
			int unusedIndex = table.getItems().indexOf(table.getItems().stream()
					.filter(item -> ((CategoryRuleListPanel.RuleRow) item).rule().getId() == unused.getId()).findFirst().orElseThrow());
			assertSharedRowStyle(page, table, index, unusedIndex, "rebooking-rule");
			ComboBox<?> categories = editor.lookupAll(".combo-box").stream().map(node -> (ComboBox<?>) node)
					.filter(combo -> combo.getItems().stream().anyMatch(item -> item instanceof Category)).findFirst().orElseThrow();
			assertNull(categories.getValue());
			assertTrue(checkbox(editor, "UI_CATEGORY_RULE_OVERWRITE_EXISTING").isSelected());
			button(editor, "UI_BUTTON_DELETE").fire();
			assertNotNull(database.controller().getByIdFull(AutoRebookingRule.class, auto.getId()));
			button(editor, "UI_BUTTON_CANCEL").fire();
			assertTrue(showAll.isSelected());
			editor.showBookingRule(auto.getBookingRule());
			categories.getSelectionModel().selectFirst();
			try (var dialogs = mockStatic(DialogWindowSupport.class)) {
				button(editor, "UI_BUTTON_SAVE").fire();
				dialogs.verifyNoInteractions();
			}
			CategoryRule saved = database.controller().getAllFull(CategoryRule.class).stream()
					.filter(rule -> rule.getBookingRule().getId() == auto.getBookingRule().getId()).findFirst().orElseThrow();
			assertEquals(auto.getBookingRule().getFilterPurposes(), saved.getFilterPurposes());
			assertEquals(auto.getBookingRule().getBankAccountList().stream().map(account -> account.getId()).collect(Collectors.toSet()),
					saved.getBankAccountList().stream().map(account -> account.getId()).collect(Collectors.toSet()));
			assertEquals(3, table.getItems().size());
			assertEquals(3, table.getItems().stream().map(item -> ((CategoryRuleListPanel.RuleRow) item).rule().getId()).distinct().count());
			editor.updatePanelFieldValues(saved);
			checkbox(editor, "UI_CATEGORY_RULE_OVERWRITE_EXISTING").setSelected(false);
			button(editor, "UI_BUTTON_SAVE").fire();
			assertEquals(2, database.controller().getAll(CategoryRule.class).size());
			assertFalse(database.controller().getByIdFull(CategoryRule.class, saved.getId()).isOverwriteExistingCategories());
			editor.updatePanelFieldValues(saved);
			button(editor, "UI_BUTTON_DELETE").fire();
			assertEquals(1, database.controller().getAll(CategoryRule.class).size());
			assertNotNull(database.controller().getByIdFull(AutoRebookingRule.class, auto.getId()));
			assertEquals(3, database.controller().getAll(BookingRule.class).size());
			showAll.fire();
			assertEquals(1, table.getItems().size());
		});
	}

	@ParameterizedTest
	@CsvSource({ "0", "1", "2" })
	void confirmsSharedChangesWhenAddingTheFirstCategoryAssignment(int choice) {
		CategoryRule category = sharedRule();
		AutoRebookingRule auto = database.controller().getAllFull(AutoRebookingRule.class).get(0);
		database.controller().delete(category, null);
		JavaFxTestSupport.runFx(() -> {
			CategoryOverviewPanel page = new CategoryOverviewPanel();
			attach(page);
			CategoryRuleInputPanel editor = page.getCategoryRuleInputPanel();
			editor.showBookingRule(auto.getBookingRule());
			editor.lookupAll(".combo-box").stream().map(node -> (ComboBox<?>) node)
					.filter(combo -> combo.getItems().stream().anyMatch(item -> item instanceof Category))
					.findFirst().orElseThrow().getSelectionModel().selectFirst();
			TextField recipient = textField(editor, "Original recipient");
			recipient.setText("Changed recipient");
			saveWithSharedChoice(editor, choice);
			assertEquals(choice == 0 ? "Changed recipient" : "Original recipient",
					database.controller().getByIdFull(AutoRebookingRule.class, auto.getId()).getBookingRule().getFilterRecipientName());
			assertEquals(choice == 1 ? 2 : 1, database.controller().getAll(BookingRule.class).size());
			if (choice == 2) {
				assertTrue(database.controller().getAll(CategoryRule.class).isEmpty());
				assertEquals("Changed recipient", recipient.getText());
			} else {
				CategoryRule saved = database.controller().getAllFull(CategoryRule.class).get(0);
				assertEquals("Changed recipient", saved.getFilterRecipientName());
				assertEquals(choice == 0, saved.getBookingRule().getId() == auto.getBookingRule().getId());
				assertEquals(List.of("Monthly", "Savings"), saved.getFilterPurposes());
			}
		});
	}

	@ParameterizedTest
	@CsvSource({ "false, 0", "false, 1", "false, 2", "true, 0", "true, 1", "true, 2" })
	void savesSharedChangesForBothOrOnlyHereOrCancels(boolean categoryEditor, int choice) {
		CategoryRule category = sharedRule();
		AutoRebookingRule auto = database.controller().getAllFull(AutoRebookingRule.class).get(0);
		AutoSplitRule split = sharedSplit(category.getBookingRule());
		JavaFxTestSupport.runFx(() -> {
			BookingRuleInputPanel editor = sharedEditor(categoryEditor, category, auto);
			TextField recipient = textField(editor, "Original recipient");
			recipient.setText("Changed recipient");
			saveWithSharedChoice(editor, choice);
			CategoryRule savedCategory = database.controller().getByIdFull(CategoryRule.class, category.getId());
			AutoRebookingRule savedAuto = database.controller().getByIdFull(AutoRebookingRule.class, auto.getId());
			BookingRule edited = categoryEditor ? savedCategory.getBookingRule() : savedAuto.getBookingRule();
			BookingRule other = categoryEditor ? savedAuto.getBookingRule() : savedCategory.getBookingRule();
			assertEquals(choice == 2 ? "Original recipient" : "Changed recipient", edited.getFilterRecipientName());
			assertEquals(choice == 0 ? "Changed recipient" : "Original recipient", other.getFilterRecipientName());
			assertEquals(other.getFilterRecipientName(),
					database.controller().getByIdFull(AutoSplitRule.class, split.getId()).getBookingRule().getFilterRecipientName());
			assertEquals(category.getBookingRule().getId(), other.getId());
			assertEquals(choice == 1 ? 2 : 1, database.controller().getAll(BookingRule.class).size());
			if (choice == 1) {
				assertNotEquals(other.getId(), edited.getId());
				assertEquals("Shared (2)", edited.getName());
			} else {
				assertEquals(other.getId(), edited.getId());
			}
			assertEquals(List.of("Monthly", "Savings"), edited.getFilterPurposes());
			assertEquals(Set.of(category.getBankAccountList().get(0).getId(), category.getBankAccountList().get(1).getId()),
					edited.getBankAccountList().stream().map(account -> account.getId()).collect(Collectors.toSet()));
			assertEquals("Original recipient", category.getBookingRule().getFilterRecipientName());
			if (choice == 2) {
				assertEquals("Changed recipient", recipient.getText());
			}
		});
	}

	@ParameterizedTest
	@CsvSource({"false", "true"})
	void recognizesSplitAssignmentsAsTheOnlyOtherConsumer(boolean categoryEditor) {
		CategoryRule category = sharedRule();
		AutoRebookingRule auto = database.controller().getAllFull(AutoRebookingRule.class).get(0);
		AutoSplitRule split = sharedSplit(category.getBookingRule());
		if (categoryEditor) {
			database.controller().delete(auto, null);
		} else {
			database.controller().delete(category, null);
		}
		JavaFxTestSupport.runFx(() -> {
			BookingRuleInputPanel editor = sharedEditor(categoryEditor, category, auto);
			textField(editor, "Original recipient").setText("Changed recipient");
			saveWithSharedChoice(editor, 0);
			assertEquals("Changed recipient",
					database.controller().getByIdFull(AutoSplitRule.class, split.getId()).getBookingRule().getFilterRecipientName());
			assertEquals(1, database.controller().getAll(BookingRule.class).size());
		});
	}

	private AutoSplitRule sharedSplit(BookingRule generic) {
		AutoSplitRule split = new AutoSplitRule();
		split.setBookingRule(generic);
		split.setItems(List.of(new Item(AmountType.FIXED, BigDecimal.TEN, null, null, null),
				new Item(AmountType.REMAINDER, null, null, null, null)));
		return database.controller().insertOrUpdate(split);
	}

	@ParameterizedTest
	@CsvSource({ "false", "true" })
	void assignmentOnlyChangesDoNotPromptOrOverwriteNewerSharedValues(boolean categoryEditor) {
		CategoryRule category = sharedRule();
		AutoRebookingRule auto = database.controller().getAllFull(AutoRebookingRule.class).get(0);
		JavaFxTestSupport.runFx(() -> {
			BookingRuleInputPanel editor = sharedEditor(categoryEditor, category, auto);
			BookingRule newer = database.controller().getByIdFull(BookingRule.class, category.getBookingRule().getId());
			newer.setFilterRecipientName("Newer recipient");
			database.controller().insertOrUpdate(newer);
			checkbox(editor, categoryEditor ? "UI_CATEGORY_RULE_OVERWRITE_EXISTING" : "UI_AUTO_REBOOKING_ACTIVE").setSelected(false);
			try (var dialogs = mockStatic(DialogWindowSupport.class)) {
				button(editor, "UI_BUTTON_SAVE").fire();
				dialogs.verifyNoInteractions();
			}
			assertEquals("Newer recipient", database.controller().getByIdFull(BookingRule.class, newer.getId()).getFilterRecipientName());
			if (categoryEditor) {
				assertFalse(database.controller().getByIdFull(CategoryRule.class, category.getId()).isOverwriteExistingCategories());
			} else {
				assertFalse(database.controller().getByIdFull(AutoRebookingRule.class, auto.getId()).isActive());
			}
		});
	}

	@ParameterizedTest
	@CsvSource({ "false", "true" })
	void rejectsConflictingSharedEditsWithoutLosingInput(boolean categoryEditor) {
		CategoryRule category = sharedRule();
		AutoRebookingRule auto = database.controller().getAllFull(AutoRebookingRule.class).get(0);
		JavaFxTestSupport.runFx(() -> {
			BookingRuleInputPanel editor = sharedEditor(categoryEditor, category, auto);
			BookingRule newer = database.controller().getByIdFull(BookingRule.class, category.getBookingRule().getId());
			newer.setName("Newer name");
			database.controller().insertOrUpdate(newer);
			TextField recipient = textField(editor, "Original recipient");
			recipient.setText("Unsaved recipient");
			try (var dialogs = mockStatic(DialogWindowSupport.class)) {
				button(editor, "UI_BUTTON_SAVE").fire();
				dialogs.verify(() -> DialogWindowSupport.showAlert(null, AlertType.WARNING, BaseMessages.getTextStatic("ALERT_RULE_CHANGED")));
			}
			assertEquals("Unsaved recipient", recipient.getText());
			assertEquals("Newer name", database.controller().getByIdFull(BookingRule.class, newer.getId()).getName());
			assertEquals("Original recipient", database.controller().getByIdFull(BookingRule.class, newer.getId()).getFilterRecipientName());
		});
	}

	@Test
	void rollsBackTheCopyWhenReassigningTheTransferRuleFails() throws Exception {
		CategoryRule category = sharedRule();
		AutoRebookingRule auto = database.controller().getAllFull(AutoRebookingRule.class).get(0);
		try (var statement = DBController.getConnection().createStatement()) {
			statement.execute("CREATE TRIGGER reject_rule_copy BEFORE UPDATE ON ruleAutoRebooking "
					+ "BEGIN SELECT RAISE(ABORT, 'Test assignment failure'); END");
			try {
				JavaFxTestSupport.runFx(() -> {
					BookingRuleInputPanel editor = sharedEditor(false, category, auto);
					TextField recipient = textField(editor, "Original recipient");
					recipient.setText("Changed recipient");
					try (var dialogs = mockStatic(DialogWindowSupport.class, invocation ->
							invocation.getMethod().getName().equals("showChoice")
									? Optional.of(((ButtonType[]) invocation.getRawArguments()[5])[1]) : null)) {
						button(editor, "UI_BUTTON_SAVE").fire();
					}
					assertEquals("Changed recipient", recipient.getText());
					assertEquals(1, database.controller().getAll(BookingRule.class).size());
					assertEquals(category.getBookingRule().getId(),
							database.controller().getByIdFull(AutoRebookingRule.class, auto.getId()).getBookingRule().getId());
					assertEquals("Original recipient",
							database.controller().getByIdFull(BookingRule.class, category.getBookingRule().getId()).getFilterRecipientName());
				});
			} finally {
				statement.execute("DROP TRIGGER reject_rule_copy");
			}
		}
	}

	private CategoryRule sharedRule() {
		BankAccount first = database.controller().insertOrUpdate(TestDataFactory.createImportedAccount(null, "First"));
		BankAccount second = database.controller().insertOrUpdate(TestDataFactory.createImportedAccount(null, "Second"));
		BankAccount target = TestDataFactory.createImportedAccount(null, "Target");
		target.setOfflineAccount(true);
		database.controller().insertOrUpdate(target);
		Category category = new Category("Savings");
		database.controller().insertOrUpdate(category);
		CategoryRule rule = new CategoryRule();
		rule.setCategory(category);
		rule.setName("Shared");
		rule.setFilterRecipientName("Original recipient");
		rule.setFilterAmountFrom(new BigDecimal("-100.00"));
		rule.setFilterPurposes(List.of("Monthly", "Savings"));
		rule.setBankAccountList(List.of(second, first));
		database.controller().insertOrUpdate(rule);
		AutoRebookingRule auto = new AutoRebookingRule();
		auto.setBookingRule(rule.getBookingRule());
		auto.setTargetAccountId(target.getId());
		database.controller().insertOrUpdate(auto);
		return rule;
	}

	private BookingRuleInputPanel sharedEditor(boolean categoryEditor, CategoryRule category, AutoRebookingRule auto) {
		if (categoryEditor) {
			CategoryOverviewPanel page = new CategoryOverviewPanel();
			attach(page);
			page.getCategoryRuleInputPanel().updatePanelFieldValues(category);
			return page.getCategoryRuleInputPanel();
		}
		AutoRebookingOverviewPanel page = new AutoRebookingOverviewPanel();
		attach(page);
		page.getRuleInputPanel().showAssignment(auto);
		return page.getRuleInputPanel();
	}

	private CheckBox assertShowAllRulesPlacement(BookingRuleInputPanel editor) {
		CheckBox showAll = checkbox(editor, "UI_RULE_SHOW_ALL");
		Button cancel = button(editor, "UI_BUTTON_CANCEL");
		assertFalse(showAll.isSelected());
		assertEquals(cancel.getParent(), showAll.getParent());
		assertTrue(cancel.getBoundsInParent().getMaxX() <= showAll.getBoundsInParent().getMinX());
		return showAll;
	}

	private void attach(Region page) {
		Scene scene = new Scene(page, 1450, 1000);
		scene.getStylesheets().add(getClass().getResource("/css/gbanking-table.css").toExternalForm());
		page.applyCss();
		page.layout();
	}

	private void saveWithSharedChoice(BookingRuleInputPanel editor, int choice) {
		AtomicInteger prompts = new AtomicInteger();
		try (var dialogs = mockStatic(DialogWindowSupport.class, invocation -> {
			assertEquals("showChoice", invocation.getMethod().getName());
			prompts.incrementAndGet();
			return Optional.of(((ButtonType[]) invocation.getRawArguments()[5])[choice]);
		})) {
			button(editor, "UI_BUTTON_SAVE").fire();
		}
		assertEquals(1, prompts.get());
	}

	private void assertSharedRowStyle(Region page, TableView<?> table, int index, int unusedIndex, String pseudoClass) {
		TableRow<?> row = createRow(table);
		PseudoClass gray = PseudoClass.getPseudoClass(pseudoClass);
		row.updateIndex(index);
		assertTrue(row.getPseudoClassStates().contains(gray));
		assertFalse(row.isDisabled());
		row.updateIndex(unusedIndex);
		assertFalse(row.getPseudoClassStates().contains(gray));
		row.updateIndex(index);
		row.updateIndex(-1);
		assertFalse(row.getPseudoClassStates().contains(gray));
		page.applyCss();
		page.layout();
		TableRow<?> rendered = table.lookupAll(".table-row-cell").stream().map(node -> (TableRow<?>) node)
				.filter(item -> item.getIndex() == index).findFirst().orElseThrow();
		assertEquals(Color.web("#707070"), ((TableCell<?, ?>) rendered.lookup(".table-cell")).getTextFill());
		table.getSelectionModel().select(index);
		page.applyCss();
		assertNotEquals(Color.web("#707070"), ((TableCell<?, ?>) rendered.lookup(".table-cell")).getTextFill());
	}

	private <T> TableRow<T> createRow(TableView<T> table) {
		TableRow<T> row = table.getRowFactory().call(table);
		row.updateTableView(table);
		return row;
	}

	private TextField textField(BookingRuleInputPanel editor, String text) {
		return editor.lookupAll(".text-field").stream().map(node -> (TextField) node)
				.filter(field -> field.getText().equals(text)).findFirst().orElseThrow();
	}

	private CheckBox checkbox(BookingRuleInputPanel editor, String key) {
		return editor.lookupAll(".check-box").stream().map(node -> (CheckBox) node)
				.filter(box -> box.getText().equals(BaseMessages.getTextStatic(key))).findFirst().orElseThrow();
	}

	private Button button(BookingRuleInputPanel editor, String key) {
		return editor.lookupAll(".button").stream().map(node -> (Button) node)
				.filter(button -> button.getText().equals(BaseMessages.getTextStatic(key))).findFirst().orElseThrow();
	}
}
