[SQL_SETUP_CREATE_BANKACCESS]
CREATE TABLE bankAccess (
  id INTEGER PRIMARY KEY,
  bankName TEXT NOT NULL,
  active REAL NOT NULL,
  accessType INTEGER NOT NULL DEFAULT 1,
  updatedAt TEXT NOT NULL,
  CHECK (accessType BETWEEN 1 AND 3),
  CHECK (active IN (0, 1)));
;

[SQL_SETUP_CREATE_BANKACCESS_FINTS]
CREATE TABLE bankAccessFints (
  bankAccess_id INTEGER PRIMARY KEY,
  country TEXT NOT NULL,
  blz TEXT NOT NULL,
  hbciURL TEXT,
  port INTEGER,
  userId TEXT NOT NULL,
  customerId TEXT,
  sysId TEXT,
  tanProcedure INTEGER NOT NULL,
  hbciVersion TEXT,
  bpdVersion TEXT NOT NULL,
  updVersion TEXT NOT NULL,
  hbciFilterType INTEGER,
  FOREIGN KEY(bankAccess_id) REFERENCES bankAccess(id) ON DELETE CASCADE,
  CHECK (tanProcedure BETWEEN 2 AND 20),
  CHECK (hbciFilterType BETWEEN 1 AND 2));
;

[SQL_SETUP_CREATE_BANKACCESS_TAN_MECHANISM]
CREATE TABLE bankAccessTanMechanism (
  bankAccess_id INTEGER NOT NULL,
  mechanismCode TEXT NOT NULL,
  description TEXT,
  sortOrder INTEGER NOT NULL,
  PRIMARY KEY (bankAccess_id, mechanismCode),
  UNIQUE (bankAccess_id, sortOrder),
  FOREIGN KEY(bankAccess_id) REFERENCES bankAccessFints(bankAccess_id) ON DELETE CASCADE,
  CHECK (TRIM(mechanismCode) <> '' AND mechanismCode = TRIM(mechanismCode)),
  CHECK (INSTR(mechanismCode, ':') = 0),
  CHECK (sortOrder >= 0));
;

[SQL_SETUP_CREATE_BANKACCESS_PAYPAL]
CREATE TABLE bankAccessPaypal (
  bankAccess_id INTEGER PRIMARY KEY,
  userId TEXT NOT NULL,
  apiUsername TEXT NOT NULL,
  apiSignature TEXT NOT NULL,
  FOREIGN KEY(bankAccess_id) REFERENCES bankAccess(id) ON DELETE CASCADE);
;

[SQL_SETUP_CREATE_PSD2_CLIENT_CONFIGURATION]
CREATE TABLE psd2ClientConfiguration (
  id INTEGER PRIMARY KEY,
  clientMode INTEGER NOT NULL DEFAULT 1,
  applicationId TEXT,
  privateKeyPkcs8 BLOB,
  callbackUrl TEXT NOT NULL DEFAULT 'https://127.0.0.1:18443/callback',
  callbackPrivateKeyPkcs8 BLOB,
  callbackCertificate BLOB,
  updatedAt TEXT NOT NULL,
  CHECK (clientMode BETWEEN 1 AND 2));
;

[SQL_SETUP_CREATE_BANKACCESS_ENABLEBANKING]
CREATE TABLE bankAccessEnablebanking (
  bankAccess_id INTEGER PRIMARY KEY,
  psd2ClientConfiguration_id INTEGER NOT NULL,
  aspspName TEXT NOT NULL,
  aspspCountry TEXT NOT NULL,
  psuType TEXT NOT NULL,
  authMethod TEXT,
  sessionId TEXT NOT NULL,
  validUntil TEXT,
  rateLimitUntil TEXT,
  FOREIGN KEY(bankAccess_id) REFERENCES bankAccess(id) ON DELETE CASCADE,
  FOREIGN KEY(psd2ClientConfiguration_id) REFERENCES psd2ClientConfiguration(id));
;

[SQL_SETUP_CREATE_TRIGGER_BANKACCESS_VALIDATE_INSERT]
CREATE TRIGGER IF NOT EXISTS validate_bankaccess_insert
BEFORE INSERT ON bankAccess
WHEN NEW.active NOT IN (0, 1)
BEGIN
  SELECT RAISE(FAIL, "invalid bankAccess active flag");
