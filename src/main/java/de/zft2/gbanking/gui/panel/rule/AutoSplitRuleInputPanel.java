package de.zft2.gbanking.gui.panel.rule;

import java.util.ArrayList;
import java.util.List;

import de.zft2.gbanking.db.dao.AutoRebookingRule;
import de.zft2.gbanking.db.dao.AutoSplitRule;
import de.zft2.gbanking.db.dao.AutoSplitRule.AmountType;
import de.zft2.gbanking.db.dao.AutoSplitRule.Item;
import de.zft2.gbanking.db.dao.BookingRule;
import de.zft2.gbanking.db.dao.Category;
import de.zft2.gbanking.db.dao.CategoryRule;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.gui.panel.account.AccountListPanel;
import de.zft2.gbanking.gui.panel.overview.AutoSplitOverviewPanel;
import de.zft2.gbanking.gui.util.FormControlUtils;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.service.booking.AutoSplitService;
import de.zft2.gbanking.util.DecimalText;
import de.zft2.gbanking.util.TextValues;
import javafx.collections.FXCollections;
import javafx.scene.Node;
import javafx.scene.control.Alert.AlertType;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

public class AutoSplitRuleInputPanel extends BookingRuleInputPanel {

	private static final String UI_AUTO_SPLIT_INHERIT_PURPOSE = "UI_AUTO_SPLIT_INHERIT_PURPOSE";
	private static final String UI_AUTO_SPLIT_NO_PURPOSE = "UI_AUTO_SPLIT_NO_PURPOSE";

	private final AutoSplitOverviewPanel parent;
	private final CheckBox active = new CheckBox();
	private final VBox rows = new VBox(6);
	private final GridPane itemsGrid = new GridPane(6, 6);
	private final List<ItemRow> definitions = new ArrayList<>();
	private final Category noCategory = new Category(getText("UI_AUTO_SPLIT_NO_CATEGORY"));
	private AutoSplitRule selected;

	public AutoSplitRuleInputPanel(AutoSplitOverviewPanel parent) {
		super("UI_AUTO_SPLIT_RULES");
		this.parent = parent;
		itemsGrid.setMinWidth(USE_PREF_SIZE);
		itemsGrid.getColumnConstraints().addAll(new ColumnConstraints(), new ColumnConstraints(),
				new ColumnConstraints(), new ColumnConstraints(), new ColumnConstraints(),
				new ColumnConstraints(28), new ColumnConstraints(28));
		active.setText(getText("UI_AUTO_REBOOKING_ACTIVE"));
		initializeRuleForm(new Label(getText("UI_AUTO_SPLIT_CONFIGURATION_HINT")), active, "UI_AUTO_SPLITS", () -> parent.reloadRules());
		resetAssignment();
	}

	@Override
	protected AccountListPanel accountListPanel() {
		return parent.getAccountListPanel();
	}

	@Override
	protected void refreshAssignmentChoices() {
		List<Category> categories = new ArrayList<>(dbController.getAll(Category.class));
		categories.add(0, noCategory);
		for (ItemRow row : definitions) {
			Category previous = row.category.getValue();
			row.category.setItems(FXCollections.observableArrayList(categories));
			row.category.setValue(previous == null ? noCategory : previous);
		}
	}

	@Override
	protected boolean validateAssignment() {
		return true;
	}

	@Override
	protected boolean persistRule(BookingRule rule) {
		try {
			AutoSplitRule assignment = new AutoSplitRule();
			if (selected != null) {
				assignment.setId(selected.getId());
			}
			assignment.setBookingRule(rule);
			assignment.setActive(active.isSelected());
			assignment.setItems(definitions.stream().map(row -> row.item()).toList());
			ServiceRegistry.getService(AutoSplitService.class).saveRule(assignment);
			parent.reloadRules();
			return true;
		} catch (NumberFormatException exception) {
			showInvalidConfiguration(getText("ALERT_AUTO_SPLIT_INVALID_CONFIGURATION"));
		} catch (GBankingException exception) {
			showInvalidConfiguration(exception.getMessage());
		}
		return false;
	}

	private void showInvalidConfiguration(String message) {
		DialogWindowSupport.showAlert(getOwnerWindow(), AlertType.WARNING, message);
	}

	@Override
	protected boolean isUsedByOtherRule(int id) {
		return dbController.getAll(CategoryRule.class).stream().anyMatch(rule -> rule.getBookingRule().getId() == id)
				|| dbController.getAll(AutoRebookingRule.class).stream().anyMatch(rule -> rule.getBookingRule().getId() == id);
	}

	@Override
	protected void deleteAssignment() {
		if (selected != null) {
			dbController.delete(selected, null);
			parent.reloadRules();
			resetTextFields();
		}
	}

	@Override
	protected void resetAssignment() {
		selected = null;
		definitions.clear();
		definitions.add(new ItemRow(null));
		definitions.add(new ItemRow(new Item(AmountType.REMAINDER, null, null, null, null)));
		refreshRows();
	}

	@Override
	protected Node assignmentDetails() {
		return rows;
	}

