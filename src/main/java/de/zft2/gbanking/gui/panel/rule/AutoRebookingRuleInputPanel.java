package de.zft2.gbanking.gui.panel.rule;

import de.zft2.gbanking.db.dao.AutoRebookingRule;
import de.zft2.gbanking.db.dao.AutoSplitRule;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.BookingRule;
import de.zft2.gbanking.db.dao.CategoryRule;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.gui.panel.account.AccountListPanel;
import de.zft2.gbanking.gui.panel.overview.AutoRebookingOverviewPanel;
import de.zft2.gbanking.gui.util.FormControlUtils;
import de.zft2.gbanking.rebooking.RebookingLinkWriter;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.service.booking.AutoRebookingService;
import javafx.collections.FXCollections;
import javafx.scene.control.Alert.AlertType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;

public class AutoRebookingRuleInputPanel extends BookingRuleInputPanel {

	private final AutoRebookingOverviewPanel parentPanel;
	private final ComboBox<BankAccount> targetCombo = new ComboBox<>();
	private final CheckBox active = new CheckBox();
	private final AutoRebookingService service = ServiceRegistry.getService(AutoRebookingService.class);
	private AutoRebookingRule selected;

	public AutoRebookingRuleInputPanel(AutoRebookingOverviewPanel parentPanel) {
		super("UI_AUTO_REBOOKING_RULES");
		this.parentPanel = parentPanel;
		targetCombo.setConverter(FormControlUtils.displayConverter(account -> RebookingLinkWriter.accountName(account, account.getId())));
		active.setText(getText("UI_AUTO_REBOOKING_ACTIVE"));
		initializeRuleForm(targetCombo, active, "UI_TABLE_TARGET_ACCOUNT", () -> parentPanel.reloadRules());
	}

	@Override
	protected AccountListPanel accountListPanel() {
		return parentPanel.getAccountListPanel();
	}

	@Override
	protected void refreshAssignmentChoices() {
		int selectedId = targetCombo.getValue() != null ? targetCombo.getValue().getId() : 0;
		targetCombo.setItems(FXCollections.observableArrayList(service.eligibleTargets()));
		targetCombo.setValue(targetCombo.getItems().stream().filter(account -> account.getId() == selectedId).findFirst().orElse(null));
	}

	@Override
	protected boolean validateAssignment() {
		if (targetCombo.getValue() != null) {
			return true;
		}
		DialogWindowSupport.showAlert(getOwnerWindow(), AlertType.WARNING, getText("ALERT_AUTO_REBOOKING_INVALID_TARGET"));
		return false;
	}

	@Override
	protected boolean persistRule(BookingRule rule) {
		AutoRebookingRule assignment = new AutoRebookingRule();
		if (selected != null) {
			assignment.setId(selected.getId());
		}
		assignment.setBookingRule(rule);
		assignment.setTargetAccountId(targetCombo.getValue().getId());
		assignment.setActive(active.isSelected());
		try {
			service.saveRule(assignment);
		} catch (GBankingException exception) {
			DialogWindowSupport.showAlert(getOwnerWindow(), AlertType.WARNING, exception.getMessage());
			return false;
		}
		parentPanel.reloadRules();
		return true;
	}

	@Override
	protected boolean isUsedByOtherRule(int bookingRuleId) {
		return dbController.getAll(CategoryRule.class).stream()
				.anyMatch(rule -> rule.getBookingRule().getId() == bookingRuleId)
				|| dbController.getAll(AutoSplitRule.class).stream().anyMatch(rule -> rule.getBookingRule().getId() == bookingRuleId);
	}

	@Override
	protected void deleteAssignment() {
		if (selected != null) {
			dbController.delete(selected, null);
			parentPanel.reloadRules();
			resetTextFields();
		}
	}

	@Override
	protected void resetAssignment() {
		selected = null;
		targetCombo.setValue(null);
	}

	public void showAssignment(AutoRebookingRule rule) {
		refreshAssignmentChoices();
		selected = rule;
		targetCombo.setValue(targetCombo.getItems().stream().filter(account -> account.getId() == rule.getTargetAccountId()).findFirst().orElse(null));
		active.setSelected(rule.isActive());
		showRule(rule.getBookingRule(), rule.getUpdatedAt());
	}

}
