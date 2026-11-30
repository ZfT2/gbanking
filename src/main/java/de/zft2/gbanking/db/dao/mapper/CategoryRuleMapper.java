package de.zft2.gbanking.db.dao.mapper;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import de.zft2.gbanking.db.StatementsConfig.ResultType;
import de.zft2.gbanking.db.dao.BookingRule;
import de.zft2.gbanking.db.dao.Category;
import de.zft2.gbanking.db.dao.CategoryRule;
import de.zft2.gbanking.util.TypeConverter;

public class CategoryRuleMapper extends AbstractDaoMapper<CategoryRule, Void> {

	private final BookingRuleMapper bookingRuleMapper = new BookingRuleMapper();

	public CategoryRuleMapper() {
		super(CategoryRule::new);
	}

	@Override
	public void setParamsFull(CategoryRule rule, PreparedStatement ps) throws SQLException {
		ps.setInt(1, rule.getBookingRule().getId());
		ps.setInt(2, rule.getCategory().getId());
		ps.setBoolean(3, rule.isOverwriteExistingCategories());
		ps.setTimestamp(4, TypeConverter.toSqlTimestampNow());
		if (rule.getId() > 0) {
			ps.setInt(5, rule.getId());
		}
	}

	@Override
	public void mapDao(CategoryRule rule, ResultType resultType, ResultSet rs) throws SQLException {
		BookingRule bookingRule = new BookingRule();
		bookingRule.setId(rs.getInt("ruleBooking_id"));
		bookingRule.setUpdatedAt(TypeConverter.toLocalDateFromSqlDate(rs.getDate("ruleBookingUpdatedAt")));
		bookingRuleMapper.mapDao(bookingRule, resultType, rs);
		rule.setBookingRule(bookingRule);
		Category category = new Category(rs.getInt("category_id"), rs.getString("fullName"));
		category.setName(rs.getString("categoryName"));
		rule.setCategory(category);
		rule.setOverwriteExistingCategories(rs.getBoolean("overwriteExistingCategories"));
	}
}
