package de.zft2.gbanking.gui.dialog.rebooking;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.gui.BackgroundActionCoordinator;
import de.zft2.gbanking.gui.BaseGui;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.gui.GuiLayoutState;
import de.zft2.gbanking.gui.util.TableColumnFactory;
import de.zft2.gbanking.rebooking.MissingRebookingCreationSummary;
import de.zft2.gbanking.rebooking.MissingRebookingRouteSummary;
import de.zft2.gbanking.rebooking.RebookingAccountSummary;
import de.zft2.gbanking.rebooking.RebookingAssignmentSummary;
import de.zft2.gbanking.service.account.AccountTransactionService;
import de.zft2.gbanking.service.account.CancellationService;
import de.zft2.gbanking.service.GBankingService;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.exception.GBankingException;
import javafx.collections.FXCollections;
import javafx.concurrent.Task;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DatePicker;
import de.zft2.gbanking.gui.util.FormControlUtils;
import de.zft2.gbanking.gui.util.FormValidation;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

public class RebookingToolDialog implements BaseGui {

	private static final Logger log = LogManager.getLogger(RebookingToolDialog.class);

	AccountTransactionService accountTransactionService = ServiceRegistry.getService(AccountTransactionService.class);

	private final Stage stage;
	private final GBankingService bean;

	List<BankAccount> selectedAccounts;

	private record RebookingAssignmentRequest(LocalDate dateFrom, LocalDate dateTo, boolean allAccounts) {
	}

	private record MissingRebookingSummaryRow(String sourceAccountName, String targetAccountName, int missingRebookings) {
	}

	private record CancellationRow(String accountName, long pairs, long technical) {
	}

	public RebookingToolDialog(Stage stage, List<BankAccount> selectedAccounts) {
		this.stage = stage;
		this.selectedAccounts = selectedAccounts;
		bean = ServiceRegistry.getService(GBankingService.class);
	}

	public void assignRebookings() {
		showRebookingAssignmentRequestDialog(getText("UI_DIALOG_REBOOKING_ASSIGN_TITLE"), getText("UI_DIALOG_REBOOKING_ASSIGN_HEADER"))
				.ifPresent(this::startRebookingAssignmentDetection);
	}

	public void createRebookings() {
		showRebookingAssignmentRequestDialog(getText("UI_DIALOG_REBOOKING_CREATE_TITLE"), getText("UI_DIALOG_REBOOKING_ASSIGN_HEADER"))
				.ifPresent(this::startMissingRebookingDetection);
	}

	public void assignCancellations(Runnable onSaved) {
		showRebookingAssignmentRequestDialog(getText("UI_MENU_EXECUTE_ASSIGN_CANCELLATIONS"), getText("UI_CANCELLATION_SCOPE"))
				.ifPresent(request -> {
					List<BankAccount> accounts = anchorAccounts(request);
					if (!accounts.isEmpty()) {
						runInBackground(() -> ServiceRegistry.getService(CancellationService.class)
								.detect(request.dateFrom(), request.dateTo(), accounts),
								summary -> handleCancellationSummary(summary, accounts, onSaved),
								"ERROR_CANCELLATION_ACTION", "gbanking-cancellations-detect");
					}
				});
	}

	void handleCancellationSummary(CancellationService.Summary summary, List<BankAccount> accounts, Runnable onSaved) {
		if (summary.matches().isEmpty()) {
			showInfo(stage, getText("UI_CANCELLATION_NO_MATCHES") + "\n\n" + summary.protectionText());
			return;
		}
		if (!showCancellationSummary(summary, accounts)) {
			return;
		}
		runInBackground(() -> ServiceRegistry.getService(CancellationService.class).persist(summary), count -> {
			onSaved.run();
			showInfo(stage, getText("UI_CANCELLATION_SAVED", count) + "\n\n" + summary.protectionText());
		}, "ERROR_CANCELLATION_ACTION", "gbanking-cancellations-save");
	}

