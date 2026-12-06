[SQL_SETUP_DROP_BANKACCOUNT_IDENTIFIERS]
DROP TABLE IF EXISTS bankAccountIdentifiers;
;

[SQL_SETUP_DROP_BANKACCOUNT]
DROP TABLE IF EXISTS bankAccount;

;

[SQL_SETUP_CREATE_BANKACCOUNT]
CREATE TABLE bankAccount (
  id INTEGER PRIMARY KEY,
  bankAccess_id INTEGER,
  parentAccount_id INTEGER,
  providerAccountId TEXT,
  accountName TEXT NOT NULL,
  baseCurrency INTEGER NOT NULL,
  accountType INTEGER NOT NULL,
  accountSource INTEGER NOT NULL,
  iban TEXT,
  bic TEXT,
  number TEXT,
  subNumber TEXT,
  bankName TEXT,
  blz TEXT,
  hbciAccountType INTEGER,
  customerId TEXT ,
  ownerName TEXT,
  ownerName2 TEXT,
  country TEXT,
  creditorId TEXT,
  isSEPAAccount INTEGER NOT NULL CHECK (isSEPAAccount IN (0, 1)),
  isOfflineAccount INTEGER NOT NULL CHECK (isOfflineAccount IN (0, 1)),
  accountState INTEGER NOT NULL,
  closedAt TEXT CHECK (closedAt IS date(closedAt, '+0 days')),
  balanceMinor INTEGER CHECK (balanceMinor IS NULL OR typeof(balanceMinor) = 'integer'),
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  FOREIGN KEY(bankAccess_id) REFERENCES bankAccess(id) ON DELETE SET NULL,
  FOREIGN KEY(parentAccount_id) REFERENCES bankAccount(id) ON DELETE SET NULL,
  CHECK (accountType > 0),
  CHECK (baseCurrency > 0),
  CHECK (accountSource > 0),
  CHECK (accountState > 0),
  CHECK (parentAccount_id <> id));
;

[SQL_SETUP_CREATE_BANKACCOUNT_IDENTIFIERS]
CREATE TABLE bankAccountIdentifiers (
  id INTEGER PRIMARY KEY,
  account_id INTEGER NOT NULL,
  propertyType INTEGER NOT NULL,
  value TEXT NOT NULL COLLATE NOCASE,
  FOREIGN KEY(account_id) REFERENCES bankAccount(id) ON DELETE CASCADE,
  UNIQUE (account_id, propertyType, value),
  CHECK (propertyType > 0),
  CHECK (TRIM(value) <> ''));
;

[SQL_SETUP_DROP_BANKACCOUNT_BALANCE_SNAPSHOT]
DROP TABLE IF EXISTS bankAccountBalanceSnapshot;
;

[SQL_SETUP_CREATE_BANKACCOUNT_BALANCE_SNAPSHOT]
CREATE TABLE bankAccountBalanceSnapshot (
  id INTEGER PRIMARY KEY,
  account_id INTEGER NOT NULL,
  amountMinor INTEGER NOT NULL CHECK (typeof(amountMinor) = 'integer'),
  balanceType TEXT NOT NULL CHECK (TRIM(balanceType) <> ''),
  source TEXT NOT NULL CHECK (TRIM(source) <> ''),
  bankDate TEXT CHECK (bankDate IS date(bankDate, '+0 days')),
  retrievedAt TEXT NOT NULL CHECK (retrievedAt IS strftime('%Y-%m-%dT%H:%M:%f', retrievedAt, '+0 days')),
  FOREIGN KEY(account_id) REFERENCES bankAccount(id) ON DELETE CASCADE);
;

[SQL_SETUP_CREATE_INDEX_BANKACCOUNT_BALANCE_SNAPSHOT]
CREATE INDEX idx_bankaccount_balance_snapshot ON bankAccountBalanceSnapshot(account_id, id);
;

[SQL_SETUP_DROP_BANKACCOUNT_LIMIT]
DROP TABLE IF EXISTS bankAccountLimit;
;

