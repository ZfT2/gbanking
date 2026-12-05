package de.zft2.gbanking.db.repository;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import de.zft2.gbanking.db.DaoSqlStatements;
import de.zft2.gbanking.db.DbSession;
import de.zft2.gbanking.db.StatementsConfig.ResultType;
import de.zft2.gbanking.db.dao.AutoSplitRule;
import de.zft2.gbanking.db.dao.Dao;
import de.zft2.gbanking.util.Amounts;

public final class AutoSplitRuleRepository extends JdbcDaoRepository<AutoSplitRule> {

	private final BookingRuleRepository bookingRules;

	public AutoSplitRuleRepository(DbSession session, BankAccountRepository accounts) {
		super(AutoSplitRule.class, session);
		bookingRules = new BookingRuleRepository(session, accounts);
	}

	@Override
	public AutoSplitRule findById(int id, ResultType resultType) throws SQLException {
		AutoSplitRule rule = super.findById(id, resultType);
		if (rule != null) {
			loadDefinitions(List.of(rule));
		}
		return rule;
	}

	@Override
	public List<AutoSplitRule> findAll(Query query, Dao criteria) throws SQLException {
		List<AutoSplitRule> rules = super.findAll(query, criteria);
		loadDefinitions(rules);
		return rules;
	}

	private void loadDefinitions(List<AutoSplitRule> rules) throws SQLException {
		bookingRules.loadPurposes(rules.stream().map(rule -> rule.getBookingRule()).toList());
		Map<Integer, List<AutoSplitRule.Item>> items = new HashMap<>();
		rules.forEach(rule -> items.put(rule.getId(), new ArrayList<>()));
		consumeByIds(DaoSqlStatements.dml("SQL_SELECT_RULEAUTOSPLIT_ITEMS"), items.keySet(), rows -> {
			while (rows.next()) {
				int category = rows.getInt("category_id");
				Integer categoryId = rows.wasNull() ? null : category;
				int target = rows.getInt("targetAccount_id");
				Integer targetAccountId = rows.wasNull() ? null : target;
				AutoSplitRule.Item item = new AutoSplitRule.Item(
						AutoSplitRule.AmountType.fromId(rows.getInt("amountType")),
						Amounts.parseDecimal(rows.getString("amountValue"), "amountValue"),
						rows.getString("regexGroup"), categoryId, rows.getString("purpose"), targetAccountId);
				item.validateAmount();
				items.get(rows.getInt("ruleAutoSplit_id")).add(item);
			}
			return null;
		});
		rules.forEach(rule -> rule.setItems(items.get(rule.getId())));
	}

	@Override
	protected void loadRelations(List<AutoSplitRule> rules, Query query, Dao criteria) throws SQLException {
		bookingRules.loadRelations(rules.stream().map(rule -> rule.getBookingRule()).toList(), null, null);
	}
}
