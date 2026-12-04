[SQL_SELECT_IMPORTED_STOCK_BATCH]
SELECT 1 FROM stockImportBatch
WHERE source_id = ? AND hashAlgorithm = ? AND contentHash = ? AND importStatus = 3
LIMIT 1;

[SQL_SELECT_STOCK_SECURITY_LEGS_BY_PORTFOLIO]
SELECT leg.* FROM stockTransactionSecurityLeg leg
JOIN stockTransaction tx ON tx.id = leg.transaction_id
WHERE tx.portfolio_id = ?
ORDER BY leg.id;

[SQL_SELECT_STOCK_CASH_LEGS_BY_PORTFOLIO]
SELECT leg.* FROM stockTransactionCashLeg leg
JOIN stockTransaction tx ON tx.id = leg.transaction_id
WHERE tx.portfolio_id = ?
ORDER BY leg.id;

[SQL_SELECT_STOCK_SECURITY_PRICE_SUPERSEDING]
SELECT * FROM stockSecurityPrice WHERE supersedesPrice_id = ?;

[SQL_SELECT_STOCK_LATEST_PRICES_BY_PORTFOLIO]
WITH rankedPrices AS (
  SELECT price.*, source.security_id,
         ROW_NUMBER() OVER (
           PARTITION BY source.security_id
           -- Normalize timestamp formats without losing fractional seconds.
           ORDER BY SUBSTR(REPLACE(price.quotedAt, ' ', 'T') || ':00', 1, 19) DESC,
                    SUBSTR(SUBSTR(price.quotedAt, 21) || '000000000', 1, 9) DESC,
                    source.priority, price.id DESC) AS priceRank
  FROM stockSecurityPriceSource source
  JOIN stockSecurityPrice price ON price.priceSource_id = source.id
  WHERE source.enabled = 1
    AND source.security_id IN (
      SELECT security_id FROM stockPortfolioPosition
      WHERE portfolio_id = ? AND quantityE9 <> 0)
    AND price.deleted = 0
    AND NOT EXISTS (
      SELECT 1 FROM stockSecurityPrice replacement
      JOIN stockSecurityPriceSource replacementSource ON replacementSource.id = replacement.priceSource_id
      WHERE replacement.supersedesPrice_id = price.id AND replacementSource.enabled = 1)
)
SELECT * FROM rankedPrices WHERE priceRank = 1;

[SQL_SELECT_STOCK_CASH_LEGS_BY_ACCOUNT_AND_DATE_RANGE]
SELECT * FROM stockTransactionCashLeg
WHERE account_id = ? AND date(valueAt) BETWEEN ? AND ?
ORDER BY id;

[SQL_SELECT_STOCK_CASH_LEGS_BY_BOOKING]
SELECT * FROM stockTransactionCashLeg WHERE booking_id = ?;

[SQL_SELECT_STOCK_SETTLEMENT_BOOKINGS_BY_PORTFOLIO]
${SQL_SELECT_ALL_BOOKINGS_FULL_BASE}
WHERE b.id IN (
  SELECT leg.booking_id FROM stockTransactionCashLeg leg
  JOIN stockTransaction tx ON tx.id = leg.transaction_id
  WHERE tx.portfolio_id = ?);
