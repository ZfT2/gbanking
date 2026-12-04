[SQL_SELECT_RULEAUTOSPLIT_BASE]
SELECT ar.id, ar.ruleBooking_id, ar.active, ar.updatedAt,
${SQL_RULEBOOKING_FILTER_COLUMNS}
FROM ruleAutoSplit ar JOIN ruleBooking br ON br.id = ar.ruleBooking_id

[SQL_SELECT_ALL_RULEAUTOSPLITS]
${SQL_SELECT_RULEAUTOSPLIT_BASE};

[SQL_SELECT_RULEAUTOSPLIT_BY_PRIMARY_ID]
${SQL_SELECT_RULEAUTOSPLIT_BASE} WHERE ar.id = ?;

[SQL_SELECT_RULEAUTOSPLITS_BY_TARGET_ACCOUNT]
${SQL_SELECT_RULEAUTOSPLIT_BASE}
WHERE ar.id IN (SELECT ruleAutoSplit_id FROM ruleAutoSplitItem WHERE targetAccount_id = ?) ORDER BY ar.id;

[SQL_SELECT_ID_RULEAUTOSPLIT]
SELECT id FROM ruleAutoSplit WHERE id = ?;

[SQL_INSERT_RULEAUTOSPLIT]
INSERT INTO ruleAutoSplit (ruleBooking_id, active, updatedAt) VALUES (?, ?, ?);

[SQL_UPDATE_RULEAUTOSPLIT]
UPDATE ruleAutoSplit SET ruleBooking_id = ?, active = ?, updatedAt = ? WHERE id = ?;

[SQL_DELETE_RULEAUTOSPLIT_BY_PRIMARY_ID]
DELETE FROM ruleAutoSplit WHERE id = ?;

[SQL_DELETE_RULEAUTOSPLIT_ITEMS]
DELETE FROM ruleAutoSplitItem WHERE ruleAutoSplit_id = ?;

[SQL_INSERT_RULEAUTOSPLIT_ITEM]
INSERT INTO ruleAutoSplitItem (ruleAutoSplit_id, position, amountType, amountValue, regexGroup, category_id, purpose, targetAccount_id, updatedAt)
VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?);

[SQL_SELECT_RULEAUTOSPLIT_ITEMS]
SELECT * FROM ruleAutoSplitItem WHERE ruleAutoSplit_id IN (%s) ORDER BY ruleAutoSplit_id, position;
