[SQL_SETUP_DROP_MONEYTRANSFER]
DROP TABLE IF EXISTS moneytransfer;

;

[SQL_SETUP_DROP_MONEYTRANSFER_PROTOCOL]
DROP TABLE IF EXISTS moneytransferProtocol;

;

[SQL_SETUP_CREATE_MONEYTRANSFER]
CREATE TABLE moneytransfer (
  id INTEGER PRIMARY KEY,
  account_id INTEGER NOT NULL,
  moneytransferType INTEGER NOT NULL,
  recipient_id INTEGER,
  purpose TEXT,
  purposeCode TEXT,
  endToEndId TEXT,
  amountMinor INTEGER NOT NULL CHECK (typeof(amountMinor) = 'integer'),
  executionDate TEXT CHECK (executionDate IS date(executionDate, '+0 days')),
  moneytransferStatus INTEGER NOT NULL,
  historyorder_id INTEGER,
  createdAt TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now', 'localtime')) CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  FOREIGN KEY(account_id) REFERENCES bankAccount(id) ON DELETE CASCADE,
  FOREIGN KEY(recipient_id) REFERENCES recipient(id),
  FOREIGN KEY(historyorder_id) REFERENCES moneytransfer(id),
  CHECK (moneytransferType > 0),
  CHECK (moneytransferStatus > 0),
  CHECK (amountMinor > 0),
  CHECK (moneytransferType NOT IN (3, 4) OR executionDate IS NOT NULL));

;

[SQL_SETUP_CREATE_INDEX_MONEYTRANSFER_ACCOUNT_STATUS]
CREATE INDEX IF NOT EXISTS idx_moneytransfer_account_status ON moneytransfer (account_id, moneytransferStatus);
;

[SQL_SETUP_CREATE_INDEX_MONEYTRANSFER_RECIPIENT_USAGE]
CREATE INDEX IF NOT EXISTS idx_moneytransfer_recipient_usage
ON moneytransfer (recipient_id, COALESCE(executionDate, updatedAt) DESC);
;

[SQL_SETUP_CREATE_INDEX_MONEYTRANSFER_HISTORY]
CREATE INDEX IF NOT EXISTS idx_moneytransfer_history ON moneytransfer (historyorder_id);

;

[SQL_SETUP_CREATE_MONEYTRANSFER_FOREIGN]
CREATE TABLE moneytransferForeign (
  id INTEGER PRIMARY KEY,
  moneytransfer_id INTEGER NOT NULL UNIQUE,
  currency INTEGER NOT NULL,
  recipientCountry TEXT,
  recipientAccountNumber TEXT,
  recipientBankCode TEXT,
  recipientSubAccount TEXT,
  recipientAddressLine1 TEXT,
  recipientAddressLine2 TEXT,
  recipientBankCountry TEXT,
  recipientBankAddressLine1 TEXT,
  recipientBankAddressLine2 TEXT,
  chargeBearer INTEGER,
  regulatoryReporting TEXT,
  endToEndReference TEXT,
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  FOREIGN KEY(moneytransfer_id) REFERENCES moneytransfer(id) ON DELETE CASCADE,
  CHECK (currency > 0),
  CHECK (chargeBearer > 0));

;

[SQL_SETUP_CREATE_MONEYTRANSFER_PROTOCOL]
CREATE TABLE moneytransferProtocol (
  id INTEGER PRIMARY KEY,
  moneytransfer_id INTEGER NOT NULL,
  moneytransferStatus INTEGER NOT NULL,
  timeStart TEXT NOT NULL CHECK (timeStart IS strftime('%Y-%m-%dT%H:%M:%f', timeStart, '+0 days')),
  timeFinish TEXT CHECK (timeFinish IS strftime('%Y-%m-%dT%H:%M:%f', timeFinish, '+0 days')),
  bankOrderId TEXT,
  hbciJobId TEXT,
  sepaOrderStatus INTEGER,
  sepaCancellationCode INTEGER,
  resultStatus INTEGER NOT NULL DEFAULT 13,
  pinOk INTEGER NOT NULL DEFAULT 0,
  scaRequired INTEGER NOT NULL DEFAULT 0,
  vopRequired INTEGER NOT NULL DEFAULT 0,
  vopResult INTEGER,
  recipientNameCorrected INTEGER NOT NULL DEFAULT 0,
  protocolText TEXT,
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  FOREIGN KEY(moneytransfer_id) REFERENCES moneytransfer(id) ON DELETE CASCADE,
  CHECK (moneytransferStatus > 0),
  CHECK (length(trim(bankOrderId)) > 0),
  CHECK (length(trim(hbciJobId)) > 0),
  CHECK (sepaOrderStatus > 0),
  CHECK (sepaCancellationCode > 0),
  CHECK (resultStatus > 0),
  CHECK (pinOk IN (0, 1)),
  CHECK (scaRequired IN (0, 1)),
  CHECK (vopRequired IN (0, 1)),
  CHECK (vopResult > 0),
  CHECK (recipientNameCorrected IN (0, 1)));
;

[SQL_SETUP_CREATE_MONEYTRANSFER_STANDINGORDER]
CREATE TABLE moneytransferStandingorder (
  id INTEGER PRIMARY KEY,
  moneytransfer_id INTEGER NOT NULL UNIQUE,
  executionDay INTEGER NOT NULL,
  standingorderMode INTEGER NOT NULL,
  executionDateNext TEXT CHECK (executionDateNext IS date(executionDateNext, '+0 days')),
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  FOREIGN KEY(moneytransfer_id) REFERENCES moneytransfer(id) ON DELETE CASCADE,
  CHECK (executionDay BETWEEN 1 AND 31),
  CHECK (standingorderMode > 0));
