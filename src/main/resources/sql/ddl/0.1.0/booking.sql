[SQL_SETUP_DROP_BOOKING]
DROP TABLE IF EXISTS booking;

;

[SQL_SETUP_DROP_BOOKING_FULL]
DROP VIEW IF EXISTS bookingFull;

;

[SQL_SETUP_DROP_BOOKING_ADDITIONAL_SEPA]
DROP TABLE IF EXISTS bookingAdditionalSepa;

;

[SQL_SETUP_DROP_BOOKING_ADDITIONAL_NOTE]
DROP TABLE IF EXISTS bookingAdditionalNote;

;

[SQL_SETUP_DROP_BOOKING_ADDITIONAL_SOURCE]
DROP TABLE IF EXISTS bookingAdditionalSource;

;

[SQL_SETUP_DROP_BOOKING_ADDITIONAL]
DROP TABLE IF EXISTS bookingAdditional;

;

[SQL_SETUP_DROP_BOOKING_ADDITIONAL_CREDITCARD]
DROP TABLE IF EXISTS bookingAdditionalCreditcard;

;

[SQL_SETUP_DROP_BOOKING_ADDITIONAL_FOREIGNCURRENCY]
DROP TABLE IF EXISTS bookingAdditionalForeigncurrency;

;

[SQL_SETUP_DROP_BOOKING_FEE]
DROP TABLE IF EXISTS bookingAdditionalFee;

;

[SQL_SETUP_CREATE_BOOKING]
CREATE TABLE booking (
   id INTEGER PRIMARY KEY,
   account_id INTEGER NOT NULL,
   parentBooking_id INTEGER,
   dateBooking TEXT CHECK (dateBooking IS date(dateBooking, '+0 days')),
   dateValue TEXT CHECK (dateValue IS date(dateValue, '+0 days')),
   purpose TEXT,
   amountMinor INTEGER NOT NULL CHECK (typeof(amountMinor) = 'integer'),
   bookingType INTEGER,
   bookingSource INTEGER,
   crossAccount_id INTEGER,
   recipient_id INTEGER,
   crossBooking_id INTEGER,
   category_id INTEGER,
   categoryRule_id INTEGER,
   autoRebookingRule_id INTEGER,
   splitRule_id INTEGER,
   createdAt TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now', 'localtime')) CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
   updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
   FOREIGN KEY(account_id) REFERENCES bankAccount(id) ON DELETE CASCADE,
   FOREIGN KEY(parentBooking_id) REFERENCES booking(id) ON DELETE CASCADE,
   FOREIGN KEY(crossAccount_id) REFERENCES bankAccount(id) ON DELETE SET NULL,
   FOREIGN KEY(recipient_id) REFERENCES recipient(id),
   FOREIGN KEY(category_id) REFERENCES category(id) ON DELETE SET NULL,
   FOREIGN KEY(categoryRule_id) REFERENCES ruleCategory(id) ON DELETE SET NULL,
   FOREIGN KEY(crossBooking_id) REFERENCES booking(id) ON DELETE SET NULL,
   FOREIGN KEY(splitRule_id) REFERENCES ruleAutoSplit(id) ON DELETE SET NULL,
   FOREIGN KEY(autoRebookingRule_id) REFERENCES ruleAutoRebooking(id) ON DELETE SET NULL,
   CHECK (bookingType > 0),
   CHECK (bookingSource > 0),
   CHECK (parentBooking_id <> id),
   CHECK (splitRule_id IS NULL OR parentBooking_id IS NOT NULL),
   CHECK (crossBooking_id <> id));

;

[SQL_SETUP_DROP_BOOKING_EXTERNAL_REFERENCE]
DROP TABLE IF EXISTS bookingExternalReference;

;

