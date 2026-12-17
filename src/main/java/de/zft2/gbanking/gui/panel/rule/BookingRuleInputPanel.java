package de.zft2.gbanking.gui.panel.rule;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.BookingRule;
import de.zft2.gbanking.db.dao.BookingRule.JoinType;
import de.zft2.gbanking.db.dao.logic.StatementsLogicBookingRule;
import de.zft2.gbanking.gui.KeyboardShortcutDispatcher;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.gui.panel.AbstractTitledFormPanel;
import de.zft2.gbanking.gui.panel.account.AccountListPanel;
import de.zft2.gbanking.gui.util.DateFormatUtils;
import de.zft2.gbanking.gui.util.FormControlUtils;
import de.zft2.gbanking.gui.util.FormGridHelper;
import de.zft2.gbanking.gui.util.FormStyleUtils;
import de.zft2.gbanking.gui.util.FormValidation;
import de.zft2.gbanking.gui.util.FxTableUtils;
import de.zft2.gbanking.util.DecimalText;
import de.zft2.gbanking.util.InputRules;
import de.zft2.gbanking.util.Ranges;
import de.zft2.gbanking.util.TextValues;
import javafx.beans.binding.Bindings;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.VPos;
import javafx.scene.Node;
import javafx.scene.control.Alert.AlertType;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ButtonBar.ButtonData;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Control;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.TextField;
import javafx.scene.control.TitledPane;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

public abstract class BookingRuleInputPanel extends AbstractTitledFormPanel {

	private static final double FIELD_WIDTH = 180.0;
	private static final double WIDE_FIELD_WIDTH = 380.0;
	private static final double PURPOSE_REGEX_FIELD_WIDTH = 110.0;
	private static final double CONDITION_FIELD_WIDTH = 240.0;
	private static final double PURPOSE_FIELD_WIDTH = 460.0;
	private static final double UPDATED_AT_FIELD_WIDTH = 125.0;
	private static final double RECIPIENT_FILTER_PANEL_WIDTH = 580.0;
	private static final double GROUP_GAP = 14.0;
	private Control assignmentCombo;
	private final FormValidation validation = new FormValidation();

	private final TextField ruleName = new TextField();
	private final ComboBox<AccountRuleScope> accountScopeCombo = new ComboBox<>();
	private final ComboBox<JoinType> joinTypeCombo = new ComboBox<>();
	private final ComboBox<JoinType> joinTypePurposeCombo = new ComboBox<>();
	private final DatePicker filterDateFrom = new DatePicker();
	private final DatePicker filterDateTo = new DatePicker();
	private final TextField filterAmountFrom = new TextField();
	private final TextField filterAmountTo = new TextField();
	private final TextField filterRecipientName = new TextField();
	private final TextField filterRecipientIban = new TextField();
	private final TextField filterRecipientAccountNumber = new TextField();
	private final VBox purposeRows = new VBox(6);
	private final CheckBox filterRecipientRegexCheckbox = new CheckBox();
	private final CheckBox filterPurposeRegexCheckbox = new CheckBox();
	private CheckBox ruleOption;
	private final CheckBox showAllRules = new CheckBox();
	private final TextField updatedAtText = new TextField();
	private final Button buttonSubmit = new Button();
	private final DecimalFormat amountFormat = FxTableUtils.createGermanDecimalFormat();

	private BookingRule selectedRule;
	private BankAccount selectedAccount;
	private List<BankAccount> selectedRuleAccounts = List.of();

	private enum AccountRuleScope {
		CURRENT_ACCOUNT,
		SELECTED_ACCOUNTS,
		ALL_ACCOUNTS
	}

	private record RuleValues(String name, LocalDate from, LocalDate to, BigDecimal amountFrom, BigDecimal amountTo,
			String recipient, String iban, String accountNumber, List<String> purposes, JoinType join, JoinType purposeJoin,
			boolean recipientRegex, boolean purposeRegex, Set<Integer> accounts) {
		static RuleValues of(BookingRule rule) {
			return new RuleValues(TextValues.trimToNull(rule.getName()), rule.getFilterDateFrom(), rule.getFilterDateTo(),
					normalizeAmount(rule.getFilterAmountFrom()), normalizeAmount(rule.getFilterAmountTo()),
					TextValues.trimToNull(rule.getFilterRecipientName()), TextValues.trimToNull(rule.getFilterRecipientIban()),
					TextValues.trimToNull(rule.getFilterRecipientAccountNumber()), List.copyOf(rule.getFilterPurposes()),
					rule.getJoinType(), rule.getJoinTypePurpose(), rule.isFilterRecipientIsRegex(), rule.isFilterPurposeIsRegex(),
					rule.getBankAccountList() == null ? Set.of() : rule.getBankAccountList().stream()
							.map(account -> account.getId()).collect(Collectors.toSet()));
		}

		private static BigDecimal normalizeAmount(BigDecimal amount) {
			return amount == null ? null : amount.stripTrailingZeros();
		}
	}

