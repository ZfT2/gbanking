package de.zft2.gbanking.gui.panel.rule;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import de.zft2.gbanking.db.dao.AutoRebookingRule;
import de.zft2.gbanking.db.dao.AutoSplitRule;
import de.zft2.gbanking.db.dao.AutoSplitRule.AmountType;
import de.zft2.gbanking.db.dao.AutoSplitRule.Item;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.BookingRule;
import de.zft2.gbanking.db.dao.Category;
import de.zft2.gbanking.db.dao.CategoryRule;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.gui.panel.account.AccountListPanel;
import de.zft2.gbanking.gui.panel.overview.AutoSplitOverviewPanel;
import de.zft2.gbanking.gui.util.FormControlUtils;
import de.zft2.gbanking.gui.util.FormValidation;
import de.zft2.gbanking.util.InputRules;
import de.zft2.gbanking.rebooking.RebookingLinkWriter;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.service.booking.AutoSplitService;
import de.zft2.gbanking.service.booking.AutoRebookingService;
import de.zft2.gbanking.util.DecimalText;
import de.zft2.gbanking.util.TextValues;
import javafx.collections.FXCollections;
import javafx.scene.Node;
import javafx.scene.control.Alert.AlertType;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.TextField;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

public class AutoSplitRuleInputPanel extends BookingRuleInputPanel {

	private static final String UI_AUTO_SPLIT_INHERIT_PURPOSE = "UI_AUTO_SPLIT_INHERIT_PURPOSE";
	private static final String UI_AUTO_SPLIT_NO_PURPOSE = "UI_AUTO_SPLIT_NO_PURPOSE";

	private enum PurposeMode {
		NONE, INHERIT, CUSTOM
	}

	private final AutoSplitOverviewPanel parent;
	private final CheckBox active = new CheckBox();
	private final VBox rows = new VBox(6);
	private final GridPane itemsGrid = new GridPane(6, 6);
	private final List<ItemRow> definitions = new ArrayList<>();
	private final Category noCategory = new Category(getText("UI_AUTO_SPLIT_NO_CATEGORY"));
	private final BankAccount noTarget = new BankAccount();
	private List<Category> categories = List.of();
	private List<BankAccount> targets = List.of();
	private AutoSplitRule selected;

	public AutoSplitRuleInputPanel(AutoSplitOverviewPanel parent) {
		super("UI_AUTO_SPLIT_RULES");
		this.parent = parent;
		itemsGrid.setMinWidth(USE_PREF_SIZE);
		itemsGrid.getColumnConstraints().addAll(new ColumnConstraints(), new ColumnConstraints(),
				new ColumnConstraints(), new ColumnConstraints(), new ColumnConstraints(),
				new ColumnConstraints(), new ColumnConstraints(28), new ColumnConstraints(28));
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
		categories = new ArrayList<>(dbController.getAll(Category.class));
		categories.add(0, noCategory);
		targets = new ArrayList<>(ServiceRegistry.getService(AutoRebookingService.class).eligibleTargets());
		targets.add(0, noTarget);
		for (ItemRow row : definitions) {
			Category previous = row.category.getValue();
			row.category.setItems(FXCollections.observableArrayList(categories));
			row.category.setValue(previous == null ? noCategory : previous);
			BankAccount target = row.target.getValue();
			row.target.getItems().setAll(targets);
			row.target.setValue(target == null ? null : targets.stream()
					.filter(account -> account.getId() == target.getId()).findFirst().orElse(null));
		}
	}

