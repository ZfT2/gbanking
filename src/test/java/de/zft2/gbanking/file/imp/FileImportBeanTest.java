package de.zft2.gbanking.file.imp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.io.File;
import java.math.BigDecimal;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.Month;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Collections;
import java.util.IdentityHashMap;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import de.zft2.core.util.CoreBookingUtil;
import de.zft2.gbanking.db.DBController;
import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.Recipient;
import de.zft2.gbanking.db.dao.Setting;
import de.zft2.gbanking.db.dao.enu.BookingType;
import de.zft2.gbanking.concurrent.ProgressReporter;
import de.zft2.gbanking.messages.Messages;
import de.zft2.gbanking.testdata.TestDataFactory;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FileImportBeanTest extends CoreBookingUtil {

	private FileImportBean fileImportBean;
	private File exportFile;

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();

	private final DBController dbController = database.controller();
	private Locale previousLocale;

	@BeforeEach
	void setUp() throws Exception {
		previousLocale = Messages.getLocale();
		Messages.setLocale(Locale.GERMAN);
		fileImportBean = new FileImportBean(null);

		// Load test XML from resources
		URL resource = getClass().getClassLoader().getResource("dummy_import.xml");
		assertNotNull(resource, "Test XML file dummy_import.xml must be in src/test/resources");

		// Create temporary export file
		exportFile = File.createTempFile("export_test_", ".xml");
		exportFile.deleteOnExit();
	}

	@AfterEach
	void restoreLocale() {
		Messages.setLocale(previousLocale);
	}

	@Test
	void writeAccountsToDBShouldReportAccountWithoutBookingCount() {
		ProgressReporter reporter = mock(ProgressReporter.class);
		FileImportBean importBean = new FileImportBean(reporter);
		var account = createXmlBankAccount("Statuskonto - 1234", "DE00000000000000001234", "1234", "BANKDE12345");

		importBean.writeAccountsToDB(List.of(account));

		verify(reporter).reportState("Importiere Konto: Statuskonto - 1234");
	}

	@Test
	void writeBookingsToDBShouldReportProgressAcrossAllAccounts() {
		ProgressReporter reporter = mock(ProgressReporter.class);
		FileImportBean importBean = new FileImportBean(reporter);
		var firstAccount = createXmlBankAccount("Fortschritt 1", "DE00000000000000002001", "2001", "BANKDE02001");
		firstAccount.setBookings(
				List.of(createXmlBooking("01.01.2026", "01.01.2026", "Buchung 1", BigDecimal.ONE, "Fortschritt 1")));
		var secondAccount = createXmlBankAccount("Fortschritt 2", "DE00000000000000002002", "2002", "BANKDE02002");
		secondAccount.setBookings(List.of(
				createXmlBooking("02.01.2026", "02.01.2026", "Buchung 2", BigDecimal.valueOf(2L), "Fortschritt 2"),
				createXmlBooking("03.01.2026", "03.01.2026", "Buchung 3", BigDecimal.valueOf(3L), "Fortschritt 2"),
				createXmlBooking("04.01.2026", "04.01.2026", "Buchung 4", BigDecimal.valueOf(4L), "Fortschritt 2")));

		List<de.zft2.fp3xmlextract.data.Fp3XmlBankAccount> accounts = List.of(firstAccount, secondAccount);
		importBean.writeAccountsToDB(accounts);
		importBean.writeBookingsToDB(accounts);

		ArgumentCaptor<Double> progressCaptor = ArgumentCaptor.forClass(Double.class);
		verify(reporter, atLeastOnce()).reportProgress(progressCaptor.capture());
		assertEquals(List.of(0.0, 3.0, 5.0, 26.0, 48.0, 69.0, 90.0, 98.0, 100.0), progressCaptor.getAllValues());
	}

	@Test
	void testImportRecipients_Success() {
		de.zft2.fp3xmlextract.data.Fp3XmlBankAccount xmlBankAccount01 = new de.zft2.fp3xmlextract.data.Fp3XmlBankAccount();
		xmlBankAccount01.setAccountName("Girokonto 01");
		xmlBankAccount01.setNamePP("Girokonto 01");
		xmlBankAccount01.setIban("DE00000000000000000001");
		xmlBankAccount01.setNumber("00000001");
		xmlBankAccount01.setBic("BANKDE00001");
		xmlBankAccount01.setType("Girokonto");

		de.zft2.fp3xmlextract.data.Fp3XmlBooking xmlBookingAccount0101 = new de.zft2.fp3xmlextract.data.Fp3XmlBooking(asLocalDate("14.10.2025"),
				asLocalDate("14.10.2025"),
				"Testbuchung 01",
				BigDecimal.valueOf(200.00), null, null, "Girokonto 01");
		xmlBookingAccount0101.setCrossReceiverName("Empfänger 01");
		xmlBookingAccount0101.setCrossAccountIBAN("DE00000000000000000001");
		xmlBookingAccount0101.setCrossAccountBIC("BANKDE00001");
		xmlBookingAccount0101.setCrossAccountNumber("00000001");
		xmlBookingAccount0101.setCrossBlz("100100001");
		xmlBookingAccount0101.setCrossBankName("Testbank 01");
		xmlBookingAccount0101.setCrossAccountName(null);

		de.zft2.fp3xmlextract.data.Fp3XmlBooking xmlBookingAccount0102 = new de.zft2.fp3xmlextract.data.Fp3XmlBooking(asLocalDate("16.10.2025"),
				asLocalDate("16.10.2025"),
				"Testbuchung 02",
				BigDecimal.valueOf(100.00), null, null, "Girokonto 01");
		xmlBookingAccount0102.setCrossReceiverName("Empfänger 02");
		xmlBookingAccount0102.setCrossAccountIBAN("DE00000000000000000002");
		xmlBookingAccount0102.setCrossAccountBIC("BANKDE00002");
		xmlBookingAccount0102.setCrossAccountNumber("00000002");
		xmlBookingAccount0102.setCrossBlz("100100002");
		xmlBookingAccount0102.setCrossBankName("Testbank 02");
		xmlBookingAccount0102.setCrossAccountName(null);

		de.zft2.fp3xmlextract.data.Fp3XmlBooking xmlBookingAccount0103 = new de.zft2.fp3xmlextract.data.Fp3XmlBooking(asLocalDate("19.10.2025"),
				asLocalDate("19.10.2025"),
				"Testbuchung 03",
				BigDecimal.valueOf(-50.00), null, null, "Girokonto 01");
		xmlBookingAccount0103.setCrossReceiverName("Empfänger 02");
		xmlBookingAccount0103.setCrossAccountIBAN("DE00000000000000000002");
		xmlBookingAccount0103.setCrossAccountBIC("BANKDE00002");
		xmlBookingAccount0103.setCrossAccountNumber("00000002");
		xmlBookingAccount0103.setCrossBlz("100100002");
		xmlBookingAccount0103.setCrossBankName("Testbank 02");
		xmlBookingAccount0103.setCrossAccountName(null);

		de.zft2.fp3xmlextract.data.Fp3XmlBooking xmlBookingAccount0104 = new de.zft2.fp3xmlextract.data.Fp3XmlBooking(asLocalDate("20.10.2025"),
				asLocalDate("20.10.2025"),
				"Testbuchung 04",
				BigDecimal.valueOf(150.00), null, null, "Girokonto 01");
		xmlBookingAccount0104.setCrossReceiverName("Empfänger 04");
		xmlBookingAccount0104.setCrossAccountIBAN("DE00000000000000000004");
		xmlBookingAccount0104.setCrossAccountBIC("BANKDE00004");
		xmlBookingAccount0104.setCrossAccountNumber("00000004");
		xmlBookingAccount0104.setCrossBlz("100100004");
		xmlBookingAccount0104.setCrossBankName("Testbank 04");
		xmlBookingAccount0104.setCrossAccountName(null);

		xmlBankAccount01.setBookings(Arrays.asList(xmlBookingAccount0101, xmlBookingAccount0102, xmlBookingAccount0103, xmlBookingAccount0104));

		de.zft2.fp3xmlextract.data.Fp3XmlBankAccount xmlBankAccount02 = new de.zft2.fp3xmlextract.data.Fp3XmlBankAccount();
		xmlBankAccount02.setAccountName("Girokonto 02");
		xmlBankAccount01.setNamePP("Girokonto 02");
		xmlBankAccount02.setIban("DE00000000000000000002");
		xmlBankAccount02.setNumber("00000002");
		xmlBankAccount02.setBic("BANKDE00002");
		xmlBankAccount02.setType("Girokonto");

		de.zft2.fp3xmlextract.data.Fp3XmlBooking xmlBookingAccount0201 = new de.zft2.fp3xmlextract.data.Fp3XmlBooking(asLocalDate("14.10.2025"),
				asLocalDate("14.10.2025"),
				"Testbuchung 05",
				BigDecimal.valueOf(400.00), null, null, "Girokonto 02");
		xmlBookingAccount0201.setCrossReceiverName("Empfänger 03");
		xmlBookingAccount0201.setCrossAccountIBAN("DE00000000000000000003");
		xmlBookingAccount0201.setCrossAccountBIC("BANKDE00003");
		xmlBookingAccount0201.setCrossAccountNumber("00000003");
		xmlBookingAccount0201.setCrossBlz("100100003");
		xmlBookingAccount0201.setCrossBankName("Testbank 03");
		xmlBookingAccount0201.setCrossAccountName(null);

		de.zft2.fp3xmlextract.data.Fp3XmlBooking xmlBookingAccount0202 = new de.zft2.fp3xmlextract.data.Fp3XmlBooking(asLocalDate("14.10.2025"),
				asLocalDate("14.10.2025"),
				"Testbuchung 06",
				BigDecimal.valueOf(-600.00), null, null, "Girokonto 02");
		xmlBookingAccount0202.setCrossReceiverName("Empfänger 04");
		xmlBookingAccount0202.setCrossAccountIBAN("DE00000000000000000004");
		xmlBookingAccount0202.setCrossAccountBIC("BANKDE00004");
		xmlBookingAccount0202.setCrossAccountNumber("00000004");
		xmlBookingAccount0202.setCrossBlz("100100004");
		xmlBookingAccount0202.setCrossBankName("Testbank 04");
		xmlBookingAccount0202.setCrossAccountName(null);

		xmlBankAccount02.setBookings(Arrays.asList(xmlBookingAccount0201, xmlBookingAccount0202));

		fileImportBean.writeAccountsToDB(Arrays.asList(xmlBankAccount01, xmlBankAccount02));
		fileImportBean.writeBookingsToDB(Arrays.asList(xmlBankAccount01, xmlBankAccount02));

		List<BankAccount> dbAccountList = dbController.getAllFull(BankAccount.class);
		assertEquals(2, dbAccountList.size());

		BankAccount bankAccount01 = dbAccountList.get(0);
		BankAccount bankAccount02 = dbAccountList.get(1);

		assertEquals(4, bankAccount01.getBookings().size());

		Booking booking0101 = bankAccount01.getBookings().stream().filter(booking -> "Testbuchung 01".equals(booking.getPurpose())).findAny().orElse(null);
		assertNotNull(booking0101);
		assertEquals("DE00000000000000000001", booking0101.getRecipient().getIban());
		assertNull(booking0101.getCrossAccountId());
		assertNull(booking0101.getCrossBookingId());

		Booking booking0102 = bankAccount01.getBookings().stream().filter(booking -> "Testbuchung 02".equals(booking.getPurpose())).findAny().orElse(null);
		assertEquals("DE00000000000000000002", booking0102.getRecipient().getIban());
		assertEquals(BookingType.DEPOSIT, booking0102.getBookingType());

		assertEquals(2, bankAccount02.getBookings().size());

		Booking booking0202 = bankAccount02.getBookings().stream().filter(booking -> "Testbuchung 06".equals(booking.getPurpose())).findAny().orElse(null);
		assertEquals("DE00000000000000000004", booking0202.getRecipient().getIban());
		assertEquals(BookingType.REMOVAL, booking0202.getBookingType());

		List<Recipient> recipientsList = dbController.getAll(Recipient.class);
		assertEquals(4, recipientsList.size());

		de.zft2.fp3xmlextract.data.Fp3XmlBooking xmlBookingAccount0203 = new de.zft2.fp3xmlextract.data.Fp3XmlBooking(asLocalDate("14.10.2025"),
				asLocalDate("14.10.2025"),
				"Testbuchung 07",
				BigDecimal.valueOf(-600.00), null, null, "Girokonto 02");
		xmlBookingAccount0203.setCrossReceiverName("Empfänger 04");
		xmlBookingAccount0203.setCrossAccountIBAN("DE00000000000000000004");
		xmlBookingAccount0203.setCrossAccountBIC("BANKDE00004");
		xmlBookingAccount0203.setCrossAccountNumber("00000004");
		xmlBookingAccount0203.setCrossBlz("100100004");
		xmlBookingAccount0203.setCrossBankName("Testbank 04");
		xmlBookingAccount0203.setCrossAccountName(null);

		de.zft2.fp3xmlextract.data.Fp3XmlBooking xmlBookingAccount0204 = new de.zft2.fp3xmlextract.data.Fp3XmlBooking(asLocalDate("14.10.2025"),
				asLocalDate("14.10.2025"),
				"Testbuchung 08",
				BigDecimal.valueOf(-600.00), null, null, "Girokonto 02");
		xmlBookingAccount0204.setCrossReceiverName("Empfänger 05");
		xmlBookingAccount0204.setCrossAccountIBAN("DE00000000000000000005");
		xmlBookingAccount0204.setCrossAccountBIC("BANKDE00005");
		xmlBookingAccount0204.setCrossAccountNumber("00000005");
		xmlBookingAccount0204.setCrossBlz("100100005");
		xmlBookingAccount0204.setCrossBankName("Testbank 05");
		xmlBookingAccount0204.setCrossAccountName(null);

		xmlBankAccount02.setBookings(Arrays.asList(xmlBookingAccount0203, xmlBookingAccount0204));

		fileImportBean.setDuplicateReviewHandler(matches -> {
			assertEquals(2, matches.size());
			var accepted = Collections.newSetFromMap(new IdentityHashMap<Booking, Boolean>());
			matches.forEach(match -> accepted.add(match.incoming()));
			return accepted;
		});
		fileImportBean.writeBookingsToDB(Arrays.asList(xmlBankAccount02));

		dbAccountList = dbController.getAllFull(BankAccount.class);
		bankAccount02 = dbAccountList.get(1);

		assertEquals(4, bankAccount02.getBookings().size());

		recipientsList = dbController.getAll(Recipient.class);
		assertEquals(5, recipientsList.size());

		Booking booking0203 = bankAccount02.getBookings().stream().filter(booking -> "Testbuchung 05".equals(booking.getPurpose())).findAny().orElse(null);
		assertEquals("DE00000000000000000003", booking0203.getRecipient().getIban());

		Booking booking0204 = bankAccount02.getBookings().stream().filter(booking -> "Testbuchung 06".equals(booking.getPurpose())).findAny().orElse(null);
		assertEquals("DE00000000000000000004", booking0204.getRecipient().getIban());
	}

	@Test
	void testImportDuplicateBookings_AreSkippedAndSummarized() {
		de.zft2.fp3xmlextract.data.Fp3XmlBankAccount xmlBankAccount = createXmlBankAccount("Girokonto Doubletten", "DE00000000000000000999", "999",
				"BANKDE00999");
		de.zft2.fp3xmlextract.data.Fp3XmlBooking initialBooking = createXmlBooking("14.10.2025", "14.10.2025", "Bereits da", BigDecimal.valueOf(42.50),
				"Girokonto Doubletten");
		initialBooking.setSepaCustomerRef("original-customer");
		xmlBankAccount.setBookings(List.of(initialBooking));

		fileImportBean.writeAccountsToDB(List.of(xmlBankAccount));
		fileImportBean.writeBookingsToDB(List.of(xmlBankAccount));

		FileImportBean secondImportBean = new FileImportBean(null);
		de.zft2.fp3xmlextract.data.Fp3XmlBankAccount secondImportAccount = createXmlBankAccount("Girokonto Doubletten", "DE00000000000000000999", "999",
				"BANKDE00999");
		de.zft2.fp3xmlextract.data.Fp3XmlBooking duplicateBooking = createXmlBooking("14.10.2025", "14.10.2025", "Bereits da", BigDecimal.valueOf(42.50),
				"Girokonto Doubletten");
		duplicateBooking.setSepaEndToEnd("new-end-to-end");
		de.zft2.fp3xmlextract.data.Fp3XmlBooking newBooking = createXmlBooking("15.10.2025", "15.10.2025", "Neu importiert", BigDecimal.valueOf(84.50),
				"Girokonto Doubletten");
		secondImportAccount.setBookings(List.of(duplicateBooking, newBooking));

		secondImportBean.writeAccountsToDB(List.of(secondImportAccount));
		secondImportBean.writeBookingsToDB(List.of(secondImportAccount));

		List<Booking> dbBookingList = dbController.getAllFull(Booking.class);
		assertEquals(2, dbBookingList.size());
		Booking enriched = dbBookingList.stream().filter(booking -> "Bereits da".equals(booking.getPurpose())).findFirst().orElseThrow();
		assertEquals(java.util.Set.of("original-customer", "new-end-to-end"), enriched.getExternalReferences().stream()
				.map(reference -> reference.value()).collect(java.util.stream.Collectors.toSet()));
		assertEquals("original-customer", enriched.getSepaCustomerRef());
		assertNull(enriched.getSepaEndToEnd());

		String summary = secondImportBean.getImportSummaryText();
		assertNotNull(summary);
		assertEquals(1, countOccurrences(summary, "Girokonto Doubletten"));
		assertTrue(summary.contains("bereits vorhandene Buchungen 1"));
		assertTrue(summary.contains("neu hinzugefügt 1"));
		assertTrue(summary.contains("aktualisiert 0"));
		assertTrue(summary.contains("übersprungen 1"));
		assertTrue(summary.contains("Gesamtzahl 2"));
	}

	@Test
	void ambiguousAndExcludedImportsShouldNotEnrichReferences() {
		BankAccount account = dbController.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		Booking first = TestDataFactory.createSampleBooking(account.getId());
		first.setSource(de.zft2.gbanking.db.dao.enu.Source.IMPORT);
		Booking second = new Booking(first);
		second.setSource(first.getSource());
		dbController.insertAccountBookings(List.of(first, second));
		Booking incoming = new Booking(first);
		incoming.setSource(first.getSource());
		incoming.addExternalReference("CSV", "INSTITUTE_REFERENCE", "unassigned");
		ImportedBookingPersistence persistence = new ImportedBookingPersistence();
		persistence.review(List.of(incoming), null);
		assertTrue(persistence.persist(incoming).existing());
		assertTrue(dbController.getAllFull(Booking.class).stream().allMatch(booking -> booking.getExternalReferences().isEmpty()));
		Booking potential = new Booking(incoming);
		potential.setPurpose("Different purpose, same amount and dates");
		potential.addExternalReference("CSV", "INSTITUTE_REFERENCE", "excluded");
		persistence.reset();
		persistence.review(List.of(potential), matches -> java.util.Set.of());
		assertTrue(persistence.persist(potential).skipped());
		assertTrue(dbController.getAllFull(Booking.class).stream().allMatch(booking -> booking.getExternalReferences().isEmpty()));
	}

	@Test
	void testImportRecipients_SecondImportShouldLinkRecipientToNewBooking() {
		de.zft2.fp3xmlextract.data.Fp3XmlBankAccount xmlBankAccount = createXmlBankAccount("Girokonto Recipients", "DE00000000000000000888", "888",
				"BANKDE00888");
		de.zft2.fp3xmlextract.data.Fp3XmlBooking initialBooking = createXmlBooking("14.10.2025", "14.10.2025", "Erste Buchung", BigDecimal.valueOf(10.00),
				"Girokonto Recipients");
		initialBooking.setCrossReceiverName("Empfänger Alt");
		initialBooking.setCrossAccountIBAN("DE00000000000000000111");
		initialBooking.setCrossAccountBIC("BANKDE00111");
		xmlBankAccount.setBookings(List.of(initialBooking));

		fileImportBean.writeAccountsToDB(List.of(xmlBankAccount));
		fileImportBean.writeBookingsToDB(List.of(xmlBankAccount));

		FileImportBean secondImportBean = new FileImportBean(null);
		de.zft2.fp3xmlextract.data.Fp3XmlBankAccount secondImportAccount = createXmlBankAccount("Girokonto Recipients", "DE00000000000000000888", "888",
				"BANKDE00888");
		de.zft2.fp3xmlextract.data.Fp3XmlBooking newBooking = createXmlBooking("15.10.2025", "15.10.2025", "Zweite Buchung", BigDecimal.valueOf(20.00),
				"Girokonto Recipients");
		newBooking.setCrossReceiverName("Empfänger Neu");
		newBooking.setCrossAccountIBAN("DE00000000000000000222");
		newBooking.setCrossAccountBIC("BANKDE00222");
		secondImportAccount.setBookings(List.of(newBooking));

		secondImportBean.writeAccountsToDB(List.of(secondImportAccount));
		secondImportBean.writeBookingsToDB(List.of(secondImportAccount));

		List<BankAccount> dbAccountList = dbController.getAllFull(BankAccount.class);
		BankAccount bankAccount = dbAccountList.stream().filter(account -> "Girokonto Recipients".equals(account.getAccountName())).findFirst().orElseThrow();
		Booking importedBooking = bankAccount.getBookings().stream().filter(booking -> "Zweite Buchung".equals(booking.getPurpose())).findFirst().orElseThrow();

		assertNotNull(importedBooking.getRecipient());
		assertEquals("DE00000000000000000222", importedBooking.getRecipient().getIban());

		List<Recipient> recipientsList = dbController.getAll(Recipient.class);
		assertEquals(2, recipientsList.size());
	}

	@Test
	void testSecondXmlImport_DoesNotDuplicateExistingAccount() {
		de.zft2.fp3xmlextract.data.Fp3XmlBankAccount firstImportAccount = createXmlBankAccount("Girokonto Merge", "DE00000000000000000777", "777",
				"BANKDE00777");
		firstImportAccount.setBookings(
				List.of(createXmlBooking("14.10.2025", "14.10.2025", "Erste Buchung", BigDecimal.valueOf(11.00), "Girokonto Merge")));

		fileImportBean.writeAccountsToDB(List.of(firstImportAccount));
		fileImportBean.writeBookingsToDB(List.of(firstImportAccount));

		FileImportBean secondImportBean = new FileImportBean(null);
		de.zft2.fp3xmlextract.data.Fp3XmlBankAccount secondImportAccount = createXmlBankAccount("Girokonto Merge", " DE00000000000000000777 ", " 777 ",
				"BANKDE00777");
		secondImportAccount.setBookings(
				List.of(createXmlBooking("15.10.2025", "15.10.2025", "Zweite Buchung", BigDecimal.valueOf(22.00), "Girokonto Merge")));

		secondImportBean.writeAccountsToDB(List.of(secondImportAccount));
		secondImportBean.writeBookingsToDB(List.of(secondImportAccount));

		List<BankAccount> dbAccountList = dbController.getAllFull(BankAccount.class);
		assertEquals(1, dbAccountList.size());
		assertEquals(2, dbAccountList.get(0).getBookings().size());
	}

	@Test
	void importFileShouldPreserveHistoricalBookingAndValueDates(@TempDir Path tempDir) throws Exception {
		Path importFile = tempDir.resolve("historical.xml");
		Files.writeString(importFile, """
				<KONTEN><KONTO>
					<BEZEICHNUNG>Historisches Konto</BEZEICHNUNG>
					<KONTOART>Sparbuch</KONTOART>
					<KONTONR>1234</KONTONR>
					<WAEHRUNG>EUR</WAEHRUNG>
					<KONTOBUCH><BUCHUNG>
						<DATUM>20.05.99</DATUM>
						<VALUTA>19.05.99</VALUTA>
						<EMPFAENGER/>
						<ZWECK>Historische Buchung</ZWECK>
						<BETRAG>1,00</BETRAG>
						<WAEHRUNG>EUR</WAEHRUNG>
						<QUELLE>0</QUELLE>
					</BUCHUNG></KONTOBUCH>
				</KONTO></KONTEN>
				""", StandardCharsets.UTF_8);

		fileImportBean.importFileToDatatbase(importFile.toString());

		List<Booking> bookings = dbController.getAll(Booking.class);
		assertEquals(1, bookings.size());
		assertEquals(LocalDate.of(1999, Month.MAY, 20), bookings.get(0).getDateBooking());
		assertEquals(LocalDate.of(1999, Month.MAY, 19), bookings.get(0).getDateValue());
		assertEquals(LocalDate.of(1999, Month.MAY, 19), bookings.get(0).getDate());
	}

	@Test
	void testImportMinimalFile_WithEmptyAccountsEnabled() throws URISyntaxException {

		fileImportBean.importFile(verifyFileName("MinimalAccount.xml"));

		List<BankAccount> dbAccountList = dbController.getAllFull(BankAccount.class);
		assertEquals(1, dbAccountList.size());
		assertEquals("Sbank - MasterCard", dbAccountList.get(0).getAccountName());

		List<Booking> dbBookingList = dbController.getAllFull(Booking.class);
		assertEquals(0, dbBookingList.size());
	}

	@Test
	void testImportMinimalFile_WithEmptyAccountsDisabled() throws URISyntaxException {
		FileImportSettings.ensureSettingsExist();
		Setting setting = dbController.getAll(Setting.class).stream()
				.filter(candidate -> FileImportSettings.SETTING_IMPORT_EMPTY_XML_ACCOUNTS.equals(candidate.getAttribute()))
				.findFirst()
				.orElseThrow();
		setting.setValue("false");
		dbController.insertOrUpdate(setting);

		fileImportBean.importFile(verifyFileName("MinimalAccount.xml"));

		assertEquals(0, dbController.getAllFull(BankAccount.class).size());
		assertEquals(0, dbController.getAllFull(Booking.class).size());
	}

	@Test
	void testImportBigFile_Success() throws URISyntaxException {

		fileImportBean.importFile(verifyFileName("ExampleAccounts.xml"));

		List<BankAccount> dbAccountList = dbController.getAllFull(BankAccount.class);
		assertEquals(28, dbAccountList.size());

		List<Booking> dbBookingList = dbController.getAllFull(Booking.class);
		assertEquals(788, dbBookingList.size());

		assertEquals(111, dbBookingList.stream().filter(booking -> BookingType.REBOOKING_IN == booking.getBookingType()).count());
		assertEquals(133, dbBookingList.stream().filter(booking -> BookingType.REBOOKING_OUT == booking.getBookingType()).count());
		assertEquals(134, dbBookingList.stream().filter(booking -> BookingType.DEPOSIT == booking.getBookingType()).count());
		assertEquals(234, dbBookingList.stream().filter(booking -> BookingType.REMOVAL == booking.getBookingType()).count());
		assertEquals(165, dbBookingList.stream().filter(booking -> BookingType.INTEREST == booking.getBookingType()).count());
		assertEquals(3, dbBookingList.stream().filter(booking -> BookingType.INTEREST_CHARGE == booking.getBookingType()).count());
		assertEquals(8, dbBookingList.stream().filter(booking -> booking.getBookingType() == null).count());

		Booking bookingWithoutIban = dbBookingList.stream()
				.filter(booking -> booking.getRecipient() != null && "18882074".equals(booking.getRecipient().getAccountNumber()))
				.findFirst().orElseThrow();
		assertNull(bookingWithoutIban.getRecipient().getIban());
	}

	@Test
	void testImportRecipient_With_And_WithoutName_File_Success() throws URISyntaxException {

		fileImportBean.importFile(verifyFileName("ExampleTwoAccountsSameRecipient.xml"));

		List<BankAccount> dbAccountList = dbController.getAllFull(BankAccount.class);
		assertEquals(2, dbAccountList.size());

		List<Booking> dbBookingList = dbController.getAllFull(Booking.class);
		assertEquals(4, dbBookingList.size());

		List<Recipient> recipientList = dbController.getAll(Recipient.class);

		assertEquals(2, recipientList.size());

		assertEquals("Huebsche Lady", recipientList.get(0).getName());
		assertEquals("DE18120300001014501510", recipientList.get(0).getIban());
		assertNull(recipientList.get(0).getAccountNumber());
		assertEquals("LADENEM1001", recipientList.get(0).getBic());
		assertNull(recipientList.get(0).getBlz());
		assertEquals("Deutsche K-Bank Berlin", recipientList.get(0).getBank());

		assertNull(recipientList.get(1).getName());
		assertEquals("DE18120300001014501510", recipientList.get(1).getIban());
		assertNull(recipientList.get(1).getAccountNumber());
		assertNull(recipientList.get(1).getBic());
		assertNull(recipientList.get(1).getBlz());
		assertEquals("Deutsche K-Bank Berlin", recipientList.get(1).getBank());
	}

	@Test
	void testImportRecipient_With_And_WithoutNameReverseOrder_File_Success() throws URISyntaxException {

		fileImportBean.importFile(verifyFileName("ExampleTwoAccountsSameRecipientReverseOrder.xml"));

		List<BankAccount> dbAccountList = dbController.getAllFull(BankAccount.class);
		assertEquals(2, dbAccountList.size());

		List<Booking> dbBookingList = dbController.getAllFull(Booking.class);
		assertEquals(4, dbBookingList.size());

		List<Recipient> recipientList = dbController.getAll(Recipient.class);

		assertEquals(2, recipientList.size());

		assertEquals("Huebsche Lady", recipientList.get(0).getName());
		assertEquals("DE18120300001014501510", recipientList.get(0).getIban());
		assertNull(recipientList.get(0).getAccountNumber());
		assertEquals("LADENEM1001", recipientList.get(0).getBic());
		assertNull(recipientList.get(0).getBlz());
		assertEquals("Deutsche K-Bank Berlin", recipientList.get(0).getBank());

		assertNull(recipientList.get(1).getName());
		assertEquals("DE18120300001014501510", recipientList.get(1).getIban());
		assertNull(recipientList.get(1).getAccountNumber());
		assertNull(recipientList.get(1).getBic());
		assertNull(recipientList.get(1).getBlz());
		assertEquals("Deutsche K-Bank Berlin", recipientList.get(1).getBank());
	}

	private String verifyFileName(String inputfileName) throws URISyntaxException {
		URL resource = getClass().getClassLoader().getResource(inputfileName);
		assertNotNull(resource, "Test XML file " + inputfileName + " must be in src/test/resources");

		return Paths.get(resource.toURI()).toString();

	}

	private de.zft2.fp3xmlextract.data.Fp3XmlBankAccount createXmlBankAccount(String accountName, String iban, String number, String bic) {
		de.zft2.fp3xmlextract.data.Fp3XmlBankAccount bankAccount = new de.zft2.fp3xmlextract.data.Fp3XmlBankAccount();
		bankAccount.setAccountName(accountName);
		bankAccount.setNamePP(accountName);
		bankAccount.setIban(iban);
		bankAccount.setNumber(number);
		bankAccount.setBic(bic);
		bankAccount.setType("Girokonto");
		return bankAccount;
	}

	private de.zft2.fp3xmlextract.data.Fp3XmlBooking createXmlBooking(String dateBooking, String dateValue, String purpose, BigDecimal amount,
			String accountName) {
		return new de.zft2.fp3xmlextract.data.Fp3XmlBooking(asLocalDate(dateBooking), asLocalDate(dateValue), purpose, amount, null, null, accountName);
	}

	private int countOccurrences(String text, String search) {
		return text.split(java.util.regex.Pattern.quote(search), -1).length - 1;
	}

}
