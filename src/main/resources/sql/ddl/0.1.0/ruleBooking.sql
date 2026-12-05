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
  filterDateFrom TEXT,
  filterDateTo TEXT,
  filterAmountFrom TEXT CHECK (gb_decimal_valid(filterAmountFrom)),
  filterAmountTo TEXT CHECK (gb_decimal_valid(filterAmountTo)),
  filterRecipientName TEXT,
  filterRecipientIban TEXT,
  filterRecipientAccountNumber TEXT,
  filterRecipientIsRegex REAL NOT NULL,
  filterPurposeIsRegex REAL NOT NULL,
  joinType INTEGER NOT NULL,
  joinTypePurpose INTEGER NOT NULL DEFAULT 2,
  updatedAt TEXT NOT NULL,
  CHECK (joinType BETWEEN 1 AND 2),
  CHECK (joinTypePurpose BETWEEN 1 AND 2),
  CHECK (filterRecipientIsRegex IN (0, 1)),
  CHECK (filterPurposeIsRegex IN (0, 1)),
  CHECK (filterDateFrom IS NULL OR filterDateTo IS NULL OR filterDateFrom <= filterDateTo),
  CHECK (filterAmountFrom IS NULL OR filterAmountTo IS NULL
    OR gb_decimal_compare(filterAmountFrom, filterAmountTo) <= 0));

[SQL_SETUP_CREATE_RULEBOOKING_ADDITIONAL_PURPOSE]
CREATE TABLE ruleBookingAdditionalPurpose (
  id INTEGER PRIMARY KEY,
  ruleBooking_id INTEGER NOT NULL,
  filterPurpose TEXT NOT NULL CHECK (length(trim(filterPurpose)) > 0),
  updatedAt TEXT NOT NULL,
  FOREIGN KEY(ruleBooking_id) REFERENCES ruleBooking(id) ON DELETE CASCADE);

[SQL_SETUP_CREATE_INDEX_RULEBOOKING_ADDITIONAL_PURPOSE]
CREATE INDEX IF NOT EXISTS idx_rulebooking_additionalpurpose_rule
ON ruleBookingAdditionalPurpose (ruleBooking_id);

[SQL_SETUP_CREATE_RULEBOOKING_BANKACCOUNT]
CREATE TABLE ruleBooking_bankAccount (
  id INTEGER PRIMARY KEY,
  ruleBooking_id INTEGER NOT NULL,
  account_id INTEGER NOT NULL,
  updatedAt TEXT NOT NULL,
  FOREIGN KEY(ruleBooking_id) REFERENCES ruleBooking(id) ON DELETE CASCADE,
  FOREIGN KEY(account_id) REFERENCES bankAccount(id) ON DELETE CASCADE,
  UNIQUE (ruleBooking_id, account_id));

[SQL_SETUP_CREATE_INDEX_RULEBOOKING_BANKACCOUNT_ACCOUNT]
CREATE INDEX IF NOT EXISTS idx_rulebooking_bankaccount_account
ON ruleBooking_bankAccount (account_id, ruleBooking_id);
