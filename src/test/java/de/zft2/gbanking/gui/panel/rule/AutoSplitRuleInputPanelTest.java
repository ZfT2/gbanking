package de.zft2.gbanking.gui.panel.rule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import de.zft2.gbanking.BaseMessages;
import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.db.dao.AutoSplitRule;
import de.zft2.gbanking.db.dao.AutoSplitRule.AmountType;
import de.zft2.gbanking.db.dao.AutoSplitRule.Item;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.BookingRule;
import de.zft2.gbanking.db.dao.Category;
import de.zft2.gbanking.db.dao.CategoryRule;
import de.zft2.gbanking.gui.JavaFxTestSupport;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.gui.panel.overview.AutoSplitOverviewPanel;
import de.zft2.gbanking.messages.Messages;
import de.zft2.gbanking.service.BankingCapabilityService;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.testdata.TestDataFactory;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.Alert.AlertType;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Region;

class AutoSplitRuleInputPanelTest {

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();

	@AfterEach
	void resetCapabilities() {
		ServiceRegistry.removeService(BankingCapabilityService.class);
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void persistsEligibleCounterAccountsAndRequiresExplicitCorrectionOfUnavailableTargets(boolean online) {
		BankAccount target = TestDataFactory.createImportedAccount(null, "Loan");
		target.setOfflineAccount(!online);
		if (online) {
			target.setBankAccessId(database.controller().insertOrUpdate(TestDataFactory.createSampleBankAccess("50010517")).getId());
		}
		database.controller().insertOrUpdate(target);
		BankAccount retrievable = TestDataFactory.createImportedAccount(null, "Retrievable");
		retrievable.setBankAccessId(target.getBankAccessId());
		retrievable.setOfflineAccount(false);
		database.controller().insertOrUpdate(retrievable);
		BankingCapabilityService capabilities = mock(BankingCapabilityService.class);
		ServiceRegistry.setService(BankingCapabilityService.class, capabilities);
		when(capabilities.supportsAccountTransactions(any())).thenAnswer(invocation ->
				invocation.<BankAccount>getArgument(0).getId() != target.getId());
		JavaFxTestSupport.runFx(() -> {
			AutoSplitOverviewPanel page = page();
			AutoSplitRuleInputPanel editor = page.getRuleInputPanel();
			AutoSplitRule template = new AutoSplitRule();
			template.setItems(List.of(new Item(AmountType.FIXED, BigDecimal.TEN, null, null, null, target.getId()),
					new Item(AmountType.REMAINDER, null, null, null, null)));
			editor.showAssignment(template);
			ComboBox<?> targets = counterTargets(editor);
			assertEquals(target.getId(), assertInstanceOf(BankAccount.class, targets.getValue()).getId());
			assertTrue(targets.getItems().stream().noneMatch(item -> item instanceof BankAccount account
					&& account.getId() == retrievable.getId()));
			button(editor, "UI_BUTTON_SAVE").fire();
			AutoSplitRule saved = database.controller().getAllFull(AutoSplitRule.class).get(0);
			assertEquals(target.getId(), saved.getItems().get(0).targetAccountId());
			target.setClosedAt(java.time.LocalDate.of(2026, 6, 12));
			database.controller().insertOrUpdate(target);
			editor.showAssignment(saved);
			targets = counterTargets(editor);
			assertNull(targets.getValue());
			assertTrue(targets.getItems().stream().noneMatch(item -> item instanceof BankAccount account
					&& account.getId() == target.getId()));
			try (var dialogs = mockStatic(DialogWindowSupport.class)) {
				button(editor, "UI_BUTTON_SAVE").fire();
				dialogs.verify(() -> DialogWindowSupport.showAlert(null, AlertType.WARNING,
						BaseMessages.getTextStatic("ALERT_AUTO_REBOOKING_INVALID_TARGET")));
				assertEquals(target.getId(), database.controller().getByIdFull(AutoSplitRule.class, saved.getId()).getItems().get(0).targetAccountId());
			}
			targets.getSelectionModel().selectFirst();
			button(editor, "UI_BUTTON_SAVE").fire();
			assertNull(database.controller().getByIdFull(AutoSplitRule.class, saved.getId()).getItems().get(0).targetAccountId());
		});
	}

	@Test
	void managesTwoOrMoreItemsAndOffersRemainderOnlyForTheLast() {
		BankAccount account = database.controller().insertOrUpdate(TestDataFactory.createImportedAccount(null, "Source"));
		JavaFxTestSupport.runFx(() -> {
			AutoSplitOverviewPanel page = page();
			AutoSplitRuleInputPanel editor = page.getRuleInputPanel();
			assertTrue(page.lookupAll(".tab-pane").isEmpty());
			List<ComboBox<?>> types = types(editor);
			assertEquals(2, types.size());
			assertFalse(types.get(0).getItems().contains(AmountType.REMAINDER));
			assertEquals(AmountType.REMAINDER, types.get(1).getValue());
			List<Node> first = row(types.get(0));
			assertEquals(List.of(), rowButtons(first));
			assertTrue(types.get(0).getParent().getParent().getChildrenUnmodifiable().get(0) instanceof Label heading
					&& heading.getText().equals(BaseMessages.getTextStatic("UI_AUTO_SPLIT_ITEMS")));
			List<Node> second = row(types.get(1));
			assertEquals(List.of("+"), rowButtons(second));
			rowButton(second, "+").fire();
			page.applyCss();
			assertEquals(3, types(editor).size());
			assertEquals(List.of("+"), rowButtons(row(types(editor).get(1))));
			List<Node> added = row(types(editor).get(2));
			assertEquals(List.of("+", "-"), rowButtons(added));
			rowButton(added, "-").fire();
			assertEquals(2, types(editor).size());
			AutoSplitRule template = new AutoSplitRule();
			template.getBookingRule().setBankAccountList(List.of(account));
			template.getBookingRule().setFilterPurposes(List.of("Payment"));
			template.setItems(List.of(new Item(AmountType.PERCENTAGE, new BigDecimal("25"), null, null, null),
					new Item(AmountType.REMAINDER, null, null, null, "Remaining")));
			editor.showAssignment(template);
			page.applyCss();
			try (var dialogs = mockStatic(DialogWindowSupport.class)) {
				button(editor, "UI_BUTTON_SAVE").fire();
				dialogs.verifyNoInteractions();
			}
			AutoSplitRule saved = database.controller().getAllFull(AutoSplitRule.class).get(0);
			assertEquals(0, template.getItems().get(0).amountValue().compareTo(saved.getItems().get(0).amountValue()));
			assertEquals(AmountType.PERCENTAGE, saved.getItems().get(0).amountType());
			assertEquals(template.getItems().get(1), saved.getItems().get(1));
			editor.showAssignment(saved);
			button(editor, "UI_BUTTON_DELETE").fire();
			assertTrue(database.controller().getAll(AutoSplitRule.class).isEmpty());
			assertNotNull(database.controller().getById(BookingRule.class, saved.getBookingRule().getId()));
		});
	}

	@ParameterizedTest
	@ValueSource(strings = {"none", "inherit", "custom", "customLabel", "blank"})
	void persistsPurposeModesAndRequiresCustomTextWithoutAnEditorCommit(String mode) {
		Category category = database.controller().insertOrUpdate(new Category("Category"));
		JavaFxTestSupport.runFx(() -> {
			AutoSplitOverviewPanel page = page();
			AutoSplitRuleInputPanel editor = page.getRuleInputPanel();
			AutoSplitRule template = new AutoSplitRule();
			template.setItems(List.of(new Item(AmountType.FIXED, BigDecimal.TEN, null, null, null),
					new Item(AmountType.REMAINDER, null, null, null, null)));
			editor.showAssignment(template);
			page.applyCss();
			List<Node> first = row(types(editor).get(0));
			ComboBox<?> categories = first.stream().filter(ComboBox.class::isInstance)
					.map(node -> (ComboBox<?>) node).filter(combo -> combo.getValue() instanceof Category).findFirst().orElseThrow();
			assertEquals(new Category(BaseMessages.getTextStatic("UI_AUTO_SPLIT_NO_CATEGORY")), categories.getValue());
			assertEquals(categories.getItems().get(0), categories.getValue());
			categories.getSelectionModel().select(1);
			ComboBox<?> purpose = purpose(first);
			assertEquals(3, purpose.getItems().size());
			assertEquals(1, purpose.getSelectionModel().getSelectedIndex());
			assertFalse(purpose.isEditable());
			String expected = switch (mode) {
			case "none", "blank" -> "";
			case "inherit" -> null;
			case "customLabel" -> BaseMessages.getTextStatic("UI_AUTO_SPLIT_INHERIT_PURPOSE");
			default -> "Custom purpose";
			};
			if (mode.equals("none") || mode.equals("inherit")) {
				purpose.getSelectionModel().select(mode.equals("none") ? 0 : 1);
			} else {
				purpose.getSelectionModel().select(2);
				assertTrue(purpose.isEditable());
				purpose.getEditor().setText(mode.equals("blank") ? "  " : " " + expected + " ");
			}
			try (var dialogs = mockStatic(DialogWindowSupport.class)) {
				button(editor, "UI_BUTTON_SAVE").fire();
				if (mode.equals("blank")) {
					dialogs.verify(() -> DialogWindowSupport.showAlert(null, AlertType.WARNING,
							Messages.getInstance().getFormattedMessage("ALERT_AUTO_SPLIT_PURPOSE_REQUIRED", 1)));
					assertTrue(database.controller().getAll(AutoSplitRule.class).isEmpty());
					assertEquals("  ", purpose.getEditor().getText());
					purpose.getSelectionModel().select(0);
					button(editor, "UI_BUTTON_SAVE").fire();
				} else {
					dialogs.verifyNoInteractions();
				}
			}
			AutoSplitRule saved = database.controller().getAllFull(AutoSplitRule.class).get(0);
			assertEquals(category.getId(), saved.getItems().get(0).categoryId());
			assertNull(saved.getItems().get(1).categoryId());
			assertEquals(expected, saved.getItems().get(0).purpose());
			editor.showAssignment(saved);
			List<Node> loaded = row(types(editor).get(0));
			ComboBox<?> loadedPurpose = purpose(loaded);
			int expectedMode = switch (mode) {
			case "none", "blank" -> 0;
			case "inherit" -> 1;
			default -> 2;
			};
			assertEquals(expectedMode, loadedPurpose.getSelectionModel().getSelectedIndex());
			assertEquals(expected != null && !expected.isEmpty(), loadedPurpose.isEditable());
			if (loadedPurpose.isEditable()) {
				assertEquals(expected, loadedPurpose.getEditor().getText());
			}
		});
	}

	@Test
	void retainsCustomTextAcrossCommitAndPurposeModeChanges() {
		JavaFxTestSupport.runFx(() -> {
			AutoSplitOverviewPanel page = page();
			AutoSplitRuleInputPanel editor = page.getRuleInputPanel();
			AutoSplitRule template = new AutoSplitRule();
			template.setItems(List.of(new Item(AmountType.FIXED, BigDecimal.TEN, null, null, null),
					new Item(AmountType.REMAINDER, null, null, null, null)));
			editor.showAssignment(template);
			page.applyCss();
			ComboBox<?> purpose = purpose(row(types(editor).get(0)));
			purpose.getSelectionModel().select(2);
			purpose.getEditor().setText("Principal payment");
			purpose.commitValue();
			assertEquals(2, purpose.getSelectionModel().getSelectedIndex());
			purpose.getSelectionModel().select(0);
			assertFalse(purpose.isEditable());
			purpose.getSelectionModel().select(1);
			assertFalse(purpose.isEditable());
			purpose.getSelectionModel().select(2);
			assertEquals("Principal payment", purpose.getEditor().getText());
			TextField value = assertInstanceOf(TextField.class, row(types(editor).get(0)).get(2));
			value.setText("10");
			button(editor, "UI_BUTTON_SAVE").fire();
			assertEquals("Principal payment", database.controller().getAllFull(AutoSplitRule.class).get(0).getItems().get(0).purpose());
		});
	}

	@Test
	void rejectsMissingRegexGroupBeforeSavingAndKeepsTheDraft() {
		JavaFxTestSupport.runFx(() -> {
			AutoSplitOverviewPanel page = page();
			AutoSplitRuleInputPanel editor = page.getRuleInputPanel();
			AutoSplitRule template = new AutoSplitRule();
			template.getBookingRule().setFilterPurposeIsRegex(true);
			template.getBookingRule().setFilterPurposes(List.of("Fee (?<fee>[0-9,]+)"));
			template.setItems(List.of(new Item(AmountType.REGEX, null, "Fee", null, null),
					new Item(AmountType.REMAINDER, null, null, null, null)));
			editor.showAssignment(template);
			TextField value = assertInstanceOf(TextField.class, row(types(editor).get(0)).get(2));
			try (var dialogs = mockStatic(DialogWindowSupport.class)) {
				button(editor, "UI_BUTTON_SAVE").fire();
				dialogs.verify(() -> DialogWindowSupport.showAlert(null, AlertType.WARNING,
						BaseMessages.getTextStatic("UI_LABEL_SETTING_VALUE") + ": "
								+ BaseMessages.getTextStatic("UI_VALIDATION_FORMAT")));
				assertTrue(database.controller().getAll(BookingRule.class).isEmpty());
				assertEquals("Fee", value.getText());
				value.setText("fee");
				TextField expression = editor.lookupAll(".text-field").stream().map(node -> (TextField) node)
						.filter(field -> "Fee (?<fee>[0-9,]+)".equals(field.getText())).findFirst().orElseThrow();
				assertFalse(value.getPseudoClassStates().contains(javafx.css.PseudoClass.getPseudoClass("invalid-input")));
				expression.setText("Fee ([0-9,]+)");
				assertTrue(value.getPseudoClassStates().contains(javafx.css.PseudoClass.getPseudoClass("invalid-input")));
				expression.setText("Fee (?<fee>[0-9,]+)");
				assertFalse(value.getPseudoClassStates().contains(javafx.css.PseudoClass.getPseudoClass("invalid-input")));
				button(editor, "UI_BUTTON_SAVE").fire();
			}
			assertEquals("fee", database.controller().getAllFull(AutoSplitRule.class).get(0).getItems().get(0).regexGroup());
		});
	}

	@Test
	void refreshesAmountMarkersWhenSwitchingBetweenPercentageAndFixedModes() {
		JavaFxTestSupport.runFx(() -> {
			AutoSplitRuleInputPanel editor = page().getRuleInputPanel();
			AutoSplitRule template = new AutoSplitRule();
			template.setItems(List.of(new Item(AmountType.FIXED, new BigDecimal("101"), null, null, null),
					new Item(AmountType.REMAINDER, null, null, null, null)));
			editor.showAssignment(template);
			ComboBox<?> type = types(editor).get(0);
			TextField value = assertInstanceOf(TextField.class, row(type).get(2));
			var invalid = javafx.css.PseudoClass.getPseudoClass("invalid-input");
			assertFalse(value.getPseudoClassStates().contains(invalid));
			type.getSelectionModel().select(type.getItems().indexOf(AmountType.PERCENTAGE));
			assertEquals("101", value.getText());
			assertTrue(value.getPseudoClassStates().contains(invalid));
			type.getSelectionModel().select(type.getItems().indexOf(AmountType.FIXED));
			assertFalse(value.getPseudoClassStates().contains(invalid));
		});
	}

	@Test
	void reusesForeignConditionsWithoutDuplicatingThemAndRetainsInvalidDraft() {
		Category category = database.controller().insertOrUpdate(new Category("Category"));
		CategoryRule categoryRule = new CategoryRule();
		categoryRule.setName("Shared conditions");
		categoryRule.setCategory(category);
		categoryRule.setFilterPurposes(List.of("Payment"));
		database.controller().insertOrUpdate(categoryRule);
		JavaFxTestSupport.runFx(() -> {
			AutoSplitOverviewPanel page = page();
			AutoSplitRuleInputPanel editor = page.getRuleInputPanel();
			CheckBox showAll = editor.lookupAll(".check-box").stream().map(node -> (CheckBox) node)
					.filter(box -> box.getText().equals(BaseMessages.getTextStatic("UI_RULE_SHOW_ALL"))).findFirst().orElseThrow();
			showAll.fire();
			TableView<?> table = page.lookupAll(".table-view").stream().map(node -> (TableView<?>) node)
					.filter(view -> view.getItems().size() == 1 && !(view.getItems().get(0) instanceof BankAccount)).findFirst().orElseThrow();
			table.getSelectionModel().select(0);
			ComboBox<?> firstType = types(editor).get(0);
			List<Node> first = row(firstType);
			TextField value = first.stream().filter(TextField.class::isInstance)
					.map(node -> (TextField) node).findFirst().orElseThrow();
			value.setText("invalid");
			try (var dialogs = mockStatic(DialogWindowSupport.class)) {
				button(editor, "UI_BUTTON_SAVE").fire();
				assertTrue(database.controller().getAll(AutoSplitRule.class).isEmpty());
				assertEquals("invalid", value.getText());
				value.setText("10");
				button(editor, "UI_BUTTON_SAVE").fire();
			}
			AutoSplitRule saved = database.controller().getAllFull(AutoSplitRule.class).get(0);
			assertEquals(categoryRule.getBookingRule().getId(), saved.getBookingRule().getId());
			assertEquals(1, database.controller().getAll(BookingRule.class).size());
		});
	}

	@ParameterizedTest
	@ValueSource(ints = {13, 18})
	void alignsAllColumnsAcrossDoubleDigitRowsAndAfterRemovingTheLastRow(int fontSize) {
		JavaFxTestSupport.runFx(() -> {
			AutoSplitOverviewPanel page = page();
			AutoSplitRuleInputPanel editor = page.getRuleInputPanel();
			editor.setStyle("-fx-font-size: " + fontSize + "px;");
			page.applyCss();
			page.layout();
			assertAlignedColumns(editor);
			AutoSplitRule template = new AutoSplitRule();
			List<Item> items = new ArrayList<>();
			for (int index = 0; index < 9; index++) {
				items.add(new Item(AmountType.FIXED, BigDecimal.TEN, null, null, null));
			}
			items.add(new Item(AmountType.REMAINDER, null, null, null, null));
			template.setItems(items);
			editor.showAssignment(template);
			for (double width : new double[] {900, 1500}) {
				editor.resize(width, editor.prefHeight(width));
				editor.applyCss();
				editor.layout();
				assertAlignedColumns(editor);
			}
			List<ComboBox<?>> before = types(editor);
			rowButton(row(before.get(9)), "-").fire();
			rowButton(row(types(editor).get(8)), "+").fire();
			editor.applyCss();
			editor.layout();
			assertEquals(10, types(editor).size());
			assertAlignedColumns(editor);
		});
	}

	private void assertAlignedColumns(Parent editor) {
		List<ComboBox<?>> types = types(editor);
		List<Node> reference = row(types.get(types.size() - 1));
		GridPane grid = (GridPane) types.get(0).getParent();
		List<Node> headers = grid.getChildren().stream().filter(node -> Integer.valueOf(0).equals(GridPane.getRowIndex(node))).toList();
		assertEquals(List.of("", BaseMessages.getTextStatic("UI_AUTO_SPLIT_COLUMN_TYPE"),
				BaseMessages.getTextStatic("UI_LABEL_SETTING_VALUE"), BaseMessages.getTextStatic("UI_LABEL_CATEGORY"),
				BaseMessages.getTextStatic("UI_LABEL_PURPOSE"), BaseMessages.getTextStatic("UI_AUTO_SPLIT_COLUMN_TARGET")),
				headers.stream().map(node -> ((Label) node).getText()).toList());
		assertTrue(((Region) reference.get(2)).getWidth() < 180);
		assertTrue(((Region) reference.get(5)).getWidth() >= 260);
		for (Node header : headers) {
			assertEquals(reference.get(GridPane.getColumnIndex(header)).getLayoutX(), header.getLayoutX(), 0.1);
		}
		for (ComboBox<?> type : types) {
			for (Node field : row(type)) {
				int column = GridPane.getColumnIndex(field);
				Region expected = (Region) reference.get(column);
				assertEquals(expected.getLayoutX(), field.getLayoutX(), 0.1);
				assertEquals(expected.getWidth(), ((Region) field).getWidth(), 0.1);
			}
			assertTrue(type.getWidth() >= type.prefWidth(-1));
		}
		if (reference.size() > 7) {
			assertEquals(grid.getWidth(), reference.get(7).getBoundsInParent().getMaxX(), 0.1);
		} else {
			Region plus = (Region) reference.get(6);
			assertEquals(plus.getWidth() + grid.getHgap(), grid.getWidth() - plus.getBoundsInParent().getMaxX(), 0.1);
		}
	}

	private AutoSplitOverviewPanel page() {
		AutoSplitOverviewPanel page = new AutoSplitOverviewPanel();
		new Scene(page, 1500, 1000);
		page.applyCss();
		page.layout();
		return page;
	}

	private List<ComboBox<?>> types(Parent editor) {
		return editor.lookupAll(".combo-box").stream().<ComboBox<?>>map(node -> (ComboBox<?>) node)
				.filter(combo -> combo.getValue() instanceof AmountType)
				.sorted(Comparator.comparingInt(combo -> GridPane.getRowIndex(combo))).toList();
	}

	private ComboBox<?> counterTargets(Parent editor) {
		return editor.lookupAll(".combo-box").stream().map(node -> (ComboBox<?>) node)
				.filter(combo -> BaseMessages.getTextStatic("UI_TABLE_CROSS_ACCOUNT").equals(combo.getAccessibleText())
						&& Integer.valueOf(1).equals(GridPane.getRowIndex(combo))).findFirst().orElseThrow();
	}

	private List<Node> row(ComboBox<?> type) {
		return type.getParent().getChildrenUnmodifiable().stream()
				.filter(node -> Objects.equals(GridPane.getRowIndex(node), GridPane.getRowIndex(type))).toList();
	}

	private Button rowButton(List<Node> row, String text) {
		return row.stream().filter(Button.class::isInstance).map(node -> (Button) node)
				.filter(button -> button.getText().equals(text)).findFirst().orElseThrow();
	}

	private List<String> rowButtons(List<Node> row) {
		return row.stream().filter(Button.class::isInstance).map(node -> ((Button) node).getText()).toList();
	}

	private ComboBox<?> purpose(List<Node> row) {
		return row.stream().filter(ComboBox.class::isInstance).map(node -> (ComboBox<?>) node)
				.filter(combo -> BaseMessages.getTextStatic("UI_LABEL_PURPOSE").equals(combo.getAccessibleText())).findFirst().orElseThrow();
	}

	private Button button(Parent editor, String key) {
		return editor.lookupAll(".button").stream().map(node -> (Button) node)
				.filter(button -> button.getText().equals(BaseMessages.getTextStatic(key))).findFirst().orElseThrow();
	}
}
