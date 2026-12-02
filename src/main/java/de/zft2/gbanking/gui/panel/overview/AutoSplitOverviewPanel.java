package de.zft2.gbanking.gui.panel.overview;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import de.zft2.gbanking.db.dao.AutoRebookingRule;
import de.zft2.gbanking.db.dao.AutoSplitRule;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.BookingRule;
import de.zft2.gbanking.db.dao.CategoryRule;
import de.zft2.gbanking.gui.enu.PageContext;
import de.zft2.gbanking.gui.panel.AbstractFilterableTablePanel;
import de.zft2.gbanking.gui.panel.account.AccountListPanel;
import de.zft2.gbanking.gui.panel.account.AccountSelectionTarget;
import de.zft2.gbanking.gui.panel.layout.DetailListPane;
import de.zft2.gbanking.gui.panel.layout.MasterContentPane;
import de.zft2.gbanking.gui.panel.rule.AutoSplitRuleInputPanel;
import de.zft2.gbanking.gui.util.TableColumnFactory;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.ScrollPane;

public class AutoSplitOverviewPanel extends OverviewBasePanel implements AccountSelectionTarget {

	private final AccountListPanel accountListPanel;
	private final AutoSplitRuleInputPanel ruleInputPanel;
	private final SplitRuleList ruleList;

	public AutoSplitOverviewPanel() {
		ruleInputPanel = new AutoSplitRuleInputPanel(this);
		ruleList = new SplitRuleList();
		setPageContext(PageContext.AUTO_SPLITS);
		accountListPanel = new AccountListPanel(this);
		ScrollPane formScroll = new ScrollPane(ruleInputPanel);
		formScroll.setFitToWidth(true);
		DetailListPane content = new DetailListPane(formScroll, ruleList);
		content.setFlexibleDetail(formScroll);
		content.setPadding(new Insets(5));
		setOverviewContent("UI_AUTO_SPLITS", new MasterContentPane(accountListPanel, content, "autoSplits.main", 0.20));
		reloadRules();
	}

	public AccountListPanel getAccountListPanel() {
		return accountListPanel;
	}

	public AutoSplitRuleInputPanel getRuleInputPanel() {
		return ruleInputPanel;
	}

	public void reloadRules() {
		ruleList.reload();
	}

	@Override
	public void handleAccountSelection(BankAccount account) {
		ruleInputPanel.updatePanelFieldValues(account);
		reloadRules();
	}

	@Override
	public void refreshOnShow() {
		accountListPanel.refreshModelAccount();
		handleAccountSelection(accountListPanel.getSelectedAccount());
	}

	private record RuleRow(BookingRule rule, AutoSplitRule assignment, boolean foreignUsed) {
	}

	private final class SplitRuleList extends AbstractFilterableTablePanel<RuleRow> {
		SplitRuleList() {
			super(FXCollections.observableArrayList());
			setPanelTitleByKey("UI_AUTO_SPLIT_RULES");
			setColumns(List.of(
					TableColumnFactory.createTextColumn(getText("UI_LABEL_RULE_NAME"), row -> row.rule().getName(), 140, 180),
					TableColumnFactory.createTextColumn(getText("UI_AUTO_REBOOKING_ACTIVE"),
							row -> row.assignment() != null && row.assignment().isActive() ? getText("UI_AUTO_REBOOKING_YES") : "", 65),
					TableColumnFactory.createTextColumn(getText("UI_LABEL_ACCOUNT"), row -> scopeText(row.rule()), 160, 220),
					TableColumnFactory.createTextColumn(getText("UI_AUTO_SPLITS"),
							row -> row.assignment() == null ? "" : Integer.toString(row.assignment().getItems().size()), 90),
					TableColumnFactory.createTextColumn(getText("UI_TABLE_JOIN_TYPE"), row -> row.rule().getJoinType().getDescription(), 160, 220),
					TableColumnFactory.createTextColumn(getText("UI_LABEL_RECIPIENT"), row -> row.rule().getFilterRecipientName(), 160, 220),
					TableColumnFactory.createTextColumn(getText("UI_LABEL_PURPOSE"), row -> String.join(" | ", row.rule().getFilterPurposes()), 220, 300),
					TableColumnFactory.createUpdatedAtColumn(getText("UI_LABEL_UPDATED_AT"),
							row -> row.assignment() == null ? row.rule().getUpdatedAt() : row.assignment().getUpdatedAt(), 90)));
			configureTableLayout("autoSplitRules");
			configureRowPseudoClass("category-rule", row -> row.foreignUsed());
			onSelection(row -> {
				if (row.assignment() == null) {
					ruleInputPanel.showBookingRule(row.rule());
				} else {
					ruleInputPanel.showAssignment(row.assignment());
				}
			});
		}

		private String scopeText(BookingRule rule) {
			return rule.getBankAccountList().isEmpty() ? getText("UI_CATEGORY_RULE_SCOPE_ALL_ACCOUNTS")
					: rule.getBankAccountList().stream().map(account -> account.getAccountName()).collect(Collectors.joining(", "));
		}

		@Override
		protected boolean matchesFilter(RuleRow row, String filter) {
			return matchesAny(filter, row.rule().getName(), scopeText(row.rule()), row.rule().getFilterRecipientName(),
					String.join(" ", row.rule().getFilterPurposes()));
		}

		void reload() {
			Map<Integer, AutoSplitRule> assignments = new LinkedHashMap<>();
			dbController.getAllFull(AutoSplitRule.class).forEach(rule -> assignments.put(rule.getBookingRule().getId(), rule));
			Set<Integer> foreign = dbController.getAll(CategoryRule.class).stream()
					.map(rule -> rule.getBookingRule().getId()).collect(Collectors.toSet());
			dbController.getAll(AutoRebookingRule.class).forEach(rule -> foreign.add(rule.getBookingRule().getId()));
			List<BookingRule> rules = ruleInputPanel.isShowingAllRules() ? dbController.getAllFull(BookingRule.class)
					: assignments.values().stream().map(rule -> rule.getBookingRule()).toList();
			replaceItems(rules.stream().map(rule -> new RuleRow(rule, assignments.get(rule.getId()), foreign.contains(rule.getId()))).toList());
		}
	}
}