[SQL_SETUP_CREATE_BOOKING_EXTERNAL_REFERENCE]
CREATE TABLE bookingExternalReference (
   id INTEGER PRIMARY KEY,
   booking_id INTEGER NOT NULL,
   referenceNamespace TEXT NOT NULL CHECK (TRIM(referenceNamespace) <> ''),
   referenceType TEXT NOT NULL CHECK (TRIM(referenceType) <> ''),
   referenceValue TEXT NOT NULL CHECK (TRIM(referenceValue) <> ''),
   createdAt TEXT NOT NULL CHECK (createdAt IS strftime('%Y-%m-%dT%H:%M:%f', createdAt, '+0 days')),
   FOREIGN KEY(booking_id) REFERENCES booking(id) ON DELETE CASCADE,
   UNIQUE(booking_id, referenceNamespace, referenceType, referenceValue));

;

[SQL_SETUP_CREATE_BOOKING_ADDITIONAL_SEPA]
CREATE TABLE bookingAdditionalSepa (
   id INTEGER PRIMARY KEY,
   booking_id INTEGER NOT NULL UNIQUE,
   sepa_customer_ref TEXT,
   sepa_creditor_id TEXT,
   sepa_end_to_end TEXT,
   sepa_mandate TEXT,
   sepa_person_id TEXT,
   sepa_purpose TEXT,
   sepa_typ INTEGER,
   updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
   FOREIGN KEY(booking_id) REFERENCES booking(id) ON DELETE CASCADE);

;

[SQL_SETUP_CREATE_BOOKING_ADDITIONAL_NOTE]
CREATE TABLE bookingAdditionalNote (
   id INTEGER PRIMARY KEY,
   booking_id INTEGER NOT NULL UNIQUE,
   note TEXT,
   review_required INTEGER NOT NULL DEFAULT 0,
   updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
   FOREIGN KEY(booking_id) REFERENCES booking(id) ON DELETE CASCADE,
   CHECK (review_required IN (0, 1)));

;

[SQL_SETUP_CREATE_BOOKING_ADDITIONAL]
CREATE TABLE bookingAdditional (
   id INTEGER PRIMARY KEY,
   booking_id INTEGER NOT NULL UNIQUE,
   add_instref TEXT,
   add_gvcode TEXT,
   add_text TEXT,
   add_primanota TEXT,
   add_key TEXT,
   add_is_storno INTEGER,
   add_raw_data TEXT,
   add_is_sepa INTEGER,
   add_is_camt INTEGER,
   bankSaldoMinor INTEGER CHECK (bankSaldoMinor IS NULL OR typeof(bankSaldoMinor) = 'integer'),
   updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
   FOREIGN KEY(booking_id) REFERENCES booking(id) ON DELETE CASCADE);

;

[SQL_SETUP_CREATE_BOOKING_ADDITIONAL_SOURCE]
CREATE TABLE bookingAdditionalSource (
   id INTEGER PRIMARY KEY,
   booking_id INTEGER NOT NULL UNIQUE,
   source TEXT NOT NULL,
   updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
   FOREIGN KEY(booking_id) REFERENCES booking(id) ON DELETE CASCADE);

;

[SQL_SETUP_CREATE_BOOKING_ADDITIONAL_CREDITCARD]
CREATE TABLE bookingAdditionalCreditcard (
   id INTEGER PRIMARY KEY,
   booking_id INTEGER NOT NULL UNIQUE,
   creditcard_transaction_date TEXT CHECK (creditcard_transaction_date IS date(creditcard_transaction_date, '+0 days')),
   creditcard_type TEXT,
   creditcard_merchant_area TEXT,
   creditcard_merchant_category TEXT,
   updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
   FOREIGN KEY(booking_id) REFERENCES booking(id) ON DELETE CASCADE);

;

[SQL_SETUP_CREATE_BOOKING_ADDITIONAL_FOREIGNCURRENCY]
CREATE TABLE bookingAdditionalForeigncurrency (
   id INTEGER PRIMARY KEY,
   booking_id INTEGER NOT NULL UNIQUE,
   foreignAmountMinor INTEGER NOT NULL CHECK (typeof(foreignAmountMinor) = 'integer'),
   foreignCurrency INTEGER NOT NULL,
   exchangeRateToBaseCurrency TEXT NOT NULL CHECK (typeof(exchangeRateToBaseCurrency) = 'text'),
   updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
   FOREIGN KEY(booking_id) REFERENCES booking(id) ON DELETE CASCADE,
   CHECK (foreignCurrency > 0));

;