	protected BookingRuleInputPanel(String titleKey) {
		super(titleKey);
	}

	protected abstract AccountListPanel accountListPanel();
	protected abstract void refreshAssignmentChoices();
	protected abstract boolean validateAssignment();
	protected abstract boolean persistRule(BookingRule rule);
	protected abstract void deleteAssignment();
	protected abstract void resetAssignment();
	protected abstract boolean isUsedByOtherRule(int bookingRuleId);

	public final boolean isShowingAllRules() {
		return showAllRules.isSelected();
	}

	protected Node assignmentDetails() {
		return null;
	}

	protected void refreshAssignmentValidation() {
		// Subclasses can refresh fields whose validity depends on the shared filters.
	}

	protected final void initializeRuleForm(Control assignmentCombo, CheckBox ruleOption, String assignmentLabel, Runnable reloadRules) {
		this.assignmentCombo = assignmentCombo;
		this.ruleOption = ruleOption;
		refreshAssignmentChoices();
		configureFormGrid();
		configureAccountScopeCombo();
		configureDatePickers();
		configureAmountFields();
		configureValidation();
		applyFieldWidths();
		joinTypeCombo.setItems(FXCollections.observableArrayList(JoinType.values()));
		joinTypeCombo.setValue(JoinType.OR);
		joinTypePurposeCombo.setItems(FXCollections.observableArrayList(JoinType.values()));
		joinTypePurposeCombo.setValue(JoinType.OR);
		accountScopeCombo.setValue(AccountRuleScope.CURRENT_ACCOUNT);
		ruleOption.setMinWidth(Region.USE_PREF_SIZE);
		ruleOption.setSelected(true);
		showAllRules.setText(getText("UI_RULE_SHOW_ALL"));
		showAllRules.setMinWidth(USE_PREF_SIZE);
		showAllRules.setOnAction(event -> reloadRules.run());
		updatedAtText.setEditable(false);
		updatedAtText.setDisable(true);
		updatedAtText.setAlignment(Pos.CENTER_RIGHT);
		FormStyleUtils.setReadOnlyStyle(true, updatedAtText);

		Button buttonNew = new Button(getText("UI_BUTTON_NEW"));
		buttonSubmit.setText(getText("UI_BUTTON_SAVE"));
		Button buttonDelete = new Button(getText("UI_BUTTON_DELETE"));
		Button buttonCancel = new Button(getText("UI_BUTTON_CANCEL"));

		buttonNew.setOnAction(event -> resetTextFields());
		buttonSubmit.setOnAction(event -> saveRule());
		buttonDelete.setOnAction(event -> deleteAssignment());
		buttonCancel.setOnAction(event -> resetTextFields());
		KeyboardShortcutDispatcher.registerForm(this, buttonSubmit, buttonCancel);

		addFullWidthRow(createRuleHeaderPane(), 0, 2);
		addFieldAbove("UI_LABEL_ACCOUNT", accountScopeCombo, 0, 1);
		addFieldAbove(assignmentLabel, assignmentCombo, 1, 1, 2);
		addFullWidthRow(createFilterGroupsPane(), 4, 1);
		addFullWidthRow(createPurposeFilterPane(), 6, 1);
		Node details = assignmentDetails();
		if (details != null) {
			addContentNode(details);
		}

		HBox buttonBar = FormStyleUtils.createButtonBar(buttonNew, buttonSubmit, buttonDelete, buttonCancel);
		buttonBar.getChildren().add(showAllRules);
		addContentNode(buttonBar);
	}

