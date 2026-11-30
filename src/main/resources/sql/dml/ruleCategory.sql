[SQL_RULECATEGORY_COLUMNS]
cgr.id, cgr.ruleBooking_id, cgr.category_id, cgr.overwriteExistingCategories, cgr.updatedAt,
br.name, br.filterDateFrom, br.filterDateTo, br.filterAmountFrom, br.filterAmountTo,
br.filterRecipientName, br.filterRecipientIban, br.filterRecipientAccountNumber,
br.filterRecipientIsRegex, br.filterPurposeIsRegex, br.joinType, br.joinTypePurpose,
br.updatedAt AS ruleBookingUpdatedAt, cg.name AS categoryName, cg.fullName

[SQL_RULECATEGORY_FROM]
FROM ruleCategory cgr
JOIN ruleBooking br ON br.id = cgr.ruleBooking_id
JOIN categoryFull cg ON cg.id = cgr.category_id

[SQL_SELECT_ALL_RULECATEGORYS_FULL]
SELECT ${SQL_RULECATEGORY_COLUMNS} ${SQL_RULECATEGORY_FROM};

[SQL_SELECT_RULECATEGORY_FULL_BY_ID]
SELECT ${SQL_RULECATEGORY_COLUMNS} ${SQL_RULECATEGORY_FROM} WHERE cgr.id = ?;

[SQL_SELECT_ID_RULECATEGORY]
SELECT id FROM ruleCategory WHERE id = ?;

[SQL_INSERT_RULECATEGORY]
INSERT INTO ruleCategory (ruleBooking_id, category_id, overwriteExistingCategories, updatedAt)
VALUES (?, ?, ?, ?);

[SQL_UPDATE_RULECATEGORY]
UPDATE ruleCategory
SET ruleBooking_id = ?, category_id = ?, overwriteExistingCategories = ?, updatedAt = ?
WHERE id = ?;
