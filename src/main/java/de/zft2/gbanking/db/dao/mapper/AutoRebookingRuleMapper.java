package de.zft2.gbanking.db.dao.mapper;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import de.zft2.gbanking.db.StatementsConfig.ResultType;
import de.zft2.gbanking.db.dao.AutoRebookingRule;
import de.zft2.gbanking.util.TypeConverter;

public class AutoRebookingRuleMapper extends AbstractDaoMapper<AutoRebookingRule, Void> {

	private final BookingRuleMapper bookingRuleMapper = new BookingRuleMapper();

	public AutoRebookingRuleMapper() {
		super(() -> new AutoRebookingRule());
	}

	@Override
	public void setParamsFull(AutoRebookingRule rule, PreparedStatement statement) throws SQLException {
		statement.setInt(1, rule.getBookingRule().getId());
		statement.setInt(2, rule.getTargetAccountId());
		statement.setBoolean(3, rule.isActive());
		statement.setTimestamp(4, TypeConverter.toSqlTimestampNow());
		if (rule.getId() > 0) {
			statement.setInt(5, rule.getId());
		}
	}

	@Override
	public void mapDao(AutoRebookingRule rule, ResultType resultType, ResultSet rows) throws SQLException {
		rule.setBookingRule(bookingRuleMapper.mapJoined(rows, resultType));
		rule.setTargetAccountId(rows.getInt("targetAccount_id"));
		rule.setActive(rows.getBoolean("active"));
	}
}