	private void saveRule() {
		String error = validation.error();
		for (Node row : purposeRows.getChildren()) {
			if (error != null) {
				break;
			}
			error = ((FormValidation) row.getUserData()).error();
		}
		if (error != null) {
			DialogWindowSupport.showAlert(getOwnerWindow(), AlertType.WARNING, error);
			return;
		}
		if (!validateAssignment()) {
			return;
		}

		BigDecimal amountFrom = parseAmountOrWarn(filterAmountFrom.getText());
		if (amountFrom == null && TextValues.trimToNull(filterAmountFrom.getText()) != null) {
			return;
		}
		BigDecimal amountTo = parseAmountOrWarn(filterAmountTo.getText());
		if (amountTo == null && TextValues.trimToNull(filterAmountTo.getText()) != null) {
			return;
		}
		if (Ranges.isReversed(filterDateFrom.getValue(), filterDateTo.getValue()) || Ranges.isReversed(amountFrom, amountTo)) {
			DialogWindowSupport.showAlert(getOwnerWindow(), AlertType.WARNING, getText("ALERT_CATEGORY_RULE_INVALID_RANGE"));
			return;
		}

		List<BankAccount> ruleAccounts = resolveRuleAccounts();
		if (ruleAccounts.isEmpty() && accountScopeCombo.getValue() != AccountRuleScope.ALL_ACCOUNTS) {
			return;
		}

		BookingRule rule = new BookingRule();
		rule.setName(TextValues.trimToNull(ruleName.getText()));
		rule.setJoinType(joinTypeCombo.getValue() != null ? joinTypeCombo.getValue() : JoinType.OR);
		rule.setJoinTypePurpose(joinTypePurposeCombo.getValue());
		rule.setFilterDateFrom(filterDateFrom.getValue());
		rule.setFilterDateTo(filterDateTo.getValue());
		rule.setFilterAmountFrom(amountFrom);
		rule.setFilterAmountTo(amountTo);
		rule.setFilterRecipientName(TextValues.trimToNull(filterRecipientName.getText()));
		rule.setFilterRecipientIban(TextValues.trimToNull(filterRecipientIban.getText()));
		rule.setFilterRecipientAccountNumber(TextValues.trimToNull(filterRecipientAccountNumber.getText()));
		rule.setFilterPurposes(purposeRows.getChildren().stream()
				.map(row -> ((TextField) ((HBox) row).getChildren().get(0)).getText()).toList());
		rule.setFilterRecipientIsRegex(filterRecipientRegexCheckbox.isSelected());
		rule.setFilterPurposeIsRegex(filterPurposeRegexCheckbox.isSelected());
		rule.setBankAccountList(List.copyOf(ruleAccounts));
		BookingRule prepared = prepareRule(rule);
		if (prepared != null && persistRule(prepared)) {
			resetTextFields();
		}
	}

	private BookingRule prepareRule(BookingRule draft) {
		if (selectedRule == null || selectedRule.getId() <= 0) {
			return draft;
		}
		BookingRule current = dbController.getByIdFull(BookingRule.class, selectedRule.getId());
		if (current == null) {
			showRuleChangedWarning();
			return null;
		}
		if (RuleValues.of(draft).equals(RuleValues.of(selectedRule))) {
			return current;
		}
		if (!RuleValues.of(current).equals(RuleValues.of(selectedRule))) {
			showRuleChangedWarning();
			return null;
		}
		if (isUsedByOtherRule(current.getId())) {
			ButtonType both = new ButtonType(getText("UI_RULE_CHANGE_BOTH"), ButtonData.YES);
			ButtonType copy = new ButtonType(getText("UI_RULE_CHANGE_COPY"), ButtonData.NO);
			ButtonType choice = DialogWindowSupport.showChoice(getOwnerWindow(), AlertType.CONFIRMATION,
					getText("UI_RULE_SHARED_TITLE"), null, getText("UI_RULE_SHARED_CHANGE"),
					both, copy, ButtonType.CANCEL).orElse(ButtonType.CANCEL);
			if (choice == copy) {
				assignCopyName(draft);
				return draft;
			}
			if (choice != both) {
				return null;
			}
		}
		draft.setId(current.getId());
		return draft;
	}

	private void assignCopyName(BookingRule draft) {
		if (draft.getName() == null) {
			return;
		}
		Set<String> names = dbController.getAll(BookingRule.class).stream().map(rule -> rule.getName()).collect(Collectors.toSet());
		draft.setName(StatementsLogicBookingRule.createUniqueName(draft.getName(), names));
	}

	private void showRuleChangedWarning() {
		DialogWindowSupport.showAlert(getOwnerWindow(), AlertType.WARNING, getText("ALERT_RULE_CHANGED"));
	}