END;

[SQL_SETUP_CREATE_TRIGGER_BANKACCESS_VALIDATE_UPDATE]
CREATE TRIGGER IF NOT EXISTS validate_bankaccess_update
BEFORE UPDATE ON bankAccess
WHEN NEW.active NOT IN (0, 1)
BEGIN
  SELECT RAISE(FAIL, "invalid bankAccess active flag");
END;

[SQL_SETUP_CREATE_TRIGGER_BANKACCESS_FINTS_INSERT]
CREATE TRIGGER validate_bankaccessfints_insert BEFORE INSERT ON bankAccessFints
WHEN NOT EXISTS (
  SELECT 1 FROM bankAccess WHERE id = NEW.bankAccess_id AND accessType = 1)
BEGIN
  SELECT RAISE(FAIL, 'bankAccessFints rows require a HBCI parent');
END;

[SQL_SETUP_CREATE_TRIGGER_BANKACCESS_FINTS_UPDATE]
CREATE TRIGGER validate_bankaccessfints_update BEFORE UPDATE ON bankAccessFints
WHEN NOT EXISTS (
  SELECT 1 FROM bankAccess WHERE id = NEW.bankAccess_id AND accessType = 1)
BEGIN
  SELECT RAISE(FAIL, 'bankAccessFints rows require a HBCI parent');
END;

[SQL_SETUP_CREATE_TRIGGER_BANKACCESS_PAYPAL_INSERT]
CREATE TRIGGER validate_bankaccesspaypal_insert BEFORE INSERT ON bankAccessPaypal
WHEN NOT EXISTS (
  SELECT 1 FROM bankAccess WHERE id = NEW.bankAccess_id AND accessType = 2)
BEGIN
  SELECT RAISE(FAIL, 'bankAccessPaypal rows require a PAYPAL parent');
END;

[SQL_SETUP_CREATE_TRIGGER_BANKACCESS_PAYPAL_UPDATE]
CREATE TRIGGER validate_bankaccesspaypal_update BEFORE UPDATE ON bankAccessPaypal
WHEN NOT EXISTS (
  SELECT 1 FROM bankAccess WHERE id = NEW.bankAccess_id AND accessType = 2)
BEGIN
  SELECT RAISE(FAIL, 'bankAccessPaypal rows require a PAYPAL parent');
END;

[SQL_SETUP_CREATE_TRIGGER_BANKACCESS_ENABLEBANKING_INSERT]
CREATE TRIGGER validate_bankaccessenablebanking_insert BEFORE INSERT ON bankAccessEnablebanking
WHEN NOT EXISTS (
  SELECT 1 FROM bankAccess WHERE id = NEW.bankAccess_id AND accessType = 3)
BEGIN
  SELECT RAISE(FAIL, 'bankAccessEnablebanking rows require an ENABLEBANKING parent');
END;

[SQL_SETUP_CREATE_TRIGGER_BANKACCESS_ENABLEBANKING_UPDATE]
CREATE TRIGGER validate_bankaccessenablebanking_update BEFORE UPDATE ON bankAccessEnablebanking
WHEN NOT EXISTS (
  SELECT 1 FROM bankAccess WHERE id = NEW.bankAccess_id AND accessType = 3)
BEGIN
  SELECT RAISE(FAIL, 'bankAccessEnablebanking rows require an ENABLEBANKING parent');
END;

[SQL_SETUP_CREATE_TRIGGER_BANKACCESS_DETAIL_PARENT_UPDATE]
CREATE TRIGGER validate_bankaccess_detail_parent_update BEFORE UPDATE OF accessType ON bankAccess
WHEN (NEW.accessType <> 1 AND EXISTS (
    SELECT 1 FROM bankAccessFints WHERE bankAccess_id = OLD.id))
  OR (NEW.accessType <> 2 AND EXISTS (
    SELECT 1 FROM bankAccessPaypal WHERE bankAccess_id = OLD.id))
  OR (NEW.accessType <> 3 AND EXISTS (
    SELECT 1 FROM bankAccessEnablebanking WHERE bankAccess_id = OLD.id))
BEGIN
  SELECT RAISE(FAIL, 'obsolete bank access details must be removed before changing the access type');
END;
