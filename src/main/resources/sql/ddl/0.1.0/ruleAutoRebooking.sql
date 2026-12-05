[SQL_SETUP_DROP_RULEAUTOREBOOKING]
DROP TABLE IF EXISTS ruleAutoRebooking;

[SQL_SETUP_CREATE_RULEAUTOREBOOKING]
CREATE TABLE ruleAutoRebooking (
  id INTEGER PRIMARY KEY,
  ruleBooking_id INTEGER NOT NULL UNIQUE,
  targetAccount_id INTEGER NOT NULL,
  active INTEGER NOT NULL DEFAULT 1 CHECK (active IN (0, 1)),
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  FOREIGN KEY(ruleBooking_id) REFERENCES ruleBooking(id) ON DELETE CASCADE,
  FOREIGN KEY(targetAccount_id) REFERENCES bankAccount(id) ON DELETE CASCADE);

[SQL_SETUP_CREATE_INDEX_RULEAUTOREBOOKING_TARGET]
CREATE INDEX idx_ruleautorebooking_target ON ruleAutoRebooking (targetAccount_id);

[SQL_SETUP_CREATE_TRIGGER_RULEAUTOREBOOKING_ACCOUNT_DISABLED]
CREATE TRIGGER disable_autorebooking_rules_for_account
AFTER UPDATE OF accountState, closedAt, bankAccess_id, isOfflineAccount ON bankAccount
WHEN NEW.accountState <> 1 OR NEW.closedAt IS NOT NULL
  OR (NEW.isOfflineAccount = 0 AND NOT EXISTS (
    SELECT 1 FROM bankAccess WHERE id = NEW.bankAccess_id AND active = 1))
BEGIN
  UPDATE ruleAutoRebooking SET active = 0, updatedAt = NEW.updatedAt
  WHERE targetAccount_id = NEW.id AND active = 1;
END;

[SQL_SETUP_CREATE_TRIGGER_RULEAUTOREBOOKING_ACCESS_DISABLED]
CREATE TRIGGER disable_autorebooking_rules_for_access
AFTER UPDATE OF active ON bankAccess
WHEN NEW.active = 0
BEGIN
  UPDATE ruleAutoRebooking SET active = 0, updatedAt = NEW.updatedAt
  WHERE active = 1 AND targetAccount_id IN (
    SELECT id FROM bankAccount WHERE bankAccess_id = NEW.id AND isOfflineAccount = 0);
END;
