package de.zft2.gbanking.db.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import de.zft2.gbanking.db.DaoSqlStatements;
import de.zft2.gbanking.db.DbSession;
import de.zft2.gbanking.db.JdbcOperations;
import de.zft2.gbanking.db.StatementsConfig;
import de.zft2.gbanking.db.StatementsConfig.ResultType;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.BookingRule;
import de.zft2.gbanking.db.dao.Dao;
import de.zft2.gbanking.db.dao.mapper.AbstractDaoMapper;

public final class BookingRuleRepository extends JdbcDaoRepository<BookingRule> {

	private static final String RELATION_PARENT_ID = "relationParentId";
	private final BankAccountRepository bankAccountRepository;

	public BookingRuleRepository(DbSession session, BankAccountRepository bankAccountRepository) {
		super(BookingRule.class, session);
		this.bankAccountRepository = bankAccountRepository;
	}

	@Override
	public BookingRule findById(int id, ResultType resultType) throws SQLException {
		BookingRule rule = super.findById(id, resultType);
		if (rule != null) {
			loadPurposes(List.of(rule));
		}
		return rule;
	}

	@Override
	public List<BookingRule> findAll(Query query, Dao criteria) throws SQLException {
		List<BookingRule> rules = super.findAll(query, criteria);
		loadPurposes(rules);
		return rules;
	}

	void loadPurposes(List<BookingRule> rules) throws SQLException {
		Map<Integer, List<String>> purposesByRule = new HashMap<>(rules.size());
		for (BookingRule rule : rules) {
			purposesByRule.put(rule.getId(), new ArrayList<>());
		}
		consumeByIds(DaoSqlStatements.SQL_SELECT_PURPOSES_BY_RULEBOOKING_IDS, purposesByRule.keySet(), resultSet -> {
			while (resultSet.next()) {
				purposesByRule.get(resultSet.getInt("ruleBooking_id")).add(resultSet.getString("filterPurpose"));
			}
			return null;
		});
		for (BookingRule rule : rules) {
			rule.setFilterPurposes(purposesByRule.get(rule.getId()));
		}
	}

	@Override
	protected void loadRelations(List<BookingRule> bookingRules, Query query, Dao criteria) throws SQLException {
		Map<Integer, BookingRule> ruleById = new HashMap<>(bookingRules.size());
		for (BookingRule bookingRule : bookingRules) {
			bookingRule.setBankAccountList(new ArrayList<>());
			ruleById.put(bookingRule.getId(), bookingRule);
		}
		String sql = isCompleteResult(query, criteria)
				? DaoSqlStatements.SQL_SELECT_ALL_BANKACCOUNTS_WITH_RULEBOOKING
				: DaoSqlStatements.SQL_SELECT_BANKACCOUNTS_BY_RULEBOOKING_IDS;
		AbstractDaoMapper<BankAccount, ?> mapper = StatementsConfig.getMapperForDaoType(BankAccount.class);
		Map<Integer, BankAccount> accountById = new HashMap<>();
		JdbcOperations.ResultExtractor<Void> extractor = resultSet -> {
			mapBankAccounts(resultSet, ruleById, accountById, mapper);
			return null;
		};
		if (isCompleteResult(query, criteria)) {
			jdbc().query(sql, null, extractor);
		} else {
			consumeByIds(sql, ruleById.keySet(), extractor);
		}
		bankAccountRepository.loadFullRelations(new ArrayList<>(accountById.values()), false);
	}

	private static void mapBankAccounts(ResultSet resultSet, Map<Integer, BookingRule> ruleById,
			Map<Integer, BankAccount> accountById, AbstractDaoMapper<BankAccount, ?> mapper) throws SQLException {
		while (resultSet.next()) {
			BookingRule bookingRule = ruleById.get(resultSet.getInt(RELATION_PARENT_ID));
			if (bookingRule != null) {
				int accountId = resultSet.getInt("id");
				if (!accountById.containsKey(accountId)) {
					// Mapping can throw SQLException, so it cannot be used in computeIfAbsent.
					accountById.put(accountId, mapper.map(resultSet, ResultType.WITHOUT_RELATIONS));
				}
				bookingRule.getBankAccountList().add(accountById.get(accountId));
			}
		}
	}

}
