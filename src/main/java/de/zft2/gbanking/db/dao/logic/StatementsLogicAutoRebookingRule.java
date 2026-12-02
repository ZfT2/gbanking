package de.zft2.gbanking.db.dao.logic;

import de.zft2.gbanking.db.dao.AutoRebookingRule;

public class StatementsLogicAutoRebookingRule extends StatementsLogicDefault<AutoRebookingRule> {

	@Override
	public AutoRebookingRule insertOrUpdateSingle(AutoRebookingRule rule) {
		insertOrUpdate(rule.getBookingRule());
		return super.insertOrUpdateSingle(rule);
	}
}
