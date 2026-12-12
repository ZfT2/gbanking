package de.zft2.gbanking.file.imp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.math.BigDecimal;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.Month;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.xml.sax.SAXException;

import de.zft2.fp3xmlextract.convert.Converter;
import de.zft2.fp3xmlextract.data.Fp3XmlBankAccount;
import de.zft2.gbanking.cache.InstituteLookupCache;
import de.zft2.gbanking.db.DBController;
import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.db.dao.BankAccess;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.ImportHistory;
import de.zft2.gbanking.db.dao.Institute;
import de.zft2.gbanking.db.dao.Recipient;
import de.zft2.gbanking.db.dao.enu.AccountType;
import de.zft2.gbanking.db.dao.enu.BookingType;
import de.zft2.gbanking.db.dao.enu.InstituteStatus;
import de.zft2.gbanking.db.dao.enu.Source;
import de.zft2.gbanking.file.exp.FileExportXMLBean;
import de.zft2.gbanking.gui.JavaFxTestSupport;
import de.zft2.gbanking.gui.enu.ExportType;
import de.zft2.gbanking.testdata.TestDataFactory;
import de.zft2.gbanking.util.SecureXml;
import javafx.concurrent.Worker.State;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FileImportXMLBeanTest {

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();

	private final DBController dbController = database.controller();

	@Test
	void exportedXmlShouldImportWithoutChangingTheFile() throws Exception {
		new FileImportBean(null).importFileToDatatbase(testResource("dummy_import.xml").toString());
		BankAccount account = dbController.getAll(BankAccount.class).get(0);
		Booking original = dbController.getAllByParentFull(Booking.class, account.getId()).get(0);
		original.setPurpose("Miete & Gebühren <Test>");
		dbController.insertOrUpdate(original);
		Path exported = database.directory().resolve("roundtrip.xml");
		new FileExportXMLBean(null).exportFileFromDatatbase(List.of(account), exported.toString());
		byte[] before = Files.readAllBytes(exported);
		SecureXml.newDocumentBuilderFactory(false).newDocumentBuilder().parse(exported.toFile());
		dbController.delete(original, null);

		new FileImportBean(null).importFileToDatatbase(exported.toString());

		List<Booking> bookings = dbController.getAllByParentFull(Booking.class, account.getId());
		assertEquals(1, bookings.size());
		assertEquals(original.getPurpose(), bookings.get(0).getPurpose());
		assertEquals(original.getAmount(), bookings.get(0).getAmount());
		assertEquals(original.getDateBooking(), bookings.get(0).getDateBooking());
		assertArrayEquals(before, Files.readAllBytes(exported));
	}

	@ParameterizedTest
	@CsvSource({ "root,UTF-8", "fragment,UTF-8", "fragmentWithoutDeclaration,UTF-8", "declaration,UTF-8",
			"comment,UTF-8", "bom,UTF-8", "legacy,UTF-8", "legacyBom,UTF-8", "legacyWindows,windows-1252", "fragment,ISO-8859-1",
			"declaration,ISO-8859-1", "fragment,UTF-16", "declaration,UTF-16", "bom,UTF-16" })
	void moneyplexVariantsShouldImportWithoutChangingTheFile(String variant, String encoding) throws Exception {
		String xml = Files.readString(testResource("dummy_import.xml"))
				.replace("Testbuchung", "Miete &amp; Gebühren &lt;Test&gt;");
		String declaration = "<?xml version=\"1.0\" encoding=\"" + encoding + "\"?>\n";
		xml = switch (variant) {
		case "fragment" -> declaration + xml.replace("<KONTEN>", "").replace("</KONTEN>", "");
		case "fragmentWithoutDeclaration" -> xml.replace("<KONTEN>", "").replace("</KONTEN>", "");
		case "declaration", "legacy" -> declaration + xml;
		case "comment" -> "\n<!-- Moneyplex export -->\n" + xml;
		case "bom" -> ("UTF-16".equals(encoding) ? "" : "\uFEFF") + declaration + "<!-- Moneyplex export -->\n" + xml;
		case "legacyBom" -> "\uFEFF" + declaration + xml;
		case "legacyWindows" -> "<KONTEN>\n<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" + xml + "</KONTEN>";
		default -> xml;
		};
		Path input = database.directory().resolve("variant.xml");
		Files.writeString(input, xml, Charset.forName(encoding));
		if ("legacy".equals(variant) || "legacyBom".equals(variant)) {
			new Converter().checkAndCorrectInputFile(input.toString());
		}
		byte[] before = Files.readAllBytes(input);

		new FileImportBean(null).importFileToDatatbase(input.toString());

		List<BankAccount> accounts = dbController.getAll(BankAccount.class);
		assertEquals(1, accounts.size());
		List<Booking> bookings = dbController.getAllByParentFull(Booking.class, accounts.get(0).getId());
		assertEquals(1, bookings.size());
		assertEquals("Miete & Gebühren <Test>", bookings.get(0).getPurpose());
		assertEquals(new BigDecimal("123.45"), bookings.get(0).getAmount());
		assertArrayEquals(before, Files.readAllBytes(input));
	}

	@ParameterizedTest
	@EnumSource(value = ExportType.class, names = { "BOOKINGS_XML", "BOOKINGS_FP3" })
	void malformedXmlOrFp3ShouldFailTheTask(ExportType type) throws Exception {
		Path input = database.directory().resolve("malformed.xml");
		Files.writeString(input, "<broken>");
		byte[] before = Files.readAllBytes(input);
		FileImportTask task = new FileImportTask(input.toString(), type, null);

		JavaFxTestSupport.runFx(task);

		JavaFxTestSupport.runFx(() -> {
			assertEquals(State.FAILED, task.getState());
			assertInstanceOf(SAXException.class, task.getException());
			assertTrue(task.getWorkerProgress() < 100);
		});
		assertArrayEquals(before, Files.readAllBytes(input));
		assertTrue(dbController.getAll(BankAccount.class).isEmpty());
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void xmlAndFp3ShouldReviewPotentialDuplicatesBeforeWriting(boolean fp3) throws Exception {
		BankAccount account;
		if (fp3) {
			account = importFp3File();
		} else {
			new FileImportBean(null).importFileToDatatbase(testResource("dummy_import.xml").toString());
			account = dbController.getAll(BankAccount.class).get(0);
		}
		List<Booking> before = dbController.getAllByParentFull(Booking.class, account.getId());
		Booking original = findBookingWithAmount(before, fp3 ? "8.97" : "123.45");
		dbController.delete(original, null);
		Booking existing = new Booking(account.getId(), null, original.getDateBooking(), "Different account purpose",
				original.getAmount(), original.getBookingType(), 0);
		existing.setSource(Source.MANUELL);
		dbController.insertOrUpdate(existing);
		AtomicInteger calls = new AtomicInteger();
		FileImportBean importer = new FileImportBean(null, fp3 ? account : null, fp3, null);
		importer.setDuplicateReviewHandler(matches -> {
			calls.incrementAndGet();
			assertEquals(1, matches.size());
			assertEquals(existing.getId(), matches.get(0).existing().getId());
			return Set.of();
		});
		importer.importFileToDatatbase(testResource(fp3 ? "fp100.xml" : "dummy_import.xml").toString());
		assertEquals(1, calls.get());
		assertEquals(before.size(), dbController.getAllByParentFull(Booking.class, account.getId()).size());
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
	void fp3XmlExtract_shouldExposeAccountAndBookingCurrency() throws Exception {
		Fp3XmlBankAccount account = new Converter().convertXmlToCsvEntries(testResource("dummy_import.xml").toString())
				.iterator().next();

		assertEquals("EUR", account.getBaseCurrency());
		assertEquals("EUR", account.getBookings().get(0).getCurrency());
	}

	@Test
	void importFileToDatabase_shouldImportXmlAccountBookingRecipientAndCategory() throws Exception {
		insertLookupBank("DK Bank", 1);
		new FileImportBean(null).importFileToDatatbase(testResource("dummy_import.xml").toString());

		List<BankAccount> accounts = dbController.getAll(BankAccount.class);
		assertEquals(1, accounts.size());
		BankAccount account = accounts.get(0);
		assertEquals("Testkonto", account.getAccountName());
		assertEquals(AccountType.CURRENT_ACCOUNT, account.getAccountType());
		assertEquals("DE56600160020008290050", account.getIban());
		assertEquals("JTBPDEFFXXX", account.getBic());
		assertEquals(new BigDecimal("0.46"), account.getBalance());

		List<Booking> bookings = dbController.getAllByParentFull(Booking.class, account.getId());
		assertEquals(1, bookings.size());
		Booking booking = bookings.get(0);
		assertEquals("Testbuchung", booking.getPurpose());
		assertEquals(new BigDecimal("123.45"), booking.getAmount());
		assertEquals(Source.IMPORT_INITIAL, booking.getSource());
		assertEquals(BookingType.DEPOSIT, booking.getBookingType());
		assertNotNull(booking.getRecipient());
		assertEquals("Max Mustermann", booking.getRecipient().getName());
		assertEquals("TestBank", booking.getRecipient().getBank(), "An existing imported bank name must not be replaced");
		assertEquals("DE12345678901234567890", booking.getRecipient().getIban());
		assertNotNull(booking.getCategory());
		assertEquals("Sonstiges", booking.getCategory().getFullName());
	}

	@Test
	void importFileToDatabase_shouldSkipDuplicateXmlBookingsOnSecondImport() throws Exception {
		Path xmlFile = testResource("dummy_import.xml");

		new FileImportBean(null).importFileToDatatbase(xmlFile.toString());
		FileImportBean secondImport = new FileImportBean(null);
		secondImport.importFileToDatatbase(xmlFile.toString());

		BankAccount account = dbController.getAll(BankAccount.class).get(0);
		assertEquals(1, dbController.getAllByParentFull(Booking.class, account.getId()).size());
		FileImportBean.ImportAccountStatistics statistics = secondImport.getImportStatistics().get(0);
		assertEquals(1, statistics.getExistingBookings());
		assertEquals(0, statistics.getAddedBookings());
		assertEquals(1, statistics.getSkippedBookings());
	}

	@Test
	void cancellationImportShouldFindPreviouslyStoredXmlOriginal() throws Exception {
		Path fixture = testResource("dummy_import.xml");
		new FileImportBean(null).importFileToDatatbase(fixture.toString());
		String xml = Files.readString(fixture).replace("<BETRAG>123,45", "<BETRAG>-123,45")
				.replace("<ZWECK>Testbuchung</ZWECK>",
						"<ZWECK>Retoure SEPA Ueberweisung vom 01.01.25 Rueckgabegrund: Test RETURN, Testbuchung IBAN: DE11 RETOUREN</ZWECK>");
		Path file = database.directory().resolve("cancellation.xml");
		Files.writeString(file, xml);
		new FileImportBean(null).importFileToDatatbase(file.toString());
		BankAccount account = dbController.getAll(BankAccount.class).get(0);
		List<Booking> bookings = dbController.getAllByParentFull(Booking.class, account.getId());
		assertEquals(2, bookings.size());
		assertTrue(bookings.stream().allMatch(booking -> booking.getBookingType() == BookingType.CANCEL
				&& booking.getCrossBookingId() == null));
	}

	@Test
	void importFileToDatabase_shouldKeepExistingOnlineBookingInsteadOfImportDuplicate() throws Exception {
		BankAccess bankAccess = dbController.insertOrUpdate(TestDataFactory.createSampleBankAccess("50015001"));
		BankAccount onlineAccount = TestDataFactory.createSampleAccount(bankAccess.getId());
		onlineAccount.setAccountName("Testkonto");
		onlineAccount.setIban("DE56600160020008290050");
		onlineAccount.setNumber("8290050");
		onlineAccount = dbController.insertOrUpdate(onlineAccount);

		Booking onlineBooking = new Booking();
		onlineBooking.setAccountId(onlineAccount.getId());
		onlineBooking.setDateBooking(LocalDate.of(2025, Month.JANUARY, 1));
		onlineBooking.setPurpose("Testbuchung");
		onlineBooking.setAmount(new BigDecimal("123.45"));
		onlineBooking.setBookingType(BookingType.DEPOSIT);
		onlineBooking.setSource(Source.ONLINE);
		onlineBooking = dbController.insertOrUpdate(onlineBooking);

		String xml = Files.readString(testResource("dummy_import.xml")).replace("Testbuchung</ZWECK>", "Testbuchung  V00010</ZWECK>");
		Path importFile = database.directory().resolve("online-duplicate.xml");
		Files.writeString(importFile, xml);
		new FileImportBean(null).importFileToDatatbase(importFile.toString());

		BankAccount persistedAccount = dbController.getById(BankAccount.class, onlineAccount.getId());
		List<Booking> bookings = dbController.getAllByParentFull(Booking.class, onlineAccount.getId());
		assertEquals(bankAccess.getId(), persistedAccount.getBankAccessId());
		assertEquals(1, bookings.size());
		assertEquals(onlineBooking.getId(), bookings.get(0).getId());
		assertEquals(Source.ONLINE, bookings.get(0).getSource());
		assertEquals("Testbuchung", bookings.get(0).getPurpose());
	}

	@Test
	void importFileToDatabase_shouldCompleteMissingBankNameFromPreferredViewSource() throws Exception {
		insertLookupBank("DBB Bank", 2);
		insertLookupBank("EPC Bank", 3);
		insertLookupBank("DK Bank", 1);
		assertImportedBankName("DK Bank", false);
	}

	@Test
	void importFileToDatabase_shouldCompleteMissingBankNameFromBicOnlySource() throws Exception {
		insertLookupBank("EPC Bank", 3);
		assertImportedBankName("EPC Bank", true);
	}

	@Test
	void importFileToDatabase_shouldPersistSelectedBankNameCorrection() throws Exception {
		insertValidationData();

		Booking booking = importDummyXml(findings -> {
			assertEquals("Testkonto", findings.get(0).accountName());
			return Map.of(findings.get(0).bookingId(), "Expected Bank");
		});

		assertEquals("Expected Bank", booking.getRecipient().getBank());
	}

	@Test
	void importFileToDatabase_shouldKeepImportedBankNameWhenCorrectionIsSkipped() throws Exception {
		insertValidationData();

		Booking booking = importDummyXml(findings -> Map.of());

		assertEquals("TestBank", booking.getRecipient().getBank());
	}

	@Test
	void importFileToDatabase_shouldRollbackIfBankNameValidationIsInterrupted() throws Exception {
		insertValidationData();
		FileImportBean importBean = new FileImportBean(null, null, false, findings -> {
			throw new IllegalStateException("Simulated validation interruption");
		});
		String fileName = testResource("dummy_import.xml").toString();

		assertThrows(RuntimeException.class, () -> importBean.importFileToDatatbase(fileName));

		assertOnlyValidationDataRemains();
	}

	@Test
	void fileImportTask_shouldCancelAndRollbackIfBankNameValidationIsCancelled() throws Exception {
		insertValidationData();
		FileImportTask task = new FileImportTask(testResource("dummy_import.xml").toString(), ExportType.BOOKINGS_XML,
				null, null, findings -> {
					throw new CancellationException("Simulated user cancellation");
				});

		JavaFxTestSupport.callFx(task::call);

		assertTrue(task.isCancelled());
		assertOnlyValidationDataRemains();
	}

	private void assertOnlyValidationDataRemains() {
		assertEquals(1, dbController.getAll(BankAccount.class).size());
		assertEquals(1, dbController.getAll(Booking.class).size());
		assertEquals(1, dbController.getAll(Recipient.class).size());
	}

	private Booking importDummyXml(ImportedBankNameCorrectionHandler correctionHandler) throws Exception {
		new FileImportBean(null, null, false, correctionHandler).importFileToDatatbase(testResource("dummy_import.xml").toString());
		BankAccount account = dbController.getAll(BankAccount.class).stream()
				.filter(candidate -> "Testkonto".equals(candidate.getAccountName())).findFirst().orElseThrow();
		return dbController.getAllByParentFull(Booking.class, account.getId()).get(0);
	}

	private void insertValidationData() {
		insertDkLookupBank("12345678", "GENODEF1XXX", "Expected Bank", 1);
		insertDkLookupBank("87654321", "TESTDEFFXXX", "TestBank", 2);
		BankAccount account = TestDataFactory.createSampleAccount(null);
		account.setAccountName("Validation evidence");
		account = dbController.insertOrUpdate(account);
		Recipient recipient = dbController.insertOrUpdate(new Recipient("Known recipient", "DE00123456789012345678", "GENODEF1XXX",
				"1234567890", "12345678", "Expected Bank", Source.IMPORT));
		Booking booking = TestDataFactory.createSampleBookingWithRecipient(account.getId(), recipient.getId());
		booking.setSource(Source.IMPORT);
		dbController.insertOrUpdate(booking);
	}

	private void assertImportedBankName(String bankName, boolean removeBlz) throws Exception {
		String xml = Files.readString(testResource("dummy_import.xml")).replace("<BANKNAME>TestBank</BANKNAME>", "<BANKNAME/>");
		if (removeBlz) {
			xml = xml.replace("<BLZ>12345678</BLZ>", "<BLZ/>");
		}
		Path importFile = database.directory().resolve("missing-bank-name.xml");
		Files.writeString(importFile, xml);
		new FileImportBean(null).importFileToDatatbase(importFile.toString());

		BankAccount account = dbController.getAll(BankAccount.class).get(0);
		Booking booking = dbController.getAllByParentFull(Booking.class, account.getId()).get(0);
		assertEquals(bankName, booking.getRecipient().getBank());
	}

	private void insertLookupBank(String bankName, int sourcePriority) {
		Institute bank = new Institute();
		bank.setBlz(sourcePriority == 3 ? null : "12345678");
		bank.setBic("GENODEF1XXX");
		bank.setBankName(bankName);
		bank.setStateType(InstituteStatus.ACTIVE);
		bank.setImportFile(dbController.insertOrUpdate(new ImportHistory("lookup.csv")).getId());
		switch (sourcePriority) {
		case 1 -> bank.setImportNumber(42);
		case 2 -> bank.setDatasetNumber("000001");
		case 3 -> bank.setCountry("Germany");
		default -> throw new IllegalArgumentException("Unknown source priority: " + sourcePriority);
		}
		dbController.insertOrUpdate(bank);
	}

	private void insertDkLookupBank(String blz, String bic, String bankName, int importNumber) {
		Institute bank = new Institute();
		bank.setBlz(blz);
		bank.setBic(bic);
		bank.setBankName(bankName);
		bank.setStateType(InstituteStatus.ACTIVE);
		bank.setImportFile(dbController.insertOrUpdate(new ImportHistory("validation.csv")).getId());
		bank.setImportNumber(importNumber);
		dbController.insertOrUpdate(bank);
	}

	@Test
	void fileImportTask_shouldRouteFp3XmlFileThroughFp3XmlExtract() throws Exception {
		BankAccount account = importFp3File();

		List<Booking> bookings = dbController.getAllByParentFull(Booking.class, account.getId());
		assertEquals(18, bookings.size());
	}

	@Test
	void fileImportTask_shouldImportFp3BookingsWithBookingDateAndValueDate() throws Exception {
		BankAccount account = importFp3File();

		List<Booking> bookings = dbController.getAllByParentFull(Booking.class, account.getId());
		Booking bookingWithFourDigitYear = findBookingWithAmount(bookings, "8.97");
		assertEquals(LocalDate.of(2024, Month.JULY, 25), bookingWithFourDigitYear.getDateBooking());
		assertNull(bookingWithFourDigitYear.getDateValue());

		Booking bookingWithValueDate = findBookingWithAmount(bookings, "8.56");
		assertEquals(LocalDate.of(2021, Month.JULY, 26), bookingWithValueDate.getDateBooking());
		assertEquals(LocalDate.of(2021, Month.JULY, 25), bookingWithValueDate.getDateValue());
	}

	private BankAccount importFp3File() throws Exception {
		BankAccount account = TestDataFactory.createSampleAccount(null);
		account.setAccountName("Vertragssparen - 2000510044");
		account.setIban("DE09120300002000510044");
		account.setNumber("2000510044");
		account = dbController.insertOrUpdate(account);

		FileImportTask task = new FileImportTask(testResource("fp100.xml").toString(), ExportType.BOOKINGS_FP3, account);
		JavaFxTestSupport.callFx(task::call);
		return account;
	}

	private Booking findBookingWithAmount(List<Booking> bookings, String amount) {
		BigDecimal expectedAmount = new BigDecimal(amount);
		return bookings.stream()
				.filter(booking -> booking.getAmount() != null && booking.getAmount().compareTo(expectedAmount) == 0)
				.findFirst()
				.orElseThrow();
	}

	@Test
	void importFileToDatabase_shouldImportExternalCancellationXmlWithCancelAndRebookingTypes() throws Exception {
		Path xmlFile = fp3XmlExtractTestData("konto_umbuchung_same_day_AND_cancellation_test01.xml");
		assumeTrue(Files.exists(xmlFile), () -> "Missing fp3xmlextract test file: " + xmlFile);

		new FileImportBean(null).importFileToDatatbase(xmlFile.toString());

		BankAccount baseAccount = findAccount("Kontokorrent - 200174051");
		BankAccount targetAccount = findAccount("Kontokorrent - 4751027");
		List<Booking> baseBookings = dbController.getAllByParentFull(Booking.class, baseAccount.getId());
		List<Booking> targetBookings = dbController.getAllByParentFull(Booking.class, targetAccount.getId());
		assertEquals(3, baseBookings.size());
		assertEquals(1, targetBookings.size());

		Booking originalCancelledBooking = findBookingContaining(baseBookings, "V00001");
		assertEquals(new BigDecimal("-900.00"), originalCancelledBooking.getAmount());
		assertEquals(BookingType.CANCEL, originalCancelledBooking.getBookingType());
		assertNull(originalCancelledBooking.getCrossBookingId());

		Booking cancellationBooking = findBookingContaining(baseBookings, "Retoure SEPA Ueberweisung");
		assertEquals(new BigDecimal("900.00"), cancellationBooking.getAmount());
		assertEquals(BookingType.CANCEL, cancellationBooking.getBookingType());
		assertNull(cancellationBooking.getCrossBookingId());

		Booking retryBooking = findBookingContaining(baseBookings, "V00002");
		Booking targetBooking = targetBookings.get(0);
		assertEquals(BookingType.REBOOKING_OUT, retryBooking.getBookingType());
		assertEquals(BookingType.REBOOKING_IN, targetBooking.getBookingType());
		assertNotNull(retryBooking.getCrossBookingId());
		assertNotNull(targetBooking.getCrossBookingId());
		assertEquals(targetBooking.getId(), retryBooking.getCrossBookingId());
		assertEquals(retryBooking.getId(), targetBooking.getCrossBookingId());
	}

	private Path testResource(String fileName) throws Exception {
		URL resource = getClass().getClassLoader().getResource(fileName);
		assertNotNull(resource, "Test XML file " + fileName + " must be available.");
		return Path.of(resource.toURI());
	}

	private Path fp3XmlExtractTestData(String fileName) {
		List<Path> candidates = List.of(
				Path.of("..", "..", "fp3xmlextract", "src", "test", "resources", "testdata", fileName),
				Path.of("..", "..", "..", "..", "fp3xmlextract", "src", "test", "resources", "testdata", fileName));
		return candidates.stream()
				.map(path -> path.toAbsolutePath().normalize())
				.filter(Files::exists)
				.findFirst()
				.orElseGet(() -> candidates.get(0).toAbsolutePath().normalize());
	}

	private BankAccount findAccount(String accountName) {
		return dbController.getAll(BankAccount.class).stream()
				.filter(account -> accountName.equals(account.getAccountName()))
				.findFirst()
				.orElseThrow();
	}

	private Booking findBookingContaining(List<Booking> bookings, String purposePart) {
		return bookings.stream()
				.filter(booking -> booking.getPurpose() != null && booking.getPurpose().contains(purposePart))
				.findFirst()
				.orElseThrow();
	}
}