;

[SQL_SETUP_CREATE_INDEX_MONEYTRANSFER_PROTOCOL_TRANSFER]
CREATE INDEX IF NOT EXISTS idx_moneytransferprotocol_transfer
ON moneytransferProtocol (moneytransfer_id, timeStart DESC, id DESC);
;

[SQL_SETUP_CREATE_TRIGGER_MONEYTRANSFER_BLOCK_UPDATE]
CREATE TRIGGER IF NOT EXISTS block_update_moneytransfer
BEFORE UPDATE ON moneytransfer
WHEN OLD.moneytransferStatus IN (2, 6, 7, 8, 9)
BEGIN
  SELECT RAISE(FAIL, "updates on archived moneytransfer datasets are not allowed");
END;

[SQL_SETUP_CREATE_TRIGGER_MONEYTRANSFER_BLOCK_DELETE]
CREATE TRIGGER IF NOT EXISTS block_delete_moneytransfer
BEFORE DELETE ON moneytransfer
WHEN OLD.moneytransferStatus IN (2, 6, 8, 9)
BEGIN
  SELECT RAISE(FAIL, "deletes on archived moneytransfer datasets are not allowed");
END;

[SQL_SETUP_CREATE_TRIGGER_MONEYTRANSFER_STANDINGORDER_INSERT]
CREATE TRIGGER IF NOT EXISTS validate_moneytransferstandingorder_insert
BEFORE INSERT ON moneytransferStandingorder
WHEN NOT EXISTS (
  SELECT 1 FROM moneytransfer
  WHERE id = NEW.moneytransfer_id AND moneytransferType = 4)
BEGIN
  SELECT RAISE(FAIL, "moneytransferStandingorder rows require a STANDING_ORDER parent");
END;

[SQL_SETUP_CREATE_TRIGGER_MONEYTRANSFER_STANDINGORDER_UPDATE]
CREATE TRIGGER IF NOT EXISTS validate_moneytransferstandingorder_update
BEFORE UPDATE ON moneytransferStandingorder
WHEN NOT EXISTS (
  SELECT 1 FROM moneytransfer
  WHERE id = NEW.moneytransfer_id AND moneytransferType = 4)
    OR EXISTS (
      SELECT 1 FROM moneytransfer
      WHERE id = OLD.moneytransfer_id AND moneytransferStatus IN (2, 6, 7, 8, 9))
BEGIN
  SELECT RAISE(FAIL, "invalid or archived standing order details must not be changed");
END;

[SQL_SETUP_CREATE_TRIGGER_MONEYTRANSFER_STANDINGORDER_DELETE]
CREATE TRIGGER IF NOT EXISTS block_delete_moneytransferstandingorder
BEFORE DELETE ON moneytransferStandingorder
WHEN EXISTS (
  SELECT 1 FROM moneytransfer
  WHERE id = OLD.moneytransfer_id AND moneytransferStatus IN (2, 6, 8, 9))
BEGIN
  SELECT RAISE(FAIL, "archived standing order details must not be deleted");
END;

[SQL_SETUP_CREATE_TRIGGER_MONEYTRANSFER_STANDINGORDER_PARENT_UPDATE]
CREATE TRIGGER IF NOT EXISTS validate_moneytransfer_standingorder_parent_update
BEFORE UPDATE OF moneytransferType ON moneytransfer
WHEN NEW.moneytransferType <> 4
    AND EXISTS (
      SELECT 1 FROM moneytransferStandingorder WHERE moneytransfer_id = OLD.id)
BEGIN
  SELECT RAISE(FAIL, "STANDING_ORDER details must be removed before changing the moneytransfer type");
END;

[SQL_SETUP_CREATE_TRIGGER_MONEYTRANSFER_FOREIGN_INSERT]
CREATE TRIGGER IF NOT EXISTS validate_moneytransferforeign_insert
BEFORE INSERT ON moneytransferForeign
WHEN NOT EXISTS (
  SELECT 1
  FROM moneytransfer
  WHERE id = NEW.moneytransfer_id
    AND moneytransferType = 5)
BEGIN
  SELECT RAISE(FAIL, "moneytransferForeign rows require a FOREIGN_TRANSFER parent");
END;

[SQL_SETUP_CREATE_TRIGGER_MONEYTRANSFER_FOREIGN_UPDATE]
CREATE TRIGGER IF NOT EXISTS validate_moneytransferforeign_update
BEFORE UPDATE ON moneytransferForeign
WHEN NOT EXISTS (
  SELECT 1
  FROM moneytransfer
  WHERE id = NEW.moneytransfer_id
    AND moneytransferType = 5)
BEGIN
  SELECT RAISE(FAIL, "moneytransferForeign rows require a FOREIGN_TRANSFER parent");
END;

[SQL_SETUP_CREATE_TRIGGER_MONEYTRANSFER_FOREIGN_PARENT_UPDATE]
CREATE TRIGGER IF NOT EXISTS validate_moneytransfer_foreign_parent_update
BEFORE UPDATE OF moneytransferType ON moneytransfer
WHEN NEW.moneytransferType <> 5
    AND EXISTS (
      SELECT 1
      FROM moneytransferForeign
      WHERE moneytransfer_id = OLD.id)
BEGIN
  SELECT RAISE(FAIL, "FOREIGN_TRANSFER details must be removed before changing the moneytransfer type");
END;
