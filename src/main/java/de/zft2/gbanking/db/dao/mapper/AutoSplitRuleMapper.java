package de.zft2.gbanking.db.dao.mapper;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import de.zft2.gbanking.db.StatementsConfig.ResultType;
import de.zft2.gbanking.db.dao.AutoSplitRule;
import de.zft2.gbanking.util.TypeConverter;

public class AutoSplitRuleMapper extends AbstractDaoMapper<AutoSplitRule, Void> {

	private final BookingRuleMapper bookingRuleMapper = new BookingRuleMapper();

	public AutoSplitRuleMapper() {
		super(() -> new AutoSplitRule());
	}

	@Override
	public void setParamsFull(AutoSplitRule rule, PreparedStatement statement) throws SQLException {
		statement.setInt(1, rule.getBookingRule().getId());
		statement.setBoolean(2, rule.isActive());
		statement.setTimestamp(3, TypeConverter.toSqlTimestampNow());
		if (rule.getId() > 0) {
			statement.setInt(4, rule.getId());
		}
	}

	@Override
	public void mapDao(AutoSplitRule rule, ResultType resultType, ResultSet rows) throws SQLException {
		rule.setBookingRule(bookingRuleMapper.mapJoined(rows, resultType));
		rule.setActive(rows.getBoolean("active"));
	}
}
