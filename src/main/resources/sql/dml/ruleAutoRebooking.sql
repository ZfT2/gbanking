[SQL_SELECT_ALL_RULEAUTOREBOOKINGS]
SELECT ar.id, ar.ruleBooking_id, ar.targetAccount_id, ar.active, ar.updatedAt,
${SQL_RULEBOOKING_FILTER_COLUMNS}
FROM ruleAutoRebooking ar JOIN ruleBooking br ON br.id = ar.ruleBooking_id;

[SQL_SELECT_RULEAUTOREBOOKING_BY_PRIMARY_ID]
SELECT ar.id, ar.ruleBooking_id, ar.targetAccount_id, ar.active, ar.updatedAt,
${SQL_RULEBOOKING_FILTER_COLUMNS}
FROM ruleAutoRebooking ar JOIN ruleBooking br ON br.id = ar.ruleBooking_id
WHERE ar.id = ?;

[SQL_SELECT_ID_RULEAUTOREBOOKING]
SELECT id FROM ruleAutoRebooking WHERE id = ?;

[SQL_INSERT_RULEAUTOREBOOKING]
INSERT INTO ruleAutoRebooking (ruleBooking_id, targetAccount_id, active, updatedAt)
VALUES (?, ?, ?, ?);

[SQL_UPDATE_RULEAUTOREBOOKING]
UPDATE ruleAutoRebooking
SET ruleBooking_id = ?, targetAccount_id = ?, active = ?, updatedAt = ?
WHERE id = ?;

[SQL_DELETE_RULEAUTOREBOOKING_BY_PRIMARY_ID]
DELETE FROM ruleAutoRebooking WHERE id = ?;
