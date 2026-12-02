[SQL_RULEBOOKING_FILTER_COLUMNS]
br.name, br.filterDateFrom, br.filterDateTo, br.filterAmountFrom, br.filterAmountTo,
br.filterRecipientName, br.filterRecipientIban, br.filterRecipientAccountNumber,
br.filterRecipientIsRegex, br.filterPurposeIsRegex, br.joinType, br.joinTypePurpose,
br.updatedAt AS ruleBookingUpdatedAt

[SQL_SELECT_ALL_RULEBOOKINGS]
SELECT * FROM ruleBooking;

[SQL_SELECT_ID_RULEBOOKING]
SELECT id FROM ruleBooking WHERE id = ?;

[SQL_SELECT_RULEBOOKING_BY_PRIMARY_ID]
SELECT * FROM ruleBooking WHERE id = ?;

[SQL_DELETE_RULEBOOKING_BY_PRIMARY_ID]
DELETE FROM ruleBooking WHERE id = ?;

[SQL_INSERT_RULEBOOKING]
INSERT INTO ruleBooking (name, filterDateFrom, filterDateTo, filterAmountFrom, filterAmountTo, filterRecipientName, filterRecipientIban, filterRecipientAccountNumber, filterRecipientIsRegex, filterPurposeIsRegex, joinType, joinTypePurpose, updatedAt)
VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);

[SQL_UPDATE_RULEBOOKING]
UPDATE ruleBooking
SET name = ?, filterDateFrom = ?, filterDateTo = ?, filterAmountFrom = ?, filterAmountTo = ?, filterRecipientName = ?, filterRecipientIban = ?, filterRecipientAccountNumber = ?, filterRecipientIsRegex = ?, filterPurposeIsRegex = ?, joinType = ?, joinTypePurpose = ?, updatedAt = ?
WHERE id = ?;

[SQL_INSERT_RULEBOOKING_ADDITIONAL_PURPOSE]
INSERT INTO ruleBookingAdditionalPurpose (ruleBooking_id, filterPurpose, updatedAt) VALUES (?, ?, ?);

[SQL_DELETE_RULEBOOKING_ADDITIONAL_PURPOSE]
DELETE FROM ruleBookingAdditionalPurpose WHERE ruleBooking_id = ?;

[SQL_SELECT_PURPOSES_BY_RULEBOOKING_IDS]
SELECT ruleBooking_id, filterPurpose
FROM ruleBookingAdditionalPurpose
WHERE ruleBooking_id IN (%s)
ORDER BY ruleBooking_id, id;

[SQL_INSERT_RULEBOOKING_BANKACCOUNT]
INSERT OR IGNORE INTO ruleBooking_bankAccount (ruleBooking_id, account_id, updatedAt) VALUES (?, ?, ?);

[SQL_SELECT_ALL_BANKACCOUNTS_WITH_RULEBOOKING]
SELECT brba.ruleBooking_id AS relationParentId, ba.*
FROM ruleBooking_bankAccount brba
JOIN bankAccount ba ON ba.id = brba.account_id
ORDER BY brba.ruleBooking_id, ba.id;

[SQL_SELECT_BANKACCOUNTS_BY_RULEBOOKING_IDS]
SELECT brba.ruleBooking_id AS relationParentId, ba.*
FROM ruleBooking_bankAccount brba
JOIN bankAccount ba ON ba.id = brba.account_id
WHERE brba.ruleBooking_id IN (%s)
ORDER BY brba.ruleBooking_id, ba.id;

[SQL_DELETE_RULEBOOKING_BANKACCOUNT]
DELETE FROM ruleBooking_bankAccount WHERE ruleBooking_id = ?;
