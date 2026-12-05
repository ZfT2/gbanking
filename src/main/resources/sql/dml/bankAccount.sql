[SQL_SELECT_ID_BANKACCOUNT_BY_IBAN_OR_NUMBER]
SELECT ba.id, ba.accountName 
FROM bankAccount ba
WHERE (ba.iban = ? OR ba.number = ?);

[SQL_SELECT_ALL_BANKACCOUNTS]
SELECT ba.id, ba.bankAccess_id, ba.parentAccount_id, ba.providerAccountId, ba.accountName, ba.baseCurrency,
  ba.accountType, ba.accountSource, ba.iban, ba.bic, ba.number, ba.subNumber, ba.bankName, ba.blz,
  ba.hbciAccountType, ba.accountLimit, ba.customerId, ba.ownerName, ba.ownerName2, ba.country,
  ba.creditorId, ba.isSepaAccount, ba.isOfflineAccount, ba.accountState, ba.closedAt, ba.balanceMinor, ba.createdAt, ba.updatedAt
FROM bankAccount ba
ORDER BY ba.bankAccess_id, ba.id;

[SQL_SELECT_ALL_ONLINE_BANKACCOUNTS]
SELECT ba.id, ba.bankAccess_id, ba.parentAccount_id, ba.providerAccountId, ba.accountName, ba.baseCurrency, ba.accountType, ba.accountSource, ba.iban, ba.bic, ba.number, ba.subNumber, ba.bankName, ba.blz, ba.hbciAccountType, ba.accountLimit, ba.customerId, ba.ownerName, ba.ownerName2, ba.country, ba.creditorId, ba.isSepaAccount, ba.isOfflineAccount, ba.accountState, ba.closedAt, ba.balanceMinor, ba.createdAt, ba.updatedAt
FROM bankAccount ba, bankAccess bc
WHERE bc.id = ba.bankAccess_id;

[SQL_INSERT_BANKACCOUNT]
INSERT INTO bankAccount (bankAccess_id, parentAccount_id, providerAccountId, accountName, baseCurrency, accountType, accountSource, iban, bic, number, subNumber, bankName, blz, hbciAccountType, accountLimit, customerId, ownerName, ownerName2, country, creditorId, isSEPAAccount, isOfflineAccount, accountState, closedAt, balanceMinor, createdAt, updatedAt)
VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17, ?18, ?19, ?20, ?21, ?22, ?23, ?24, gb_money_minor(?25, ?5), ?26, ?27);

[SQL_UPDATE_BANKACCOUNT]
UPDATE bankAccount 
SET bankAccess_id = ?1, parentAccount_id = ?2, providerAccountId = ?3, accountName = ?4, baseCurrency = ?5, accountType = ?6, accountSource = ?7, iban = ?8, bic = ?9, number = ?10, subNumber = ?11, bankName = ?12, blz = ?13, hbciAccountType = ?14, accountLimit = ?15, customerId = ?16, ownerName = ?17, ownerName2 = ?18, country = ?19, creditorId = ?20, isSEPAAccount = ?21, isOfflineAccount = ?22, accountState = ?23, closedAt = ?24, balanceMinor = gb_money_minor(?25, ?5), updatedAt = ?26
WHERE id = ?;

[SQL_UPDATE_BANKACCOUNT_SOURCE]
UPDATE bankAccount SET accountSource = ?, updatedAt = ? WHERE id = ?;

[SQL_SELECT_BANKACCOUNT_RETRIEVAL_STATUS]
SELECT bankAccount_id, retrievedAt, result, newBookingCount, pendingBookingCount, lastError
FROM bankAccountRetrievalStatus
WHERE bankAccount_id = ?;

[SQL_SELECT_BANKACCOUNT_BALANCE_SNAPSHOTS]
SELECT account_id, amountMinor, balanceType, source, bankDate, retrievedAt
FROM bankAccountBalanceSnapshot WHERE account_id = ? ORDER BY id;

[SQL_REFRESH_BANKACCOUNT_BALANCE_SNAPSHOT]
UPDATE bankAccountBalanceSnapshot SET retrievedAt = ?6
WHERE id = (SELECT MAX(id) FROM bankAccountBalanceSnapshot WHERE account_id = ?1)
  AND amountMinor = ?2 AND balanceType = ?3 AND source = ?4 AND bankDate IS ?5;

[SQL_INSERT_BANKACCOUNT_BALANCE_SNAPSHOT]
INSERT INTO bankAccountBalanceSnapshot (account_id, amountMinor, balanceType, source, bankDate, retrievedAt)
VALUES (?1, ?2, ?3, ?4, ?5, ?6);

[SQL_UPSERT_BANKACCOUNT_RETRIEVAL_STATUS]
INSERT INTO bankAccountRetrievalStatus (bankAccount_id, retrievedAt, result, newBookingCount, pendingBookingCount, lastError)
VALUES (?, ?, ?, ?, ?, ?)
ON CONFLICT(bankAccount_id) DO UPDATE SET
  retrievedAt = excluded.retrievedAt,
  result = excluded.result,
  newBookingCount = excluded.newBookingCount,
  pendingBookingCount = excluded.pendingBookingCount,
  lastError = excluded.lastError;

[SQL_SELECT_ALL_BANKACCOUNT_IDENTIFIERS]
SELECT id, account_id, propertyType, value
FROM bankAccountIdentifiers
ORDER BY account_id, propertyType, value;

[SQL_SELECT_BANKACCOUNT_IDENTIFIERS_BY_ACCOUNT]
SELECT id, account_id, propertyType, value
FROM bankAccountIdentifiers
WHERE account_id = ?
ORDER BY propertyType, value;

[SQL_INSERT_BANKACCOUNT_IDENTIFIER]
INSERT INTO bankAccountIdentifiers (account_id, propertyType, value)
VALUES (?, ?, ?);

[SQL_DELETE_BANKACCOUNT_IDENTIFIERS_BY_ACCOUNT]
DELETE FROM bankAccountIdentifiers
WHERE account_id = ?;

[SQL_SELECT_BANKACCOUNT_IDS_BY_ACCOUNT_NAME]
SELECT id, accountName AS identifier
FROM bankAccount
WHERE accountName IS NOT NULL;

[SQL_SELECT_BANKACCOUNT_IDS_BY_IBAN_OR_NUMBER]
WITH normalizedAccounts AS (
  SELECT id, TRIM(iban) AS iban, TRIM(blz) AS blz,
    CASE
      WHEN number IS NULL OR TRIM(number) = '' THEN NULL
      WHEN LTRIM(TRIM(number), '0') = '' THEN '0'
      ELSE LTRIM(TRIM(number), '0')
    END AS number
  FROM bankAccount
)
SELECT id, iban AS identifier
FROM normalizedAccounts
WHERE iban IS NOT NULL AND TRIM(iban) <> ''
UNION
SELECT id, blz || '/' || number AS identifier
FROM normalizedAccounts
WHERE blz IS NOT NULL AND blz <> '' AND number IS NOT NULL
UNION
SELECT MIN(id) AS id, number AS identifier
FROM normalizedAccounts
WHERE number IS NOT NULL
GROUP BY number
HAVING COUNT(*) = 1;