[SQL_SETUP_CREATE_BANKACCOUNT_LIMIT]
CREATE TABLE bankAccountLimit (
  id INTEGER PRIMARY KEY,
  account_id INTEGER NOT NULL,
  limitType TEXT NOT NULL CHECK (length(limitType) = 1),
  amountMinor INTEGER NOT NULL CHECK (typeof(amountMinor) = 'integer'),
  days INTEGER CHECK (days IS NULL OR days > 0),
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  FOREIGN KEY(account_id) REFERENCES bankAccount(id) ON DELETE CASCADE);
;

[SQL_SETUP_CREATE_INDEX_BANKACCOUNT_LIMIT]
CREATE INDEX idx_bankaccount_limit ON bankAccountLimit(account_id, id);
;

[SQL_SETUP_CREATE_BANKACCOUNT_RETRIEVAL_STATUS]
CREATE TABLE bankAccountRetrievalStatus (
  bankAccount_id INTEGER PRIMARY KEY,
  retrievedAt TEXT NOT NULL CHECK (retrievedAt IS strftime('%Y-%m-%dT%H:%M:%f', retrievedAt, '+0 days')),
  result INTEGER NOT NULL,
  newBookingCount INTEGER NOT NULL,
  pendingBookingCount INTEGER NOT NULL,
  lastError TEXT,
  FOREIGN KEY(bankAccount_id) REFERENCES bankAccount(id) ON DELETE CASCADE,
  CHECK (result > 0),
  CHECK (newBookingCount >= 0),
  CHECK (pendingBookingCount >= 0));
;

[SQL_SETUP_CREATE_TRIGGER_BANKACCOUNT_VALIDATE_INSERT]
CREATE TRIGGER IF NOT EXISTS validate_bankaccount_insert
BEFORE INSERT ON bankAccount
WHEN NEW.parentAccount_id IS NOT NULL
      AND EXISTS (
        WITH RECURSIVE ancestors(id) AS (
          SELECT NEW.parentAccount_id
          UNION
          SELECT account.parentAccount_id
          FROM bankAccount account
          JOIN ancestors ON account.id = ancestors.id
          WHERE account.parentAccount_id IS NOT NULL)
        SELECT 1 FROM ancestors WHERE id = NEW.id)
BEGIN
  SELECT RAISE(FAIL, "invalid bankAccount data");
END;

[SQL_SETUP_CREATE_TRIGGER_BANKACCOUNT_PROTECT_CURRENCY]
CREATE TRIGGER IF NOT EXISTS protect_bankaccount_currency
BEFORE UPDATE OF baseCurrency ON bankAccount
WHEN NEW.baseCurrency IS NOT OLD.baseCurrency
    AND (OLD.balanceMinor IS NOT NULL
      OR EXISTS (SELECT 1 FROM bankAccountBalanceSnapshot WHERE account_id = OLD.id)
      OR EXISTS (SELECT 1 FROM bankAccountLimit WHERE account_id = OLD.id)
      OR EXISTS (SELECT 1 FROM booking WHERE account_id = OLD.id)
      OR EXISTS (SELECT 1 FROM moneytransfer WHERE account_id = OLD.id)
      OR EXISTS (SELECT 1 FROM stockTransactionCashLeg WHERE account_id = OLD.id))
BEGIN
  SELECT RAISE(ABORT, 'bankAccount currency cannot be changed while financial data exists');
END;

[SQL_SETUP_CREATE_TRIGGER_BANKACCOUNT_VALIDATE_UPDATE]
CREATE TRIGGER IF NOT EXISTS validate_bankaccount_update
BEFORE UPDATE ON bankAccount
WHEN (NEW.parentAccount_id IS NOT NULL
      AND (NEW.parentAccount_id IS NOT OLD.parentAccount_id OR NEW.id IS NOT OLD.id)
      AND EXISTS (
        WITH RECURSIVE ancestors(id) AS (
          SELECT NEW.parentAccount_id
          UNION
          SELECT account.parentAccount_id
          FROM bankAccount account
          JOIN ancestors ON account.id = ancestors.id
          WHERE account.parentAccount_id IS NOT NULL)
        SELECT 1 FROM ancestors WHERE id = NEW.id))
    OR (NEW.closedAt IS NOT NULL AND EXISTS (
      SELECT 1 FROM stockPortfolio
      WHERE account_id = NEW.id AND openedAt >= NEW.closedAt))
BEGIN
  SELECT RAISE(FAIL, "invalid bankAccount data");
END;
