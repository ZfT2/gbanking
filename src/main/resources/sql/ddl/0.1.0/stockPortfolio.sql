[SQL_SETUP_CREATE_STOCK_DATA_SOURCE]
CREATE TABLE stockDataSource (
  id INTEGER PRIMARY KEY,
  sourceCode TEXT NOT NULL UNIQUE COLLATE NOCASE,
  sourceName TEXT NOT NULL,
  sourceType INTEGER NOT NULL,
  defaultPriority INTEGER NOT NULL DEFAULT 100,
  enabled INTEGER NOT NULL DEFAULT 1,
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  CHECK (TRIM(sourceCode) <> ''),
  CHECK (TRIM(sourceName) <> ''),
  CHECK (sourceType BETWEEN 1 AND 5),
  CHECK (defaultPriority >= 0),
  CHECK (enabled IN (0, 1)));

[SQL_SETUP_INSERT_STOCK_DATA_SOURCE]
INSERT INTO stockDataSource (id, sourceCode, sourceName, sourceType, defaultPriority, enabled, updatedAt)
VALUES
  (1, 'MANUAL', 'Manuelle Eingabe', 1, 100, 1, strftime('%Y-%m-%dT%H:%M:%f', 'now')),
  (2, 'FINTS', 'FinTS', 2, 100, 1, strftime('%Y-%m-%dT%H:%M:%f', 'now')),
  (3, 'PORTFOLIO_PERFORMANCE', 'Portfolio Performance', 3, 100, 1, strftime('%Y-%m-%dT%H:%M:%f', 'now')),
  (4, 'GENERIC_FILE', 'Generischer Dateiimport', 3, 100, 1, strftime('%Y-%m-%dT%H:%M:%f', 'now'));

[SQL_SETUP_CREATE_STOCK_QUOTE_FEED]
CREATE TABLE stockQuoteFeed (
  source_id INTEGER PRIMARY KEY,
  uuid TEXT NOT NULL UNIQUE,
  sortOrder INTEGER NOT NULL,
  urlTemplate TEXT NOT NULL,
  format TEXT NOT NULL,
  secret TEXT NOT NULL,
  headerName TEXT NOT NULL,
  headerValue TEXT NOT NULL,
  itemsPath TEXT NOT NULL,
  datePath TEXT NOT NULL,
  pricePath TEXT NOT NULL,
  dateFormat TEXT NOT NULL,
  csvDelimiter TEXT NOT NULL,
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  FOREIGN KEY(source_id) REFERENCES stockDataSource(id) ON DELETE RESTRICT,
  CHECK (LENGTH(uuid) = 36),
  CHECK (sortOrder >= 0),
  CHECK (format IN ('JSON', 'CSV')),
  CHECK (LENGTH(csvDelimiter) = 1));

[SQL_SETUP_CREATE_STOCK_IMPORT_BATCH]
CREATE TABLE stockImportBatch (
  id INTEGER PRIMARY KEY,
  source_id INTEGER NOT NULL,
  importerKey TEXT NOT NULL,
  formatType TEXT NOT NULL,
  formatVersion TEXT,
  importerVersion TEXT NOT NULL,
  fileName TEXT,
  hashAlgorithm TEXT NOT NULL DEFAULT 'SHA-256',
  contentHash TEXT NOT NULL COLLATE NOCASE,
  rawContent BLOB,
  rawContentEncoding TEXT,
  rawContentEncrypted INTEGER NOT NULL DEFAULT 0,
  importStatus INTEGER NOT NULL,
  startedAt TEXT NOT NULL CHECK (startedAt IS strftime('%Y-%m-%dT%H:%M:%f', startedAt, '+0 days')),
  completedAt TEXT CHECK (completedAt IS strftime('%Y-%m-%dT%H:%M:%f', completedAt, '+0 days')),
  errorText TEXT,
  FOREIGN KEY(source_id) REFERENCES stockDataSource(id),
  CHECK (TRIM(importerKey) <> ''),
  CHECK (TRIM(formatType) <> ''),
  CHECK (TRIM(importerVersion) <> ''),
  CHECK (TRIM(hashAlgorithm) <> ''),
  CHECK (TRIM(contentHash) <> ''),
  CHECK (rawContentEncrypted IN (0, 1)),
  CHECK ((rawContent IS NULL AND rawContentEncoding IS NULL AND rawContentEncrypted = 0)
      OR (rawContent IS NOT NULL AND rawContentEncoding IS NOT NULL)),
  CHECK (importStatus BETWEEN 1 AND 5),
  CHECK ((importStatus IN (1, 2) AND completedAt IS NULL)
      OR (importStatus IN (3, 4, 5) AND completedAt IS NOT NULL)));

[SQL_SETUP_CREATE_INDEX_STOCK_IMPORT_BATCH_HASH]
CREATE UNIQUE INDEX idx_stockimportbatch_completed_hash
ON stockImportBatch (source_id, hashAlgorithm, contentHash)
WHERE importStatus = 3;

[SQL_SETUP_CREATE_STOCK_IMPORT_RECORD]
CREATE TABLE stockImportRecord (
  id INTEGER PRIMARY KEY,
  importBatch_id INTEGER NOT NULL,
  recordNumber INTEGER NOT NULL,
  occurrenceNumber INTEGER NOT NULL DEFAULT 1,
  recordType TEXT NOT NULL,
  externalReference TEXT,
  fingerprint TEXT NOT NULL,
  rawRecord BLOB,
  recordStatus INTEGER NOT NULL,
  errorText TEXT,
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  FOREIGN KEY(importBatch_id) REFERENCES stockImportBatch(id) ON DELETE CASCADE,
  UNIQUE (importBatch_id, recordNumber),
  UNIQUE (importBatch_id, fingerprint, occurrenceNumber),
  CHECK (recordNumber > 0),
  CHECK (occurrenceNumber > 0),
  CHECK (TRIM(recordType) <> ''),
  CHECK (TRIM(fingerprint) <> ''),
  CHECK (recordStatus BETWEEN 1 AND 5));

[SQL_SETUP_CREATE_TRIGGER_STOCK_IMPORT_BATCH_BLOCK_UPDATE]
CREATE TRIGGER block_completed_stockimportbatch_update
BEFORE UPDATE ON stockImportBatch
WHEN OLD.importStatus = 3
BEGIN
  SELECT RAISE(FAIL, 'completed stockImportBatch is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_IMPORT_BATCH_BLOCK_DELETE]
CREATE TRIGGER block_completed_stockimportbatch_delete
BEFORE DELETE ON stockImportBatch
WHEN OLD.importStatus = 3
BEGIN
  SELECT RAISE(FAIL, 'completed stockImportBatch is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_IMPORT_RECORD_BLOCK_INSERT]
CREATE TRIGGER block_completed_stockimportrecord_insert
BEFORE INSERT ON stockImportRecord
WHEN (SELECT importStatus FROM stockImportBatch WHERE id = NEW.importBatch_id) = 3
BEGIN
  SELECT RAISE(FAIL, 'record of completed stockImportBatch is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_IMPORT_RECORD_BLOCK_UPDATE]
CREATE TRIGGER block_completed_stockimportrecord_update
BEFORE UPDATE ON stockImportRecord
WHEN (SELECT importStatus FROM stockImportBatch WHERE id = OLD.importBatch_id) = 3
BEGIN
  SELECT RAISE(FAIL, 'record of completed stockImportBatch is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_IMPORT_RECORD_BLOCK_DELETE]
CREATE TRIGGER block_completed_stockimportrecord_delete
BEFORE DELETE ON stockImportRecord
WHEN (SELECT importStatus FROM stockImportBatch WHERE id = OLD.importBatch_id) = 3
BEGIN
  SELECT RAISE(FAIL, 'record of completed stockImportBatch is immutable');
END;

[SQL_SETUP_CREATE_STOCK_PORTFOLIO]
CREATE TABLE stockPortfolio (
  id INTEGER PRIMARY KEY,
  account_id INTEGER NOT NULL UNIQUE,
  currentSettlementRelation_id INTEGER NOT NULL UNIQUE,
  openedAt TEXT NOT NULL CHECK (openedAt IS date(openedAt, '+0 days')),
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  FOREIGN KEY(account_id) REFERENCES bankAccount(id) ON DELETE CASCADE,
  FOREIGN KEY(currentSettlementRelation_id, id)
    REFERENCES stockPortfolioSettlementAccount(id, portfolio_id)
    DEFERRABLE INITIALLY DEFERRED);

[SQL_SETUP_CREATE_STOCK_PORTFOLIO_SETTLEMENT_ACCOUNT]
CREATE TABLE stockPortfolioSettlementAccount (
  id INTEGER PRIMARY KEY,
  portfolio_id INTEGER NOT NULL,
  account_id INTEGER NOT NULL,
  validFrom TEXT NOT NULL CHECK (validFrom IS date(validFrom, '+0 days')),
  validTo TEXT CHECK (validTo IS date(validTo, '+0 days')),
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  FOREIGN KEY(portfolio_id) REFERENCES stockPortfolio(id) ON DELETE CASCADE
    DEFERRABLE INITIALLY DEFERRED,
  FOREIGN KEY(account_id) REFERENCES bankAccount(id) ON DELETE RESTRICT,
  UNIQUE (id, portfolio_id),
  CHECK (validTo IS NULL OR validFrom < validTo));

[SQL_SETUP_CREATE_INDEX_STOCK_PORTFOLIO_CURRENT_SETTLEMENT_ACCOUNT]
CREATE UNIQUE INDEX idx_stockportfolio_current_settlement_account
ON stockPortfolioSettlementAccount (portfolio_id)
WHERE validTo IS NULL;

[SQL_SETUP_CREATE_INDEX_STOCK_PORTFOLIO_SETTLEMENT_ACCOUNT_HISTORY]
CREATE INDEX idx_stockportfolio_settlement_account_history
ON stockPortfolioSettlementAccount (portfolio_id, validFrom, validTo);

[SQL_SETUP_CREATE_TRIGGER_STOCK_PORTFOLIO_VALIDATE_INSERT]
CREATE TRIGGER validate_stockportfolio_insert
BEFORE INSERT ON stockPortfolio
WHEN (SELECT accountType FROM bankAccount WHERE id = NEW.account_id) IS NOT 16
    OR NEW.openedAt >= (SELECT closedAt FROM bankAccount WHERE id = NEW.account_id)
BEGIN
  SELECT RAISE(FAIL, 'stockPortfolio requires a DEPOT bankAccount and opening before closure');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_PORTFOLIO_VALIDATE_UPDATE]
CREATE TRIGGER validate_stockportfolio_update
BEFORE UPDATE OF account_id, currentSettlementRelation_id, openedAt ON stockPortfolio
WHEN (SELECT accountType FROM bankAccount WHERE id = NEW.account_id) IS NOT 16
    OR NEW.openedAt >= (SELECT closedAt FROM bankAccount WHERE id = NEW.account_id)
    OR EXISTS (
      SELECT 1
      FROM stockPortfolioSettlementAccount relation
      WHERE relation.id = NEW.currentSettlementRelation_id
        AND (relation.portfolio_id <> NEW.id OR relation.validTo IS NOT NULL))
BEGIN
  SELECT RAISE(FAIL, 'invalid stockPortfolio account, opening date or current settlement relation');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_PORTFOLIO_SETTLEMENT_VALIDATE_INSERT]
CREATE TRIGGER validate_stockportfolio_settlement_insert
BEFORE INSERT ON stockPortfolioSettlementAccount
WHEN (SELECT accountType FROM bankAccount WHERE id = NEW.account_id) NOT IN (1, 2, 12)
    OR NEW.account_id = (SELECT account_id FROM stockPortfolio WHERE id = NEW.portfolio_id)
    OR (NEW.validTo IS NOT NULL AND EXISTS (
      SELECT 1
      FROM stockPortfolio portfolio
      WHERE portfolio.currentSettlementRelation_id = NEW.id))
    OR EXISTS (
      SELECT 1
      FROM stockPortfolioSettlementAccount existing
      WHERE existing.portfolio_id = NEW.portfolio_id
        AND (existing.validTo IS NULL OR NEW.validFrom < existing.validTo)
        AND (NEW.validTo IS NULL OR existing.validFrom < NEW.validTo))
BEGIN
  SELECT RAISE(FAIL, 'invalid or overlapping settlement-account assignment');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_PORTFOLIO_SETTLEMENT_VALIDATE_UPDATE]
CREATE TRIGGER validate_stockportfolio_settlement_update
BEFORE UPDATE ON stockPortfolioSettlementAccount
WHEN (SELECT accountType FROM bankAccount WHERE id = NEW.account_id) NOT IN (1, 2, 12)
    OR NEW.account_id = (SELECT account_id FROM stockPortfolio WHERE id = NEW.portfolio_id)
    OR (NEW.validTo IS NOT NULL AND EXISTS (
      SELECT 1
      FROM stockPortfolio portfolio
      WHERE portfolio.currentSettlementRelation_id = OLD.id))
    OR EXISTS (
      SELECT 1
      FROM stockPortfolioSettlementAccount existing
      WHERE existing.portfolio_id = NEW.portfolio_id
        AND existing.id <> OLD.id
        AND (existing.validTo IS NULL OR NEW.validFrom < existing.validTo)
        AND (NEW.validTo IS NULL OR existing.validFrom < NEW.validTo))
BEGIN
  SELECT RAISE(FAIL, 'invalid or overlapping settlement-account assignment');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_PORTFOLIO_SETTLEMENT_BLOCK_CURRENT_DELETE]