	boolean showCancellationSummary(CancellationService.Summary summary, List<BankAccount> accounts) {
		List<CancellationRow> rows = new ArrayList<>();
		for (BankAccount account : accounts) {
			long pairs = summary.matches().stream().filter(match -> match.cancellation().accountId() == account.getId()
					&& match.original() != null).count();
			long technical = summary.matches().stream().filter(match -> match.cancellation().accountId() == account.getId()
					&& match.original() == null).count();
			if (pairs + technical > 0) {
				rows.add(new CancellationRow(account.getAccountName(), pairs, technical));
			}
		}
		TableView<CancellationRow> table = new TableView<>(FXCollections.observableArrayList(rows));
		table.getColumns().addAll(List.of(
				TableColumnFactory.createValueColumn(getText("UI_TABLE_ACCOUNT"), (CancellationRow row) -> row.accountName(), 240),
				TableColumnFactory.createValueColumn(getText("UI_CANCELLATION_PAIRS"), (CancellationRow row) -> row.pairs(), 130),
				TableColumnFactory.createValueColumn(getText("UI_CANCELLATION_TECHNICAL"), (CancellationRow row) -> row.technical(), 160)));
		GuiLayoutState.configureTable(table, "dialog.cancellationAssignment");
		table.setPrefHeight(Math.min(280, 48 + rows.size() * 30));
		Label explanation = new Label(getText("UI_CANCELLATION_PREVIEW", summary.pairCount(), summary.technicalCount())
				+ "\n\n" + summary.protectionText());
		explanation.setWrapText(true);
		VBox content = new VBox(10, explanation, table);
		content.setPrefWidth(560);
		ButtonType confirm = new ButtonType(getText("UI_DIALOG_REBOOKING_ASSIGN_CONFIRM"), ButtonBar.ButtonData.OK_DONE);
		return DialogWindowSupport.showConfirmation(stage, Alert.AlertType.CONFIRMATION, getText("UI_MENU_EXECUTE_ASSIGN_CANCELLATIONS"),
				getText("UI_CANCELLATION_PREVIEW_HEADER"), content, confirm, ButtonType.CANCEL);
	}

	private Optional<RebookingAssignmentRequest> showRebookingAssignmentRequestDialog(String title, String header) {
		Dialog<RebookingAssignmentRequest> dialog = new Dialog<>();
		dialog.initOwner(stage);
		dialog.setTitle(title);
		dialog.setHeaderText(header);
		dialog.getDialogPane().getButtonTypes().setAll(ButtonType.OK, ButtonType.CANCEL);

		DatePicker dateFromPicker = new DatePicker(LocalDate.now(ZoneId.systemDefault()).minusMonths(1));
		DatePicker dateToPicker = new DatePicker(LocalDate.now(ZoneId.systemDefault()));
		FormControlUtils.applyLongDateConverter(dateFromPicker);
		FormControlUtils.applyLongDateConverter(dateToPicker);
		ToggleGroup accountScopeGroup = new ToggleGroup();
		RadioButton allAccountsButton = new RadioButton(getText("UI_DIALOG_REBOOKING_ASSIGN_ALL_ACCOUNTS"));
		allAccountsButton.setToggleGroup(accountScopeGroup);
		allAccountsButton.setSelected(true);
		RadioButton selectedAccountsButton = new RadioButton(getText("UI_DIALOG_REBOOKING_ASSIGN_SELECTED_ACCOUNTS"));
		selectedAccountsButton.setToggleGroup(accountScopeGroup);

		GridPane grid = new GridPane(10, 10);
		grid.setPadding(new Insets(8));
		grid.add(new Label(getText("UI_LABEL_DATE_FROM")), 0, 0);
		grid.add(dateFromPicker, 1, 0);
		grid.add(new Label(getText("UI_LABEL_DATE_TO")), 0, 1);
		grid.add(dateToPicker, 1, 1);
		grid.add(new Label(getText("UI_DIALOG_REBOOKING_ASSIGN_ACCOUNT_SCOPE")), 0, 2);
		VBox accountScopeBox = new VBox(6, allAccountsButton, selectedAccountsButton);
		grid.add(accountScopeBox, 1, 2);
		dialog.getDialogPane().setContent(grid);

		Button okButton = (Button) dialog.getDialogPane().lookupButton(ButtonType.OK);
		FormValidation validation = dateRangeValidation(dateFromPicker, dateToPicker);
		okButton.addEventFilter(ActionEvent.ACTION, event -> {
			String error = validation.error();
			if (error != null) {
				showWarning(stage, error);
				event.consume();
				return;
			}
			LocalDate dateFrom = dateFromPicker.getValue();
			LocalDate dateTo = dateToPicker.getValue();
			if (dateFrom == null || dateTo == null || dateTo.isBefore(dateFrom)) {
				showWarning(stage, getText("ALERT_REBOOKING_ASSIGN_INVALID_DATE_RANGE"));
				event.consume();
				return;
			}
			if (selectedAccountsButton.isSelected() && selectedAccounts.isEmpty()) {
				showWarning(stage, getText(ALERT_REBOOKING_ASSIGN_NO_SELECTED_ACCOUNTS));
				event.consume();
			}
		});

		dialog.setResultConverter(buttonType -> buttonType == ButtonType.OK
				? new RebookingAssignmentRequest(dateFromPicker.getValue(), dateToPicker.getValue(), allAccountsButton.isSelected())
				: null);
		return dialog.showAndWait();
	}

