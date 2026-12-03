package de.zft2.gbanking.gui.panel.rule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import org.junit.jupiter.api.Test;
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
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Region;

class AutoSplitRuleInputPanelTest {

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();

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
	@ValueSource(strings = {"none", "inherit", "custom", "blank"})
	void persistsCategoryChoicesAndEditablePurposeWithoutRequiringAnEditorCommit(String mode) {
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
			assertEquals(BaseMessages.getTextStatic("UI_AUTO_SPLIT_INHERIT_PURPOSE"), purpose.getValue());
			String expected = switch (mode) {
			case "none", "blank" -> "";
			case "inherit" -> null;
			default -> "Custom purpose";
			};
			if (mode.equals("none") || mode.equals("inherit")) {
				purpose.getSelectionModel().select(mode.equals("none") ? 0 : 1);
			} else {
				purpose.getEditor().setText(mode.equals("blank") ? "  " : " Custom purpose ");
			}
			try (var dialogs = mockStatic(DialogWindowSupport.class)) {
				button(editor, "UI_BUTTON_SAVE").fire();
				dialogs.verifyNoInteractions();
			}
			AutoSplitRule saved = database.controller().getAllFull(AutoSplitRule.class).get(0);
			assertEquals(category.getId(), saved.getItems().get(0).categoryId());
			assertNull(saved.getItems().get(1).categoryId());
			assertEquals(expected, saved.getItems().get(0).purpose());
			editor.showAssignment(saved);
			List<Node> loaded = row(types(editor).get(0));
			String display = expected == null ? BaseMessages.getTextStatic("UI_AUTO_SPLIT_INHERIT_PURPOSE") : expected;
			if ("".equals(expected)) {
				display = BaseMessages.getTextStatic("UI_AUTO_SPLIT_NO_PURPOSE");
			}
			assertEquals(display, purpose(loaded).getValue());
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
		for (ComboBox<?> type : types) {
			for (Node field : row(type)) {
				int column = GridPane.getColumnIndex(field);
				Region expected = (Region) reference.get(column);
				assertEquals(expected.getLayoutX(), field.getLayoutX(), 0.1);
				assertEquals(expected.getWidth(), ((Region) field).getWidth(), 0.1);
			}
			assertTrue(type.getWidth() >= type.prefWidth(-1));
		}
		if (reference.size() > 6) {
			assertEquals(grid.getWidth(), reference.get(6).getBoundsInParent().getMaxX(), 0.1);
		} else {
			Region plus = (Region) reference.get(5);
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
				.filter(combo -> combo.isEditable()).findFirst().orElseThrow();
	}

	private Button button(Parent editor, String key) {
		return editor.lookupAll(".button").stream().map(node -> (Button) node)
				.filter(button -> button.getText().equals(BaseMessages.getTextStatic(key))).findFirst().orElseThrow();
	}
}
