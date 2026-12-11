package de.zft2.gbanking.file.imp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.Month;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import de.zft2.gbanking.cache.InstituteLookupCache;
import de.zft2.gbanking.db.DBController;
import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.AutoRebookingRule;
import de.zft2.gbanking.db.dao.AutoSplitRule;
import de.zft2.gbanking.db.dao.AutoSplitRule.AmountType;
import de.zft2.gbanking.db.dao.AutoSplitRule.Item;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.ImportHistory;
import de.zft2.gbanking.db.dao.Institute;
import de.zft2.gbanking.db.dao.Recipient;
import de.zft2.gbanking.db.dao.enu.BookingType;
import de.zft2.gbanking.db.dao.enu.InstituteStatus;
import de.zft2.gbanking.db.dao.enu.Source;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.file.imp.csv.CsvImportAnalyzer;
import de.zft2.gbanking.file.imp.csv.CsvImportDefinitionRepository;
import de.zft2.gbanking.testdata.TestDataFactory;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FileImportCSVBeanTest {

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();

	private final DBController dbController = database.controller();

	@Test
	void cancellationImportShouldFindStoredOriginalAndPreserveBankFlagProvenance() throws Exception {
		BankAccount account = createAccount("Cancellations", "DE11111111111111111111", "Source");
		Booking original = new Booking(account.getId(), LocalDate.of(2026, 4, 9), LocalDate.of(2026, 4, 9),
				"Payment", new BigDecimal("-42"), BookingType.REMOVAL, 0);
		original.setSource(Source.ONLINE);
		dbController.insertOrUpdate(original);
		Path file = writeCsv("""
				BUCHUNGSDATUM;BETRAG;VERWENDUNGSZWECK
				10.04.2026;42.00;Retoure SEPA Ueberweisung vom 09.04.2026 Rueckgabegrund: Test RETURN, Payment IBAN: DE11 RETOUREN
				""");
		new FileImportCSVBean(null, account).importFileToDatabase(file.toString());
		List<Booking> bookings = dbController.getAllByParentFull(Booking.class, account.getId());
		assertEquals(2, bookings.size());
		assertTrue(bookings.stream().allMatch(booking -> booking.getBookingType() == BookingType.CANCEL
				&& booking.getCrossBookingId() == null));
		assertTrue(bookings.stream().allMatch(booking -> booking.getAdditionalDetails() == null
				|| booking.getAdditionalDetails().getStorno() == null));
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void importsShouldApplyRulesAfterReferencesAndLeaveDuplicateCountsUnchanged(boolean split) throws Exception {
		BankAccount source = createAccount("Source", "DE11111111111111111111", "Source");
		BankAccount target = createAccount("Target", "DE22222222222222222222", "Target");
		target.setOfflineAccount(true);
		dbController.insertOrUpdate(target);
		AutoRebookingRule rule = new AutoRebookingRule();
		rule.setTargetAccountId(target.getId());
		rule.getBookingRule().setBankAccountList(List.of(source));
		rule.getBookingRule().setFilterRecipientName("Sender");
		if (split) {
			AutoSplitRule splitRule = new AutoSplitRule();
			splitRule.setBookingRule(rule.getBookingRule());
			splitRule.setItems(List.of(new Item(AmountType.FIXED, new BigDecimal("10"), null, null, null),
					new Item(AmountType.REMAINDER, null, null, null, null)));
			dbController.insertOrUpdate(splitRule);
		} else {
			dbController.insertOrUpdate(rule);
		}
		Path file = writeCsv("""
				BUCHUNGSDATUM;BETRAG;VERWENDUNGSZWECK;EMPFAENGER_NAME
				10.04.2026;-42.00;Savings;Sender
				""");
		FileImportCSVBean importer = new FileImportCSVBean(null, source);
		importer.importFileToDatabase(file.toString());
		assertEquals(1, split ? importer.getAutoRebookingResult().splitBookings() : importer.getAutoRebookingResult().created());
		assertEquals(1, importer.getImportStatistics().get(0).getAddedBookings());
		assertEquals(split ? 1 : 2, dbController.getAll(Booking.class).size());
		if (split) {
			assertEquals(2, dbController.getSplitBookings(dbController.getAll(Booking.class).get(0).getId()).size());
		}
		importer.importFileToDatabase(file.toString());
		assertEquals(0, importer.getAutoRebookingResult().created());
		assertEquals(0, importer.getAutoRebookingResult().splitBookings());
		assertEquals(split ? 1 : 2, dbController.getAll(Booking.class).size());
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void shouldReviewAllLooseMatchesOnceAfterStrictFiltering(boolean accept) throws Exception {
		BankAccount account = createAccount("Review", "DE11111111111111111111", "11111111");
		LocalDate date = LocalDate.of(2026, Month.APRIL, 10);
		Booking strict = new Booking(account.getId(), date, date, "Strict", new BigDecimal("5"), BookingType.DEPOSIT, 0);
		strict.setSource(Source.ONLINE);
		dbController.insertOrUpdate(strict);
		Booking loose = new Booking(account.getId(), date.minusDays(1), date, "Account purpose", new BigDecimal("10"), BookingType.DEPOSIT, 0);
		loose.setSource(Source.ONLINE);
		dbController.insertOrUpdate(loose);
		Path file = writeCsv("""
				BUCHUNGSDATUM;WERTSTELLUNG;BETRAG;VERWENDUNGSZWECK;EMPFAENGER_NAME;EMPFAENGER_IBAN
				10.04.2026;10.04.2026;5.00;Strict;;
				10.04.2026;11.04.2026;10.00;First file purpose;Recipient;DE99999999999999999999
				10.04.2026;12.04.2026;10.00;Second file purpose;;
				15.04.2026;15.04.2026;20.00;New booking;;
				""");
		FileImportCSVBean importer = new FileImportCSVBean(null, account);
		AtomicInteger calls = new AtomicInteger();
		importer.setDuplicateReviewHandler(matches -> {
			calls.incrementAndGet();
			assertEquals(2, matches.size());
			assertEquals(loose.getId(), matches.get(0).existing().getId());
			assertEquals("Recipient", matches.get(0).incoming().getRecipient().getName());
			assertEquals(2, dbController.getAll(Booking.class).size());
			return accept ? Set.of(matches.get(0).incoming()) : Set.of();
		});
		importer.importFileToDatabase(file.toString());
		assertEquals(1, calls.get());
		assertEquals(accept ? 4 : 3, dbController.getAll(Booking.class).size());
		assertEquals(accept ? 2 : 1, importer.getImportStatistics().get(0).getAddedBookings());
	}

	@Test
	void cancellingDuplicateReviewShouldRollBackNewAccountsAndBookings() throws Exception {
		BankAccount account = createAccount("Review", "DE11111111111111111111", "11111111");
		Booking existing = new Booking(account.getId(), LocalDate.of(2026, Month.APRIL, 10), null, "Account", BigDecimal.TEN, BookingType.DEPOSIT, 0);
		existing.setSource(Source.ONLINE);
		dbController.insertOrUpdate(existing);
		Path file = writeCsv("""
				KONTO_NAME;KONTO_IBAN;KONTO_NR;BUCHUNGSDATUM;BETRAG;VERWENDUNGSZWECK
				New;DE22222222222222222222;22222222;12.04.2026;3.00;New account booking
				Review;DE11111111111111111111;11111111;10.04.2026;10.00;File purpose
				""");
		FileImportCSVBean importer = new FileImportCSVBean(null);
		String fileName = file.toString();
		assertThrows(GBankingException.class, () -> importer.importFileToDatabase(fileName));
		assertEquals(1, dbController.getAll(BankAccount.class).size());
		importer.setDuplicateReviewHandler(matches -> {
			throw new CancellationException("Cancel import");
		});
		assertThrows(CancellationException.class, () -> importer.importFileToDatabase(fileName));
		assertEquals(1, dbController.getAll(BankAccount.class).size());
		assertEquals(1, dbController.getAll(Booking.class).size());
		assertTrue(dbController.getAll(Recipient.class).isEmpty());
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void repeatedStableReferenceShouldFollowTheReviewedFirstOccurrence(boolean accept) throws Exception {
		BankAccount account = createAccount("Review", "DE11111111111111111111", "11111111");
		Booking existing = new Booking(account.getId(), LocalDate.of(2026, Month.APRIL, 10), null, "Account", BigDecimal.TEN, BookingType.DEPOSIT, 0);
		existing.setSource(Source.MANUELL);
		dbController.insertOrUpdate(existing);
		Path file = writeCsv("""
				BUCHUNGSDATUM;BETRAG;VERWENDUNGSZWECK;SEPA_END_TO_END
				10.04.2026;10.00;File purpose;UNIQUE-REFERENCE
				10.04.2026;10.00;Repeated reference;UNIQUE-REFERENCE
				""");
		FileImportCSVBean importer = new FileImportCSVBean(null, account);
		importer.setDuplicateReviewHandler(matches -> {
			assertEquals(1, matches.size());
			return accept ? Set.of(matches.get(0).incoming()) : Set.of();
		});
		importer.importFileToDatabase(file.toString());
		assertEquals(accept ? 2 : 1, dbController.getAll(Booking.class).size());
	}

	@BeforeEach
	void clearInstituteLookupCache() {
		InstituteLookupCache.clear();
	}

	@AfterAll
	void cleanupInstituteLookupCache() {
		InstituteLookupCache.clear();
	}

	@Test
	void importFileToDatabase_shouldImportBookingAndSkipDuplicateOnSecondImport() throws Exception {
		BankAccount account = createAccount("CSV Konto", "DE11111111111111111111", "11111111");
		Path csvFile = writeCsv("""
				KONTO_NAME;KONTO_IBAN;KONTO_NR;KONTO_BANK;KONTO_BIC;BUCHUNGSDATUM;WERTSTELLUNG;BETRAG;WAEHRUNG;VERWENDUNGSZWECK;EMPFAENGER_NAME;EMPFAENGER_IBAN;EMPFAENGER_BIC;EMPFAENGER_KONTONR;EMPFAENGER_BLZ;EMPFAENGER_BANK;BUCHUNGSTYP;KATEGORIE;SEPA_CUSTOMER_REF;SEPA_CREDITOR_ID;SEPA_END_TO_END;SEPA_MANDATE;SEPA_PERSON_ID;SEPA_PURPOSE;SEPA_TYPE
				CSV Konto;DE11111111111111111111;11111111;Testbank;TESTDEFF;10.04.26;11.04.26;123,45;EUR;CSV Zweck;CSV Empfaenger;DE99999999999999999999;TESTDEFFXXX;99887766;50010517;Empfaengerbank;DEPOSIT;Sonstiges;KREF;;E2E;;;;
				""");

		FileImportCSVBean firstImport = new FileImportCSVBean(null);
		firstImport.importFileToDatabase(csvFile.toString());

		List<Booking> bookings = dbController.getAllByParentFull(Booking.class, account.getId());
		assertEquals(1, bookings.size());
		Booking importedBooking = bookings.get(0);
		assertEquals(new BigDecimal("123.45"), importedBooking.getAmount());
		assertEquals(Source.IMPORT, importedBooking.getSource());
		assertEquals(BookingType.DEPOSIT, importedBooking.getBookingType());
		assertEquals("Sonstiges", importedBooking.getCategory().getFullName());
		assertNotNull(importedBooking.getRecipient());
		assertEquals("CSV Empfaenger", importedBooking.getRecipient().getName());

		FileImportCSVBean secondImport = new FileImportCSVBean(null);
		secondImport.importFileToDatabase(csvFile.toString());

		assertEquals(1, dbController.getAllByParentFull(Booking.class, account.getId()).size());
		FileImportBean.ImportAccountStatistics statistics = secondImport.getImportStatistics().get(0);
		assertEquals(1, statistics.getExistingBookings());
		assertEquals(0, statistics.getAddedBookings());
		assertEquals(1, statistics.getSkippedBookings());
	}

	@Test
	void importFileToDatabase_shouldCreateMissingAccountFromCsvAccountData() throws Exception {
		Path csvFile = writeCsv("""
				KONTO_NAME;KONTO_IBAN;KONTO_NR;BUCHUNGSDATUM;BETRAG;VERWENDUNGSZWECK
				Neues CSV Konto;DE22222222222222222222;22222222;10.04.2026;-12.50;Neue Buchung
				""");

		new FileImportCSVBean(null).importFileToDatabase(csvFile.toString());

		List<BankAccount> accounts = dbController.getAll(BankAccount.class);
		assertEquals(1, accounts.size());
		assertEquals("Neues CSV Konto", accounts.get(0).getAccountName());
		assertEquals(1, dbController.getAllByParentFull(Booking.class, accounts.get(0).getId()).size());
	}

	@Test
	void importFileToDatabase_shouldRejectRowsWithoutBookingDateAndValueDate() throws Exception {
		BankAccount account = createAccount("CSV Ohne Datum", "DE88888888888888888888", "88888888");
		Path csvFile = writeCsv("""
				KONTO_NAME;KONTO_IBAN;KONTO_NR;BUCHUNGSDATUM;WERTSTELLUNG;BETRAG;VERWENDUNGSZWECK
				CSV Ohne Datum;DE88888888888888888888;88888888;;10.04.2026;1.00;Nur Wertstellung
				CSV Ohne Datum;DE88888888888888888888;88888888;10.04.2026;;2.00;Nur Buchungsdatum
				CSV Ohne Datum;DE88888888888888888888;88888888;;;-3.00;Ohne Datum
				CSV Ohne Datum;DE88888888888888888888;88888888;12.04.2026;13.04.2026;4.00;Mit Datum
				""");

		FileImportCSVBean importer = new FileImportCSVBean(null);
		importer.importFileToDatabase(csvFile.toString());

		List<Booking> bookings = dbController.getAllByParentFull(Booking.class, account.getId());
		assertEquals(3, bookings.size());
		assertEquals(Set.of("Nur Wertstellung", "Nur Buchungsdatum", "Mit Datum"),
				bookings.stream().map(Booking::getPurpose).collect(Collectors.toSet()));
		assertEquals(List.of(4L), importer.getRejectedRows().stream().map(row -> row.lineNumber()).toList());
	}

	@Test
	void importFileToDatabase_shouldNotSetOwnAccountAsCrossAccountFromRecipient() throws Exception {
		BankAccount account = createAccount("CSV Eigenkonto", "DE55555555555555555555", "55555555");
		Path csvFile = writeCsv("""
				KONTO_NAME;KONTO_IBAN;KONTO_NR;BUCHUNGSDATUM;BETRAG;VERWENDUNGSZWECK;EMPFAENGER_NAME;EMPFAENGER_IBAN;EMPFAENGER_KONTONR
				CSV Eigenkonto;DE55555555555555555555;55555555;10.04.2026;-12.50;Self Recipient;CSV Eigenkonto;DE55555555555555555555;55555555
				""");

		new FileImportCSVBean(null).importFileToDatabase(csvFile.toString());

		List<Booking> bookings = dbController.getAllByParentFull(Booking.class, account.getId());
		assertEquals(1, bookings.size());
		Booking importedBooking = bookings.get(0);
		assertNotNull(importedBooking.getRecipient());
		assertEquals(account.getIban(), importedBooking.getRecipient().getIban());
		assertNull(importedBooking.getCrossAccountId());
		assertNull(importedBooking.getCrossBookingId());
		assertEquals(BookingType.REMOVAL, importedBooking.getBookingType());
	}

	@Test
	void importFileToDatabase_shouldPreferFileBankNamesRegardlessOfRowOrder() throws Exception {
		BankAccount account = createAccount("CSV Konto", "DE11111111111111111111", "11111111");
		insertInstitute("50010517", "Lookup Bank", "LOOKDEFFXXX");
		Path csvFile = writeCsv("""
				KONTO_NAME;KONTO_IBAN;KONTO_NR;BUCHUNGSDATUM;BETRAG;VERWENDUNGSZWECK;EMPFAENGER_NAME;EMPFAENGER_IBAN;EMPFAENGER_BIC;EMPFAENGER_BLZ;EMPFAENGER_BANK
				CSV Konto;DE11111111111111111111;11111111;13.04.2026;-4.00;Mit Bank B;CSV Empfaenger;DE44500105175407324931;LOOKDEFFXXX;50010517;Bank aus Datei B
				CSV Konto;DE11111111111111111111;11111111;10.04.2026;-1.00;Ohne Bank zuerst;CSV Empfaenger;DE44500105175407324931;LOOKDEFFXXX;50010517;
				CSV Konto;DE11111111111111111111;11111111;14.04.2026;-5.00;Ohne Bank zuletzt;CSV Empfaenger;DE44500105175407324931;LOOKDEFFXXX;50010517;
				CSV Konto;DE11111111111111111111;11111111;11.04.2026;-2.00;Mit Bank A;CSV Empfaenger;DE44500105175407324931;LOOKDEFFXXX;50010517;Bank aus Datei A
				CSV Konto;DE11111111111111111111;11111111;12.04.2026;-3.00;Ohne Bank mittig;CSV Empfaenger;DE44500105175407324931;LOOKDEFFXXX;50010517;
				""");

		new FileImportCSVBean(null).importFileToDatabase(csvFile.toString());

		List<Recipient> recipients = dbController.getAll(Recipient.class);
		assertEquals(List.of("Bank aus Datei A", "Bank aus Datei B"), recipients.stream().map(recipient -> recipient.getBank()).sorted().toList());
		List<Booking> bookings = dbController.getAllByParentFull(Booking.class, account.getId());
		assertEquals(5, bookings.size());
		assertEquals(List.of("Bank aus Datei A", "Bank aus Datei B"),
				bookings.stream().map(booking -> booking.getRecipient().getBank()).distinct().sorted().toList());
		assertEquals(3, bookings.stream().filter(booking -> "Bank aus Datei A".equals(booking.getRecipient().getBank())).count());
		assertEquals(2, bookings.stream().filter(booking -> "Bank aus Datei B".equals(booking.getRecipient().getBank())).count());
	}

	@Test
	void importFileToDatabase_shouldRejectMismatchingContextAccount() throws Exception {
		BankAccount selectedAccount = createAccount("Ausgewaehlt", "DE33333333333333333333", "33333333");
		createAccount("Andere Bank", "DE44444444444444444444", "44444444");
		Path csvFile = writeCsv("""
				KONTO_NAME;KONTO_IBAN;KONTO_NR;BUCHUNGSDATUM;BETRAG;VERWENDUNGSZWECK
				Andere Bank;DE44444444444444444444;44444444;10.04.2026;1.00;Falsches Konto
				""");

		FileImportCSVBean importer = new FileImportCSVBean(null, selectedAccount);

		String csvFileName = csvFile.toString();
		assertThrows(GBankingException.class, () -> importer.importFileToDatabase(csvFileName));
	}

	@Test
	void importFileToDatabase_shouldImportWithCopiedMoneyplexDefinition() throws Exception {
		BankAccount account = createAccount("Moneyplex Zielkonto", "DE66666666666666666666", "66666666");
		Path definitionFile = database.directory().resolve("moneyplex-" + System.nanoTime() + ".properties");
		Files.writeString(definitionFile, """
				[Buchung: Moneyplex Bank]
				Datum=Buchungstag
				Valuta=Wertstellungstag
				Betrag=Umsatz
				Waehrung=Waehrung
				Zweck=Verwendungszweck;Buchungstext
				Name=Beguenstigter/Zahlungspflichtiger
				Iban=Kontonummer/IBAN
				Bic=BLZ/BIC
				Format.DecimalSeparator=,
				Format.ThousandSeparator=.
				Format.DateOrder=TMJ
				Extra.NoZweckColumnNames=
				""".stripIndent(), StandardCharsets.UTF_8);
		Path csvFile = writeCsv("""
				Buchungstag;Wertstellungstag;Umsatz;Waehrung;Verwendungszweck;Buchungstext;Beguenstigter/Zahlungspflichtiger;Kontonummer/IBAN;BLZ/BIC
				20.08.2026;21.08.2026;-1.234,56;EUR;Rechnung;August;Beispiel GmbH;DE02120300000000202051;BYLADEM1001
				""");
		CsvImportAnalyzer analyzer = new CsvImportAnalyzer(new CsvImportDefinitionRepository(definitionFile));

		new FileImportCSVBean(null, account, "Buchung: Moneyplex Bank", analyzer).importFileToDatabase(csvFile.toString());

		Booking booking = dbController.getAllByParentFull(Booking.class, account.getId()).get(0);
		assertEquals(new BigDecimal("-1234.56"), booking.getAmount());
		assertEquals(LocalDate.of(2026, Month.AUGUST, 20), booking.getDateBooking());
		assertEquals("Rechnung" + System.lineSeparator() + "August", booking.getPurpose());
		assertEquals("Beispiel GmbH", booking.getRecipient().getName());
		assertEquals("DE02120300000000202051", booking.getRecipient().getIban());
	}

	@Test
	void importFileToDatabase_shouldResolveOrderedTwoDigitYearsUsing1990AsBoundary() throws Exception {
		BankAccount account = createAccount("Datumsgrenze", "DE77777777777777777777", "77777777");
		Path definitionFile = database.directory().resolve("date-boundary-" + System.nanoTime() + ".properties");
		Files.writeString(definitionFile, """
				[Buchung: Datumsgrenze]
				Datum=Datum
				Betrag=Betrag
				Zweck=Zweck
				Format.DecimalSeparator=,
				Format.DateOrder=TMJ
				""".stripIndent(), StandardCharsets.UTF_8);
		Path csvFile = writeCsv("""
				Datum;Betrag;Zweck
				31.12.89;1,00;Jahr 89
				01.01.90;2,00;Jahr 90
				""");
		CsvImportAnalyzer analyzer = new CsvImportAnalyzer(new CsvImportDefinitionRepository(definitionFile));

		new FileImportCSVBean(null, account, "Buchung: Datumsgrenze", analyzer).importFileToDatabase(csvFile.toString());

		List<Booking> bookings = dbController.getAllByParentFull(Booking.class, account.getId());
		assertEquals(2, bookings.size());
		assertEquals(LocalDate.of(2089, Month.DECEMBER, 31), bookingWithPurpose(bookings, "Jahr 89").getDateBooking());
		assertEquals(LocalDate.of(1990, Month.JANUARY, 1), bookingWithPurpose(bookings, "Jahr 90").getDateBooking());
	}

	private static Booking bookingWithPurpose(List<Booking> bookings, String purpose) {
		return bookings.stream().filter(booking -> purpose.equals(booking.getPurpose())).findFirst().orElseThrow();
	}

	private BankAccount createAccount(String name, String iban, String number) {
		BankAccount account = TestDataFactory.createSampleAccount(null);
		account.setAccountName(name);
		account.setIban(iban);
		account.setNumber(number);
		return dbController.insertOrUpdate(account);
	}

	private void insertInstitute(String blz, String bankName, String bic) {
		int importHistoryId = dbController.insertOrUpdate(new ImportHistory("recipient-bank-lookup.csv")).getId();
		Institute institute = new Institute();
		institute.setBlz(blz);
		institute.setBankName(bankName);
		institute.setBic(bic);
		institute.setImportNumber(1);
		institute.setLastChanged(LocalDate.of(2026, Month.APRIL, 10));
		institute.setImportFile(importHistoryId);
		institute.setStateType(InstituteStatus.ACTIVE);
		dbController.insertOrUpdate(institute);
	}

	private Path writeCsv(String content) throws Exception {
		Path csvFile = database.directory().resolve("import-" + System.nanoTime() + ".csv");
		Files.writeString(csvFile, content.stripIndent(), StandardCharsets.UTF_8);
		return csvFile;
	}
}
