package de.zft2.gbanking.db.dao.logic;

import de.zft2.gbanking.db.dao.CategoryRule;

public class StatementsLogicCategoryRule extends StatementsLogicDefault<CategoryRule> {

	@Override
	public CategoryRule insertOrUpdateSingle(CategoryRule rule) {
		new StatementsLogicBookingRule().applyGeneratedNameIfBlank(rule.getBookingRule(),
				rule.getCategory() != null ? "Kat. " + rule.getCategory().getFullName() : null);
		insertOrUpdate(rule.getBookingRule());
		return super.insertOrUpdateSingle(rule);
	}
}
