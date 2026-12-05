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
		Amounts.requireOrdered(bookingRule.getFilterAmountFrom(), bookingRule.getFilterAmountTo());
		int index = 1;

		ps.setString(index++, bookingRule.getName());
		ps.setString(index++, TypeConverter.toDateString(bookingRule.getFilterDateFrom()));
		ps.setString(index++, TypeConverter.toDateString(bookingRule.getFilterDateTo()));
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
		bookingRule.setFilterDateFrom(TypeConverter.toDate(rs.getString("filterDateFrom")));
		bookingRule.setFilterDateTo(TypeConverter.toDate(rs.getString("filterDateTo")));
		bookingRule.setFilterAmountFrom(Amounts.parseDecimal(rs.getString("filterAmountFrom"), "filterAmountFrom"));
		bookingRule.setFilterAmountTo(Amounts.parseDecimal(rs.getString("filterAmountTo"), "filterAmountTo"));
		Amounts.requireOrdered(bookingRule.getFilterAmountFrom(), bookingRule.getFilterAmountTo());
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
		rule.setUpdatedAt(TypeConverter.toTimestampDate(rows.getString("ruleBookingUpdatedAt")));
		mapDao(rule, resultType, rows);
		return rule;
	}
}
