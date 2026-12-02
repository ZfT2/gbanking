package de.zft2.gbanking.gui.panel.rule;

import java.util.HashMap;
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
import de.zft2.gbanking.gui.panel.AbstractFilterableTablePanel;
import de.zft2.gbanking.gui.panel.overview.AutoRebookingOverviewPanel;
import de.zft2.gbanking.gui.util.TableColumnFactory;
import de.zft2.gbanking.rebooking.RebookingLinkWriter;
import javafx.collections.FXCollections;

public class AutoRebookingRuleListPanel extends AbstractFilterableTablePanel<AutoRebookingRuleListPanel.RuleRow> {

	public record RuleRow(BookingRule rule, AutoRebookingRule assignment, boolean categoryUsed) {
	}

	private final AutoRebookingOverviewPanel parentPanel;
	private final Map<Integer, String> accountNames = new HashMap<>();

	public AutoRebookingRuleListPanel(AutoRebookingOverviewPanel parentPanel) {
		super(FXCollections.observableArrayList());
		this.parentPanel = parentPanel;
		setPanelTitleByKey("UI_AUTO_REBOOKING_RULES");
		setColumns(List.of(
				TableColumnFactory.createTextColumn(getText("UI_LABEL_RULE_NAME"), row -> row.rule().getName(), 140, 180),
				TableColumnFactory.createTextColumn(getText("UI_AUTO_REBOOKING_ACTIVE"),
						row -> row.assignment() != null && row.assignment().isActive() ? getText("UI_AUTO_REBOOKING_YES") : "", 65),
				TableColumnFactory.createTextColumn(getText("UI_LABEL_ACCOUNT"), rule -> scopeText(rule), 160, 220),
				TableColumnFactory.createTextColumn(getText("UI_TABLE_TARGET_ACCOUNT"), rule -> targetName(rule), 180, 240),
				TableColumnFactory.createTextColumn(getText("UI_TABLE_JOIN_TYPE"), row -> row.rule().getJoinType().getDescription(), 160, 220),
				TableColumnFactory.createTextColumn(getText("UI_LABEL_RECIPIENT"), row -> row.rule().getFilterRecipientName(), 160, 220),
				TableColumnFactory.createTextColumn(getText("UI_LABEL_PURPOSE"), row -> String.join(" | ", row.rule().getFilterPurposes()), 220, 300),
				TableColumnFactory.createUpdatedAtColumn(getText("UI_LABEL_UPDATED_AT"),
						row -> row.assignment() != null ? row.assignment().getUpdatedAt() : row.rule().getUpdatedAt(), 90)));
		configureTableLayout("autoRebookingRules");
		configureRowPseudoClass("category-rule", row -> row.categoryUsed());
		onSelection(row -> {
			if (row.assignment() == null) {
				parentPanel.getRuleInputPanel().showBookingRule(row.rule());
			} else {
				parentPanel.getRuleInputPanel().showAssignment(row.assignment());
			}
		});
		reload();
	}

	private String scopeText(RuleRow row) {
		List<BankAccount> accounts = row.rule().getBankAccountList();
		return accounts.isEmpty() ? getText("UI_CATEGORY_RULE_SCOPE_ALL_ACCOUNTS")
				: accounts.stream().map(account -> RebookingLinkWriter.accountName(account, account.getId())).collect(Collectors.joining(", "));
	}

	private String targetName(RuleRow row) {
		return row.assignment() == null ? "" : accountNames.getOrDefault(row.assignment().getTargetAccountId(),
				Integer.toString(row.assignment().getTargetAccountId()));
	}

	@Override
	protected boolean matchesFilter(RuleRow row, String filter) {
		return matchesAny(filter, row.rule().getName(), scopeText(row), targetName(row),
				row.rule().getFilterRecipientName(), row.rule().getFilterRecipientIban(),
				row.rule().getFilterRecipientAccountNumber(), String.join(" ", row.rule().getFilterPurposes()));
	}

	public void reload() {
		accountNames.clear();
		dbController.getAll(BankAccount.class).forEach(account -> accountNames.put(account.getId(), RebookingLinkWriter.accountName(account, account.getId())));
		Map<Integer, AutoRebookingRule> assignments = new LinkedHashMap<>();
		dbController.getAllFull(AutoRebookingRule.class).forEach(rule -> assignments.put(rule.getBookingRule().getId(), rule));
		Set<Integer> categoryRules = dbController.getAll(CategoryRule.class).stream()
				.map(rule -> rule.getBookingRule().getId()).collect(Collectors.toSet());
		dbController.getAll(AutoSplitRule.class).forEach(rule -> categoryRules.add(rule.getBookingRule().getId()));
		List<BookingRule> rules = parentPanel.getRuleInputPanel().isShowingAllRules()
				? dbController.getAllFull(BookingRule.class)
				: assignments.values().stream().map(rule -> rule.getBookingRule()).toList();
		replaceItems(rules.stream().map(rule -> new RuleRow(rule, assignments.get(rule.getId()), categoryRules.contains(rule.getId()))).toList());
	}
}