	protected final void resetTextFields() {
		selectedRule = null;
		resetAssignment();
		selectedRuleAccounts = List.of();
		ruleName.clear();
		accountScopeCombo.setValue(AccountRuleScope.CURRENT_ACCOUNT);
		joinTypeCombo.setValue(JoinType.OR);
		joinTypePurposeCombo.setValue(JoinType.OR);
		filterDateFrom.setValue(null);
		filterDateTo.setValue(null);
		filterDateFrom.getEditor().clear();
		filterDateTo.getEditor().clear();
		filterAmountFrom.clear();
		filterAmountTo.clear();
		filterRecipientName.clear();
		filterRecipientIban.clear();
		filterRecipientAccountNumber.clear();
		setPurposeRows(List.of());
		filterRecipientRegexCheckbox.setSelected(false);
		filterPurposeRegexCheckbox.setSelected(false);
		ruleOption.setSelected(true);
		updatedAtText.clear();
		updatePanelFieldValues(selectedAccount);
	}

	protected final void showRule(BookingRule rule, LocalDate updatedAt) {
		selectedRule = rule;
		selectedRuleAccounts = rule.getBankAccountList() != null ? rule.getBankAccountList() : List.of();
		ruleName.setText(rule.getName() != null ? rule.getName() : "");
		accountScopeCombo.setValue(resolveAccountRuleScope(rule));
		updateCheckedAccountsForRule();
		if (accountScopeCombo.getValue() == AccountRuleScope.CURRENT_ACCOUNT && !selectedRuleAccounts.isEmpty()) {
			selectedAccount = selectedRuleAccounts.get(0);
			refreshAccountScopeDisplay();
		}
		joinTypeCombo.setValue(rule.getJoinType());
		joinTypePurposeCombo.setValue(rule.getJoinTypePurpose());
		filterDateFrom.setValue(rule.getFilterDateFrom());
		filterDateTo.setValue(rule.getFilterDateTo());
		filterAmountFrom.setText(formatAmount(rule.getFilterAmountFrom()));
		filterAmountTo.setText(formatAmount(rule.getFilterAmountTo()));
		filterRecipientName.setText(rule.getFilterRecipientName() != null ? rule.getFilterRecipientName() : "");
		filterRecipientIban.setText(rule.getFilterRecipientIban() != null ? rule.getFilterRecipientIban() : "");
		filterRecipientAccountNumber.setText(
				rule.getFilterRecipientAccountNumber() != null ? rule.getFilterRecipientAccountNumber() : "");
		setPurposeRows(rule.getFilterPurposes());
		filterRecipientRegexCheckbox.setSelected(rule.isFilterRecipientIsRegex());
		filterPurposeRegexCheckbox.setSelected(rule.isFilterPurposeIsRegex());
		updatedAtText.setText(DateFormatUtils.formatLong(updatedAt));
		refreshValidation();
	}

	public final void showBookingRule(BookingRule rule) {
		resetAssignment();
		refreshAssignmentChoices();
		ruleOption.setSelected(true);
		showRule(rule, rule.getUpdatedAt());
	}

	public void updatePanelFieldValues(BankAccount bankAccount) {
		selectedAccount = bankAccount;
		refreshAssignmentChoices();
		refreshAccountScopeDisplay();
	}

	private BigDecimal parseAmountOrWarn(String value) {
		try {
			return DecimalText.parseGermanAmount(value);
		} catch (NumberFormatException ex) {
			DialogWindowSupport.showAlert(getOwnerWindow(), AlertType.WARNING, getText("ALERT_CATEGORY_REQUIRED_FIELD_MISSING"));
			return null;
		}
	}

	private void configureAccountScopeCombo() {
		accountScopeCombo.setItems(FXCollections.observableArrayList(AccountRuleScope.values()));
		accountScopeCombo.setCellFactory(listView -> createAccountScopeCell());
		accountScopeCombo.setButtonCell(createAccountScopeCell());
	}

	private ListCell<AccountRuleScope> createAccountScopeCell() {
		return new ListCell<>() {
			@Override
			protected void updateItem(AccountRuleScope scope, boolean empty) {
				super.updateItem(scope, empty);
				setText(empty || scope == null ? null : getAccountScopeText(scope));
			}
		};
	}

	private String getAccountScopeText(AccountRuleScope scope) {
		return switch (scope) {
		case CURRENT_ACCOUNT -> selectedAccount != null && selectedAccount.getAccountName() != null
				? selectedAccount.getAccountName()
				: getText("UI_CATEGORY_RULE_SCOPE_CURRENT_ACCOUNT");
		case SELECTED_ACCOUNTS -> getText("UI_CATEGORY_RULE_SCOPE_SELECTED_ACCOUNTS");
		case ALL_ACCOUNTS -> getText("UI_CATEGORY_RULE_SCOPE_ALL_ACCOUNTS");
		};
	}