	static FormValidation dateRangeValidation(DatePicker from, DatePicker to) {
		FormValidation validation = new FormValidation().add(from, "UI_LABEL_DATE_FROM", true)
				.add(to, "UI_LABEL_DATE_TO", true)
				.add(to, "UI_LABEL_DATE_TO", () -> {
					try {
						LocalDate fromDate = from.getConverter().fromString(from.getEditor().getText());
						LocalDate toDate = to.getConverter().fromString(to.getEditor().getText());
						return fromDate == null || toDate == null || !fromDate.isAfter(toDate);
					} catch (java.time.format.DateTimeParseException exception) {
						return true;
					}
				}, "UI_VALIDATION_RANGE");
		from.getEditor().textProperty().addListener((observable, oldValue, newValue) -> validation.refresh());
		to.getEditor().textProperty().addListener((observable, oldValue, newValue) -> validation.refresh());
		return validation;
	}

	private void startRebookingAssignmentDetection(RebookingAssignmentRequest request) {
		List<BankAccount> anchorAccounts = anchorAccounts(request);
		if (!anchorAccounts.isEmpty()) {
			runInBackground(() -> {
				log.info("Starting manual rebooking assignment detection. from={}, to={}, allAccounts={}, anchorAccounts={}", request.dateFrom(),
						request.dateTo(), request.allAccounts(), anchorAccounts.size());
				return accountTransactionService.detectRebookings(request.dateFrom(), request.dateTo(), anchorAccounts);
			}, summary -> handleRebookingAssignmentSummary(summary), "ALERT_REBOOKING_ASSIGN_ERROR", "gbanking-assign-rebookings-detect");
		}
	}

	private void startMissingRebookingDetection(RebookingAssignmentRequest request) {
		List<BankAccount> anchorAccounts = anchorAccounts(request);
		if (!anchorAccounts.isEmpty()) {
			runInBackground(() -> {
				log.info("Starting missing rebooking detection. from={}, to={}, allAccounts={}, anchorAccounts={}", request.dateFrom(), request.dateTo(),
						request.allAccounts(), anchorAccounts.size());
				return accountTransactionService.detectMissingRebookings(request.dateFrom(), request.dateTo(), anchorAccounts);
			}, summary -> handleMissingRebookingSummary(summary), "ALERT_REBOOKING_CREATE_ERROR", "gbanking-create-rebookings-detect");
		}
	}