CREATE TRIGGER block_current_stockportfolio_settlement_delete
BEFORE DELETE ON stockPortfolioSettlementAccount
WHEN EXISTS (
  SELECT 1
  FROM stockPortfolio portfolio
  WHERE portfolio.currentSettlementRelation_id = OLD.id)
BEGIN
  SELECT RAISE(FAIL, 'current settlement-account assignment cannot be deleted');
END;

[SQL_SETUP_CREATE_TRIGGER_BANKACCOUNT_VALIDATE_STOCK_ROLES]
CREATE TRIGGER validate_bankaccount_stock_roles
BEFORE UPDATE OF accountType ON bankAccount
WHEN (NEW.accountType <> 16 AND EXISTS (
      SELECT 1 FROM stockPortfolio portfolio WHERE portfolio.account_id = OLD.id))
    OR (NEW.accountType NOT IN (1, 2, 12) AND EXISTS (
      SELECT 1 FROM stockPortfolioSettlementAccount relation WHERE relation.account_id = OLD.id))
BEGIN
  SELECT RAISE(FAIL, 'bankAccount type conflicts with its portfolio role');
END;

[SQL_SETUP_CREATE_STOCK_SECURITY]
CREATE TABLE stockSecurity (
  id INTEGER PRIMARY KEY,
  securityType INTEGER NOT NULL,
  name TEXT NOT NULL,
  issuer TEXT,
  domicileCountry TEXT,
  maturityDate TEXT CHECK (maturityDate IS date(maturityDate, '+0 days')),
  defaultQuantityType INTEGER NOT NULL,
  nominalCurrency INTEGER,
  defaultQuoteCurrency INTEGER,
  defaultQuotationType INTEGER NOT NULL,
  defaultPriceBasis INTEGER,
  securityState INTEGER NOT NULL DEFAULT 1,
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  CHECK (TRIM(name) <> ''),
  CHECK (LENGTH(domicileCountry) = 2),
  CHECK (securityType BETWEEN 1 AND 30),
  CHECK (defaultQuantityType BETWEEN 1 AND 2),
  CHECK (defaultQuotationType BETWEEN 1 AND 3),
  CHECK (defaultPriceBasis BETWEEN 1 AND 2),
  CHECK ((defaultQuotationType = 2
      AND defaultQuantityType = 2
      AND nominalCurrency IS NOT NULL
      AND defaultPriceBasis IS NOT NULL)
    OR (defaultQuotationType <> 2 AND defaultPriceBasis IS NULL)),
  CHECK (securityState BETWEEN 1 AND 3),
  CHECK (nominalCurrency BETWEEN 1 AND 40),
  CHECK (defaultQuoteCurrency BETWEEN 1 AND 40));

[SQL_SETUP_CREATE_STOCK_SECURITY_IDENTIFIER]
CREATE TABLE stockSecurityIdentifier (
  id INTEGER PRIMARY KEY,
  security_id INTEGER NOT NULL,
  source_id INTEGER,
  identifierType INTEGER NOT NULL,
  identifierValue TEXT NOT NULL COLLATE NOCASE,
  marketIdentifierCode TEXT COLLATE NOCASE,
  validFrom TEXT CHECK (validFrom IS date(validFrom, '+0 days')),
  validTo TEXT CHECK (validTo IS date(validTo, '+0 days')),
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  FOREIGN KEY(security_id) REFERENCES stockSecurity(id) ON DELETE CASCADE,
  FOREIGN KEY(source_id) REFERENCES stockDataSource(id),
  CHECK (identifierType BETWEEN 1 AND 7),
  CHECK (TRIM(identifierValue) <> ''),
  CHECK (LENGTH(marketIdentifierCode) = 4),
  CHECK (identifierType <> 7 OR source_id IS NOT NULL),
  CHECK (validFrom < validTo));

[SQL_SETUP_CREATE_INDEX_STOCK_SECURITY_IDENTIFIER_GLOBAL]
CREATE UNIQUE INDEX idx_stocksecurityidentifier_global
ON stockSecurityIdentifier (identifierType, identifierValue)
WHERE identifierType IN (1, 2, 4, 5, 6) AND validTo IS NULL;

[SQL_SETUP_CREATE_INDEX_STOCK_SECURITY_IDENTIFIER_MARKET]
CREATE UNIQUE INDEX idx_stocksecurityidentifier_market
ON stockSecurityIdentifier (
  identifierType,
  identifierValue,
  COALESCE(marketIdentifierCode, ''),
  COALESCE(source_id, 0))
WHERE identifierType IN (3, 7) AND validTo IS NULL;

[SQL_SETUP_CREATE_INDEX_STOCK_SECURITY_IDENTIFIER_SECURITY]
CREATE INDEX idx_stocksecurityidentifier_security
ON stockSecurityIdentifier (security_id, identifierType, validTo);

[SQL_SETUP_CREATE_STOCK_SECURITY_INTEREST_TERMS]
CREATE TABLE stockSecurityInterestTerms (
  security_id INTEGER PRIMARY KEY,
  source_id INTEGER NOT NULL,
  interestType INTEGER NOT NULL,
  fixedRateE9 INTEGER CHECK (fixedRateE9 IS NULL OR typeof(fixedRateE9) = 'integer'),
  referenceRateName TEXT,
  spreadRateE9 INTEGER CHECK (spreadRateE9 IS NULL OR typeof(spreadRateE9) = 'integer'),
  floorRateE9 INTEGER CHECK (floorRateE9 IS NULL OR typeof(floorRateE9) = 'integer'),
  capRateE9 INTEGER CHECK (capRateE9 IS NULL OR typeof(capRateE9) = 'integer'),
  paymentFrequencyPerYear INTEGER,
  dayCountConvention INTEGER NOT NULL,
  exCouponDays INTEGER NOT NULL DEFAULT 0,
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  FOREIGN KEY(security_id) REFERENCES stockSecurity(id) ON DELETE CASCADE,
  FOREIGN KEY(source_id) REFERENCES stockDataSource(id),
  CHECK (interestType BETWEEN 1 AND 5),
  CHECK ((interestType = 1 AND fixedRateE9 IS NOT NULL)
      OR (interestType <> 1 AND fixedRateE9 IS NULL)),
  CHECK ((interestType IN (2, 5) AND referenceRateName IS NOT NULL)
      OR interestType NOT IN (2, 5)),
  CHECK (floorRateE9 <= capRateE9),
  CHECK (paymentFrequencyPerYear IN (1, 2, 3, 4, 6, 12)),
  CHECK (dayCountConvention BETWEEN 1 AND 6),
  CHECK (exCouponDays >= 0));

[SQL_SETUP_CREATE_STOCK_COUPON_PERIOD]
CREATE TABLE stockCouponPeriod (
  id INTEGER PRIMARY KEY,
  security_id INTEGER NOT NULL,
  source_id INTEGER NOT NULL,
  importRecord_id INTEGER,
  accrualStart TEXT NOT NULL CHECK (accrualStart IS date(accrualStart, '+0 days')),
  accrualEnd TEXT NOT NULL CHECK (accrualEnd IS date(accrualEnd, '+0 days')),
  paymentDate TEXT CHECK (paymentDate IS date(paymentDate, '+0 days')),
  rateE9 INTEGER NOT NULL CHECK (typeof(rateE9) = 'integer'),
  rateStatus INTEGER NOT NULL,
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  FOREIGN KEY(security_id) REFERENCES stockSecurity(id) ON DELETE CASCADE,
  FOREIGN KEY(source_id) REFERENCES stockDataSource(id),
  FOREIGN KEY(importRecord_id) REFERENCES stockImportRecord(id),
  UNIQUE (security_id, accrualStart, accrualEnd),
  CHECK (accrualStart < accrualEnd),
  CHECK (paymentDate IS NULL OR accrualEnd <= paymentDate),
  CHECK (rateStatus BETWEEN 1 AND 2));

[SQL_SETUP_CREATE_STOCK_SECURITY_FACTOR]
CREATE TABLE stockSecurityFactor (
  id INTEGER PRIMARY KEY,
  security_id INTEGER NOT NULL,
  source_id INTEGER NOT NULL,
  importRecord_id INTEGER,
  factorType INTEGER NOT NULL,
  effectiveAt TEXT NOT NULL CHECK (effectiveAt IS date(effectiveAt, '+0 days')),
  factorE12 INTEGER NOT NULL CHECK (typeof(factorE12) = 'integer'),
  numerator INTEGER CHECK (numerator IS NULL OR typeof(numerator) = 'integer'),
  denominator INTEGER CHECK (denominator IS NULL OR typeof(denominator) = 'integer'),
  externalReference TEXT,
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  FOREIGN KEY(security_id) REFERENCES stockSecurity(id) ON DELETE CASCADE,
  FOREIGN KEY(source_id) REFERENCES stockDataSource(id),
  FOREIGN KEY(importRecord_id) REFERENCES stockImportRecord(id),
  UNIQUE (security_id, factorType, effectiveAt, source_id),
  CHECK (factorType BETWEEN 1 AND 3),
  CHECK (factorE12 > 0),
  CHECK ((numerator IS NULL AND denominator IS NULL)
      OR (numerator IS NOT NULL AND denominator IS NOT NULL AND numerator > 0 AND denominator > 0)),
  CHECK (factorType <> 1 OR (numerator IS NOT NULL AND denominator IS NOT NULL)));

[SQL_SETUP_CREATE_STOCK_SECURITY_PRICE_SOURCE]
CREATE TABLE stockSecurityPriceSource (
  id INTEGER PRIMARY KEY,
  security_id INTEGER NOT NULL,
  source_id INTEGER NOT NULL,
  providerSymbol TEXT COLLATE NOCASE,
  marketIdentifierCode TEXT COLLATE NOCASE,
  priority INTEGER NOT NULL,
  enabled INTEGER NOT NULL DEFAULT 1,
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  FOREIGN KEY(security_id) REFERENCES stockSecurity(id) ON DELETE CASCADE,
  FOREIGN KEY(source_id) REFERENCES stockDataSource(id),
  CHECK (LENGTH(marketIdentifierCode) = 4),
  CHECK (priority >= 0),
  CHECK (enabled IN (0, 1)));

[SQL_SETUP_CREATE_INDEX_STOCK_SECURITY_PRICE_SOURCE_UNIQUE]
CREATE UNIQUE INDEX idx_stocksecuritypricesource_unique
ON stockSecurityPriceSource (
  security_id,
  source_id,
  COALESCE(providerSymbol, ''),
  COALESCE(marketIdentifierCode, ''));