[SQL_SETUP_CREATE_BOOKING_FEE]
CREATE TABLE bookingAdditionalFee (
   id INTEGER PRIMARY KEY,
   booking_id INTEGER NOT NULL UNIQUE,
   amountMinor INTEGER NOT NULL CHECK (typeof(amountMinor) = 'integer'),
   currency INTEGER NOT NULL,
   updatedAt TEXT NOT NULL CHECK (updatedAt IS strftime('%Y-%m-%dT%H:%M:%f', updatedAt, '+0 days')),
   FOREIGN KEY(booking_id) REFERENCES booking(id) ON DELETE CASCADE,
   CHECK (currency > 0));

;

[SQL_SETUP_VIEW_BOOKING_FULL]
CREATE VIEW bookingFull AS
SELECT b.id,
   b.account_id,
   b.parentBooking_id,
   b.dateBooking,
   b.dateValue,
   b.purpose,
   b.amountMinor,
   CASE WHEN sourceAccount.baseCurrency IN (5, 19, 33, 35, 37) THEN CAST(b.amountMinor AS TEXT)
     ELSE CASE WHEN b.amountMinor BETWEEN -99 AND -1 THEN '-' ELSE '' END
       || printf('%lld.%02d', b.amountMinor / 100, abs(b.amountMinor % 100)) END AS amount,
   bse.sepa_customer_ref AS sepaCustomerRef,
   bse.sepa_creditor_id AS sepaCreditorId,
   bse.sepa_end_to_end AS sepaEndToEnd,
   bse.sepa_mandate AS sepaMandate,
   bse.sepa_person_id AS sepaPersonId,
   bse.sepa_purpose AS sepaPurpose,
   bse.sepa_typ AS sepaTyp,
   bno.note AS bookingNote,
   bno.review_required AS bookingReviewRequired,
   bso.source AS additionalSource,
   bad.add_instref AS addInstref,
   bad.add_gvcode AS addGvcode,
   bad.add_text AS addText,
   bad.add_primanota AS addPrimanota,
   bad.add_key AS addKey,
   bad.add_is_storno AS addIsStorno,
   bad.add_raw_data AS addRawData,
   bad.add_is_sepa AS addIsSepa,
   bad.add_is_camt AS addIsCamt,
   CASE WHEN bad.bankSaldoMinor IS NULL THEN NULL
     WHEN sourceAccount.baseCurrency IN (5, 19, 33, 35, 37) THEN CAST(bad.bankSaldoMinor AS TEXT)
     ELSE CASE WHEN bad.bankSaldoMinor BETWEEN -99 AND -1 THEN '-' ELSE '' END
       || printf('%lld.%02d', bad.bankSaldoMinor / 100, abs(bad.bankSaldoMinor % 100)) END AS addBankSaldo,
   bac.creditcard_transaction_date AS creditcardTransactionDate,
   bac.creditcard_type AS creditcardType,
   bac.creditcard_merchant_area AS creditcardMerchantArea,
   bac.creditcard_merchant_category AS creditcardMerchantCategory,
   CASE WHEN baf.foreignAmountMinor IS NULL THEN NULL
     WHEN baf.foreignCurrency IN (5, 19, 33, 35, 37) THEN CAST(baf.foreignAmountMinor AS TEXT)
     ELSE CASE WHEN baf.foreignAmountMinor BETWEEN -99 AND -1 THEN '-' ELSE '' END
       || printf('%lld.%02d', baf.foreignAmountMinor / 100, abs(baf.foreignAmountMinor % 100)) END AS foreignAmount,
   baf.foreignCurrency,
   baf.exchangeRateToBaseCurrency,
   CASE WHEN bf.amountMinor IS NULL THEN NULL
     WHEN bf.currency IN (5, 19, 33, 35, 37) THEN CAST(bf.amountMinor AS TEXT)
     ELSE CASE WHEN bf.amountMinor BETWEEN -99 AND -1 THEN '-' ELSE '' END
       || printf('%lld.%02d', bf.amountMinor / 100, abs(bf.amountMinor % 100)) END AS feeAmount,
   bf.currency AS feeCurrency,
   b.bookingType,
   b.bookingSource,
   b.crossAccount_id,
   b.recipient_id,
   b.crossBooking_id,
   b.category_id,
   b.categoryRule_id,
   br.name AS categoryRuleName,
   b.autoRebookingRule_id,
   b.splitRule_id,
   MAX(b.updatedAt, COALESCE(bse.updatedAt, b.updatedAt), COALESCE(bno.updatedAt, b.updatedAt), COALESCE(bso.updatedAt, b.updatedAt), COALESCE(bad.updatedAt, b.updatedAt), COALESCE(bac.updatedAt, b.updatedAt), COALESCE(baf.updatedAt, b.updatedAt), COALESCE(bf.updatedAt, b.updatedAt)) AS updatedAt
