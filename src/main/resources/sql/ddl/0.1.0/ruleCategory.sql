[SQL_SETUP_DROP_RULECATEGORY]
DROP TABLE IF EXISTS ruleCategory;

[SQL_SETUP_CREATE_RULECATEGORY]
CREATE TABLE ruleCategory (
  id INTEGER PRIMARY KEY,
  ruleBooking_id INTEGER NOT NULL UNIQUE,
  category_id INTEGER NOT NULL,
  overwriteExistingCategories REAL NOT NULL DEFAULT 1,
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  FOREIGN KEY(ruleBooking_id) REFERENCES ruleBooking(id) ON DELETE CASCADE,
  FOREIGN KEY(category_id) REFERENCES category(id) ON DELETE CASCADE,
  CHECK (overwriteExistingCategories IN (0, 1)));