	private void refreshAccountScopeDisplay() {
		AccountRuleScope selectedScope = accountScopeCombo.getValue();
		accountScopeCombo.setButtonCell(createAccountScopeCell());
		accountScopeCombo.setValue(selectedScope);
	}

	private void configureAmountFields() {
		configureAmountField(filterAmountFrom);
		configureAmountField(filterAmountTo);
	}

	private void configureValidation() {
		validation.add(ruleName, "UI_LABEL_RULE_NAME", InputRules.RULE_NAME)
				.add(filterDateFrom, "UI_LABEL_DATE_FROM", false)
				.add(filterDateTo, "UI_LABEL_DATE_TO", false)
				.add(filterAmountFrom, "UI_LABEL_AMOUNT_FROM", InputRules.DECIMAL)
				.add(filterAmountTo, "UI_LABEL_AMOUNT_TO", InputRules.DECIMAL)
				.add(filterAmountTo, "UI_LABEL_AMOUNT_TO", () -> validAmountRange(), "UI_VALIDATION_RANGE")
				.add(filterDateTo, "UI_LABEL_DATE_TO", () -> validDateRange(), "UI_VALIDATION_RANGE");
		InputRules.Rule recipientRule = new InputRules.Rule(value -> value,
				value -> !filterRecipientRegexCheckbox.isSelected() || InputRules.REGEX.valid().test(value),
				"UI_VALIDATION_REGEX");
		validation.add(filterRecipientName, "UI_LABEL_RECIPIENT", recipientRule);
		filterRecipientRegexCheckbox.selectedProperty().addListener((observable, oldValue, newValue) -> refreshValidation());
		filterPurposeRegexCheckbox.selectedProperty().addListener((observable, oldValue, newValue) -> refreshValidation());
		filterDateFrom.getEditor().textProperty().addListener((observable, oldValue, newValue) -> refreshValidation());
		filterDateTo.getEditor().textProperty().addListener((observable, oldValue, newValue) -> refreshValidation());
		filterAmountFrom.textProperty().addListener((observable, oldValue, newValue) -> refreshValidation());
		filterAmountTo.textProperty().addListener((observable, oldValue, newValue) -> refreshValidation());
		purposeRows.getChildren().addListener((javafx.collections.ListChangeListener<Node>) change -> refreshValidation());
	}

	private void refreshValidation() {
		validation.refresh();
		for (Node row : purposeRows.getChildren()) {
			((FormValidation) row.getUserData()).refresh();
		}
		refreshAssignmentValidation();
	}

	private boolean validDateRange() {
		try {
			LocalDate from = filterDateFrom.getConverter().fromString(filterDateFrom.getEditor().getText());
			LocalDate to = filterDateTo.getConverter().fromString(filterDateTo.getEditor().getText());
			return !Ranges.isReversed(from, to);
		} catch (java.time.format.DateTimeParseException exception) {
			return true;
		}
	}

	private boolean validAmountRange() {
		try {
			return !Ranges.isReversed(DecimalText.parseGermanAmount(filterAmountFrom.getText()),
					DecimalText.parseGermanAmount(filterAmountTo.getText()));
		} catch (NumberFormatException exception) {
			return true;
		}
	}

	protected final boolean hasPurposeCaptureGroup(String group) {
		if (!filterPurposeRegexCheckbox.isSelected() || group == null || !group.matches("[a-zA-Z][a-zA-Z0-9]*")) {
			return false;
		}
		return purposeRows.getChildren().stream().anyMatch(row -> {
			String expression = ((TextField) ((HBox) row).getChildren().get(0)).getText();
			try {
				java.util.regex.Matcher probe = java.util.regex.Pattern.compile("|" + expression).matcher("");
				probe.matches();
				probe.start(group);
				return true;
			} catch (IllegalArgumentException exception) {
				return false;
			}
		});
	}

	private void configureFormGrid() {
		ColumnConstraints firstColumn = new ColumnConstraints();
		firstColumn.setMinWidth(FIELD_WIDTH);
		firstColumn.setPrefWidth(FIELD_WIDTH);
		firstColumn.setHgrow(Priority.NEVER);

		ColumnConstraints growingColumn = new ColumnConstraints();
		growingColumn.setMinWidth(0);
		growingColumn.setHgrow(Priority.ALWAYS);

		ColumnConstraints trailingColumn = new ColumnConstraints();
		trailingColumn.setMinWidth(UPDATED_AT_FIELD_WIDTH);
		trailingColumn.setPrefWidth(UPDATED_AT_FIELD_WIDTH);
		trailingColumn.setMaxWidth(UPDATED_AT_FIELD_WIDTH);
		trailingColumn.setHgrow(Priority.NEVER);

		formGrid.getColumnConstraints().setAll(firstColumn, growingColumn, trailingColumn);
		formGrid.setMinWidth(0);
		formGrid.setMaxWidth(Double.MAX_VALUE);
	}