FROM booking b
JOIN bankAccount sourceAccount ON sourceAccount.id = b.account_id
LEFT JOIN bookingAdditionalSepa bse ON bse.booking_id = b.id
LEFT JOIN bookingAdditionalNote bno ON bno.booking_id = b.id
LEFT JOIN bookingAdditionalSource bso ON bso.booking_id = b.id
LEFT JOIN bookingAdditional bad ON bad.booking_id = b.id
LEFT JOIN bookingAdditionalCreditcard bac ON bac.booking_id = b.id
LEFT JOIN bookingAdditionalForeigncurrency baf ON baf.booking_id = b.id
LEFT JOIN bookingAdditionalFee bf ON bf.booking_id = b.id
LEFT JOIN ruleCategory cgr ON cgr.id = b.categoryRule_id
LEFT JOIN ruleBooking br ON br.id = cgr.ruleBooking_id;

;

[SQL_SETUP_CREATE_INDEX_BOOKING_ACCOUNT]
CREATE INDEX IF NOT EXISTS idx_booking_account ON booking (account_id, parentBooking_id, id DESC);
;

[SQL_SETUP_CREATE_INDEX_BOOKING_ACCOUNT_ROOT_AMOUNT_DATE]
CREATE INDEX IF NOT EXISTS idx_booking_account_root_amount_date
ON booking (account_id, amountMinor, dateBooking)
WHERE parentBooking_id IS NULL;
;

[SQL_SETUP_CREATE_INDEX_BOOKING_RECIPIENT_USAGE]
CREATE INDEX IF NOT EXISTS idx_booking_recipient_usage
ON booking (recipient_id, COALESCE(dateValue, dateBooking, updatedAt) DESC);
;

[SQL_SETUP_CREATE_INDEX_BOOKING_CROSS_BOOKING]
CREATE INDEX IF NOT EXISTS idx_booking_cross_booking ON booking (crossBooking_id)
WHERE crossBooking_id IS NOT NULL;

;

[SQL_SETUP_CREATE_TRIGGER_BOOKING_BLOCK_SYSTEM_CORE_UPDATE]
CREATE TRIGGER IF NOT EXISTS block_system_booking_core_update
BEFORE UPDATE ON booking
WHEN OLD.bookingSource IN (1, 2, 3, 4, 10, 11, 12, 13)
    AND (NEW.account_id IS NOT OLD.account_id
      OR NEW.parentBooking_id IS NOT OLD.parentBooking_id
      OR NEW.dateBooking IS NOT OLD.dateBooking
      OR NEW.dateValue IS NOT OLD.dateValue
      OR NEW.purpose IS NOT OLD.purpose
      OR NEW.amountMinor IS NOT OLD.amountMinor
      OR (NEW.recipient_id IS NOT OLD.recipient_id AND OLD.recipient_id IS NOT NULL)
      OR (NEW.bookingType IS NOT OLD.bookingType AND OLD.bookingSource NOT IN (1, 10))
      OR (NEW.crossAccount_id IS NOT OLD.crossAccount_id AND OLD.bookingSource NOT IN (1, 10))
      OR (NEW.crossBooking_id IS NOT OLD.crossBooking_id AND NEW.crossBooking_id IS NOT NULL AND OLD.bookingSource NOT IN (1, 10)))
BEGIN
  SELECT RAISE(FAIL, "core fields of system bookings are immutable");
END;