	private List<BankAccount> anchorAccounts(RebookingAssignmentRequest request) {
		List<BankAccount> anchorAccounts = request.allAccounts() ? bean.getAllAccounts() : selectedAccounts;
		if (anchorAccounts.isEmpty()) {
			showWarning(stage, getText(request.allAccounts() ? "ERROR_NO_ACCOUNTS_FOUND" : ALERT_REBOOKING_ASSIGN_NO_SELECTED_ACCOUNTS));
		}
		return anchorAccounts;
	}

	private <T> void runInBackground(Callable<T> work, Consumer<T> onSuccess, String failureKey, String actionName) {
		Task<T> task = BackgroundActionCoordinator.newTask(work);
		task.setOnSucceeded(event -> onSuccess.accept(task.getValue()));
		task.setOnFailed(event -> {
			log.error("Rebooking background action {} failed", actionName, task.getException());
			showWarning(stage, getText(failureKey) + (task.getException() instanceof GBankingException
					? "\n\n" + task.getException().getMessage() : ""));
		});
		startBackgroundTask(task, actionName);
	}

	private void handleRebookingAssignmentSummary(RebookingAssignmentSummary summary) {
		if (summary == null || summary.isEmpty()) {
			showInfo(stage, getText("UI_DIALOG_REBOOKING_ASSIGN_NO_MATCHES"));
			return;
		}
		if (showRebookingAssignmentSummary(summary)) {
			saveDetectedRebookings(summary);
		}
	}

	private void handleMissingRebookingSummary(MissingRebookingCreationSummary summary) {
		if (summary == null || summary.isEmpty()) {
			showInfo(stage, getText("UI_DIALOG_REBOOKING_CREATE_NO_MATCHES") + splitProtectionText(summary));
			return;
		}
		if (showMissingRebookingSummary(summary)) {
			createMissingRebookings(summary);
		}
	}

	private boolean showRebookingAssignmentSummary(RebookingAssignmentSummary summary) {
		Label summaryLabel = new Label(getText("UI_DIALOG_REBOOKING_ASSIGN_SUMMARY_TEXT", summary.pairCount()));
		summaryLabel.setWrapText(true);

		TableView<RebookingAccountSummary> summaryTable = new TableView<>(FXCollections.observableArrayList(summary.accountSummaries()));
		TableColumn<RebookingAccountSummary, String> accountColumn = TableColumnFactory.createValueColumn(
				getText("UI_TABLE_ACCOUNT"), RebookingAccountSummary::accountName, 280);
		TableColumn<RebookingAccountSummary, Integer> foundColumn = TableColumnFactory.createValueColumn(
				getText("UI_TABLE_REBOOKING_FOUND"), RebookingAccountSummary::foundRebookings, 150);
		summaryTable.getColumns().addAll(List.of(accountColumn, foundColumn));
		GuiLayoutState.configureTable(summaryTable, "dialog.rebookingAssignment");
		summaryTable.setPrefWidth(450);
		summaryTable.setPrefHeight(Math.min(280, 48 + summary.accountSummaries().size() * 30));

		VBox content = new VBox(10, summaryLabel, summaryTable);
		content.setPrefWidth(470);
		ButtonType assignButton = new ButtonType(getText("UI_DIALOG_REBOOKING_ASSIGN_CONFIRM"), ButtonBar.ButtonData.OK_DONE);
		return DialogWindowSupport.showConfirmation(stage, Alert.AlertType.CONFIRMATION, getText("UI_DIALOG_REBOOKING_ASSIGN_TITLE"),
				getText("UI_DIALOG_REBOOKING_ASSIGN_SUMMARY_HEADER"), content, assignButton, ButtonType.CANCEL);
	}

