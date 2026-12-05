[SETTING_FIELD_LIST]
attribute, `value`, dataType, editable, visible, comment, updatedAt;

[SQL_SELECT_ALL_SETTINGS]
SELECT id, ${SETTING_FIELD_LIST} FROM setting;

[SQL_INSERT_SETTING]
INSERT INTO setting ( ${SETTING_FIELD_LIST}) 
VALUES (?, ?, ?, ?, ?, ?, ?);

[SQL_SELECT_ID_SETTING_BY_ID]
SELECT id FROM setting WHERE id = ?;

[SQL_UPDATE_SETTING]
UPDATE setting SET attribute = ?, `value` = ?, dataType = ?, editable = ?, visible = ?, comment = ?, updatedAt = ? 
WHERE id = ?;

[SQL_SELECT_SETTING_BY_ATTRIBUTE]
SELECT 1 FROM setting WHERE attribute = ?;

[SQL_UPSERT_HIDDEN_SETTING]
INSERT INTO setting (attribute, value, dataType, editable, visible, comment, updatedAt)
VALUES (?, ?, ?, 0, 0, ?, strftime('%Y-%m-%dT%H:%M:%f', 'now'))
ON CONFLICT(attribute) DO UPDATE SET
    value = excluded.value,
    dataType = excluded.dataType,
    editable = excluded.editable,
    visible = excluded.visible,
    comment = excluded.comment,
    updatedAt = excluded.updatedAt;