[SQL_SETUP_CREATE_TRIGGER_BOOKING_BLOCK_PROTECTED_RECIPIENT_UPDATE]
CREATE TRIGGER IF NOT EXISTS block_protected_booking_recipient_update
BEFORE UPDATE OF recipient_id ON booking
WHEN OLD.bookingSource NOT IN (5, 14, 18, 19, 20, 21)
    AND NEW.recipient_id IS NOT OLD.recipient_id
    AND OLD.recipient_id IS NOT NULL
BEGIN
  SELECT RAISE(FAIL, "recipient of non-manual bookings is immutable");
END;

[SQL_SETUP_CREATE_TRIGGER_BOOKING_VALIDATE_RELATIONS_INSERT]
CREATE TRIGGER IF NOT EXISTS validate_booking_relations_insert
BEFORE INSERT ON booking
WHEN (NEW.parentBooking_id IS NOT NULL
      AND (NEW.parentBooking_id = NEW.id
        OR EXISTS (
          SELECT 1
          FROM booking parent
          WHERE parent.id = NEW.parentBooking_id
            AND (parent.parentBooking_id IS NOT NULL OR parent.account_id IS NOT NEW.account_id))))
    OR (NEW.crossBooking_id IS NOT NULL
      AND (NEW.crossBooking_id = NEW.id
        OR NOT EXISTS (
          SELECT 1
          FROM booking crossBooking
          WHERE crossBooking.id = NEW.crossBooking_id)
        OR NEW.crossAccount_id IS NULL
        OR NEW.crossAccount_id IS NOT (
          SELECT account_id
          FROM booking crossBooking
          WHERE crossBooking.id = NEW.crossBooking_id)))
BEGIN
  SELECT RAISE(FAIL, "invalid booking parent or cross-booking relation");
END;

[SQL_SETUP_CREATE_TRIGGER_BOOKING_VALIDATE_RELATIONS_UPDATE]
CREATE TRIGGER IF NOT EXISTS validate_booking_relations_update
BEFORE UPDATE ON booking
WHEN (NEW.parentBooking_id IS NOT NULL
      AND (NEW.parentBooking_id = NEW.id
        OR EXISTS (
          SELECT 1
          FROM booking parent
          WHERE parent.id = NEW.parentBooking_id
            AND (parent.parentBooking_id IS NOT NULL OR parent.account_id IS NOT NEW.account_id))))
    OR (NEW.crossBooking_id IS NOT NULL
      AND (NEW.crossBooking_id = NEW.id
        OR NOT EXISTS (
          SELECT 1
          FROM booking crossBooking
          WHERE crossBooking.id = NEW.crossBooking_id)
        OR NEW.crossAccount_id IS NULL
        OR NEW.crossAccount_id IS NOT (
          SELECT account_id
          FROM booking crossBooking
          WHERE crossBooking.id = NEW.crossBooking_id)))
    OR (NEW.account_id IS NOT OLD.account_id
      AND (EXISTS (
          SELECT 1
          FROM booking child
          WHERE child.parentBooking_id = OLD.id AND child.account_id IS NOT NEW.account_id)
        OR EXISTS (
          SELECT 1
          FROM booking referring
          WHERE referring.crossBooking_id = OLD.id AND referring.crossAccount_id IS NOT NEW.account_id)))
BEGIN
  SELECT RAISE(FAIL, "invalid booking parent or cross-booking relation");
END;

[SQL_SETUP_CREATE_TRIGGER_BOOKING_ACCOUNT_DELETE]
CREATE TRIGGER delete_bookings_before_account_delete
BEFORE DELETE ON bankAccount
BEGIN
  DELETE FROM booking WHERE account_id = OLD.id;
END;

[SQL_SETUP_CREATE_TRIGGER_BOOKING_CROSS_REFERENCE_DELETE]
CREATE TRIGGER IF NOT EXISTS set_null_booking_cross_reference_delete
AFTER DELETE ON booking
BEGIN
  UPDATE booking
  SET crossBooking_id = NULL
  WHERE crossBooking_id = OLD.id;
END;

[SQL_MIGRATION_BASELINE_0_1_0]
UPDATE setting SET updatedAt = updatedAt WHERE 1 = 0;