	private boolean showMissingRebookingSummary(MissingRebookingCreationSummary summary) {
		Label summaryLabel = new Label(getText("UI_DIALOG_REBOOKING_CREATE_SUMMARY_TEXT", summary.candidateCount()) + splitProtectionText(summary));
		summaryLabel.setWrapText(true);

		TableView<MissingRebookingSummaryRow> summaryTable = new TableView<>(
				FXCollections.observableArrayList(createMissingRebookingSummaryRows(summary.routeSummaries())));
		TableColumn<MissingRebookingSummaryRow, String> sourceColumn = TableColumnFactory.createValueColumn(
				getText("UI_TABLE_SOURCE_ACCOUNT"), MissingRebookingSummaryRow::sourceAccountName, 190);
		sourceColumn.setSortable(false);
		TableColumn<MissingRebookingSummaryRow, String> targetColumn = TableColumnFactory.createValueColumn(
				getText("UI_TABLE_TARGET_ACCOUNT"), MissingRebookingSummaryRow::targetAccountName, 190);
		targetColumn.setSortable(false);
		TableColumn<MissingRebookingSummaryRow, Integer> missingColumn = TableColumnFactory.createValueColumn(
				getText("UI_TABLE_REBOOKING_MISSING"), MissingRebookingSummaryRow::missingRebookings, 140);
		missingColumn.setSortable(false);
		summaryTable.getColumns().addAll(List.of(sourceColumn, targetColumn, missingColumn));
		GuiLayoutState.configureTable(summaryTable, "dialog.missingRebookings");
		summaryTable.setPrefWidth(540);
		summaryTable.setPrefHeight(Math.min(320, 48 + summary.routeSummaries().size() * 30));

		VBox content = new VBox(10, summaryLabel, summaryTable);
		content.setPrefWidth(560);
		ButtonType createButton = new ButtonType(getText("UI_DIALOG_REBOOKING_CREATE_CONFIRM"), ButtonBar.ButtonData.OK_DONE);
		return DialogWindowSupport.showConfirmation(stage, Alert.AlertType.CONFIRMATION, getText("UI_DIALOG_REBOOKING_CREATE_TITLE"),
				getText("UI_DIALOG_REBOOKING_CREATE_SUMMARY_HEADER"), content, createButton, ButtonType.CANCEL);
	}

	private String splitProtectionText(MissingRebookingCreationSummary summary) {
		String text = summary == null ? "" : summary.splitProtectionText();
		return text.isEmpty() ? "" : "\n\n" + text;
	}

	private List<MissingRebookingSummaryRow> createMissingRebookingSummaryRows(List<MissingRebookingRouteSummary> routeSummaries) {
		List<MissingRebookingSummaryRow> rows = new ArrayList<>();
		Integer previousSourceAccountId = null;
		for (MissingRebookingRouteSummary routeSummary : routeSummaries) {
			boolean sameSourceAccount = previousSourceAccountId != null && previousSourceAccountId == routeSummary.sourceAccountId();
			rows.add(new MissingRebookingSummaryRow(sameSourceAccount ? "" : routeSummary.sourceAccountName(), routeSummary.targetAccountName(),
					routeSummary.missingRebookings()));
			previousSourceAccountId = routeSummary.sourceAccountId();
		}
		return rows;
	}

	private void saveDetectedRebookings(RebookingAssignmentSummary summary) {
		runInBackground(() -> accountTransactionService.persistDetectedRebookingLinks(summary),
				count -> showInfo(stage, getText("UI_DIALOG_REBOOKING_ASSIGN_SAVED", count)), "ALERT_REBOOKING_ASSIGN_ERROR",
				"gbanking-assign-rebookings-save");
	}

	private void createMissingRebookings(MissingRebookingCreationSummary summary) {
		runInBackground(() -> accountTransactionService.createMissingRebookings(summary),
				count -> showInfo(stage, getText("UI_DIALOG_REBOOKING_CREATE_SAVED", count)), "ALERT_REBOOKING_CREATE_ERROR",
				"gbanking-create-rebookings-save");
	}
}
