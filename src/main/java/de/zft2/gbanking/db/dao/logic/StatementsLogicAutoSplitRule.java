package de.zft2.gbanking.db.dao.logic;

import java.sql.SQLException;
import java.sql.Types;
import java.util.stream.IntStream;

import de.zft2.gbanking.db.DaoSqlStatements;
import de.zft2.gbanking.db.dao.AutoSplitRule;
import de.zft2.gbanking.util.Amounts;
import de.zft2.gbanking.util.TypeConverter;

public class StatementsLogicAutoSplitRule extends StatementsLogicDefault<AutoSplitRule> {

	@Override
	public AutoSplitRule insertOrUpdateSingle(AutoSplitRule rule) {
		rule.getItems().forEach(item -> item.validateAmount());
		insertOrUpdate(rule.getBookingRule());
		super.insertOrUpdateSingle(rule);
		try {
			deleteDetailsById(DaoSqlStatements.dml("SQL_DELETE_RULEAUTOSPLIT_ITEMS"), rule);
			executeCachedBatchExactlyOnce(DaoSqlStatements.dml("SQL_INSERT_RULEAUTOSPLIT_ITEM"),
					IntStream.range(0, rule.getItems().size()).boxed().toList(), (index, statement) -> {
						AutoSplitRule.Item item = rule.getItems().get(index);
						statement.setInt(1, rule.getId());
						statement.setInt(2, index + 1);
						statement.setInt(3, item.amountType().getId());
						statement.setString(4, Amounts.decimalText(item.amountValue()));
						statement.setString(5, item.regexGroup());
						statement.setObject(6, item.categoryId(), Types.INTEGER);
						statement.setString(7, item.purpose());
						statement.setObject(8, item.targetAccountId(), Types.INTEGER);
						statement.setTimestamp(9, TypeConverter.toSqlTimestampNow());
					});
			return rule;
		} catch (SQLException exception) {
			throw databaseFailure("Error saving automatic split definitions for rule " + rule.getId(), exception);
		}
	}
}
