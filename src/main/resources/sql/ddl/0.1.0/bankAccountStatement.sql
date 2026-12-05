[SQL_SETUP_CREATE_BANKACCOUNTSTATEMENT]
CREATE TABLE IF NOT EXISTS bankAccountStatement (
  id INTEGER PRIMARY KEY,
  account_id INTEGER NOT NULL,
  accountName TEXT,
  fileName TEXT NOT NULL,
  format TEXT,
  retrievedAt TEXT CHECK (retrievedAt IS strftime('%Y-%m-%dT%H:%M:%f', retrievedAt, '+0 days')),
  statementDate TEXT CHECK (statementDate IS date(statementDate, '+0 days')),
  startDate TEXT CHECK (startDate IS date(startDate, '+0 days')),
  endDate TEXT CHECK (endDate IS date(endDate, '+0 days')),
  year INTEGER,
  number INTEGER,
  size INTEGER,
  iban TEXT,
  bic TEXT,
  sourceJob TEXT,
  receiptAvailable INTEGER NOT NULL DEFAULT 0,
  receipt BLOB,
  acknowledged INTEGER NOT NULL DEFAULT 0,
  acknowledgedAt TEXT CHECK (acknowledgedAt IS strftime('%Y-%m-%dT%H:%M:%f', acknowledgedAt, '+0 days')),
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  FOREIGN KEY(account_id) REFERENCES bankAccount(id) ON DELETE CASCADE,
  UNIQUE(fileName));

[SQL_SETUP_CREATE_INDEX_BANKACCOUNTSTATEMENT_ACCOUNT]
CREATE INDEX IF NOT EXISTS idx_bankaccountstatement_account
ON bankAccountStatement (account_id, statementDate DESC, retrievedAt DESC, fileName);
