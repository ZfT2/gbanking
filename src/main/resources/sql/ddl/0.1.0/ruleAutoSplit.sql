[SQL_SETUP_CREATE_RULEAUTOSPLIT]
CREATE TABLE ruleAutoSplit (
  id INTEGER PRIMARY KEY,
  ruleBooking_id INTEGER NOT NULL UNIQUE,
  active INTEGER NOT NULL DEFAULT 1 CHECK (active IN (0, 1)),
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  FOREIGN KEY(ruleBooking_id) REFERENCES ruleBooking(id) ON DELETE CASCADE);

[SQL_SETUP_CREATE_RULEAUTOSPLITITEM]
CREATE TABLE ruleAutoSplitItem (
  id INTEGER PRIMARY KEY,
  ruleAutoSplit_id INTEGER NOT NULL,
  position INTEGER NOT NULL CHECK (position > 0),
  amountType INTEGER NOT NULL CHECK (amountType BETWEEN 0 AND 3),
  amountValue TEXT CHECK (amountValue IS NULL OR typeof(amountValue) = 'text'),
  regexGroup TEXT,
  category_id INTEGER,
  purpose TEXT,
  targetAccount_id INTEGER,
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  UNIQUE (ruleAutoSplit_id, position),
  FOREIGN KEY(ruleAutoSplit_id) REFERENCES ruleAutoSplit(id) ON DELETE CASCADE,
  FOREIGN KEY(category_id) REFERENCES category(id) ON DELETE SET NULL,
  FOREIGN KEY(targetAccount_id) REFERENCES bankAccount(id),
  CHECK ((amountType IN (0, 1) AND amountValue IS NOT NULL AND regexGroup IS NULL)
    OR (amountType = 2 AND amountValue IS NULL AND regexGroup IS NOT NULL AND length(trim(regexGroup)) > 0)
    OR (amountType = 3 AND amountValue IS NULL AND regexGroup IS NULL)));

[SQL_SETUP_CREATE_INDEX_RULEAUTOSPLITITEM_TARGET]
CREATE INDEX idx_ruleautosplititem_target ON ruleAutoSplitItem (targetAccount_id);

[SQL_SETUP_CREATE_TRIGGER_RULEAUTOSPLIT_TARGET_DELETED]
CREATE TRIGGER delete_autosplit_rules_for_account
BEFORE DELETE ON bankAccount
BEGIN
  DELETE FROM ruleAutoSplit
  WHERE id IN (SELECT ruleAutoSplit_id FROM ruleAutoSplitItem WHERE targetAccount_id = OLD.id);
END;
