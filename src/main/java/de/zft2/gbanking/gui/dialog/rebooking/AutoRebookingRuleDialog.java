package de.zft2.gbanking.gui.dialog.rebooking;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.gui.BackgroundActionCoordinator;
import de.zft2.gbanking.gui.BaseGui;
import de.zft2.gbanking.gui.util.FormControlUtils;
import de.zft2.gbanking.gui.util.FormValidation;
import de.zft2.gbanking.service.GBankingService;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.service.booking.AutoRebookingService;
import de.zft2.gbanking.service.booking.AutoSplitService;
import javafx.concurrent.Task;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

public class AutoRebookingRuleDialog implements BaseGui {

	private static final Logger log = LogManager.getLogger(AutoRebookingRuleDialog.class);
	private final Stage owner;
	private final List<BankAccount> selectedAccounts;
	private final boolean splits;

	private record Request(LocalDate from, LocalDate to, List<BankAccount> accounts) {
	}

	public AutoRebookingRuleDialog(Stage owner, List<BankAccount> selectedAccounts) {
		this(owner, selectedAccounts, false);
	}

	public AutoRebookingRuleDialog(Stage owner, List<BankAccount> selectedAccounts, boolean splits) {
		this.owner = owner;
		this.selectedAccounts = List.copyOf(selectedAccounts);
		this.splits = splits;
	}

	public void show(Runnable refresh) {
		Dialog<Request> dialog = new Dialog<>();
		dialog.initOwner(owner);
		dialog.setTitle(getText(splits ? "UI_MENU_APPLY_AUTO_SPLIT_RULES" : "UI_MENU_APPLY_AUTO_REBOOKING_RULES"));
		dialog.setHeaderText(getText(splits ? "UI_AUTO_SPLIT_APPLY_EXPLANATION" : "UI_AUTO_REBOOKING_APPLY_EXPLANATION"));
		dialog.getDialogPane().getButtonTypes().setAll(ButtonType.OK, ButtonType.CANCEL);
		DatePicker from = new DatePicker(LocalDate.now(ZoneId.systemDefault()).minusMonths(1));
		DatePicker to = new DatePicker(LocalDate.now(ZoneId.systemDefault()));
		FormControlUtils.applyLongDateConverter(from);
		FormControlUtils.applyLongDateConverter(to);
		ToggleGroup scope = new ToggleGroup();
		RadioButton all = new RadioButton(getText("UI_DIALOG_REBOOKING_ASSIGN_ALL_ACCOUNTS"));
		RadioButton selected = new RadioButton(getText("UI_DIALOG_REBOOKING_ASSIGN_SELECTED_ACCOUNTS"));
		all.setToggleGroup(scope);
		selected.setToggleGroup(scope);
		all.setSelected(true);
		GridPane content = new GridPane(10, 10);
		content.setPadding(new Insets(8));
		content.addRow(0, new Label(getText("UI_LABEL_DATE_FROM")), from);
		content.addRow(1, new Label(getText("UI_LABEL_DATE_TO")), to);
		content.addRow(2, new Label(getText("UI_DIALOG_REBOOKING_ASSIGN_ACCOUNT_SCOPE")), new VBox(6, all, selected));
		dialog.getDialogPane().setContent(content);
		Button ok = (Button) dialog.getDialogPane().lookupButton(ButtonType.OK);
		FormValidation validation = RebookingToolDialog.dateRangeValidation(from, to);
		ok.addEventFilter(ActionEvent.ACTION, event -> {
			String error = validation.error();
			if (error != null) {
				showWarning(owner, error);
				event.consume();
				return;
			}
			if (from.getValue() == null || to.getValue() == null || to.getValue().isBefore(from.getValue())
					|| selected.isSelected() && selectedAccounts.isEmpty()) {
				showWarning(owner, getText("ALERT_AUTO_REBOOKING_INVALID_SCOPE"));
				event.consume();
			}
		});
		dialog.setResultConverter(button -> {
			if (button != ButtonType.OK) {
				return null;
			}
			List<BankAccount> accounts = all.isSelected()
					? ServiceRegistry.getService(GBankingService.class).getAllAccounts() : selectedAccounts;
			return new Request(from.getValue(), to.getValue(), accounts);
		});
		dialog.showAndWait().ifPresent(request -> run(request, refresh));
	}

	private void run(Request request, Runnable refresh) {
		Task<AutoRebookingService.Result> task = BackgroundActionCoordinator.newTask(
				() -> splits
						? ServiceRegistry.getService(AutoSplitService.class).apply(request.from(), request.to(), request.accounts())
						: ServiceRegistry.getService(AutoRebookingService.class).apply(request.from(), request.to(), request.accounts()));
		task.setOnSucceeded(event -> {
			refresh.run();
			showInfo(owner, task.getValue().summary());
		});
		task.setOnFailed(event -> {
			log.error("Applying automatic booking rules failed", task.getException());
			showWarning(owner, getText(splits ? "ALERT_AUTO_SPLIT_FAILED" : "ALERT_AUTO_REBOOKING_FAILED"));
		});
		startBackgroundTask(task, "gbanking-apply-auto-rebooking-rules");
	}
}
