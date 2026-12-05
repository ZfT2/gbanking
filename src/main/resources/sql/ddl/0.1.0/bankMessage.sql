[SQL_SETUP_CREATE_BANKMESSAGE]
CREATE TABLE IF NOT EXISTS bankMessage (
  id INTEGER PRIMARY KEY,
  bankAccess_id INTEGER NOT NULL,
  bankName TEXT,
  messageKey TEXT NOT NULL,
  code TEXT,
  type TEXT,
  format TEXT,
  description TEXT,
  versionDate TEXT CHECK (versionDate IS date(versionDate, '+0 days')),
  comments TEXT,
  message TEXT,
  retrievedAt TEXT CHECK (retrievedAt IS strftime('%Y-%m-%dT%H:%M:%f', retrievedAt, '+0 days')),
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  FOREIGN KEY(bankAccess_id) REFERENCES bankAccess(id) ON DELETE CASCADE,
  UNIQUE(bankAccess_id, messageKey));
