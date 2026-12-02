package de.zft2.gbanking.gui.panel.category;

import java.util.List;

import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.AutoRebookingRule;
import de.zft2.gbanking.db.dao.AutoSplitRule;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.BookingRule;
import de.zft2.gbanking.db.dao.BookingRule.JoinType;
import de.zft2.gbanking.db.dao.Category;
import de.zft2.gbanking.db.dao.CategoryRule;
import de.zft2.gbanking.db.dao.Recipient;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.gui.panel.account.AccountListPanel;
import de.zft2.gbanking.gui.panel.overview.CategoryOverviewPanel;
import de.zft2.gbanking.gui.panel.rule.BookingRuleInputPanel;
import de.zft2.gbanking.gui.util.FormControlUtils;
import de.zft2.gbanking.util.TextValues;
import javafx.collections.FXCollections;
import javafx.scene.control.Alert.AlertType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Tooltip;

public class CategoryRuleInputPanel extends BookingRuleInputPanel {

	private final CategoryOverviewPanel parentPanel;
	private final ComboBox<Category> categoryCombo = new ComboBox<>();
	private final CheckBox overwrite = new CheckBox();
	private CategoryRule selectedCategoryRule;

	public CategoryRuleInputPanel(CategoryOverviewPanel parentPanel) {
		super("UI_PANEL_CATEGORY_RULES");
		this.parentPanel = parentPanel;
		categoryCombo.setConverter(FormControlUtils.displayConverter(category -> category.getFullName()));
		overwrite.setText(getText("UI_CATEGORY_RULE_OVERWRITE_EXISTING"));
		overwrite.setTooltip(new Tooltip(getText("UI_TOOLTIP_CATEGORY_RULE_OVERWRITE_EXISTING")));
		initializeRuleForm(categoryCombo, overwrite, "UI_LABEL_CATEGORY", () -> parentPanel.getCategoryRuleListPanel().reload());
	}

	@Override
	protected AccountListPanel accountListPanel() {
		return parentPanel.getAccountListPanel();
	}

	@Override
	protected void refreshAssignmentChoices() {
		categoryCombo.setItems(FXCollections.observableArrayList(dbController.getAll(Category.class)));
	}

	@Override
	protected boolean validateAssignment() {
		if (categoryCombo.getValue() != null) {
			return true;
		}
		DialogWindowSupport.showAlert(getOwnerWindow(), AlertType.WARNING, getText("ALERT_CATEGORY_REQUIRED_FIELD_MISSING"));
		return false;
	}

	@Override
	protected boolean persistRule(BookingRule rule) {
		CategoryRule assignment = new CategoryRule();
		if (selectedCategoryRule != null) {
			assignment.setId(selectedCategoryRule.getId());
		}
		assignment.setBookingRule(rule);
		assignment.setCategory(categoryCombo.getValue());
		assignment.setOverwriteExistingCategories(overwrite.isSelected());
		dbController.insertOrUpdate(assignment);
		parentPanel.getCategoryRuleListPanel().reload();
		parentPanel.getCategoryListPanel().reload();
		return true;
	}

	@Override
	protected boolean isUsedByOtherRule(int bookingRuleId) {
		return dbController.getAll(AutoRebookingRule.class).stream()
				.anyMatch(rule -> rule.getBookingRule().getId() == bookingRuleId)
				|| dbController.getAll(AutoSplitRule.class).stream().anyMatch(rule -> rule.getBookingRule().getId() == bookingRuleId);
	}

	@Override
	protected void deleteAssignment() {
		if (selectedCategoryRule != null) {
			dbController.delete(selectedCategoryRule, null);
			parentPanel.getCategoryRuleListPanel().reload();
			resetTextFields();
		}
	}

	@Override
	protected void resetAssignment() {
		selectedCategoryRule = null;
		categoryCombo.setValue(null);
	}

	public void updatePanelFieldValues(CategoryRule rule) {
		selectedCategoryRule = rule;
		categoryCombo.setValue(rule.getCategory());
		overwrite.setSelected(rule.isOverwriteExistingCategories());
		showRule(rule.getBookingRule(), rule.getUpdatedAt());
	}

	public void prefillFromBooking(BankAccount account, Booking booking) {
		if (account != null && booking != null) {
			updatePanelFieldValues(account);
			resetTextFields();
			updatePanelFieldValues(createRuleTemplate(account, booking));
			selectedCategoryRule = null;
		}
	}

	static CategoryRule createRuleTemplate(BankAccount account, Booking booking) {
		CategoryRule template = new CategoryRule();
		template.setBankAccountList(List.of(account));
		template.setCategory(booking.getCategory());
		template.setJoinType(JoinType.AND);
		template.setFilterDateFrom(booking.getDateBooking());
		template.setFilterDateTo(booking.getDateBooking());
		template.setFilterAmountFrom(booking.getAmount());
		template.setFilterAmountTo(booking.getAmount());
		if (TextValues.hasText(booking.getPurpose())) {
			template.setFilterPurposes(List.of(booking.getPurpose()));
		}

		Recipient recipient = booking.getRecipient();
		if (recipient != null) {
			template.setFilterRecipientName(TextValues.trimToNull(recipient.getName()));
			template.setFilterRecipientIban(TextValues.trimToNull(recipient.getIban()));
			template.setFilterRecipientAccountNumber(TextValues.trimToNull(recipient.getAccountNumber()));
		}
		return template;
	}
}
