[SQL_AUTO_REBOOKING_CANDIDATES]
${SQL_SELECT_ALL_BOOKINGS_FULL_BASE}
WHERE b.parentBooking_id IS NULL
AND b.crossAccount_id IS NULL AND b.crossBooking_id IS NULL
AND b.bookingType NOT IN (5, 6, 7, 8, 9)
AND b.bookingSource NOT IN (2, 3, 4, 11, 12, 13)
AND NOT EXISTS (SELECT 1 FROM booking child WHERE child.parentBooking_id = b.id)
AND NOT EXISTS (SELECT 1 FROM stockTransactionCashLeg leg WHERE leg.booking_id = b.id)
AND NOT EXISTS (SELECT 1 FROM stockCorporateActionTransaction action WHERE action.booking_id = b.id)

[SQL_AUTO_REBOOKING_BY_IDS]
${SQL_AUTO_REBOOKING_CANDIDATES}
AND b.id IN (%s);

[SQL_AUTO_REBOOKING_BY_ACCOUNTS_AND_DATES]
${SQL_AUTO_REBOOKING_CANDIDATES}
AND b.account_id IN (%s) AND b.dateBooking BETWEEN ? AND ?;
