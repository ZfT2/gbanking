package de.zft2.gbanking.db.dao.mapper;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import de.zft2.gbanking.db.StatementsConfig.ResultType;
import de.zft2.gbanking.db.dao.BookingRule;
import de.zft2.gbanking.db.dao.BookingRule.JoinType;
import de.zft2.gbanking.util.Amounts;
import de.zft2.gbanking.util.TypeConverter;

public class BookingRuleMapper extends AbstractDaoMapper<BookingRule, Void> {

	public BookingRuleMapper() {
		super(() -> new BookingRule());
	}

	@Override
	public void setParamsFull(BookingRule bookingRule, PreparedStatement ps) throws SQLException {
		int index = 1;

		ps.setString(index++, bookingRule.getName());
		ps.setDate(index++, TypeConverter.toSqlDate(bookingRule.getFilterDateFrom()));
		ps.setDate(index++, TypeConverter.toSqlDate(bookingRule.getFilterDateTo()));
		ps.setString(index++, Amounts.decimalText(bookingRule.getFilterAmountFrom()));
		ps.setString(index++, Amounts.decimalText(bookingRule.getFilterAmountTo()));
		ps.setString(index++, bookingRule.getFilterRecipientName());
		ps.setString(index++, bookingRule.getFilterRecipientIban());
		ps.setString(index++, bookingRule.getFilterRecipientAccountNumber());
		ps.setBoolean(index++, bookingRule.isFilterRecipientIsRegex());
		ps.setBoolean(index++, bookingRule.isFilterPurposeIsRegex());
		ps.setInt(index++, bookingRule.getJoinType().getDbStateId());
		ps.setInt(index++, bookingRule.getJoinTypePurpose().getDbStateId());
		ps.setTimestamp(index++, TypeConverter.toSqlTimestampNow());
		if (bookingRule.getId() > 0) {
			ps.setInt(index, bookingRule.getId());
		}
	}

	@Override
	public void mapDao(BookingRule bookingRule, ResultType resultType, ResultSet rs) throws SQLException {
		bookingRule.setName(rs.getString("name"));
		bookingRule.setFilterDateFrom(TypeConverter.toLocalDateFromSqlDate(rs.getDate("filterDateFrom")));
		bookingRule.setFilterDateTo(TypeConverter.toLocalDateFromSqlDate(rs.getDate("filterDateTo")));
		bookingRule.setFilterAmountFrom(rs.getBigDecimal("filterAmountFrom"));
		bookingRule.setFilterAmountTo(rs.getBigDecimal("filterAmountTo"));
		bookingRule.setFilterRecipientName(rs.getString("filterRecipientName"));
		bookingRule.setFilterRecipientIban(rs.getString("filterRecipientIban"));
		bookingRule.setFilterRecipientAccountNumber(rs.getString("filterRecipientAccountNumber"));
		bookingRule.setFilterRecipientIsRegex(rs.getBoolean("filterRecipientIsRegex"));
		bookingRule.setFilterPurposeIsRegex(rs.getBoolean("filterPurposeIsRegex"));
		bookingRule.setJoinType(JoinType.forInt(rs.getInt("joinType")));
		bookingRule.setJoinTypePurpose(JoinType.forInt(rs.getInt("joinTypePurpose")));
	}

	public BookingRule mapJoined(ResultSet rows, ResultType resultType) throws SQLException {
		BookingRule rule = new BookingRule();
		rule.setId(rows.getInt("ruleBooking_id"));
		rule.setUpdatedAt(TypeConverter.toLocalDateFromSqlDate(rows.getDate("ruleBookingUpdatedAt")));
		mapDao(rule, resultType, rows);
		return rule;
	}
}
