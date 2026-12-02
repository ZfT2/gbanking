package de.zft2.gbanking.gui.panel.category;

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
import de.zft2.gbanking.gui.panel.overview.CategoryOverviewPanel;
import de.zft2.gbanking.gui.util.TableColumnFactory;
import javafx.collections.FXCollections;
import javafx.scene.control.TableColumn;

public class CategoryRuleListPanel extends AbstractFilterableTablePanel<CategoryRuleListPanel.RuleRow> {

	public record RuleRow(BookingRule rule, CategoryRule assignment, boolean rebookingUsed) {
	}

	private final CategoryOverviewPanel parentPanel;

	public CategoryRuleListPanel(CategoryOverviewPanel parentPanel) {
		super(FXCollections.observableArrayList());
		this.parentPanel = parentPanel;
		setPanelTitleByKey("UI_PANEL_CATEGORY_RULES_LIST");
		setColumns(createColumns());
		configureTableLayout("categoryRules");
		configureRowPseudoClass("rebooking-rule", row -> row.rebookingUsed());
		onSelection(row -> {
			if (row.assignment() == null) {
				parentPanel.getCategoryRuleInputPanel().showBookingRule(row.rule());
			} else {
				parentPanel.getCategoryRuleInputPanel().updatePanelFieldValues(row.assignment());
			}
		});
		reload();
	}

	private List<TableColumn<RuleRow, ?>> createColumns() {
		return List.of(
				TableColumnFactory.createTextColumn(getText("UI_LABEL_RULE_NAME"), row -> row.rule().getName(), 140, 180),
				TableColumnFactory.createTextColumn(getText("UI_LABEL_ACCOUNT"), row -> getAccountScopeText(row.rule()), 160, 220),
				TableColumnFactory.createTextColumn(getText("UI_LABEL_CATEGORY"), row -> categoryText(row), 180, 240),
				TableColumnFactory.createTextColumn(getText("UI_TABLE_JOIN_TYPE"),
						row -> row.rule().getJoinType() != null ? row.rule().getJoinType().getDescription() : "", 160, 220),
				TableColumnFactory.createTextColumn(getText("UI_LABEL_RECIPIENT"), row -> row.rule().getFilterRecipientName(), 160, 220),
				TableColumnFactory.createTextColumn(getText("UI_LABEL_PURPOSE"), row -> String.join(" | ", row.rule().getFilterPurposes()), 220, 300),
				TableColumnFactory.createUpdatedAtColumn(getText("UI_LABEL_UPDATED_AT"),
						row -> row.assignment() != null ? row.assignment().getUpdatedAt() : row.rule().getUpdatedAt(), 90));
	}

	@Override
	protected boolean matchesFilter(RuleRow row, String filter) {
		BookingRule rule = row.rule();
		return matchesAny(filter, rule.getName(), getAccountScopeText(rule), categoryText(row), rule.getFilterRecipientName(),
				rule.getFilterRecipientIban(), rule.getFilterRecipientAccountNumber(), String.join(" ", rule.getFilterPurposes()),
				rule.getJoinTypePurpose().getDescription(), rule.getJoinType() != null ? rule.getJoinType().getDescription() : null);
	}

	private String categoryText(RuleRow row) {
		return row.assignment() != null && row.assignment().getCategory() != null
				? row.assignment().getCategory().getFullName() : "";
	}

	private String getAccountScopeText(BookingRule rule) {
		List<BankAccount> accounts = rule.getBankAccountList();
		if (accounts == null || accounts.isEmpty()) {
			return getText("UI_CATEGORY_RULE_SCOPE_ALL_ACCOUNTS");
		}
		if (accounts.size() == 1) {
			String accountName = accounts.get(0).getAccountName();
			return accountName != null && !accountName.isBlank() ? accountName : getText("UI_CATEGORY_RULE_SCOPE_CURRENT_ACCOUNT");
		}
		return getText("UI_CATEGORY_RULE_SCOPE_SELECTED_ACCOUNTS");
	}

	public void reload() {
		Map<Integer, CategoryRule> assignments = new LinkedHashMap<>();
		dbController.getAllFull(CategoryRule.class).forEach(rule -> assignments.put(rule.getBookingRule().getId(), rule));
		Set<Integer> rebookingRules = dbController.getAll(AutoRebookingRule.class).stream()
				.map(rule -> rule.getBookingRule().getId()).collect(Collectors.toSet());
		dbController.getAll(AutoSplitRule.class).forEach(rule -> rebookingRules.add(rule.getBookingRule().getId()));
		List<BookingRule> rules = parentPanel.getCategoryRuleInputPanel().isShowingAllRules()
				? dbController.getAllFull(BookingRule.class)
				: assignments.values().stream().map(rule -> rule.getBookingRule()).toList();
		replaceItems(rules.stream().map(rule -> new RuleRow(rule, assignments.get(rule.getId()), rebookingRules.contains(rule.getId()))).toList());
	}
}
