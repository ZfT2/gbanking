package de.zft2.gbanking.db.repository;

import java.sql.SQLException;
import java.util.List;

import de.zft2.gbanking.db.DbSession;
import de.zft2.gbanking.db.StatementsConfig.ResultType;
import de.zft2.gbanking.db.dao.AutoRebookingRule;
import de.zft2.gbanking.db.dao.Dao;

public final class AutoRebookingRuleRepository extends JdbcDaoRepository<AutoRebookingRule> {

	private final BookingRuleRepository bookingRuleRepository;

	public AutoRebookingRuleRepository(DbSession session, BankAccountRepository accounts) {
		super(AutoRebookingRule.class, session);
		bookingRuleRepository = new BookingRuleRepository(session, accounts);
	}

	@Override
	public AutoRebookingRule findById(int id, ResultType resultType) throws SQLException {
		AutoRebookingRule rule = super.findById(id, resultType);
		if (rule != null) {
			bookingRuleRepository.loadPurposes(List.of(rule.getBookingRule()));
		}
		return rule;
	}

	@Override
	public List<AutoRebookingRule> findAll(Query query, Dao criteria) throws SQLException {
		List<AutoRebookingRule> rules = super.findAll(query, criteria);
		bookingRuleRepository.loadPurposes(rules.stream().map(rule -> rule.getBookingRule()).toList());
		return rules;
	}

	@Override
	protected void loadRelations(List<AutoRebookingRule> rules, Query query, Dao criteria) throws SQLException {
		bookingRuleRepository.loadRelations(rules.stream().map(rule -> rule.getBookingRule()).toList(), null, null);
	}
}
