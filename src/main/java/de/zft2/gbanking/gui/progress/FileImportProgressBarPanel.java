package de.zft2.gbanking.gui.progress;

import java.util.List;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.file.imp.FileImportBean.ImportAccountStatistics;
import de.zft2.gbanking.file.imp.FileImportCSVBean.RejectedRow;
import de.zft2.gbanking.file.imp.FileImportTask;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.gui.dialog.ImportedBankNameValidationDialog;
import de.zft2.gbanking.gui.enu.ExportType;
import de.zft2.gbanking.gui.GuiLayoutState;
import de.zft2.gbanking.gui.panel.account.AccountListPanel;
import de.zft2.gbanking.gui.util.TableColumnFactory;
import javafx.collections.FXCollections;
import javafx.scene.control.Alert;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.stage.Window;

public class FileImportProgressBarPanel extends BaseFileProgressBarPanel {

	private final BankAccount contextAccount;
	private final Runnable successCallback;
	private final String csvDefinitionName;

	public FileImportProgressBarPanel(Window parent) {
		this(parent, null, null, null);
	}

	public FileImportProgressBarPanel(Window parent, BankAccount contextAccount, Runnable successCallback) {
		this(parent, contextAccount, successCallback, null);
	}

	public FileImportProgressBarPanel(Window parent, BankAccount contextAccount, Runnable successCallback, String csvDefinitionName) {
		super(parent);
		this.contextAccount = contextAccount;
		this.successCallback = successCallback;
		this.csvDefinitionName = csvDefinitionName;
	}

	@Override
	protected void onTaskSucceeded() {
		if (accountListPanel != null) {
			accountListPanel.refreshModelAccount();
		}
		if (successCallback != null) {
			successCallback.run();
		}
		if (task instanceof FileImportTask importTask) {
			addImportSummaryTable(importTask.getImportStatistics());
			if (importTask.getAutoRebookingResult().hasActivity()) {
				Label ruleSummary = new Label(importTask.getAutoRebookingResult().summary());
				ruleSummary.setWrapText(true);
				contentBox.getChildren().add(ruleSummary);
			}
			showRejectedRows(importTask.getRejectedRows());
			if (!importTask.getCancellationProtectionText().isEmpty()) {
				Label cancellationSummary = new Label(importTask.getCancellationProtectionText());
				cancellationSummary.setWrapText(true);
				contentBox.getChildren().add(cancellationSummary);
			}
		}
	}

	@Override
	protected boolean keepDialogOpenOnSuccess() {
		return true;
	}

	@Override
	protected boolean keepDialogOpenOnFailure() {
		return true;
	}

	@Override
	public void startTask(String fileName, ExportType exportType, AccountListPanel accountListPanel) {
		task = new FileImportTask(fileName, exportType, contextAccount, csvDefinitionName,
				new ImportedBankNameValidationDialog(dialogStage));
		super.startTask(accountListPanel);
	}

	private void addImportSummaryTable(List<ImportAccountStatistics> statistics) {
		if (statistics == null || statistics.isEmpty()) {
			return;
		}

		Label summaryLabel = new Label(getText("UI_IMPORT_SUMMARY_HEADER"));
		TableView<ImportAccountStatistics> summaryTable = new TableView<>(FXCollections.observableArrayList(statistics));
		summaryTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
		summaryTable.setPrefHeight(150);
		summaryTable.setMinHeight(120);
		summaryTable.getColumns().setAll(List.<TableColumn<ImportAccountStatistics, ?>>of(
				TableColumnFactory.createTextColumn(getText("UI_IMPORT_SUMMARY_ACCOUNT_COLUMN"), row -> row.getAccountName(), 180),
				createNumberColumn("UI_IMPORT_SUMMARY_EXISTING_BOOKINGS", ImportAccountStatistics::getExistingBookings),
				createNumberColumn("UI_IMPORT_SUMMARY_ADDED_BOOKINGS", ImportAccountStatistics::getAddedBookings),
				createNumberColumn("UI_IMPORT_SUMMARY_UPDATED_BOOKINGS", ImportAccountStatistics::getUpdatedBookings),
				createNumberColumn("UI_IMPORT_SUMMARY_SKIPPED_BOOKINGS", ImportAccountStatistics::getSkippedBookings),
				createNumberColumn("UI_IMPORT_SUMMARY_TOTAL_BOOKINGS", ImportAccountStatistics::getTotalBookings)));
		GuiLayoutState.configureTable(summaryTable, "dialog.fileImportSummary");
		contentBox.getChildren().addAll(summaryLabel, summaryTable);
	}

	private TableColumn<ImportAccountStatistics, Integer> createNumberColumn(String titleKey, ToIntFunction<ImportAccountStatistics> valueProvider) {
		return TableColumnFactory.createValueColumn(getText(titleKey), statistics -> valueProvider.applyAsInt(statistics), 90);
	}

	private void showRejectedRows(List<RejectedRow> rejectedRows) {
		if (rejectedRows == null || rejectedRows.isEmpty()) {
			return;
		}
		String details = rejectedRows.stream()
				.map(row -> getText("UI_CSV_IMPORT_REJECTED_ROW", row.lineNumber(), row.reason()))
				.collect(Collectors.joining(System.lineSeparator()));
		DialogWindowSupport.showAlert(dialogStage, Alert.AlertType.WARNING, getText("UI_CSV_IMPORT_TITLE"),
				getText("UI_CSV_IMPORT_REJECTED_HEADER", rejectedRows.size()), details);
	}
}
