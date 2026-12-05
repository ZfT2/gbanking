[SQL_SETUP_DROP_VIEW_BPD]
DROP VIEW IF EXISTS bpd;

[SQL_SETUP_DROP_VIEW_UPD]
DROP VIEW IF EXISTS upd;

[SQL_SETUP_DROP_PARAMETERDATA]
DROP TABLE IF EXISTS parameterData;

[SQL_SETUP_DROP_BANKACCESS_PARAMETERDATA]
DROP TABLE IF EXISTS bankAccess_parameterData;

[SQL_SETUP_VIEW_BPD]
CREATE VIEW bpd AS ${SQL_SELECT_PD} 1;

[SQL_SETUP_VIEW_UPD]
CREATE VIEW upd AS ${SQL_SELECT_PD} 2;

[SQL_SETUP_CREATE_PARAMETERDATA]
CREATE TABLE parameterData (
  id INTEGER PRIMARY KEY,
  pdKey TEXT NOT NULL,
  pdType INTEGER NOT NULL,
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  UNIQUE (pdType, pdKey),
  CHECK (TRIM(pdKey) <> ''),
  CHECK (pdType BETWEEN 1 AND 2));

[SQL_SETUP_CREATE_BANKACCESS_PARAMETERDATA]
CREATE TABLE bankAccess_parameterData (
  id INTEGER PRIMARY KEY,
  bankAccess_id INTEGER NOT NULL,
  parameterData_id INTEGER NOT NULL,
  pdValue TEXT,
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  FOREIGN KEY(bankAccess_id) REFERENCES bankAccess(id) ON DELETE CASCADE,
  FOREIGN KEY(parameterData_id) REFERENCES parameterData(id) ON DELETE CASCADE,
  UNIQUE (bankAccess_id, parameterData_id));

[SQL_SETUP_CREATE_INDEX_BANKACCESS_PARAMETERDATA_PARAMETER]
CREATE INDEX IF NOT EXISTS idx_bankaccess_parameterdata_parameter
ON bankAccess_parameterData (parameterData_id, bankAccess_id);

[SQL_SETUP_CREATE_TRIGGER_BANKACCESS_PARAMETERDATA_DELETE_UNUSED]
CREATE TRIGGER IF NOT EXISTS delete_unused_parameterdata_after_bankaccess_parameterdata_delete
AFTER DELETE ON bankAccess_parameterData
BEGIN
  DELETE FROM parameterData
  WHERE id = OLD.parameterData_id
    AND NOT EXISTS (
      SELECT 1
      FROM bankAccess_parameterData
      WHERE parameterData_id = OLD.parameterData_id);
END;
