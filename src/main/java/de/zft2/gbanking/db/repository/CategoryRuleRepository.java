package de.zft2.gbanking.db.repository;

import java.sql.SQLException;
import java.util.List;

import de.zft2.gbanking.db.DaoSqlStatements;
import de.zft2.gbanking.db.DbSession;
import de.zft2.gbanking.db.StatementsConfig.ResultType;
import de.zft2.gbanking.db.dao.CategoryRule;
import de.zft2.gbanking.db.dao.Dao;

public final class CategoryRuleRepository extends JdbcDaoRepository<CategoryRule> {

	private final BookingRuleRepository bookingRuleRepository;

	public CategoryRuleRepository(DbSession session, BankAccountRepository bankAccountRepository) {
		super(CategoryRule.class, session);
		bookingRuleRepository = new BookingRuleRepository(session, bankAccountRepository);
	}

	@Override
	public CategoryRule findById(int id, ResultType resultType) throws SQLException {
		CategoryRule rule = super.findById(id, resultType);
		if (rule != null) {
			bookingRuleRepository.loadPurposes(List.of(rule.getBookingRule()));
		}
		return rule;
	}

	@Override
	public List<CategoryRule> findAll(Query query, Dao criteria) throws SQLException {
		List<CategoryRule> rules = super.findAll(query, criteria);
		bookingRuleRepository.loadPurposes(rules.stream().map(rule -> rule.getBookingRule()).toList());
		return rules;
	}

	@Override
	protected String selectByIdSql(ResultType resultType) {
		return DaoSqlStatements.SQL_SELECT_RULECATEGORY_FULL_BY_ID;
	}

	@Override
	protected void loadRelations(List<CategoryRule> rules, Query query, Dao criteria) throws SQLException {
		bookingRuleRepository.loadRelations(rules.stream().map(rule -> rule.getBookingRule()).toList(), null, null);
	}
}