	private void addFullWidthRow(Node node, int row, int rowSpan) {
		if (node instanceof Region region) {
			region.setMinWidth(0);
			region.setMaxWidth(Double.MAX_VALUE);
		}
		formGrid.add(node, 0, row, 3, rowSpan);
		GridPane.setHgrow(node, Priority.ALWAYS);
		GridPane.setFillWidth(node, true);
	}

	private HBox createRuleHeaderPane() {
		VBox nameBox = createFieldBox(getText("UI_LABEL_RULE_NAME"), ruleName);
		nameBox.setMinWidth(0);
		HBox.setHgrow(nameBox, Priority.ALWAYS);
		HBox header = new HBox(GROUP_GAP, nameBox, ruleOption,
				createRightAlignedFieldBox(getText("UI_LABEL_UPDATED_AT"), updatedAtText, UPDATED_AT_FIELD_WIDTH));
		header.setAlignment(Pos.BOTTOM_LEFT);
		return header;
	}

	private HBox createFilterGroupsPane() {
		HBox filterGroups = new HBox(GROUP_GAP, createDateAmountFilterPane(), createRecipientFilterPane(), createCombinationsPane());
		filterGroups.setAlignment(Pos.TOP_LEFT);
		filterGroups.setFillHeight(true);
		filterGroups.setMinWidth(0);
		filterGroups.getChildren().forEach(group -> HBox.setHgrow(group, Priority.ALWAYS));
		return filterGroups;
	}

	private TitledPane createDateAmountFilterPane() {
		GridPane dateAmountGrid = FormGridHelper.createDefaultGrid();
		dateAmountGrid.setPadding(new Insets(6));
		FormGridHelper.setEqualGrowColumns(dateAmountGrid, 2);
		FormGridHelper.addFieldAbove(dateAmountGrid, getText("UI_LABEL_DATE_FROM"), filterDateFrom, 0, 0);
		FormGridHelper.addFieldAbove(dateAmountGrid, getText("UI_LABEL_DATE_TO"), filterDateTo, 1, 0);
		FormGridHelper.addFieldAbove(dateAmountGrid, getText("UI_LABEL_AMOUNT_FROM"), filterAmountFrom, 0, 1);
		FormGridHelper.addFieldAbove(dateAmountGrid, getText("UI_LABEL_AMOUNT_TO"), filterAmountTo, 1, 1);

		return createFormGroupPane(getText("UI_PANEL_DATE_AMOUNT"), dateAmountGrid);
	}

	private TitledPane createRecipientFilterPane() {
		GridPane recipientGrid = FormGridHelper.createDefaultGrid();
		recipientGrid.setPadding(new Insets(6));
		FormGridHelper.setEqualGrowColumns(recipientGrid, 2);
		VBox nameBox = createFieldBox(getText("UI_LABEL_NAME"), filterRecipientName);
		nameBox.setMinWidth(0);
		HBox.setHgrow(nameBox, Priority.ALWAYS);
		VBox regexBox = createFieldBox(getText("UI_LABEL_REGEX"), filterRecipientRegexCheckbox);
		regexBox.setMinWidth(Region.USE_PREF_SIZE);
		recipientGrid.add(new HBox(GROUP_GAP, nameBox, regexBox), 0, 0, 2, 2);
		FormGridHelper.addFieldAbove(recipientGrid, getText("UI_LABEL_IBAN"), filterRecipientIban, 0, 1);
		FormGridHelper.addFieldAbove(recipientGrid, getText("UI_LABEL_ACCOUNT_NUMBER_SHORT"), filterRecipientAccountNumber, 1, 1);

		TitledPane recipientPane = createFormGroupPane(getText("UI_PANEL_RECIPIENT_SENDER"), recipientGrid);
		recipientPane.setPrefWidth(RECIPIENT_FILTER_PANEL_WIDTH);
		return recipientPane;
	}

	private TitledPane createCombinationsPane() {
		GridPane optionsGrid = FormGridHelper.createDefaultGrid();
		optionsGrid.setPadding(new Insets(6));
		FormGridHelper.setEqualGrowColumns(optionsGrid, 1);
		FormGridHelper.addFieldAbove(optionsGrid, getText("UI_LABEL_JOIN_TYPE"), joinTypeCombo, 0, 0);
		FormGridHelper.addFieldAbove(optionsGrid, getText("UI_LABEL_JOIN_TYPE_PURPOSE"), joinTypePurposeCombo, 0, 1);
		return createFormGroupPane(getText("UI_PANEL_CATEGORY_RULE_COMBINATIONS"), optionsGrid);
	}