	public void showAssignment(AutoSplitRule rule) {
		selected = rule;
		definitions.clear();
		rule.getItems().forEach(item -> definitions.add(new ItemRow(item)));
		refreshRows();
		active.setSelected(rule.isActive());
		showRule(rule.getBookingRule(), rule.getUpdatedAt());
	}

	private void refreshRows() {
		rows.getChildren().setAll(new Label(getText("UI_AUTO_SPLIT_ITEMS")), itemsGrid);
		itemsGrid.getChildren().clear();
		for (int index = 0; index < definitions.size(); index++) {
			ItemRow row = definitions.get(index);
			AmountType value = row.type.getValue();
			row.type.getItems().setAll(AmountType.FIXED, AmountType.PERCENTAGE, AmountType.REGEX);
			if (index == definitions.size() - 1) {
				row.type.getItems().add(AmountType.REMAINDER);
			}
			row.type.setValue(row.type.getItems().contains(value) ? value : AmountType.FIXED);
			row.number.setText(getText("UI_AUTO_SPLIT_NUMBER", index + 1));
			itemsGrid.addRow(index, row.number, row.type, row.value, row.category, row.purpose);
			if (index > 0) {
				itemsGrid.add(row.plus, 5, index);
			}
			if (index > 1) {
				itemsGrid.add(row.minus, 6, index);
			}
		}
	}

	private final class ItemRow {
		private final Label number = new Label();
		private final ComboBox<AmountType> type = new ComboBox<>();
		private final TextField value = new TextField();
		private final ComboBox<Category> category = new ComboBox<>();
		private final ComboBox<String> purpose = new ComboBox<>();
		private final Button plus = new Button("+");
		private final Button minus = new Button("-");

		ItemRow(Item item) {
			number.setMinWidth(USE_PREF_SIZE);
			type.setConverter(FormControlUtils.displayConverter(amountType -> getText("UI_AUTO_SPLIT_TYPE_" + amountType.name())));
			type.setItems(FXCollections.observableArrayList(AmountType.values()));
			type.setValue(item == null ? AmountType.FIXED : item.amountType());
			type.setMinWidth(USE_PREF_SIZE);
			value.setPrefColumnCount(12);
			value.setTooltip(new Tooltip(getText("UI_AUTO_SPLIT_VALUE_HINT")));
			category.setConverter(FormControlUtils.displayConverter(entry -> entry.getFullName()));
			category.getItems().add(noCategory);
			category.getItems().addAll(dbController.getAll(Category.class));
			category.setValue(noCategory);
			category.setPrefWidth(180);
			purpose.setEditable(true);
			purpose.getItems().setAll(getText(UI_AUTO_SPLIT_NO_PURPOSE), getText(UI_AUTO_SPLIT_INHERIT_PURPOSE));
			purpose.setValue(getText(UI_AUTO_SPLIT_INHERIT_PURPOSE));
			purpose.setPromptText(getText("UI_AUTO_SPLIT_CUSTOM_PURPOSE"));
			purpose.setTooltip(new Tooltip(getText("UI_AUTO_SPLIT_CUSTOM_PURPOSE")));
			purpose.setPrefWidth(230);
			for (Region field : List.of(number, type, value, category, purpose, plus, minus)) {
				field.setMaxWidth(Double.MAX_VALUE);
			}
			plus.setMinWidth(0);
			minus.setMinWidth(0);
			GridPane.setHgrow(purpose, Priority.ALWAYS);
			value.disableProperty().bind(type.valueProperty().isEqualTo(AmountType.REMAINDER));
			if (item != null) {
				value.setText(item.amountValue() == null ? item.regexGroup() : item.amountValue().toPlainString().replace('.', ','));
				category.setValue(category.getItems().stream().filter(entry -> Integer.valueOf(entry.getId()).equals(item.categoryId())).findFirst().orElse(noCategory));
				if (item.purpose() != null) {
					purpose.setValue(item.purpose().isEmpty() ? getText(UI_AUTO_SPLIT_NO_PURPOSE) : item.purpose());
				}
			}
			purpose.getEditor().setText(purpose.getValue());
			plus.setOnAction(event -> {
				definitions.add(definitions.indexOf(this), new ItemRow(null));
				refreshRows();
			});
			minus.setOnAction(event -> {
				if (definitions.indexOf(this) > 1) {
					definitions.remove(this);
					refreshRows();
				}
			});
		}

		Item item() {
			AmountType amountType = type.getValue();
			boolean numeric = amountType == AmountType.FIXED || amountType == AmountType.PERCENTAGE;
			return new Item(amountType, numeric ? DecimalText.parseGermanAmount(value.getText()) : null,
					amountType == AmountType.REGEX ? TextValues.trimToNull(value.getText()) : null,
					category.getValue() == null || category.getValue() == noCategory ? null : category.getValue().getId(), purposeValue());
		}

		private String purposeValue() {
			String text = TextValues.trimToBlank(purpose.getEditor().getText());
			if (text.equals(getText(UI_AUTO_SPLIT_INHERIT_PURPOSE))) {
				return null;
			}
			return text.equals(getText(UI_AUTO_SPLIT_NO_PURPOSE)) ? "" : text;
		}
	}
}
