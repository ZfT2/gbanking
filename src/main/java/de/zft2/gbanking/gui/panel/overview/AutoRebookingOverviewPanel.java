package de.zft2.gbanking.gui.panel.overview;

import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.gui.enu.PageContext;
import de.zft2.gbanking.gui.panel.account.AccountListPanel;
import de.zft2.gbanking.gui.panel.account.AccountSelectionTarget;
import de.zft2.gbanking.gui.panel.layout.DetailListPane;
import de.zft2.gbanking.gui.panel.layout.MasterContentPane;
import de.zft2.gbanking.gui.panel.rule.AutoRebookingRuleInputPanel;
import de.zft2.gbanking.gui.panel.rule.AutoRebookingRuleListPanel;
import javafx.geometry.Insets;

public class AutoRebookingOverviewPanel extends OverviewBasePanel implements AccountSelectionTarget {

	private final AccountListPanel accountListPanel;
	private final AutoRebookingRuleInputPanel ruleInputPanel;
	private final AutoRebookingRuleListPanel ruleListPanel;

	public AutoRebookingOverviewPanel() {
		ruleInputPanel = new AutoRebookingRuleInputPanel(this);
		ruleListPanel = new AutoRebookingRuleListPanel(this);
		setPageContext(PageContext.AUTO_REBOOKINGS);
		accountListPanel = new AccountListPanel(this);
		DetailListPane content = new DetailListPane(ruleInputPanel, ruleListPanel);
		content.setPadding(new Insets(5));
		setOverviewContent("UI_AUTO_REBOOKINGS", new MasterContentPane(accountListPanel, content, "autoRebookings.main", 0.20));
	}

	public AccountListPanel getAccountListPanel() {
		return accountListPanel;
	}

	public AutoRebookingRuleInputPanel getRuleInputPanel() {
		return ruleInputPanel;
	}

	public void reloadRules() {
		ruleListPanel.reload();
	}

	@Override
	public void handleAccountSelection(BankAccount account) {
		ruleInputPanel.updatePanelFieldValues(account);
		ruleListPanel.reload();
	}

	@Override
	public void refreshOnShow() {
		accountListPanel.refreshModelAccount();
		ruleInputPanel.updatePanelFieldValues(accountListPanel.getSelectedAccount());
		reloadRules();
	}
}