	private TitledPane createPurposeFilterPane() {
		GridPane purposeGrid = FormGridHelper.createDefaultGrid();
		purposeGrid.setPadding(new Insets(6));
		setPurposeRows(List.of());
		purposeGrid.add(purposeRows, 0, 0);
		GridPane.setHgrow(purposeRows, Priority.ALWAYS);
		filterPurposeRegexCheckbox.setText(getText("UI_LABEL_REGEX"));
		filterPurposeRegexCheckbox.setWrapText(true);
		setWidth(filterPurposeRegexCheckbox, PURPOSE_REGEX_FIELD_WIDTH);
		purposeGrid.add(filterPurposeRegexCheckbox, 1, 0);
		GridPane.setValignment(filterPurposeRegexCheckbox, VPos.TOP);
		return createFormGroupPane(getText("UI_PANEL_PURPOSE"), purposeGrid);
	}

	private void setPurposeRows(List<String> purposes) {
		purposeRows.getChildren().clear();
		if (purposes.isEmpty()) {
			addPurposeRow("");
		} else {
			purposes.forEach(purpose -> addPurposeRow(purpose));
		}
	}

	private TextField addPurposeRow(String purpose) {
		TextField field = new TextField(purpose);
		setFlexibleWidth(field, PURPOSE_FIELD_WIDTH);
		HBox.setHgrow(field, Priority.ALWAYS);
		Button add = createPurposeRowButton("+", "UI_TOOLTIP_CATEGORY_RULE_ADD_PURPOSE");
		Button remove = createPurposeRowButton("-", "UI_TOOLTIP_CATEGORY_RULE_REMOVE_PURPOSE");
		HBox row = new HBox(6, field, add, remove);
		row.setUserData(new FormValidation().add(field, "UI_LABEL_PURPOSE",
				new InputRules.Rule(value -> value,
						value -> !filterPurposeRegexCheckbox.isSelected() || InputRules.REGEX.valid().test(value),
						"UI_VALIDATION_REGEX")));
		field.textProperty().addListener((observable, oldValue, newValue) -> refreshValidation());
		row.setAlignment(Pos.CENTER_LEFT);
		add.setOnAction(event -> addPurposeRow("").requestFocus());
		remove.setOnAction(event -> {
			if (field.getLength() == 0 || DialogWindowSupport.showConfirmation(getOwnerWindow(), AlertType.WARNING,
					getText("UI_PANEL_PURPOSE"), null, getText("ALERT_CATEGORY_RULE_PURPOSE_DELETE"), ButtonType.OK, ButtonType.CANCEL)) {
				purposeRows.getChildren().remove(row);
			}
		});
		remove.disableProperty().bind(Bindings.size(purposeRows.getChildren()).lessThanOrEqualTo(1));
		purposeRows.getChildren().add(row);
		return field;
	}

	private Button createPurposeRowButton(String text, String tooltipKey) {
		Button button = new Button(text);
		button.getStyleClass().add("gbanking-form-button");
		button.setMinWidth(28);
		button.setPrefWidth(28);
		button.setMaxWidth(28);
		button.setTooltip(new Tooltip(getText(tooltipKey)));
		return button;
	}

	private VBox createFieldBox(String labelText, Node field) {
		Label label = new Label(labelText == null ? "" : labelText);
		label.getStyleClass().add("gbanking-form-label");

		VBox box = new VBox(2);
		box.getStyleClass().add("gbanking-form-field-box");
		box.getChildren().addAll(label, field);
		box.setMaxWidth(Double.MAX_VALUE);

		if (field instanceof Region region) {
			region.setMaxWidth(Double.MAX_VALUE);
		}
		if (field instanceof Control control) {
			VBox.setVgrow(control, Priority.NEVER);
		}

		return box;
	}

	private VBox createRightAlignedFieldBox(String labelText, Node field, double width) {
		VBox box = createFieldBox(labelText, field);
		box.setAlignment(Pos.TOP_RIGHT);
		box.setMinWidth(width);
		box.setPrefWidth(width);
		box.setMaxWidth(width);
		return box;
	}