[SQL_SETUP_CREATE_STOCK_SECURITY_PRICE]
CREATE TABLE stockSecurityPrice (
  id INTEGER PRIMARY KEY,
  priceSource_id INTEGER NOT NULL,
  importRecord_id INTEGER,
  quotedAt TEXT NOT NULL CHECK (quotedAt IS strftime('%Y-%m-%dT%H:%M:%f', quotedAt, '+0 days')),
  priceE8 INTEGER NOT NULL CHECK (typeof(priceE8) = 'integer'),
  quoteCurrency INTEGER NOT NULL,
  quotationType INTEGER NOT NULL,
  priceBasis INTEGER,
  priceType INTEGER NOT NULL,
  volumeE9 INTEGER CHECK (volumeE9 IS NULL OR typeof(volumeE9) = 'integer'),
  externalReference TEXT,
  deleted INTEGER NOT NULL DEFAULT 0,
  supersedesPrice_id INTEGER UNIQUE,
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  FOREIGN KEY(priceSource_id) REFERENCES stockSecurityPriceSource(id) ON DELETE RESTRICT,
  FOREIGN KEY(importRecord_id) REFERENCES stockImportRecord(id),
  FOREIGN KEY(supersedesPrice_id) REFERENCES stockSecurityPrice(id) ON DELETE RESTRICT,
  CHECK (quotationType BETWEEN 1 AND 3),
  CHECK (quoteCurrency BETWEEN 1 AND 40),
  CHECK (priceBasis BETWEEN 1 AND 2),
  CHECK ((quotationType = 2 AND priceBasis IS NOT NULL)
      OR (quotationType <> 2 AND priceBasis IS NULL)),
  CHECK (priceType BETWEEN 1 AND 6),
  CHECK (volumeE9 >= 0),
  CHECK (deleted IN (0, 1)),
  CHECK (supersedesPrice_id <> id));

[SQL_SETUP_CREATE_INDEX_STOCK_SECURITY_PRICE_LOOKUP]
CREATE INDEX idx_stocksecurityprice_lookup
ON stockSecurityPrice (priceSource_id, quotedAt DESC, priceType, createdAt DESC);

[SQL_SETUP_CREATE_TRIGGER_STOCK_SECURITY_PRICE_VALIDATE_SUPERSESSION]
CREATE TRIGGER validate_stocksecurityprice_supersession
BEFORE INSERT ON stockSecurityPrice
WHEN NEW.supersedesPrice_id IS NOT NULL
    AND NOT EXISTS (
      SELECT 1
      FROM stockSecurityPrice previous
      JOIN stockSecurityPriceSource previousSource ON previousSource.id = previous.priceSource_id
      JOIN stockSecurityPriceSource newSource ON newSource.id = NEW.priceSource_id
      WHERE previous.id = NEW.supersedesPrice_id
        AND previousSource.security_id = newSource.security_id
        AND previous.priceType = NEW.priceType)
BEGIN
  SELECT RAISE(FAIL, 'corrected price must match security and price type');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_SECURITY_PRICE_BLOCK_UPDATE]
CREATE TRIGGER block_stocksecurityprice_update
BEFORE UPDATE ON stockSecurityPrice
BEGIN
  SELECT RAISE(FAIL, 'stockSecurityPrice is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_SECURITY_PRICE_BLOCK_DELETE]
CREATE TRIGGER block_stocksecurityprice_delete
BEFORE DELETE ON stockSecurityPrice
BEGIN
  SELECT RAISE(FAIL, 'stockSecurityPrice is immutable');
END;

[SQL_SETUP_CREATE_STOCK_EXCHANGE_RATE_SOURCE]
CREATE TABLE stockExchangeRateSource (
  id INTEGER PRIMARY KEY,
  source_id INTEGER NOT NULL,
  baseCurrency INTEGER NOT NULL,
  quoteCurrency INTEGER NOT NULL,
  priority INTEGER NOT NULL,
  enabled INTEGER NOT NULL DEFAULT 1,
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  FOREIGN KEY(source_id) REFERENCES stockDataSource(id),
  UNIQUE (source_id, baseCurrency, quoteCurrency),
  CHECK (baseCurrency <> quoteCurrency),
  CHECK (baseCurrency BETWEEN 1 AND 40),
  CHECK (quoteCurrency BETWEEN 1 AND 40),
  CHECK (priority >= 0),
  CHECK (enabled IN (0, 1)));

[SQL_SETUP_CREATE_STOCK_EXCHANGE_RATE]
CREATE TABLE stockExchangeRate (
  id INTEGER PRIMARY KEY,
  exchangeRateSource_id INTEGER NOT NULL,
  importRecord_id INTEGER,
  quotedAt TEXT NOT NULL CHECK (quotedAt IS strftime('%Y-%m-%dT%H:%M:%f', quotedAt, '+0 days')),
  rateE12 INTEGER NOT NULL CHECK (typeof(rateE12) = 'integer'),
  externalReference TEXT,
  supersedesExchangeRate_id INTEGER UNIQUE,
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  FOREIGN KEY(exchangeRateSource_id) REFERENCES stockExchangeRateSource(id) ON DELETE RESTRICT,
  FOREIGN KEY(importRecord_id) REFERENCES stockImportRecord(id),
  FOREIGN KEY(supersedesExchangeRate_id) REFERENCES stockExchangeRate(id) ON DELETE RESTRICT,
  CHECK (rateE12 > 0),
  CHECK (supersedesExchangeRate_id <> id));

[SQL_SETUP_CREATE_INDEX_STOCK_EXCHANGE_RATE_LOOKUP]
CREATE INDEX idx_stockexchangerate_lookup
ON stockExchangeRate (exchangeRateSource_id, quotedAt DESC, createdAt DESC);

[SQL_SETUP_CREATE_TRIGGER_STOCK_EXCHANGE_RATE_VALIDATE_SUPERSESSION]
CREATE TRIGGER validate_stockexchangerate_supersession
BEFORE INSERT ON stockExchangeRate
WHEN NEW.supersedesExchangeRate_id IS NOT NULL
    AND NOT EXISTS (
      SELECT 1
      FROM stockExchangeRate previous
      WHERE previous.id = NEW.supersedesExchangeRate_id
        AND previous.exchangeRateSource_id = NEW.exchangeRateSource_id
        AND previous.quotedAt = NEW.quotedAt)
BEGIN
  SELECT RAISE(FAIL, 'corrected exchange rate must match source and timestamp');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_EXCHANGE_RATE_BLOCK_UPDATE]