	@Override
	protected boolean validateAssignment() {
		if (definitions.stream().anyMatch(row -> row.target.getValue() == null)) {
			showInvalidConfiguration(getText("ALERT_AUTO_REBOOKING_INVALID_TARGET"));
			return false;
		}
		for (int index = 0; index < definitions.size(); index++) {
			ItemRow row = definitions.get(index);
			if (row.purpose.getValue() == PurposeMode.CUSTOM
					&& TextValues.trimToNull(row.purpose.getEditor().getText()) == null) {
				showInvalidConfiguration(getText("ALERT_AUTO_SPLIT_PURPOSE_REQUIRED", index + 1));
				return false;
			}
			String error = row.validation.error();
			if (error != null) {
				showInvalidConfiguration(error);
				return false;
			}
		}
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

	@Override
	protected void refreshAssignmentValidation() {
		definitions.forEach(row -> row.validation.refresh());
	}

	public void showAssignment(AutoSplitRule rule) {
		refreshAssignmentChoices();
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
		itemsGrid.addRow(0, new Label(), new Label(getText("UI_AUTO_SPLIT_COLUMN_TYPE")),
				new Label(getText("UI_LABEL_SETTING_VALUE")), new Label(getText("UI_LABEL_CATEGORY")),
				new Label(getText("UI_LABEL_PURPOSE")), new Label(getText("UI_AUTO_SPLIT_COLUMN_TARGET")));
		for (int index = 0; index < definitions.size(); index++) {
			ItemRow row = definitions.get(index);
			AmountType value = row.type.getValue();
			row.type.getItems().setAll(AmountType.FIXED, AmountType.PERCENTAGE, AmountType.REGEX);
			if (index == definitions.size() - 1) {
				row.type.getItems().add(AmountType.REMAINDER);
			}
			row.type.setValue(row.type.getItems().contains(value) ? value : AmountType.FIXED);
			row.number.setText(getText("UI_AUTO_SPLIT_NUMBER", index + 1));
			itemsGrid.addRow(index + 1, row.number, row.type, row.value, row.category, row.purpose, row.target);
			if (index > 0) {
				itemsGrid.add(row.plus, 6, index + 1);
			}
			if (index > 1) {
				itemsGrid.add(row.minus, 7, index + 1);
			}
		}
		refreshAssignmentValidation();
	}

	private final class ItemRow {
		private final Label number = new Label();
		private final ComboBox<AmountType> type = new ComboBox<>();
		private final TextField value = new TextField();
		private final ComboBox<Category> category = new ComboBox<>();
		private final ComboBox<PurposeMode> purpose = new ComboBox<>();
		private String customPurpose = "";
		private final ComboBox<BankAccount> target = new ComboBox<>();
		private final Button plus = new Button("+");
		private final Button minus = new Button("-");
		private final FormValidation validation = new FormValidation();

		ItemRow(Item item) {
			number.setMinWidth(USE_PREF_SIZE);
			type.setConverter(FormControlUtils.displayConverter(amountType -> getText("UI_AUTO_SPLIT_TYPE_" + amountType.name())));
			type.setItems(FXCollections.observableArrayList(AmountType.values()));
			type.setValue(item == null ? AmountType.FIXED : item.amountType());
			type.setMinWidth(USE_PREF_SIZE);
			value.setPrefColumnCount(8);
			value.setTooltip(new Tooltip(getText("UI_AUTO_SPLIT_VALUE_HINT")));
			category.setConverter(FormControlUtils.displayConverter(entry -> entry.getFullName()));
			category.getItems().setAll(categories);
			category.setValue(noCategory);
			category.setPrefWidth(180);
			configurePurpose();
			purpose.setPromptText(getText("UI_AUTO_SPLIT_CUSTOM_PURPOSE"));
			purpose.setAccessibleText(getText("UI_LABEL_PURPOSE"));
			purpose.setTooltip(new Tooltip(getText("UI_AUTO_SPLIT_CUSTOM_PURPOSE")));
			purpose.setPrefWidth(230);
			target.setConverter(FormControlUtils.displayConverter(account -> account == noTarget
					? getText("UI_AUTO_SPLIT_NO_TARGET") : RebookingLinkWriter.accountName(account, account.getId())));
			target.getItems().setAll(targets);
			target.setValue(noTarget);
			target.setPromptText(getText("UI_AUTO_SPLIT_UNAVAILABLE_TARGET"));
			target.setAccessibleText(getText("UI_TABLE_CROSS_ACCOUNT"));
			target.setTooltip(new Tooltip(getText("UI_TABLE_CROSS_ACCOUNT") + ": " + getText("ALERT_AUTO_REBOOKING_INVALID_TARGET")));
			target.setPrefWidth(260);
			for (Region field : List.of(number, type, value, category, purpose, target, plus, minus)) {
				field.setMaxWidth(Double.MAX_VALUE);
			}
			plus.setMinWidth(0);
			minus.setMinWidth(0);
			GridPane.setHgrow(purpose, Priority.ALWAYS);
			value.disableProperty().bind(type.valueProperty().isEqualTo(AmountType.REMAINDER));
			if (item != null) {
				value.setText(item.amountValue() == null ? item.regexGroup() : item.amountValue().toPlainString().replace('.', ','));
				category.setValue(category.getItems().stream().filter(entry -> Integer.valueOf(entry.getId()).equals(item.categoryId())).findFirst().orElse(noCategory));
				target.setValue(item.targetAccountId() == null ? noTarget : targets.stream()
						.filter(account -> Integer.valueOf(account.getId()).equals(item.targetAccountId())).findFirst().orElse(null));
				if (item.purpose() != null) {
					customPurpose = item.purpose();
					purpose.setValue(item.purpose().isEmpty() ? PurposeMode.NONE : PurposeMode.CUSTOM);
				}
			}
			if (purpose.getValue() == PurposeMode.CUSTOM) {
				purpose.getEditor().setText(customPurpose);
			}
			validation.add(value, "UI_LABEL_SETTING_VALUE", new InputRules.Rule(text -> TextValues.trimToBlank(text),
					text -> validValue(text), "UI_VALIDATION_FORMAT"))
					.add(purpose.getEditor(), "UI_LABEL_PURPOSE", new InputRules.Rule(text -> text,
							text -> purpose.getValue() != PurposeMode.CUSTOM || !text.isBlank(), "UI_VALIDATION_REQUIRED"))
					.add(target, "UI_TABLE_CROSS_ACCOUNT", () -> target.getValue() != null, "UI_VALIDATION_REQUIRED");
			type.valueProperty().addListener((observable, oldValue, newValue) -> validation.refresh());
			purpose.valueProperty().addListener((observable, oldValue, newValue) -> validation.refresh());
			validation.refresh();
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

		private boolean validValue(String text) {
			if (type.getValue() == AmountType.REMAINDER) {
				return true;
			}
			if (type.getValue() == AmountType.REGEX) {
				return hasPurposeCaptureGroup(TextValues.trimToNull(text));
			}
			try {
				BigDecimal amount = DecimalText.parseGermanAmount(text);
				return amount != null && amount.signum() > 0
						&& (type.getValue() != AmountType.PERCENTAGE || amount.compareTo(new BigDecimal("100")) <= 0);
			} catch (NumberFormatException exception) {
				return false;
			}
		}

		private void configurePurpose() {
			purpose.getItems().setAll(PurposeMode.values());
			purpose.setConverter(new StringConverter<>() {
				@Override
				public String toString(PurposeMode mode) {
					return mode == PurposeMode.CUSTOM ? customPurpose : purposeLabel(mode);
				}

				@Override
				public PurposeMode fromString(String text) {
					if (purpose.getValue() == PurposeMode.CUSTOM) {
						customPurpose = text;
					}
					return purpose.getValue();
				}
			});
			purpose.setCellFactory(list -> new ListCell<>() {
				@Override
				protected void updateItem(PurposeMode mode, boolean empty) {
					super.updateItem(mode, empty);
					setText(empty ? null : purposeLabel(mode));
				}
			});
			purpose.editableProperty().bind(purpose.valueProperty().isEqualTo(PurposeMode.CUSTOM));
			purpose.getEditor().textProperty().addListener((observable, previous, text) -> {
				if (purpose.getValue() == PurposeMode.CUSTOM) {
					customPurpose = text;
				}
			});
			purpose.setValue(PurposeMode.INHERIT);
		}

		private String purposeLabel(PurposeMode mode) {
			if (mode == null) {
				return "";
			}
			return getText(switch (mode) {
			case NONE -> UI_AUTO_SPLIT_NO_PURPOSE;
			case INHERIT -> UI_AUTO_SPLIT_INHERIT_PURPOSE;
			case CUSTOM -> "UI_AUTO_SPLIT_CUSTOM_PURPOSE";
			});
		}

		Item item() {
			AmountType amountType = type.getValue();
			boolean numeric = amountType == AmountType.FIXED || amountType == AmountType.PERCENTAGE;
			return new Item(amountType, numeric ? DecimalText.parseGermanAmount(value.getText()) : null,
					amountType == AmountType.REGEX ? TextValues.trimToNull(value.getText()) : null,
					category.getValue() == null || category.getValue() == noCategory ? null : category.getValue().getId(), purposeValue(),
					target.getValue() == noTarget ? null : target.getValue().getId());
		}

		private String purposeValue() {
			return switch (purpose.getValue()) {
			case NONE -> "";
			case INHERIT -> null;
			case CUSTOM -> TextValues.trimToBlank(purpose.getEditor().getText());
			};
		}
	}
}