	private TitledPane createFormGroupPane(String title, GridPane content) {
		TitledPane groupPane = new TitledPane(title, content);
		groupPane.setCollapsible(false);
		groupPane.setMinWidth(0);
		groupPane.setMaxWidth(Double.MAX_VALUE);
		groupPane.setStyle("-fx-border-color: -fx-box-border; -fx-border-width: 1;");
		return groupPane;
	}

	private void configureDatePickers() {
		FormControlUtils.applyLongDateConverter(filterDateFrom);
		FormControlUtils.applyLongDateConverter(filterDateTo);
	}

	private void configureAmountField(TextField field) {
		field.focusedProperty().addListener((obs, wasFocused, isFocused) -> {
			if (Boolean.FALSE.equals(isFocused)) {
				formatAmountField(field);
			}
		});
	}

	private void applyFieldWidths() {
		setFlexibleWidth(ruleName, WIDE_FIELD_WIDTH);
		setWidth(accountScopeCombo, FIELD_WIDTH);
		setWidth(assignmentCombo, WIDE_FIELD_WIDTH);
		setWidth(joinTypeCombo, CONDITION_FIELD_WIDTH);
		setWidth(joinTypePurposeCombo, CONDITION_FIELD_WIDTH);
		setWidth(filterDateFrom, FIELD_WIDTH);
		setWidth(filterDateTo, FIELD_WIDTH);
		setWidth(filterAmountFrom, FIELD_WIDTH);
		setWidth(filterAmountTo, FIELD_WIDTH);
		setFlexibleWidth(filterRecipientName, WIDE_FIELD_WIDTH);
		setWidth(filterRecipientIban, WIDE_FIELD_WIDTH);
		setWidth(filterRecipientAccountNumber, FIELD_WIDTH);
		setWidth(updatedAtText, UPDATED_AT_FIELD_WIDTH);
	}

	private void setWidth(Control control, double width) {
		control.setMinWidth(width);
		control.setPrefWidth(width);
	}

	private void setFlexibleWidth(Control control, double prefWidth) {
		control.setMinWidth(0);
		control.setPrefWidth(prefWidth);
		control.setMaxWidth(Double.MAX_VALUE);
	}

	private AccountRuleScope resolveAccountRuleScope(BookingRule rule) {
		List<BankAccount> accounts = rule.getBankAccountList();
		if (accounts == null || accounts.isEmpty()) {
			return AccountRuleScope.ALL_ACCOUNTS;
		}
		if (accounts.size() == 1) {
			selectedAccount = accounts.get(0);
			return AccountRuleScope.CURRENT_ACCOUNT;
		}
		return AccountRuleScope.SELECTED_ACCOUNTS;
	}

	private List<BankAccount> resolveRuleAccounts() {
		AccountRuleScope scope = accountScopeCombo.getValue() != null ? accountScopeCombo.getValue() : AccountRuleScope.CURRENT_ACCOUNT;
		return switch (scope) {
		case CURRENT_ACCOUNT -> {
			if (selectedAccount == null) {
				DialogWindowSupport.showAlert(getOwnerWindow(), AlertType.WARNING, getText("ALERT_ACCOUNT_NO_SELECTION"));
				yield List.of();
			}
			yield List.of(selectedAccount);
		}
		case SELECTED_ACCOUNTS -> resolveSelectedAccounts();
		case ALL_ACCOUNTS -> List.of();
		};
	}

	private List<BankAccount> resolveSelectedAccounts() {
		List<BankAccount> checkedAccounts = accountListPanel() != null
				? accountListPanel().getModelAccount().getCheckedAccounts()
				: List.of();
		if (!checkedAccounts.isEmpty()) {
			return checkedAccounts;
		}
		if (selectedRule != null && !selectedRuleAccounts.isEmpty()) {
			return selectedRuleAccounts;
		}
		DialogWindowSupport.showAlert(getOwnerWindow(), AlertType.WARNING, getText("ALERT_CATEGORY_RULE_NO_SELECTED_ACCOUNTS"));
		return List.of();
	}

	private void updateCheckedAccountsForRule() {
		if (accountListPanel() == null) {
			return;
		}
		accountListPanel().setCheckedAccounts(selectedRuleAccounts, accountScopeCombo.getValue() == AccountRuleScope.ALL_ACCOUNTS);
	}

	private void formatAmountField(TextField field) {
		try {
			BigDecimal amount = DecimalText.parseGermanAmount(field.getText());
			field.setText(formatAmount(amount));
		} catch (NumberFormatException ex) {
			// Keep the user's input visible; save validation will handle invalid values.
		}
	}

	private String formatAmount(BigDecimal amount) {
		return amount != null ? amountFormat.format(amount) : "";
	}
}
