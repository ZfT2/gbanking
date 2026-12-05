[SQL_SETUP_DROP_RULEBOOKING_BANKACCOUNT]
DROP TABLE IF EXISTS ruleBooking_bankAccount;

[SQL_SETUP_DROP_RULEBOOKING_ADDITIONAL_PURPOSE]
DROP TABLE IF EXISTS ruleBookingAdditionalPurpose;

[SQL_SETUP_DROP_RULEBOOKING]
DROP TABLE IF EXISTS ruleBooking;

[SQL_SETUP_CREATE_RULEBOOKING]
CREATE TABLE ruleBooking (
  id INTEGER PRIMARY KEY,
  name TEXT NOT NULL UNIQUE,
  filterDateFrom TEXT CHECK (filterDateFrom IS date(filterDateFrom, '+0 days')),
  filterDateTo TEXT CHECK (filterDateTo IS date(filterDateTo, '+0 days')),
  filterAmountFrom TEXT CHECK (filterAmountFrom IS NULL OR typeof(filterAmountFrom) = 'text'),
  filterAmountTo TEXT CHECK (filterAmountTo IS NULL OR typeof(filterAmountTo) = 'text'),
  filterRecipientName TEXT,
  filterRecipientIban TEXT,
  filterRecipientAccountNumber TEXT,
  filterRecipientIsRegex REAL NOT NULL,
  filterPurposeIsRegex REAL NOT NULL,
  joinType INTEGER NOT NULL,
  joinTypePurpose INTEGER NOT NULL DEFAULT 2,
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  CHECK (joinType BETWEEN 1 AND 2),
  CHECK (joinTypePurpose BETWEEN 1 AND 2),
  CHECK (filterRecipientIsRegex IN (0, 1)),
  CHECK (filterPurposeIsRegex IN (0, 1)),
  CHECK (filterDateFrom <= filterDateTo));

[SQL_SETUP_CREATE_RULEBOOKING_ADDITIONAL_PURPOSE]
CREATE TABLE ruleBookingAdditionalPurpose (
  id INTEGER PRIMARY KEY,
  ruleBooking_id INTEGER NOT NULL,
  filterPurpose TEXT NOT NULL CHECK (length(trim(filterPurpose)) > 0),
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  FOREIGN KEY(ruleBooking_id) REFERENCES ruleBooking(id) ON DELETE CASCADE);

[SQL_SETUP_CREATE_INDEX_RULEBOOKING_ADDITIONAL_PURPOSE]
CREATE INDEX IF NOT EXISTS idx_rulebooking_additionalpurpose_rule
ON ruleBookingAdditionalPurpose (ruleBooking_id);

[SQL_SETUP_CREATE_RULEBOOKING_BANKACCOUNT]
CREATE TABLE ruleBooking_bankAccount (
  id INTEGER PRIMARY KEY,
  ruleBooking_id INTEGER NOT NULL,
  account_id INTEGER NOT NULL,
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  FOREIGN KEY(ruleBooking_id) REFERENCES ruleBooking(id) ON DELETE CASCADE,
  FOREIGN KEY(account_id) REFERENCES bankAccount(id) ON DELETE CASCADE,
  UNIQUE (ruleBooking_id, account_id));

[SQL_SETUP_CREATE_INDEX_RULEBOOKING_BANKACCOUNT_ACCOUNT]
CREATE INDEX IF NOT EXISTS idx_rulebooking_bankaccount_account
ON ruleBooking_bankAccount (account_id, ruleBooking_id);