CREATE TRIGGER block_stockexchangerate_update
BEFORE UPDATE ON stockExchangeRate
BEGIN
  SELECT RAISE(FAIL, 'stockExchangeRate is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_EXCHANGE_RATE_BLOCK_DELETE]
CREATE TRIGGER block_stockexchangerate_delete
BEFORE DELETE ON stockExchangeRate
BEGIN
  SELECT RAISE(FAIL, 'stockExchangeRate is immutable');
END;

[SQL_SETUP_CREATE_STOCK_PORTFOLIO_STATEMENT]
CREATE TABLE stockPortfolioStatement (
  id INTEGER PRIMARY KEY,
  portfolio_id INTEGER NOT NULL,
  source_id INTEGER NOT NULL,
  importRecord_id INTEGER,
  statementAt TEXT NOT NULL CHECK (statementAt IS strftime('%Y-%m-%dT%H:%M:%f', statementAt, '+0 days')),
  statementStatus INTEGER NOT NULL,
  externalReference TEXT,
  reportedTotalValueMinor INTEGER CHECK (reportedTotalValueMinor IS NULL OR typeof(reportedTotalValueMinor) = 'integer'),
  reportedAccruedInterestMinor INTEGER CHECK (reportedAccruedInterestMinor IS NULL OR typeof(reportedAccruedInterestMinor) = 'integer'),
  valueCurrency INTEGER,
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  FOREIGN KEY(portfolio_id) REFERENCES stockPortfolio(id) ON DELETE CASCADE,
  FOREIGN KEY(source_id) REFERENCES stockDataSource(id),
  FOREIGN KEY(importRecord_id) REFERENCES stockImportRecord(id),
  CHECK (statementStatus BETWEEN 1 AND 2),
  CHECK ((reportedTotalValueMinor IS NULL AND reportedAccruedInterestMinor IS NULL AND valueCurrency IS NULL)
      OR valueCurrency IS NOT NULL),
  CHECK (valueCurrency BETWEEN 1 AND 40));

[SQL_SETUP_CREATE_INDEX_STOCK_PORTFOLIO_STATEMENT_REFERENCE]
CREATE UNIQUE INDEX idx_stockportfoliostatement_reference
ON stockPortfolioStatement (portfolio_id, source_id, externalReference)
WHERE externalReference IS NOT NULL;

[SQL_SETUP_CREATE_INDEX_STOCK_PORTFOLIO_STATEMENT_DATE]
CREATE INDEX idx_stockportfoliostatement_date
ON stockPortfolioStatement (portfolio_id, statementAt DESC);

[SQL_SETUP_CREATE_STOCK_PORTFOLIO_STATEMENT_POSITION]
CREATE TABLE stockPortfolioStatementPosition (
  id INTEGER PRIMARY KEY,
  statement_id INTEGER NOT NULL,
  security_id INTEGER NOT NULL,
  quantityE9 INTEGER NOT NULL CHECK (typeof(quantityE9) = 'integer'),
  quantityType INTEGER NOT NULL,
  reportedPriceE8 INTEGER CHECK (reportedPriceE8 IS NULL OR typeof(reportedPriceE8) = 'integer'),
  priceCurrency INTEGER,
  reportedAcquisitionPriceE8 INTEGER CHECK (reportedAcquisitionPriceE8 IS NULL OR typeof(reportedAcquisitionPriceE8) = 'integer'),
  acquisitionPriceCurrency INTEGER,
  quotationType INTEGER,
  priceBasis INTEGER,
  reportedValueMinor INTEGER CHECK (reportedValueMinor IS NULL OR typeof(reportedValueMinor) = 'integer'),
  accruedInterestMinor INTEGER CHECK (accruedInterestMinor IS NULL OR typeof(accruedInterestMinor) = 'integer'),
  valueCurrency INTEGER,
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  FOREIGN KEY(statement_id) REFERENCES stockPortfolioStatement(id) ON DELETE CASCADE,
  FOREIGN KEY(security_id) REFERENCES stockSecurity(id) ON DELETE RESTRICT,
  UNIQUE (statement_id, security_id, quantityType),
  CHECK (quantityType BETWEEN 1 AND 2),
  CHECK ((reportedPriceE8 IS NULL AND priceCurrency IS NULL AND quotationType IS NULL AND priceBasis IS NULL)
      OR (reportedPriceE8 IS NOT NULL AND priceCurrency IS NOT NULL AND quotationType IS NOT NULL)),
  CHECK ((reportedAcquisitionPriceE8 IS NULL AND acquisitionPriceCurrency IS NULL)
      OR (reportedAcquisitionPriceE8 IS NOT NULL AND reportedAcquisitionPriceE8 > 0
          AND acquisitionPriceCurrency IS NOT NULL)),
  CHECK (quotationType BETWEEN 1 AND 3),
  CHECK (priceBasis BETWEEN 1 AND 2),
  CHECK ((quotationType = 2 AND priceBasis IS NOT NULL)
      OR quotationType IS NULL
      OR (quotationType <> 2 AND priceBasis IS NULL)),
  CHECK ((reportedValueMinor IS NULL AND accruedInterestMinor IS NULL AND valueCurrency IS NULL)
      OR valueCurrency IS NOT NULL),
  CHECK (priceCurrency BETWEEN 1 AND 40),
  CHECK (acquisitionPriceCurrency BETWEEN 1 AND 40),
  CHECK (valueCurrency BETWEEN 1 AND 40));

[SQL_SETUP_CREATE_STOCK_PORTFOLIO_STATEMENT_SUB_BALANCE]
CREATE TABLE stockPortfolioStatementSubBalance (
  id INTEGER PRIMARY KEY,
  statementPosition_id INTEGER NOT NULL,
  qualifier INTEGER NOT NULL,
  quantityE9 INTEGER NOT NULL CHECK (typeof(quantityE9) = 'integer'),
  locked INTEGER NOT NULL DEFAULT 0,
  lockedUntil TEXT CHECK (lockedUntil IS date(lockedUntil, '+0 days')),
  custodyCountry TEXT,
  custodyType INTEGER,
  custodyPlace TEXT,
  comment TEXT,
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  FOREIGN KEY(statementPosition_id) REFERENCES stockPortfolioStatementPosition(id) ON DELETE CASCADE,
  CHECK (qualifier BETWEEN 1 AND 5),
  CHECK (locked IN (0, 1)),
  CHECK (locked = 1 OR lockedUntil IS NULL),
  CHECK (custodyType IN (1, 2, 3, 4, 9)),
  CHECK (LENGTH(custodyCountry) = 2));

[SQL_SETUP_CREATE_TRIGGER_STOCK_PORTFOLIO_STATEMENT_BLOCK_UPDATE]
CREATE TRIGGER block_stockportfoliostatement_update
BEFORE UPDATE ON stockPortfolioStatement
WHEN OLD.statementStatus = 2
BEGIN
  SELECT RAISE(FAIL, 'stockPortfolioStatement is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_PORTFOLIO_STATEMENT_BLOCK_DELETE]
CREATE TRIGGER block_stockportfoliostatement_delete
BEFORE DELETE ON stockPortfolioStatement
WHEN OLD.statementStatus = 2
BEGIN
  SELECT RAISE(FAIL, 'stockPortfolioStatement is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_PORTFOLIO_STATEMENT_POSITION_BLOCK_UPDATE]
CREATE TRIGGER block_stockportfoliostatementposition_update
BEFORE UPDATE ON stockPortfolioStatementPosition
WHEN (SELECT statementStatus FROM stockPortfolioStatement WHERE id = OLD.statement_id) = 2
BEGIN
  SELECT RAISE(FAIL, 'stockPortfolioStatementPosition is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_PORTFOLIO_STATEMENT_POSITION_BLOCK_DELETE]
CREATE TRIGGER block_stockportfoliostatementposition_delete
BEFORE DELETE ON stockPortfolioStatementPosition
WHEN (SELECT statementStatus FROM stockPortfolioStatement WHERE id = OLD.statement_id) = 2
BEGIN
  SELECT RAISE(FAIL, 'stockPortfolioStatementPosition is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_PORTFOLIO_STATEMENT_SUB_BALANCE_BLOCK_UPDATE]
CREATE TRIGGER block_stockportfoliostatementsubbalance_update
BEFORE UPDATE ON stockPortfolioStatementSubBalance
WHEN (SELECT statement.statementStatus
      FROM stockPortfolioStatementPosition position
      JOIN stockPortfolioStatement statement ON statement.id = position.statement_id
      WHERE position.id = OLD.statementPosition_id) = 2
BEGIN
  SELECT RAISE(FAIL, 'stockPortfolioStatementSubBalance is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_PORTFOLIO_STATEMENT_SUB_BALANCE_BLOCK_DELETE]
CREATE TRIGGER block_stockportfoliostatementsubbalance_delete
BEFORE DELETE ON stockPortfolioStatementSubBalance
WHEN (SELECT statement.statementStatus
      FROM stockPortfolioStatementPosition position
      JOIN stockPortfolioStatement statement ON statement.id = position.statement_id
      WHERE position.id = OLD.statementPosition_id) = 2
BEGIN
  SELECT RAISE(FAIL, 'stockPortfolioStatementSubBalance is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_PORTFOLIO_STATEMENT_POSITION_BLOCK_INSERT]
CREATE TRIGGER block_stockportfoliostatementposition_insert
BEFORE INSERT ON stockPortfolioStatementPosition
WHEN (SELECT statementStatus FROM stockPortfolioStatement WHERE id = NEW.statement_id) = 2
BEGIN
  SELECT RAISE(FAIL, 'stockPortfolioStatementPosition is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_PORTFOLIO_STATEMENT_SUB_BALANCE_BLOCK_INSERT]
CREATE TRIGGER block_stockportfoliostatementsubbalance_insert
BEFORE INSERT ON stockPortfolioStatementSubBalance
WHEN (SELECT statement.statementStatus
      FROM stockPortfolioStatementPosition position
      JOIN stockPortfolioStatement statement ON statement.id = position.statement_id
      WHERE position.id = NEW.statementPosition_id) = 2
BEGIN
  SELECT RAISE(FAIL, 'stockPortfolioStatementSubBalance is immutable');
END;

[SQL_SETUP_CREATE_STOCK_TRANSACTION]
CREATE TABLE stockTransaction (
  id INTEGER PRIMARY KEY,
  portfolio_id INTEGER NOT NULL,
  source_id INTEGER NOT NULL,
  importRecord_id INTEGER,
  transactionType INTEGER NOT NULL,
  transactionStatus INTEGER NOT NULL,
  tradeAt TEXT NOT NULL CHECK (tradeAt IS strftime('%Y-%m-%dT%H:%M:%f', tradeAt, '+0 days')),
  settlementDueAt TEXT CHECK (settlementDueAt IS strftime('%Y-%m-%dT%H:%M:%f', settlementDueAt, '+0 days')),
  settledAt TEXT CHECK (settledAt IS strftime('%Y-%m-%dT%H:%M:%f', settledAt, '+0 days')),
  cashValueAt TEXT CHECK (cashValueAt IS strftime('%Y-%m-%dT%H:%M:%f', cashValueAt, '+0 days')),
  providerBookedAt TEXT CHECK (providerBookedAt IS strftime('%Y-%m-%dT%H:%M:%f', providerBookedAt, '+0 days')),
  settlementDateInferred INTEGER NOT NULL DEFAULT 0,
  reversalOfTransaction_id INTEGER UNIQUE,
  reconciliationStatement_id INTEGER,
  fingerprint TEXT,
  editableFieldMask INTEGER NOT NULL DEFAULT 0,
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  FOREIGN KEY(portfolio_id) REFERENCES stockPortfolio(id) ON DELETE CASCADE,
  FOREIGN KEY(source_id) REFERENCES stockDataSource(id),
  FOREIGN KEY(importRecord_id) REFERENCES stockImportRecord(id),
  FOREIGN KEY(reversalOfTransaction_id) REFERENCES stockTransaction(id) ON DELETE RESTRICT,
  FOREIGN KEY(reconciliationStatement_id) REFERENCES stockPortfolioStatement(id) ON DELETE RESTRICT,
  UNIQUE (id, portfolio_id),
  CHECK (transactionType BETWEEN 1 AND 18),
  CHECK (transactionStatus BETWEEN 1 AND 4),
  CHECK ((transactionStatus = 2 AND settledAt IS NOT NULL)
      OR (transactionStatus <> 2 AND settledAt IS NULL)),
  CHECK (settlementDueAt IS NULL OR tradeAt <= settlementDueAt),
  CHECK (settledAt IS NULL OR tradeAt <= settledAt),
  CHECK (settlementDateInferred IN (0, 1)),
  CHECK (editableFieldMask BETWEEN 0 AND 4095),
  CHECK (settlementDateInferred = 0 OR settledAt IS NOT NULL OR transactionStatus = 3),
  CHECK (reversalOfTransaction_id <> id),
  CHECK (importRecord_id IS NULL OR fingerprint IS NOT NULL));

[SQL_SETUP_CREATE_INDEX_STOCK_TRANSACTION_PORTFOLIO_DATE]
CREATE INDEX idx_stocktransaction_portfolio_date
ON stockTransaction (portfolio_id, settledAt, tradeAt, id);

[SQL_SETUP_CREATE_INDEX_STOCK_TRANSACTION_FINGERPRINT]
CREATE INDEX idx_stocktransaction_fingerprint
ON stockTransaction (portfolio_id, source_id, fingerprint)
WHERE fingerprint IS NOT NULL;

[SQL_SETUP_CREATE_VIEW_STOCK_FINAL_TRANSACTION]
CREATE VIEW stockFinalTransaction AS
SELECT transactionEntry.id, transactionEntry.editableFieldMask
FROM stockTransaction transactionEntry
LEFT JOIN stockImportRecord importRecord ON importRecord.id = transactionEntry.importRecord_id
LEFT JOIN stockImportBatch importBatch ON importBatch.id = importRecord.importBatch_id
WHERE (transactionEntry.importRecord_id IS NULL AND transactionEntry.transactionStatus <> 1)
   OR importBatch.importStatus = 3;

[SQL_SETUP_CREATE_STOCK_TRANSACTION_EXTERNAL_REFERENCE]
CREATE TABLE stockTransactionExternalReference (
  id INTEGER PRIMARY KEY,
  transaction_id INTEGER NOT NULL,
  portfolio_id INTEGER NOT NULL,
  source_id INTEGER NOT NULL,
  referenceType TEXT NOT NULL,
  referenceValue TEXT NOT NULL COLLATE NOCASE,
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  FOREIGN KEY(transaction_id, portfolio_id) REFERENCES stockTransaction(id, portfolio_id) ON DELETE CASCADE,
  FOREIGN KEY(source_id) REFERENCES stockDataSource(id),
  UNIQUE (portfolio_id, source_id, referenceType, referenceValue),
  CHECK (TRIM(referenceType) <> ''),
  CHECK (TRIM(referenceValue) <> ''));

[SQL_SETUP_CREATE_STOCK_TRANSACTION_SECURITY_LEG]
CREATE TABLE stockTransactionSecurityLeg (
  id INTEGER PRIMARY KEY,
  transaction_id INTEGER NOT NULL,
  legNumber INTEGER NOT NULL,
  security_id INTEGER NOT NULL,
  legRole INTEGER NOT NULL,
  quantityE9 INTEGER NOT NULL CHECK (typeof(quantityE9) = 'integer'),
  quantityType INTEGER NOT NULL,
  priceE8 INTEGER CHECK (priceE8 IS NULL OR typeof(priceE8) = 'integer'),
  priceCurrency INTEGER,
  quotationType INTEGER,
  priceBasis INTEGER,
  accruedInterestDays INTEGER,
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  FOREIGN KEY(transaction_id) REFERENCES stockTransaction(id) ON DELETE CASCADE,
  FOREIGN KEY(security_id) REFERENCES stockSecurity(id) ON DELETE RESTRICT,
  UNIQUE (transaction_id, legNumber),
  CHECK (legNumber > 0),
  CHECK (legRole BETWEEN 1 AND 4),
  CHECK (legRole = 2 OR quantityE9 <> 0),
  CHECK (quantityType BETWEEN 1 AND 2),
  CHECK ((priceE8 IS NULL AND priceCurrency IS NULL AND quotationType IS NULL AND priceBasis IS NULL)
      OR (priceE8 IS NOT NULL AND priceCurrency IS NOT NULL AND quotationType IS NOT NULL)),
  CHECK (quotationType BETWEEN 1 AND 3),
  CHECK (priceBasis BETWEEN 1 AND 2),
  CHECK ((quotationType = 2 AND priceBasis IS NOT NULL)
      OR quotationType IS NULL
      OR (quotationType <> 2 AND priceBasis IS NULL)),
  CHECK (accruedInterestDays >= 0),
  CHECK (priceCurrency BETWEEN 1 AND 40));

[SQL_SETUP_CREATE_INDEX_STOCK_TRANSACTION_SECURITY_LEG_POSITION]
CREATE INDEX idx_stocktransactionsecurityleg_position
ON stockTransactionSecurityLeg (security_id, transaction_id, quantityType);

[SQL_SETUP_CREATE_STOCK_TRANSACTION_CASH_LEG]
CREATE TABLE stockTransactionCashLeg (
  id INTEGER PRIMARY KEY,
  transaction_id INTEGER NOT NULL,
  legNumber INTEGER NOT NULL,
  account_id INTEGER NOT NULL,
  booking_id INTEGER,
  legRole INTEGER NOT NULL,
  amountMinor INTEGER NOT NULL CHECK (typeof(amountMinor) = 'integer'),
  currency INTEGER NOT NULL,
  exchangeRate_id INTEGER,
  valueAt TEXT CHECK (valueAt IS strftime('%Y-%m-%dT%H:%M:%f', valueAt, '+0 days')),
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  FOREIGN KEY(transaction_id) REFERENCES stockTransaction(id) ON DELETE CASCADE,
  FOREIGN KEY(account_id) REFERENCES bankAccount(id) ON DELETE RESTRICT,
  FOREIGN KEY(booking_id) REFERENCES booking(id) ON DELETE SET NULL,
  FOREIGN KEY(exchangeRate_id) REFERENCES stockExchangeRate(id) ON DELETE RESTRICT,
  UNIQUE (transaction_id, legNumber),
  CHECK (legNumber > 0),
  CHECK (legRole BETWEEN 1 AND 9),
  CHECK (amountMinor <> 0),
  CHECK (currency BETWEEN 1 AND 40));

[SQL_SETUP_CREATE_INDEX_STOCK_TRANSACTION_CASH_LEG_BOOKING]
CREATE INDEX idx_stocktransactioncashleg_booking
ON stockTransactionCashLeg (booking_id)
WHERE booking_id IS NOT NULL;

[SQL_SETUP_CREATE_INDEX_STOCK_TRANSACTION_CASH_LEG_ACCOUNT]
CREATE INDEX idx_stocktransactioncashleg_account
ON stockTransactionCashLeg (account_id, valueAt, transaction_id);

[SQL_SETUP_CREATE_STOCK_TRANSACTION_METADATA]
CREATE TABLE stockTransactionMetadata (
  transaction_id INTEGER PRIMARY KEY,
  note TEXT,
  tags TEXT,
  updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
  FOREIGN KEY(transaction_id) REFERENCES stockTransaction(id) ON DELETE CASCADE);

[SQL_SETUP_CREATE_TRIGGER_STOCK_TRANSACTION_METADATA_VALIDATE_INSERT]
CREATE TRIGGER validate_final_stocktransactionmetadata_insert
BEFORE INSERT ON stockTransactionMetadata
WHEN EXISTS (SELECT 1 FROM stockFinalTransaction finalEntry WHERE finalEntry.id = NEW.transaction_id)
  AND ((SELECT editableFieldMask FROM stockTransaction WHERE id = NEW.transaction_id) & 2048) = 0
BEGIN
  SELECT RAISE(FAIL, 'stockTransactionMetadata is not editable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_TRANSACTION_METADATA_VALIDATE_UPDATE]
CREATE TRIGGER validate_final_stocktransactionmetadata_update
BEFORE UPDATE ON stockTransactionMetadata
WHEN EXISTS (SELECT 1 FROM stockFinalTransaction finalEntry WHERE finalEntry.id = OLD.transaction_id)
  AND ((SELECT editableFieldMask FROM stockTransaction WHERE id = OLD.transaction_id) & 2048) = 0
BEGIN
  SELECT RAISE(FAIL, 'stockTransactionMetadata is not editable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_TRANSACTION_METADATA_VALIDATE_DELETE]
CREATE TRIGGER validate_final_stocktransactionmetadata_delete
BEFORE DELETE ON stockTransactionMetadata
WHEN EXISTS (SELECT 1 FROM stockFinalTransaction finalEntry WHERE finalEntry.id = OLD.transaction_id)
  AND ((SELECT editableFieldMask FROM stockTransaction WHERE id = OLD.transaction_id) & 2048) = 0
BEGIN
  SELECT RAISE(FAIL, 'stockTransactionMetadata is not editable');
END;

[SQL_SETUP_CREATE_VIEW_STOCK_IMMUTABLE_TRANSACTION]
CREATE VIEW stockImmutableTransaction AS
SELECT finalEntry.id
FROM stockFinalTransaction finalEntry
WHERE finalEntry.editableFieldMask = 0;

[SQL_SETUP_CREATE_TRIGGER_STOCK_TRANSACTION_VALIDATE_INSERT]
CREATE TRIGGER validate_stocktransaction_insert
BEFORE INSERT ON stockTransaction
WHEN ((SELECT sourceType FROM stockDataSource WHERE id = NEW.source_id) <> 1
      AND NEW.importRecord_id IS NULL)
    OR (NEW.importRecord_id IS NOT NULL AND NOT EXISTS (
      SELECT 1
      FROM stockImportRecord importRecord
      JOIN stockImportBatch importBatch ON importBatch.id = importRecord.importBatch_id
      WHERE importRecord.id = NEW.importRecord_id
        AND importBatch.source_id = NEW.source_id
        AND importBatch.importStatus = 2))
    OR (NEW.transactionStatus = 2 AND NEW.importRecord_id IS NULL)
    OR (NEW.transactionType = 18 AND NEW.reversalOfTransaction_id IS NULL)
    OR (NEW.transactionType <> 18 AND NEW.reversalOfTransaction_id IS NOT NULL)
    OR (NEW.transactionType = 8 AND NEW.reconciliationStatement_id IS NULL)
    OR (NEW.transactionType <> 8 AND NEW.reconciliationStatement_id IS NOT NULL)
    OR (NEW.reversalOfTransaction_id IS NOT NULL AND NOT EXISTS (
      SELECT 1
      FROM stockTransaction original
      WHERE original.id = NEW.reversalOfTransaction_id
        AND original.portfolio_id = NEW.portfolio_id
        AND original.transactionType <> 18))
    OR (NEW.reconciliationStatement_id IS NOT NULL AND NOT EXISTS (
      SELECT 1
      FROM stockPortfolioStatement statement
      WHERE statement.id = NEW.reconciliationStatement_id
        AND statement.portfolio_id = NEW.portfolio_id))
BEGIN
  SELECT RAISE(FAIL, 'invalid reversal or reconciliation transaction');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_TRANSACTION_VALIDATE_UPDATE]
CREATE TRIGGER validate_stocktransaction_update
BEFORE UPDATE ON stockTransaction
WHEN (((SELECT sourceType FROM stockDataSource WHERE id = NEW.source_id) <> 1
          AND NEW.importRecord_id IS NULL)
      OR (NEW.importRecord_id IS NOT NULL AND NOT EXISTS (
        SELECT 1
        FROM stockImportRecord importRecord
        JOIN stockImportBatch importBatch ON importBatch.id = importRecord.importBatch_id
        WHERE importRecord.id = NEW.importRecord_id
          AND importBatch.source_id = NEW.source_id
          AND importBatch.importStatus IN (2, 3)))
      OR (OLD.transactionStatus = 1
        AND NEW.transactionStatus = 2
        AND NOT EXISTS (
          SELECT 1 FROM stockTransactionSecurityLeg securityLeg WHERE securityLeg.transaction_id = OLD.id)
        AND NOT EXISTS (
          SELECT 1 FROM stockTransactionCashLeg cashLeg WHERE cashLeg.transaction_id = OLD.id))
      OR (NEW.transactionType = 18 AND NEW.reversalOfTransaction_id IS NULL)
      OR (NEW.transactionType <> 18 AND NEW.reversalOfTransaction_id IS NOT NULL)
      OR (NEW.transactionType = 8 AND NEW.reconciliationStatement_id IS NULL)
      OR (NEW.transactionType <> 8 AND NEW.reconciliationStatement_id IS NOT NULL)
      OR (NEW.reversalOfTransaction_id IS NOT NULL AND NOT EXISTS (
        SELECT 1
        FROM stockTransaction original
        WHERE original.id = NEW.reversalOfTransaction_id
          AND original.portfolio_id = NEW.portfolio_id
          AND original.transactionType <> 18))
      OR (NEW.reconciliationStatement_id IS NOT NULL AND NOT EXISTS (
        SELECT 1
        FROM stockPortfolioStatement statement
        WHERE statement.id = NEW.reconciliationStatement_id
          AND statement.portfolio_id = NEW.portfolio_id)))
BEGIN
  SELECT RAISE(FAIL, 'invalid reversal or reconciliation transaction');
END;

[SQL_STOCK_TRANSACTION_NOT_DELIVERY_TRANSFER]
-- Reclassify cash-free deliveries without replacing their original legs or import identity.
NOT (
  OLD.transactionStatus = 2 AND NEW.transactionStatus = 2
  AND ((OLD.transactionType = 5 AND NEW.transactionType = 3)
    OR (OLD.transactionType = 6 AND NEW.transactionType = 4))
  AND (NEW.id, NEW.portfolio_id, NEW.source_id, NEW.importRecord_id, NEW.providerBookedAt,
       NEW.settlementDateInferred, NEW.reversalOfTransaction_id, NEW.reconciliationStatement_id,
       NEW.fingerprint, NEW.editableFieldMask, NEW.createdAt)
   IS (OLD.id, OLD.portfolio_id, OLD.source_id, OLD.importRecord_id, OLD.providerBookedAt,
       OLD.settlementDateInferred, OLD.reversalOfTransaction_id, OLD.reconciliationStatement_id,
       OLD.fingerprint, OLD.editableFieldMask, OLD.createdAt)
  AND EXISTS (SELECT 1 FROM stockTransactionSecurityLeg WHERE transaction_id = OLD.id)
  AND NOT EXISTS (SELECT 1 FROM stockTransactionCashLeg WHERE transaction_id = OLD.id)
  AND NOT EXISTS (SELECT 1 FROM stockTransactionSecurityLeg
    WHERE transaction_id = OLD.id AND (legRole <> 1
      OR (OLD.transactionType = 5 AND quantityE9 <= 0)
      OR (OLD.transactionType = 6 AND quantityE9 >= 0))))

[SQL_STOCK_TRANSACTION_NOT_CANCELLATION]
NOT (
    OLD.transactionStatus = 2
    AND NEW.transactionStatus = 3
    AND NEW.settledAt IS NULL
    AND NEW.portfolio_id IS OLD.portfolio_id
    AND NEW.source_id IS OLD.source_id
    AND NEW.importRecord_id IS OLD.importRecord_id
    AND NEW.transactionType IS OLD.transactionType
    AND NEW.tradeAt IS OLD.tradeAt
    AND NEW.settlementDueAt IS OLD.settlementDueAt
    AND NEW.cashValueAt IS OLD.cashValueAt
    AND NEW.providerBookedAt IS OLD.providerBookedAt
    AND NEW.settlementDateInferred IS OLD.settlementDateInferred
    AND NEW.reversalOfTransaction_id IS OLD.reversalOfTransaction_id
    AND NEW.reconciliationStatement_id IS OLD.reconciliationStatement_id
    AND NEW.fingerprint IS OLD.fingerprint
    AND NEW.editableFieldMask IS OLD.editableFieldMask)

[SQL_SETUP_CREATE_TRIGGER_STOCK_TRANSACTION_BLOCK_UPDATE]
CREATE TRIGGER block_immutable_stocktransaction_update
BEFORE UPDATE ON stockTransaction
WHEN EXISTS (SELECT 1 FROM stockImmutableTransaction immutable WHERE immutable.id = OLD.id)
  AND ${SQL_STOCK_TRANSACTION_NOT_DELIVERY_TRANSFER}
  AND ${SQL_STOCK_TRANSACTION_NOT_CANCELLATION}
BEGIN
  SELECT RAISE(FAIL, 'settled or imported stockTransaction is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_TRANSACTION_BLOCK_EDIT_MASK_UPDATE]
CREATE TRIGGER block_final_stocktransaction_editmask_update
BEFORE UPDATE OF editableFieldMask ON stockTransaction
WHEN EXISTS (SELECT 1 FROM stockFinalTransaction finalEntry WHERE finalEntry.id = OLD.id)
  AND NEW.editableFieldMask IS NOT OLD.editableFieldMask
BEGIN
  SELECT RAISE(FAIL, 'editableFieldMask of final stockTransaction is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_TRANSACTION_VALIDATE_MASKED_UPDATE]
CREATE TRIGGER validate_final_stocktransaction_masked_update
BEFORE UPDATE ON stockTransaction
WHEN EXISTS (SELECT 1 FROM stockFinalTransaction finalEntry WHERE finalEntry.id = OLD.id)
  AND ${SQL_STOCK_TRANSACTION_NOT_DELIVERY_TRANSFER}
  AND ${SQL_STOCK_TRANSACTION_NOT_CANCELLATION}
  AND (
    NEW.portfolio_id IS NOT OLD.portfolio_id
    OR NEW.source_id IS NOT OLD.source_id
    OR NEW.importRecord_id IS NOT OLD.importRecord_id
    OR NEW.transactionStatus IS NOT OLD.transactionStatus
    OR NEW.providerBookedAt IS NOT OLD.providerBookedAt
    OR NEW.reversalOfTransaction_id IS NOT OLD.reversalOfTransaction_id
    OR NEW.reconciliationStatement_id IS NOT OLD.reconciliationStatement_id
    OR NEW.fingerprint IS NOT OLD.fingerprint
    OR NEW.createdAt IS NOT OLD.createdAt
    OR (NEW.transactionType IS NOT OLD.transactionType AND (OLD.editableFieldMask & 1) = 0)
    OR (NEW.tradeAt IS NOT OLD.tradeAt AND (OLD.editableFieldMask & 2) = 0)
    OR ((NEW.settlementDueAt IS NOT OLD.settlementDueAt
        OR NEW.settledAt IS NOT OLD.settledAt
        OR NEW.cashValueAt IS NOT OLD.cashValueAt
        OR NEW.settlementDateInferred IS NOT OLD.settlementDateInferred)
      AND (OLD.editableFieldMask & 4) = 0))
BEGIN
  SELECT RAISE(FAIL, 'stockTransaction field is not editable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_TRANSACTION_BLOCK_DELETE]
CREATE TRIGGER block_immutable_stocktransaction_delete
BEFORE DELETE ON stockTransaction
WHEN EXISTS (SELECT 1 FROM stockFinalTransaction finalEntry WHERE finalEntry.id = OLD.id)
BEGIN
  SELECT RAISE(FAIL, 'final stockTransaction must be cancelled instead of deleted');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_TRANSACTION_EXTERNAL_REFERENCE_BLOCK_UPDATE]
CREATE TRIGGER block_immutable_stocktransactionreference_update
BEFORE UPDATE ON stockTransactionExternalReference
WHEN EXISTS (SELECT 1 FROM stockFinalTransaction finalEntry WHERE finalEntry.id = OLD.transaction_id)
BEGIN
  SELECT RAISE(FAIL, 'reference of settled or imported transaction is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_TRANSACTION_EXTERNAL_REFERENCE_BLOCK_DELETE]
CREATE TRIGGER block_immutable_stocktransactionreference_delete
BEFORE DELETE ON stockTransactionExternalReference
WHEN EXISTS (SELECT 1 FROM stockFinalTransaction finalEntry WHERE finalEntry.id = OLD.transaction_id)
BEGIN
  SELECT RAISE(FAIL, 'reference of settled or imported transaction is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_TRANSACTION_EXTERNAL_REFERENCE_BLOCK_INSERT]
CREATE TRIGGER block_immutable_stocktransactionreference_insert
BEFORE INSERT ON stockTransactionExternalReference
WHEN EXISTS (SELECT 1 FROM stockFinalTransaction finalEntry WHERE finalEntry.id = NEW.transaction_id)
BEGIN
  SELECT RAISE(FAIL, 'reference of settled or imported transaction is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_SECURITY_LEG_VALIDATE_INSERT]
CREATE TRIGGER validate_stocktransactionsecurityleg_insert
BEFORE INSERT ON stockTransactionSecurityLeg
WHEN NEW.quantityType = 2
    AND (SELECT nominalCurrency FROM stockSecurity WHERE id = NEW.security_id) IS NULL
BEGIN
  SELECT RAISE(FAIL, 'nominal security leg requires a nominal currency');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_SECURITY_LEG_VALIDATE_MASKED_UPDATE]
CREATE TRIGGER validate_final_stocktransactionsecurityleg_masked_update
BEFORE UPDATE ON stockTransactionSecurityLeg
WHEN EXISTS (SELECT 1 FROM stockFinalTransaction finalEntry WHERE finalEntry.id = OLD.transaction_id)
  AND (
    NEW.transaction_id IS NOT OLD.transaction_id
    OR NEW.legNumber IS NOT OLD.legNumber
    OR NEW.legRole IS NOT OLD.legRole
    OR NEW.createdAt IS NOT OLD.createdAt
    OR (NEW.security_id IS NOT OLD.security_id
      AND ((SELECT editableFieldMask FROM stockTransaction WHERE id = OLD.transaction_id) & 8) = 0)
    OR ((NEW.quantityE9 IS NOT OLD.quantityE9 OR NEW.quantityType IS NOT OLD.quantityType)
      AND ((SELECT editableFieldMask FROM stockTransaction WHERE id = OLD.transaction_id) & 16) = 0)
    OR ((NEW.priceE8 IS NOT OLD.priceE8
        OR NEW.quotationType IS NOT OLD.quotationType
        OR NEW.priceBasis IS NOT OLD.priceBasis)
      AND ((SELECT editableFieldMask FROM stockTransaction WHERE id = OLD.transaction_id) & 32) = 0)
    OR (NEW.priceCurrency IS NOT OLD.priceCurrency
      AND ((SELECT editableFieldMask FROM stockTransaction WHERE id = OLD.transaction_id) & 64) = 0)
    OR (NEW.accruedInterestDays IS NOT OLD.accruedInterestDays
      AND ((SELECT editableFieldMask FROM stockTransaction WHERE id = OLD.transaction_id) & 1024) = 0))
BEGIN
  SELECT RAISE(FAIL, 'stockTransactionSecurityLeg field is not editable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_SECURITY_LEG_BLOCK_FINAL_INSERT]
CREATE TRIGGER block_final_stocktransactionsecurityleg_insert
BEFORE INSERT ON stockTransactionSecurityLeg
WHEN EXISTS (SELECT 1 FROM stockFinalTransaction finalEntry WHERE finalEntry.id = NEW.transaction_id)
BEGIN
  SELECT RAISE(FAIL, 'security leg cannot be added to final stockTransaction');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_SECURITY_LEG_BLOCK_FINAL_DELETE]
CREATE TRIGGER block_final_stocktransactionsecurityleg_delete
BEFORE DELETE ON stockTransactionSecurityLeg
WHEN EXISTS (SELECT 1 FROM stockFinalTransaction finalEntry WHERE finalEntry.id = OLD.transaction_id)
BEGIN
  SELECT RAISE(FAIL, 'security leg cannot be removed from final stockTransaction');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_SECURITY_LEG_BLOCK_UPDATE]
CREATE TRIGGER block_immutable_stocktransactionsecurityleg_update
BEFORE UPDATE ON stockTransactionSecurityLeg
WHEN EXISTS (SELECT 1 FROM stockImmutableTransaction immutable WHERE immutable.id = OLD.transaction_id)
BEGIN
  SELECT RAISE(FAIL, 'security leg of settled or imported transaction is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_SECURITY_LEG_BLOCK_DELETE]
CREATE TRIGGER block_immutable_stocktransactionsecurityleg_delete
BEFORE DELETE ON stockTransactionSecurityLeg
WHEN EXISTS (SELECT 1 FROM stockImmutableTransaction immutable WHERE immutable.id = OLD.transaction_id)
BEGIN
  SELECT RAISE(FAIL, 'security leg of settled or imported transaction is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_SECURITY_LEG_BLOCK_INSERT]
CREATE TRIGGER block_immutable_stocktransactionsecurityleg_insert
BEFORE INSERT ON stockTransactionSecurityLeg
WHEN EXISTS (SELECT 1 FROM stockImmutableTransaction immutable WHERE immutable.id = NEW.transaction_id)
BEGIN
  SELECT RAISE(FAIL, 'security leg of settled or imported transaction is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_CASH_LEG_VALIDATE_BOOKING_INSERT]
CREATE TRIGGER validate_stocktransactioncashleg_booking_insert
BEFORE INSERT ON stockTransactionCashLeg
WHEN NEW.booking_id IS NOT NULL
    AND NOT EXISTS (
      SELECT 1
      FROM booking linkedBooking
      WHERE linkedBooking.id = NEW.booking_id
        AND linkedBooking.account_id = NEW.account_id)
BEGIN
  SELECT RAISE(FAIL, 'cash leg and booking must use the same bankAccount');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_CASH_LEG_VALIDATE_BOOKING_UPDATE]
CREATE TRIGGER validate_stocktransactioncashleg_booking_update
BEFORE UPDATE OF account_id, booking_id ON stockTransactionCashLeg
WHEN NEW.booking_id IS NOT NULL
    AND NOT EXISTS (
      SELECT 1
      FROM booking linkedBooking
      WHERE linkedBooking.id = NEW.booking_id
        AND linkedBooking.account_id = NEW.account_id)
BEGIN
  SELECT RAISE(FAIL, 'cash leg and booking must use the same bankAccount');
END;

[SQL_STOCK_CASH_LEG_NOT_BOOKING_REFERENCE_UPDATE]
-- Allow initial settlement assignment or ON DELETE SET NULL without changing economic data.
NOT (
  ((OLD.booking_id IS NOT NULL AND NEW.booking_id IS NULL
    AND NOT EXISTS (SELECT 1 FROM booking WHERE id = OLD.booking_id))
   OR (OLD.booking_id IS NULL AND NEW.booking_id IS NOT NULL
    AND EXISTS (SELECT 1 FROM stockTransaction WHERE id = OLD.transaction_id AND transactionStatus = 2)))
  AND (NEW.id, NEW.transaction_id, NEW.legNumber, NEW.account_id, NEW.legRole,
       NEW.amountMinor, NEW.currency, NEW.exchangeRate_id, NEW.valueAt, NEW.createdAt)
   IS (OLD.id, OLD.transaction_id, OLD.legNumber, OLD.account_id, OLD.legRole,
       OLD.amountMinor, OLD.currency, OLD.exchangeRate_id, OLD.valueAt, OLD.createdAt))

[SQL_SETUP_CREATE_TRIGGER_STOCK_CASH_LEG_VALIDATE_MASKED_UPDATE]
CREATE TRIGGER validate_final_stocktransactioncashleg_masked_update
BEFORE UPDATE ON stockTransactionCashLeg
WHEN EXISTS (SELECT 1 FROM stockFinalTransaction finalEntry WHERE finalEntry.id = OLD.transaction_id)
  AND ${SQL_STOCK_CASH_LEG_NOT_BOOKING_REFERENCE_UPDATE}
  AND (
    NEW.transaction_id IS NOT OLD.transaction_id
    OR NEW.legNumber IS NOT OLD.legNumber
    OR NEW.legRole IS NOT OLD.legRole
    OR NEW.createdAt IS NOT OLD.createdAt
    OR ((NEW.account_id IS NOT OLD.account_id OR NEW.booking_id IS NOT OLD.booking_id)
      AND (SELECT editableFieldMask FROM stockTransaction WHERE id = OLD.transaction_id) <> 4095)
    OR (NEW.currency IS NOT OLD.currency
      AND ((SELECT editableFieldMask FROM stockTransaction WHERE id = OLD.transaction_id) & 64) = 0)
    OR (NEW.exchangeRate_id IS NOT OLD.exchangeRate_id
      AND ((SELECT editableFieldMask FROM stockTransaction WHERE id = OLD.transaction_id) & 128) = 0)
    OR (NEW.valueAt IS NOT OLD.valueAt
      AND ((SELECT editableFieldMask FROM stockTransaction WHERE id = OLD.transaction_id) & 4) = 0)
    OR (NEW.amountMinor IS NOT OLD.amountMinor
      AND CASE OLD.legRole
        WHEN 2 THEN ((SELECT editableFieldMask FROM stockTransaction WHERE id = OLD.transaction_id) & 256) = 0
        WHEN 3 THEN ((SELECT editableFieldMask FROM stockTransaction WHERE id = OLD.transaction_id) & 512) = 0
        WHEN 4 THEN ((SELECT editableFieldMask FROM stockTransaction WHERE id = OLD.transaction_id) & 1024) = 0
        WHEN 8 THEN ((SELECT editableFieldMask FROM stockTransaction WHERE id = OLD.transaction_id) & 128) = 0
        ELSE ((SELECT editableFieldMask FROM stockTransaction WHERE id = OLD.transaction_id) & 32) = 0
      END))
BEGIN
  SELECT RAISE(FAIL, 'stockTransactionCashLeg field is not editable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_CASH_LEG_VALIDATE_MASKED_INSERT]
CREATE TRIGGER validate_final_stocktransactioncashleg_masked_insert
BEFORE INSERT ON stockTransactionCashLeg
WHEN EXISTS (SELECT 1 FROM stockFinalTransaction finalEntry WHERE finalEntry.id = NEW.transaction_id)
  AND CASE NEW.legRole
    WHEN 2 THEN ((SELECT editableFieldMask FROM stockTransaction WHERE id = NEW.transaction_id) & 256) = 0
    WHEN 3 THEN ((SELECT editableFieldMask FROM stockTransaction WHERE id = NEW.transaction_id) & 512) = 0
    WHEN 4 THEN ((SELECT editableFieldMask FROM stockTransaction WHERE id = NEW.transaction_id) & 1024) = 0
    WHEN 8 THEN ((SELECT editableFieldMask FROM stockTransaction WHERE id = NEW.transaction_id) & 128) = 0
    ELSE ((SELECT editableFieldMask FROM stockTransaction WHERE id = NEW.transaction_id) & 32) = 0
  END
BEGIN
  SELECT RAISE(FAIL, 'stockTransactionCashLeg is not editable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_CASH_LEG_VALIDATE_MASKED_DELETE]
CREATE TRIGGER validate_final_stocktransactioncashleg_masked_delete
BEFORE DELETE ON stockTransactionCashLeg
WHEN EXISTS (SELECT 1 FROM stockFinalTransaction finalEntry WHERE finalEntry.id = OLD.transaction_id)
  AND CASE OLD.legRole
    WHEN 2 THEN ((SELECT editableFieldMask FROM stockTransaction WHERE id = OLD.transaction_id) & 256) = 0
    WHEN 3 THEN ((SELECT editableFieldMask FROM stockTransaction WHERE id = OLD.transaction_id) & 512) = 0
    WHEN 4 THEN ((SELECT editableFieldMask FROM stockTransaction WHERE id = OLD.transaction_id) & 1024) = 0
    WHEN 8 THEN ((SELECT editableFieldMask FROM stockTransaction WHERE id = OLD.transaction_id) & 128) = 0
    ELSE ((SELECT editableFieldMask FROM stockTransaction WHERE id = OLD.transaction_id) & 32) = 0
  END
BEGIN
  SELECT RAISE(FAIL, 'stockTransactionCashLeg is not editable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_CASH_LEG_BLOCK_UPDATE]
CREATE TRIGGER block_immutable_stocktransactioncashleg_update
BEFORE UPDATE ON stockTransactionCashLeg
WHEN EXISTS (SELECT 1 FROM stockImmutableTransaction immutable WHERE immutable.id = OLD.transaction_id)
  AND ${SQL_STOCK_CASH_LEG_NOT_BOOKING_REFERENCE_UPDATE}
BEGIN
  SELECT RAISE(FAIL, 'cash leg of settled or imported transaction is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_CASH_LEG_BLOCK_DELETE]
CREATE TRIGGER block_immutable_stocktransactioncashleg_delete
BEFORE DELETE ON stockTransactionCashLeg
WHEN EXISTS (SELECT 1 FROM stockImmutableTransaction immutable WHERE immutable.id = OLD.transaction_id)
BEGIN
  SELECT RAISE(FAIL, 'cash leg of settled or imported transaction is immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_CASH_LEG_BLOCK_INSERT]
CREATE TRIGGER block_immutable_stocktransactioncashleg_insert
BEFORE INSERT ON stockTransactionCashLeg
WHEN EXISTS (SELECT 1 FROM stockImmutableTransaction immutable WHERE immutable.id = NEW.transaction_id)
BEGIN
  SELECT RAISE(FAIL, 'cash leg of settled or imported transaction is immutable');
END;

[SQL_SETUP_CREATE_STOCK_SECURITY_EXCHANGE_LINK]
CREATE TABLE stockSecurityExchangeLink (
  id INTEGER PRIMARY KEY,
  sourceLeg_id INTEGER NOT NULL UNIQUE,
  targetLeg_id INTEGER NOT NULL UNIQUE,
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  FOREIGN KEY(sourceLeg_id) REFERENCES stockTransactionSecurityLeg(id) ON DELETE RESTRICT,
  FOREIGN KEY(targetLeg_id) REFERENCES stockTransactionSecurityLeg(id) ON DELETE RESTRICT,
  CHECK (sourceLeg_id <> targetLeg_id));

[SQL_SETUP_CREATE_STOCK_TRANSFER_LINK]
CREATE TABLE stockTransferLink (
  id INTEGER PRIMARY KEY,
  outgoingTransaction_id INTEGER NOT NULL UNIQUE,
  incomingTransaction_id INTEGER NOT NULL UNIQUE,
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  FOREIGN KEY(outgoingTransaction_id) REFERENCES stockTransaction(id) ON DELETE RESTRICT,
  FOREIGN KEY(incomingTransaction_id) REFERENCES stockTransaction(id) ON DELETE RESTRICT,
  CHECK (outgoingTransaction_id <> incomingTransaction_id));

[SQL_SETUP_CREATE_TRIGGER_STOCK_TRANSFER_LINK_VALIDATE]
CREATE TRIGGER validate_stocktransferlink_insert BEFORE INSERT ON stockTransferLink
WHEN NOT EXISTS (
  SELECT 1 FROM stockTransaction outgoing
  JOIN stockTransaction incoming ON incoming.id = NEW.incomingTransaction_id
  JOIN stockTransactionSecurityLeg outLeg ON outLeg.transaction_id = outgoing.id
  JOIN stockTransactionSecurityLeg inLeg ON inLeg.transaction_id = incoming.id
  WHERE outgoing.id = NEW.outgoingTransaction_id
    AND outgoing.transactionType = 4 AND incoming.transactionType = 3
    AND outgoing.transactionStatus = 2 AND incoming.transactionStatus = 2
    AND outgoing.portfolio_id <> incoming.portfolio_id
    AND date(outgoing.settledAt) = date(incoming.settledAt)
    AND outLeg.security_id = inLeg.security_id AND outLeg.quantityType = inLeg.quantityType
    AND outLeg.quantityE9 < 0 AND outLeg.quantityE9 = -inLeg.quantityE9
    AND outLeg.legRole = 1 AND inLeg.legRole = 1
    AND (SELECT COUNT(*) FROM stockTransactionSecurityLeg WHERE transaction_id = outgoing.id) = 1
    AND (SELECT COUNT(*) FROM stockTransactionSecurityLeg WHERE transaction_id = incoming.id) = 1
    AND NOT EXISTS (SELECT 1 FROM stockTransactionCashLeg WHERE transaction_id IN (outgoing.id, incoming.id)))
BEGIN
  SELECT RAISE(FAIL, 'invalid position transfer counterpart');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_TRANSFER_LINK_BLOCK_UPDATE]
CREATE TRIGGER block_stocktransferlink_update BEFORE UPDATE ON stockTransferLink
BEGIN
  SELECT RAISE(FAIL, 'position transfer links are immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_TRANSFER_TRANSACTION_BLOCK_UPDATE]
CREATE TRIGGER block_stocktransfer_transaction_update BEFORE UPDATE ON stockTransaction
WHEN (NEW.transactionType, NEW.transactionStatus, NEW.settledAt, NEW.portfolio_id)
  IS NOT (OLD.transactionType, OLD.transactionStatus, OLD.settledAt, OLD.portfolio_id)
  AND EXISTS (SELECT 1 FROM stockTransferLink
    WHERE outgoingTransaction_id = OLD.id OR incomingTransaction_id = OLD.id)
BEGIN
  SELECT RAISE(FAIL, 'linked position transfer cannot be changed');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_SECURITY_EXCHANGE_LINK_VALIDATE]
CREATE TRIGGER validate_stocksecurityexchangelink_insert
BEFORE INSERT ON stockSecurityExchangeLink
WHEN NOT EXISTS (
  SELECT 1
  FROM stockTransactionSecurityLeg outgoing
  JOIN stockTransaction sourceEntry ON sourceEntry.id = outgoing.transaction_id
  JOIN stockTransactionSecurityLeg incoming ON incoming.id = NEW.targetLeg_id
  JOIN stockTransaction targetEntry ON targetEntry.id = incoming.transaction_id
  WHERE outgoing.id = NEW.sourceLeg_id
    AND outgoing.security_id <> incoming.security_id
    AND outgoing.quantityE9 < 0 AND incoming.quantityE9 = -outgoing.quantityE9
    AND outgoing.quantityType = 1 AND incoming.quantityType = 1
    AND outgoing.legRole = 1 AND incoming.legRole = 1
    AND sourceEntry.portfolio_id = targetEntry.portfolio_id
    AND sourceEntry.transactionStatus = 2 AND targetEntry.transactionStatus = 2
    AND SUBSTR(sourceEntry.settledAt, 1, 10) = SUBSTR(targetEntry.settledAt, 1, 10)
    AND sourceEntry.transactionType IN (4, 6) AND targetEntry.transactionType IN (3, 5)
    AND sourceEntry.importRecord_id IS NOT NULL AND targetEntry.importRecord_id IS NOT NULL
    AND NOT EXISTS (SELECT 1 FROM stockTransactionCashLeg cashLeg
      WHERE cashLeg.transaction_id IN (sourceEntry.id, targetEntry.id))
    AND NOT EXISTS (SELECT 1 FROM stockTransactionSecurityLeg otherLeg
      WHERE otherLeg.transaction_id IN (sourceEntry.id, targetEntry.id)
        AND otherLeg.id NOT IN (NEW.sourceLeg_id, NEW.targetLeg_id)))
BEGIN
  SELECT RAISE(FAIL, 'invalid imported 1:1 security exchange');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_SECURITY_EXCHANGE_LINK_BLOCK_UPDATE]
CREATE TRIGGER block_stocksecurityexchangelink_update
BEFORE UPDATE ON stockSecurityExchangeLink
BEGIN
  SELECT RAISE(FAIL, 'remove the security exchange link before replacing it');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_SECURITY_EXCHANGE_TRANSACTION_BLOCK_UPDATE]
CREATE TRIGGER block_linked_stocktransaction_update
BEFORE UPDATE ON stockTransaction
WHEN (NEW.transactionStatus IS NOT OLD.transactionStatus
    OR NEW.settledAt IS NOT OLD.settledAt OR NEW.tradeAt IS NOT OLD.tradeAt
    OR NEW.portfolio_id IS NOT OLD.portfolio_id OR NEW.transactionType IS NOT OLD.transactionType)
  AND EXISTS (
    SELECT 1 FROM stockSecurityExchangeLink link
    JOIN stockTransactionSecurityLeg leg ON leg.id IN (link.sourceLeg_id, link.targetLeg_id)
    WHERE leg.transaction_id = OLD.id)
BEGIN
  SELECT RAISE(FAIL, 'remove the security exchange link before changing its transaction');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_SECURITY_EXCHANGE_CASH_LEG_BLOCK_INSERT]
CREATE TRIGGER block_linked_stocktransactioncashleg_insert
BEFORE INSERT ON stockTransactionCashLeg
WHEN EXISTS (
  SELECT 1 FROM stockSecurityExchangeLink link
  JOIN stockTransactionSecurityLeg leg ON leg.id IN (link.sourceLeg_id, link.targetLeg_id)
  WHERE leg.transaction_id = NEW.transaction_id)
BEGIN
  SELECT RAISE(FAIL, 'a security exchange cannot have cash legs');
END;

[SQL_SETUP_CREATE_STOCK_CORPORATE_ACTION]
CREATE TABLE stockCorporateAction (
  id INTEGER PRIMARY KEY,
  name TEXT NOT NULL CHECK (LENGTH(TRIM(name)) > 0),
  actionType INTEGER NOT NULL CHECK (actionType BETWEEN 1 AND 4),
  underlyingSecurity_id INTEGER NOT NULL REFERENCES stockSecurity(id),
  rightsSecurity_id INTEGER REFERENCES stockSecurity(id),
  targetSecurity_id INTEGER NOT NULL REFERENCES stockSecurity(id),
  allocationFromE9 INTEGER NOT NULL CHECK (typeof(allocationFromE9) = 'integer') CHECK (allocationFromE9 > 0),
  allocationToE9 INTEGER NOT NULL CHECK (typeof(allocationToE9) = 'integer') CHECK (allocationToE9 > 0),
  ratioFromE9 INTEGER NOT NULL CHECK (typeof(ratioFromE9) = 'integer') CHECK (ratioFromE9 > 0),
  ratioToE9 INTEGER NOT NULL CHECK (typeof(ratioToE9) = 'integer') CHECK (ratioToE9 > 0),
  subscriptionPriceE8 INTEGER CHECK (subscriptionPriceE8 IS NULL OR typeof(subscriptionPriceE8) = 'integer') CHECK (subscriptionPriceE8 >= 0),
  currency INTEGER NOT NULL CHECK (currency BETWEEN 1 AND 40),
  effectiveDate TEXT NOT NULL CHECK (effectiveDate IS date(effectiveDate, '+0 days')),
  endDate TEXT CHECK (endDate IS date(endDate, '+0 days')) CHECK (endDate >= effectiveDate),
  oldNominalE8 INTEGER CHECK (oldNominalE8 IS NULL OR typeof(oldNominalE8) = 'integer') CHECK (oldNominalE8 > 0),
  newNominalE8 INTEGER CHECK (newNominalE8 IS NULL OR typeof(newNominalE8) = 'integer') CHECK (newNominalE8 >= 0),
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  CHECK (rightsSecurity_id IS NULL OR
    (rightsSecurity_id <> underlyingSecurity_id AND rightsSecurity_id <> targetSecurity_id)),
  CHECK (actionType <> 1 OR (rightsSecurity_id IS NOT NULL AND subscriptionPriceE8 IS NOT NULL)),
  CHECK (actionType <> 3 OR (oldNominalE8 IS NOT NULL AND newNominalE8 IS NOT NULL AND newNominalE8 < oldNominalE8)));

[SQL_SETUP_CREATE_STOCK_CORPORATE_ACTION_TRANSACTION]
CREATE TABLE stockCorporateActionTransaction (
  id INTEGER PRIMARY KEY,
  action_id INTEGER NOT NULL REFERENCES stockCorporateAction(id),
  primaryRole INTEGER NOT NULL DEFAULT 1 CHECK (primaryRole = 1),
  booking_id INTEGER UNIQUE REFERENCES booking(id),
  operation INTEGER NOT NULL CHECK (operation BETWEEN 1 AND 10),
  basisAmountE8 INTEGER CHECK (basisAmountE8 IS NULL OR typeof(basisAmountE8) = 'integer') CHECK (basisAmountE8 >= 0),
  referenceQuantityE9 INTEGER NOT NULL CHECK (typeof(referenceQuantityE9) = 'integer') DEFAULT 0 CHECK (referenceQuantityE9 >= 0),
  externalGrossMinor INTEGER CHECK (externalGrossMinor IS NULL OR typeof(externalGrossMinor) = 'integer'),
  externalFeesMinor INTEGER CHECK (externalFeesMinor IS NULL OR typeof(externalFeesMinor) = 'integer') CHECK (externalFeesMinor >= 0),
  externalTaxesMinor INTEGER CHECK (externalTaxesMinor IS NULL OR typeof(externalTaxesMinor) = 'integer') CHECK (externalTaxesMinor >= 0),
  createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
  CHECK (booking_id IS NOT NULL OR (externalGrossMinor IS NULL AND externalFeesMinor IS NULL AND externalTaxesMinor IS NULL)),
  CHECK (booking_id IS NULL OR (externalGrossMinor IS NOT NULL AND externalFeesMinor IS NOT NULL AND externalTaxesMinor IS NOT NULL)),
  CHECK (operation <> 1 OR referenceQuantityE9 > 0),
  -- Require the primary member at commit, allowing head and members to be inserted atomically.
  FOREIGN KEY (id, primaryRole) REFERENCES stockCorporateActionMember(association_id, role)
    DEFERRABLE INITIALLY DEFERRED);

[SQL_SETUP_CREATE_STOCK_CORPORATE_ACTION_MEMBER]
CREATE TABLE stockCorporateActionMember (
  id INTEGER PRIMARY KEY,
  association_id INTEGER NOT NULL REFERENCES stockCorporateActionTransaction(id) ON DELETE CASCADE,
  transaction_id INTEGER NOT NULL UNIQUE REFERENCES stockTransaction(id),
  role INTEGER NOT NULL CHECK (role IN (1, 2)),
  UNIQUE (association_id, role));

[SQL_SETUP_CREATE_TRIGGER_STOCK_CORPORATE_ACTION_BLOCK_UPDATE]
CREATE TRIGGER block_stockcorporateaction_update BEFORE UPDATE ON stockCorporateAction
BEGIN
  SELECT RAISE(FAIL, 'corporate action definitions are immutable');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_CORPORATE_ACTION_MEMBER_VALIDATE]
CREATE TRIGGER validate_stockcorporateactionmember_insert
BEFORE INSERT ON stockCorporateActionMember
WHEN NOT EXISTS (SELECT 1 FROM stockTransaction t
  WHERE t.id = NEW.transaction_id AND t.transactionStatus = 2
    AND NOT EXISTS (SELECT 1 FROM stockCorporateActionMember member
      JOIN stockTransaction other ON other.id = member.transaction_id
      WHERE member.association_id = NEW.association_id
        AND (other.portfolio_id <> t.portfolio_id OR SUBSTR(other.settledAt,1,10) <> SUBSTR(t.settledAt,1,10))))
  -- Insert the optional related member first; the mandatory primary member seals membership.
  OR EXISTS (SELECT 1 FROM stockCorporateActionMember
    WHERE association_id = NEW.association_id AND role = 1)
  OR EXISTS (SELECT 1 FROM stockSecurityExchangeLink link
    JOIN stockTransactionSecurityLeg leg ON leg.id IN (link.sourceLeg_id, link.targetLeg_id)
    WHERE leg.transaction_id = NEW.transaction_id)
BEGIN
  SELECT RAISE(FAIL, 'invalid corporate action member or sealed association');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_CORPORATE_ACTION_MEMBER_BLOCK_UPDATE]
CREATE TRIGGER block_stockcorporateactionmember_update BEFORE UPDATE ON stockCorporateActionMember
BEGIN
  SELECT RAISE(FAIL, 'remove the corporate action association before replacing its members');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_CORPORATE_ACTION_MEMBER_BLOCK_DELETE]
CREATE TRIGGER block_stockcorporateactionmember_delete BEFORE DELETE ON stockCorporateActionMember
WHEN EXISTS (SELECT 1 FROM stockCorporateActionTransaction WHERE id = OLD.association_id)
BEGIN
  SELECT RAISE(FAIL, 'remove the corporate action association before deleting its members');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_CORPORATE_ACTION_ASSOCIATION_BLOCK_UPDATE]
CREATE TRIGGER block_stockcorporateactiontransaction_update BEFORE UPDATE ON stockCorporateActionTransaction
BEGIN
  SELECT RAISE(FAIL, 'remove the corporate action association before replacing it');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_CORPORATE_ACTION_TRANSACTION_BLOCK_UPDATE]
CREATE TRIGGER block_corporateaction_stocktransaction_update BEFORE UPDATE ON stockTransaction
WHEN EXISTS (SELECT 1 FROM stockCorporateActionMember WHERE transaction_id = OLD.id)
BEGIN
  SELECT RAISE(FAIL, 'remove the corporate action association before changing its transaction');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_CORPORATE_ACTION_SECURITY_LEG_BLOCK_INSERT]
CREATE TRIGGER block_corporateaction_stocksecurityleg_insert BEFORE INSERT ON stockTransactionSecurityLeg
WHEN EXISTS (SELECT 1 FROM stockCorporateActionMember WHERE transaction_id = NEW.transaction_id)
BEGIN
  SELECT RAISE(FAIL, 'remove the corporate action association before changing its security legs');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_CORPORATE_ACTION_SECURITY_LEG_BLOCK_UPDATE]
CREATE TRIGGER block_corporateaction_stocksecurityleg_update BEFORE UPDATE ON stockTransactionSecurityLeg
WHEN EXISTS (SELECT 1 FROM stockCorporateActionMember WHERE transaction_id IN (OLD.transaction_id, NEW.transaction_id))
BEGIN
  SELECT RAISE(FAIL, 'remove the corporate action association before changing its security legs');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_CORPORATE_ACTION_SECURITY_LEG_BLOCK_DELETE]
CREATE TRIGGER block_corporateaction_stocksecurityleg_delete BEFORE DELETE ON stockTransactionSecurityLeg
WHEN EXISTS (SELECT 1 FROM stockCorporateActionMember WHERE transaction_id = OLD.transaction_id)
BEGIN
  SELECT RAISE(FAIL, 'remove the corporate action association before changing its security legs');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_CORPORATE_ACTION_CASH_LEG_BLOCK_INSERT]
CREATE TRIGGER block_corporateaction_stockcashleg_insert BEFORE INSERT ON stockTransactionCashLeg
WHEN EXISTS (SELECT 1 FROM stockCorporateActionMember WHERE transaction_id = NEW.transaction_id)
BEGIN
  SELECT RAISE(FAIL, 'remove the corporate action association before changing its cash legs');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_CORPORATE_ACTION_CASH_LEG_BLOCK_UPDATE]
CREATE TRIGGER block_corporateaction_stockcashleg_update BEFORE UPDATE ON stockTransactionCashLeg
WHEN EXISTS (SELECT 1 FROM stockCorporateActionMember WHERE transaction_id IN (OLD.transaction_id, NEW.transaction_id))
  AND ${SQL_STOCK_CASH_LEG_NOT_BOOKING_REFERENCE_UPDATE}
BEGIN
  SELECT RAISE(FAIL, 'remove the corporate action association before changing its cash legs');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_CORPORATE_ACTION_CASH_LEG_BLOCK_DELETE]
CREATE TRIGGER block_corporateaction_stockcashleg_delete BEFORE DELETE ON stockTransactionCashLeg
WHEN EXISTS (SELECT 1 FROM stockCorporateActionMember WHERE transaction_id = OLD.transaction_id)
BEGIN
  SELECT RAISE(FAIL, 'remove the corporate action association before changing its cash legs');
END;

[SQL_SETUP_CREATE_TRIGGER_STOCK_CORPORATE_ACTION_EXCHANGE_LINK_BLOCK_INSERT]
CREATE TRIGGER block_corporateaction_stockexchangelink_insert BEFORE INSERT ON stockSecurityExchangeLink
WHEN EXISTS (SELECT 1 FROM stockCorporateActionMember member
  JOIN stockTransactionSecurityLeg leg ON leg.transaction_id = member.transaction_id
  WHERE leg.id IN (NEW.sourceLeg_id, NEW.targetLeg_id))
BEGIN
  SELECT RAISE(FAIL, 'a corporate action cannot also be a security exchange');
END;

[SQL_SETUP_CREATE_VIEW_STOCK_PORTFOLIO_POSITION]
CREATE VIEW stockPortfolioPosition AS
SELECT
  transactionEntry.portfolio_id,
  securityLeg.security_id,
  securityLeg.quantityType,
  SUM(securityLeg.quantityE9) AS quantityE9,
  MAX(transactionEntry.settledAt) AS lastSettledAt
FROM stockTransaction transactionEntry
JOIN stockTransactionSecurityLeg securityLeg
  ON securityLeg.transaction_id = transactionEntry.id
WHERE transactionEntry.transactionStatus = 2
  AND securityLeg.legRole <> 2
GROUP BY transactionEntry.portfolio_id, securityLeg.security_id, securityLeg.quantityType;
