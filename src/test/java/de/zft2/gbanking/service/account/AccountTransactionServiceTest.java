package de.zft2.gbanking.service.account;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Month;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.kapott.hbci.GV.HBCIJob;
import org.kapott.hbci.GV_Result.GVRKUms.UmsLine;
import org.kapott.hbci.GV_Result.HBCIJobResult;
import org.kapott.hbci.manager.HBCIHandler;
import org.kapott.hbci.structures.Konto;
import org.kapott.hbci.structures.Saldo;
import org.kapott.hbci.structures.Value;

import de.zft2.gbanking.cache.InstituteLookupCache;
import de.zft2.gbanking.db.dao.BankAccess;
import de.zft2.gbanking.db.dao.AutoRebookingRule;
import de.zft2.gbanking.db.dao.AutoSplitRule;
import de.zft2.gbanking.db.dao.AutoSplitRule.AmountType;
import de.zft2.gbanking.db.dao.AutoSplitRule.Item;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.BankAccountIdentifier;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.BookingAdditionalDetails;
import de.zft2.gbanking.db.dao.BookingForeignCurrencyDetails;
import de.zft2.gbanking.db.dao.enu.AccountIdentifierType;
import de.zft2.gbanking.db.dao.enu.AccountState;
import de.zft2.gbanking.db.dao.enu.AccountType;
import de.zft2.gbanking.db.dao.enu.BookingType;
import de.zft2.gbanking.db.dao.enu.Currency;
import de.zft2.gbanking.db.dao.enu.InstituteStatus;
import de.zft2.gbanking.db.dao.enu.Source;
import de.zft2.gbanking.db.dao.ImportHistory;
import de.zft2.gbanking.db.dao.Institute;
import de.zft2.gbanking.db.dao.Recipient;
import de.zft2.gbanking.db.DBController;
import de.zft2.gbanking.db.DBControllerTestUtil;
import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.rebooking.DetectedRebookingPair;
import de.zft2.gbanking.rebooking.MissingRebookingCreationSummary;
import de.zft2.gbanking.rebooking.MissingRebookingRouteSummary;
import de.zft2.gbanking.rebooking.RebookingAssignmentSummary;
import de.zft2.gbanking.service.bankaccess.BankAccessService;
import de.zft2.gbanking.service.Service;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.service.importproperties.ImportPropertiesSynchronizationService;
import de.zft2.gbanking.service.booking.AutoSplitService;
import de.zft2.gbanking.service.booking.BookingSplitService;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.service.ServiceStubbingUtil;
import de.zft2.gbanking.testdata.TestDataFactory;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AccountTransactionServiceTest {

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();

	private static final List<Class<? extends Service>> SERVICES_TO_STUB = List.of(BankAccessService.class);

	private final DBController dbController = database.controller();

	@BeforeEach
	void setUp() {
		InstituteLookupCache.clear();
		ServiceStubbingUtil.initStubbedServicesInContext(SERVICES_TO_STUB);
	}

	@AfterEach
	void tearDown() {
		ServiceStubbingUtil.unloadStubbedServicesInContext(SERVICES_TO_STUB);
	}

	@AfterAll
	void cleanupInstituteLookupCache() {
		InstituteLookupCache.clear();
	}

	@Test
	void saveHbciBookingsForAccountShouldReuseExistingRecipientAndKeepNullRecipients() {
		AccountTransactionService service = new AccountTransactionService();

		BankAccount account = new BankAccount();
		account.setIban("DE12345678901234567890");
		account.setNumber("12345678");
		account.setAccountType(AccountType.CURRENT_ACCOUNT);
		account.setSource(Source.IMPORT_INITIAL);
		account.setAccountState(AccountState.ACTIVE);
		account.setCurrency("EUR");
		account = dbController.insertOrUpdate(account);

		Recipient existingRecipient = new Recipient();
		existingRecipient.setName("Max Mustermann");
		existingRecipient.setIban("DE99999999999999999999");
		existingRecipient.setBic("TESTDEFFXXX");
		existingRecipient.setBlz("50010517");
		existingRecipient.setAccountNumber("99887766");
		existingRecipient.setSource(Source.ONLINE);
		existingRecipient = dbController.insertOrUpdate(existingRecipient);

		UmsLine bookingWithRecipient = createUmsLine(createKonto("Max Mustermann", "DE99999999999999999999", "TESTDEFFXXX", "99887766", "50010517"),
				"Testbuchung 1", BigDecimal.valueOf(123.45));
		bookingWithRecipient.isStorno = true;
		UmsLine bookingWithoutRecipient = createUmsLine(null, "Testbuchung 2", BigDecimal.valueOf(67.89));

		service.saveHbciBookingsForAccount(account, List.of(bookingWithRecipient, bookingWithoutRecipient));

		List<Recipient> recipients = dbController.getAll(Recipient.class);
		assertEquals(1, recipients.size());

		List<Booking> bookings = dbController.getAllByParentFull(Booking.class, account.getId());
		assertEquals(2, bookings.size());

		Booking booking01 = bookings.stream().filter(booking -> booking.getRecipientId() > 0).findFirst().orElseThrow();
		Booking booking02 = bookings.stream().filter(booking -> booking.getRecipientId() == 0).findFirst().orElseThrow();

		assertEquals(existingRecipient.getId(), booking01.getRecipientId());
		assertEquals(existingRecipient.getIban(), booking01.getRecipient().getIban());
		assertEquals(Source.ONLINE_NEW, booking01.getSource());
		assertEquals(BookingType.CANCEL, booking01.getBookingType());
		BookingAdditionalDetails details = booking01.getAdditionalDetails();
		assertNotNull(details);
		assertEquals("INST-REF-1", details.getInstref());
		assertEquals("166", details.getGvcode());
		assertEquals("SEPA-Gutschrift", details.getText());
		assertEquals("PN123", details.getPrimanota());
		assertEquals("ADDKEY", details.getKey());
		assertEquals(Boolean.TRUE, details.getStorno());
		assertNull(booking01.getForeignCurrencyDetails());
		assertEquals(new BigDecimal("1.23"), booking01.getFee().getAmount());
		assertEquals("raw bank data", details.getRawData());
		assertEquals(Boolean.TRUE, details.getSepa());
		assertEquals(Boolean.TRUE, details.getCamt());
		assertEquals(new BigDecimal("1000.00"), details.getBankSaldo());
		assertNull(booking02.getRecipient());
	}

	@Test
	void repeatedOnlineBookingsShouldAccumulateReferencesWithoutAddingBookings() {
		AccountTransactionService service = new AccountTransactionService();
		BankAccount account = createAccount("DE12345678901234567890", "12345678");
		UmsLine first = createUmsLine(null, "Referenced payment", BigDecimal.TEN);
		UmsLine second = createUmsLine(null, "Referenced payment", BigDecimal.TEN);
		first.customerref = "first";
		second.customerref = "second";
		assertEquals(1, service.saveHbciBookingsForAccount(account, List.of(first, second)));
		UmsLine repeated = createUmsLine(null, "Referenced payment", BigDecimal.TEN);
		repeated.customerref = "third";
		assertEquals(0, service.saveHbciBookingsForAccount(account, List.of(repeated)));
		assertEquals(0, service.saveHbciBookingsForAccount(account, List.of(repeated)));
		List<Booking> stored = dbController.getAllByParentFull(Booking.class, account.getId());
		assertEquals(1, stored.size());
		assertEquals(java.util.Set.of("INST-REF-1", "first", "second", "third"),
				stored.get(0).getExternalReferences().stream().map(reference -> reference.value()).collect(java.util.stream.Collectors.toSet()));
		assertEquals("first", stored.get(0).getSepaCustomerRef());
	}

	@Test
	void ambiguousOnlineDuplicatesShouldNotReceiveReferences() {
		AccountTransactionService service = new AccountTransactionService();
		BankAccount account = createAccount("DE12345678901234567890", "12345678");
		Booking first = createBooking(account, "Ambiguous", BigDecimal.TEN, Source.IMPORT);
		Booking second = createBooking(account, "Ambiguous", BigDecimal.TEN, Source.IMPORT);
		dbController.insertAccountBookings(List.of(first, second));
		assertEquals(0, service.saveHbciBookingsForAccount(account, List.of(createUmsLine(null, "Ambiguous", BigDecimal.TEN))));
		List<Booking> stored = dbController.getAllByParentFull(Booking.class, account.getId());
		assertEquals(2, stored.size());
		assertTrue(stored.stream().allMatch(booking -> booking.getExternalReferences().isEmpty()));
	}

	@Test
	void saveHbciBookingsForAccountShouldSkipImportedRebookingWhenOnlineRemovalMatchesRecipientAmountAndPurpose() {
		AccountTransactionService service = new AccountTransactionService();
		BankAccount account = createAccount("DE12345678901234567890", "12345678");
		BankAccount crossAccount = createAccount("DE22222222222222222222", "22222222");
		Recipient recipient = dbController.insertOrUpdate(createRecipient("Max Mustermann", "DE99999999999999999999", "TESTDEFFXXX", "99887766",
				"50010517"));
		Booking importedRebooking = createBooking(account, "Identische Buchung", new BigDecimal("-42.00"), Source.IMPORT);
		importedRebooking.setBookingType(BookingType.REBOOKING_OUT);
		importedRebooking.setCrossAccountId(crossAccount.getId());
		importedRebooking.setRecipientId(recipient.getId());
		dbController.insertOrUpdate(importedRebooking);

		UmsLine onlineRemoval = createUmsLine(createKonto("Max Mustermann", "DE99999999999999999999", "TESTDEFFXXX", "99887766", "50010517"),
				"Identische Buchung", new BigDecimal("-42.00"));
		onlineRemoval.customerref = "ONLINE-CUSTOMER-REF";

		service.saveHbciBookingsForAccount(account, List.of(onlineRemoval));

		List<Booking> bookings = dbController.getAllByParentFull(Booking.class, account.getId());
		assertEquals(1, bookings.size());
		assertEquals(Source.IMPORT, bookings.get(0).getSource());
		assertEquals(BookingType.REBOOKING_OUT, bookings.get(0).getBookingType());
	}

	@Test
	void saveHbciBookingsForAccountShouldSetRecipientBankNameFromInstituteDatabase() {
		AccountTransactionService service = new AccountTransactionService();
		BankAccount account = createAccount("DE12345678901234567890", "12345678");
		insertInstitute(dbController, "50010517", "TESTDEFFXXX", "Lookup Bank");

		UmsLine onlineBooking = createUmsLine(createKonto("Max Mustermann", "DE99999999999999999999", "TESTDEFFXXX", "99887766", "50010517"),
				"Onlinebuchung mit Bankname", new BigDecimal("42.00"));

		service.saveHbciBookingsForAccount(account, List.of(onlineBooking));

		List<Recipient> recipients = dbController.getAll(Recipient.class);
		assertEquals(1, recipients.size());
		assertEquals("Lookup Bank", recipients.get(0).getBank());

		Booking booking = dbController.getAllByParentFull(Booking.class, account.getId()).get(0);
		assertEquals("Lookup Bank", booking.getRecipient().getBank());
	}

	@Test
	void saveHbciBookingsForAccountShouldSkipImportedRebookingWhenOnlineDepositMatchesRecipientAmountAndPurpose() {
		AccountTransactionService service = new AccountTransactionService();
		BankAccount account = createAccount("DE12345678901234567890", "12345678");
		BankAccount crossAccount = createAccount("DE22222222222222222222", "22222222");
		Recipient recipient = dbController.insertOrUpdate(createRecipient("Max Mustermann", "DE99999999999999999999", "TESTDEFFXXX", "99887766",
				"50010517"));
		Booking importedRebooking = createBooking(account, "Identische Gutschrift", new BigDecimal("42.00"), Source.IMPORT);
		importedRebooking.setBookingType(BookingType.REBOOKING_IN);
		importedRebooking.setCrossAccountId(crossAccount.getId());
		importedRebooking.setRecipientId(recipient.getId());
		dbController.insertOrUpdate(importedRebooking);

		UmsLine onlineDeposit = createUmsLine(createKonto("Max Mustermann", "DE99999999999999999999", "TESTDEFFXXX", "99887766", "50010517"),
				"Identische Gutschrift", new BigDecimal("42.00"));
		onlineDeposit.customerref = "ONLINE-CUSTOMER-REF";

		service.saveHbciBookingsForAccount(account, List.of(onlineDeposit));

		List<Booking> bookings = dbController.getAllByParentFull(Booking.class, account.getId());
		assertEquals(1, bookings.size());
		assertEquals(Source.IMPORT, bookings.get(0).getSource());
		assertEquals(BookingType.REBOOKING_IN, bookings.get(0).getBookingType());
	}

	@Test
	void saveHbciBookingsForAccountShouldSkipDuplicateOnlineBookingFromSameDay() {
		AccountTransactionService service = new AccountTransactionService();
		BankAccount account = createAccount("DE12345678901234567890", "12345678");
		dbController.insertOrUpdate(createBooking(account, "Doppelte Onlinebuchung\n", new BigDecimal("42.00"), Source.ONLINE));

		service.saveHbciBookingsForAccount(account, List.of(createUmsLine(null, "Doppelte Onlinebuchung", new BigDecimal("42.00"))));

		List<Booking> bookings = dbController.getAllByParentFull(Booking.class, account.getId());
		assertEquals(1, bookings.size());
		assertEquals(Source.ONLINE, bookings.get(0).getSource());
	}

	@Test
	void saveHbciBookingsForAccountShouldSkipImportedBookingWithMoneyplexPurposeVersionSuffix() {
		AccountTransactionService service = new AccountTransactionService();
		BankAccount account = createAccount("DE12345678901234567890", "12345678");
		dbController.insertOrUpdate(createBooking(account, "Dauerauftrag  V00010", new BigDecimal("42.00"), Source.IMPORT));

		service.saveHbciBookingsForAccount(account, List.of(createUmsLine(null, "Dauerauftrag", new BigDecimal("42.00"))));

		List<Booking> bookings = dbController.getAllByParentFull(Booking.class, account.getId());
		assertEquals(1, bookings.size());
		assertEquals(Source.IMPORT, bookings.get(0).getSource());
		assertEquals("Dauerauftrag  V00010", bookings.get(0).getPurpose());
	}

	@Test
	void saveHbciBookingsForAccountShouldStoreAdditionalIdenticalOnlineBookingFromSameDay() {
		AccountTransactionService service = new AccountTransactionService();
		BankAccount account = createAccount("DE12345678901234567890", "12345678");
		dbController.insertOrUpdate(createBooking(account, "Identische Tagesbuchung", new BigDecimal("42.00"), Source.ONLINE));
		UmsLine firstFetchedBooking = createUmsLine(null, "Identische Tagesbuchung", new BigDecimal("42.00"));
		UmsLine secondFetchedBooking = createUmsLine(null, "Identische Tagesbuchung", new BigDecimal("42.00"));
		firstFetchedBooking.instref = null;
		secondFetchedBooking.instref = null;

		service.saveHbciBookingsForAccount(account, List.of(firstFetchedBooking, secondFetchedBooking));

		List<Booking> bookings = dbController.getAllByParentFull(Booking.class, account.getId());
		assertEquals(2, bookings.size());
		assertEquals(1, bookings.stream().filter(booking -> booking.getSource() == Source.ONLINE_NEW).count());
	}

	@Test
	void saveHbciBookingsForAccountShouldLinkNewOnlineBookingWithExistingCounterBooking() {
		AccountTransactionService service = new AccountTransactionService();
		BankAccount account = createAccount("DE12345678901234567890", "12345678");
		BankAccount crossAccount = createAccount("DE22222222222222222222", "22222222");
		Recipient crossRecipient = dbController.insertOrUpdate(createRecipient("Max Mustermann", "DE12345678901234567890", "TESTDEFFXXX",
				"12345678", "50010517"));
		Booking existingCounterBooking = createBooking(crossAccount, "Umbuchung Tagesgeld", new BigDecimal("42.00"), Source.ONLINE);
		existingCounterBooking.setRecipientId(crossRecipient.getId());
		existingCounterBooking = dbController.insertOrUpdate(existingCounterBooking);

		UmsLine onlineRemoval = createUmsLine(createKonto("Max Mustermann", "DE22222222222222222222", "TESTDEFFXXX", "22222222", "50010517"),
				"Umbuchung Tagesgeld", new BigDecimal("-42.00"));

		service.saveHbciBookingsForAccount(account, List.of(onlineRemoval));

		List<Booking> accountBookings = dbController.getAllByParentFull(Booking.class, account.getId());
		Booking onlineBooking = accountBookings.stream().filter(booking -> booking.getSource() == Source.ONLINE_NEW).findFirst().orElseThrow();
		Booking linkedCounterBooking = dbController.getByIdFull(Booking.class, existingCounterBooking.getId());

		assertEquals(BookingType.REBOOKING_OUT, onlineBooking.getBookingType());
		assertEquals(BookingType.REBOOKING_IN, linkedCounterBooking.getBookingType());
		assertEquals(crossAccount.getId(), onlineBooking.getCrossAccountId());
		assertEquals(account.getId(), linkedCounterBooking.getCrossAccountId());
		assertNotNull(onlineBooking.getCrossBookingId());
		assertEquals(linkedCounterBooking.getId(), onlineBooking.getCrossBookingId());
		assertEquals(onlineBooking.getId(), linkedCounterBooking.getCrossBookingId());
	}

	@Test
	void saveHbciBookingsForAccountShouldIgnoreCounterBookingsOutsideRebookingSearchWindow() {
		AccountTransactionService service = new AccountTransactionService();
		LocalDate onlineDate = LocalDate.of(2026, Month.JUNE, 1);
		BankAccount account = createAccount("DE12345678901234567890", "12345678");
		BankAccount crossAccount = createAccount("DE22222222222222222222", "22222222");
		Recipient crossRecipient = dbController.insertOrUpdate(createRecipient("Max Mustermann", "DE12345678901234567890", "TESTDEFFXXX",
				"12345678", "50010517"));
		Booking existingCounterBooking = createBooking(crossAccount, "Umbuchung Tagesgeld", new BigDecimal("42.00"), Source.ONLINE);
		existingCounterBooking.setDateBooking(onlineDate.minusDays(7));
		existingCounterBooking.setDateValue(onlineDate.minusDays(7));
		existingCounterBooking.setRecipientId(crossRecipient.getId());
		existingCounterBooking = dbController.insertOrUpdate(existingCounterBooking);

		UmsLine onlineRemoval = createUmsLine(createKonto("Max Mustermann", "DE22222222222222222222", "TESTDEFFXXX", "22222222", "50010517"),
				"Umbuchung Tagesgeld", new BigDecimal("-42.00"));
		setUmsLineDate(onlineRemoval, onlineDate);

		service.saveHbciBookingsForAccount(account, List.of(onlineRemoval));

		List<Booking> accountBookings = dbController.getAllByParentFull(Booking.class, account.getId());
		Booking onlineBooking = accountBookings.stream().filter(booking -> booking.getSource() == Source.ONLINE_NEW).findFirst().orElseThrow();
		Booking unlinkedCounterBooking = dbController.getByIdFull(Booking.class, existingCounterBooking.getId());

		assertNull(onlineBooking.getCrossBookingId());
		assertNull(unlinkedCounterBooking.getCrossBookingId());
		assertEquals(BookingType.REMOVAL, onlineBooking.getBookingType());
		assertEquals(BookingType.DEPOSIT, unlinkedCounterBooking.getBookingType());
	}

	@ParameterizedTest
	@CsvSource({"false, false", "true, false", "false, true", "true, true"})
	void rebookingDetectionShouldLeaveAmbiguousCounterpartsOpen(boolean offlineFirst, boolean manual) {
		AccountTransactionService service = new AccountTransactionService();
		BankAccount first = createAccount("DE12345678901234567890", "12345678");
		BankAccount second = createAccount("DE22222222222222222222", "22222222");
		BankAccount online = offlineFirst ? second : first;
		BankAccount offline = offlineFirst ? first : second;
		BankAccess access = dbController.insertOrUpdate(TestDataFactory.createSampleBankAccess("50010517"));
		online.setBankAccessId(access.getId());
		dbController.insertOrUpdate(online);
		offline.setOfflineAccount(true);
		dbController.insertOrUpdate(offline);

		Booking original = createBooking(offline, "Einzahlung", new BigDecimal("-6420.00"), Source.ONLINE);
		Booking cancellation = createBooking(offline, "Storno der Buchung Einzahlung", new BigDecimal("6420.00"), Source.ONLINE);
		Booking repeated = createBooking(offline, "Einzahlung", new BigDecimal("-6420.00"), Source.ONLINE);
		Booking unique = createBooking(offline, "Eindeutige Umbuchung", new BigDecimal("-17.00"), Source.ONLINE);
		List<Booking> existing = offlineFirst ? List.of(repeated, cancellation, original, unique)
				: List.of(original, cancellation, repeated, unique);
		for (Booking booking : existing) {
			if (booking.getAmount().signum() < 0) {
				booking.setCrossAccountId(online.getId());
			}
			dbController.insertOrUpdate(booking);
		}

		if (manual) {
			Recipient recipient = dbController.insertOrUpdate(createRecipient("Offline", offline.getIban(), "TESTDEFFXXX",
					offline.getNumber(), "50010517"));
			for (Booking booking : List.of(
					createBooking(online, "Einzahlung", new BigDecimal("6420.00"), Source.ONLINE),
					createBooking(online, "Eindeutige Umbuchung", new BigDecimal("17.00"), Source.ONLINE))) {
				booking.setRecipientId(recipient.getId());
				dbController.insertOrUpdate(booking);
			}
			RebookingAssignmentSummary summary = service.detectRebookings(original.getDateBooking(),
					original.getDateBooking(), List.of(online));
			assertEquals(1, summary.pairCount());
			assertEquals(1, service.persistDetectedRebookingLinks(summary));
		} else {
			Konto counterpart = createKonto("Offline", offline.getIban(), "TESTDEFFXXX", offline.getNumber(), "50010517");
			UmsLine ambiguous = createUmsLine(counterpart, "Einzahlung", new BigDecimal("6420.00"));
			UmsLine unambiguous = createUmsLine(counterpart, "Eindeutige Umbuchung", new BigDecimal("17.00"));
			unambiguous.instref = "UNIQUE-REF";
			service.saveHbciBookingsForAccount(online, offlineFirst ? List.of(unambiguous, ambiguous)
					: List.of(ambiguous, unambiguous));
		}

		assertEquals(6, dbController.getAll(Booking.class).size());
		for (Booking booking : List.of(original, cancellation, repeated)) {
			Booking reloaded = dbController.getByIdFull(Booking.class, booking.getId());
			assertNull(reloaded.getCrossBookingId());
			assertEquals(booking.getCrossAccountId(), reloaded.getCrossAccountId());
		}
		List<Booking> received = dbController.getAllByParentFull(Booking.class, online.getId());
		Booking ambiguous = received.stream().filter(booking -> booking.getAmount().intValueExact() == 6420)
				.findFirst().orElseThrow();
		Booking unambiguous = received.stream().filter(booking -> booking.getAmount().intValueExact() == 17)
				.findFirst().orElseThrow();
		assertNull(ambiguous.getCrossBookingId());
		assertEquals(unique.getId(), unambiguous.getCrossBookingId());
		assertEquals(unambiguous.getId(), dbController.getByIdFull(Booking.class, unique.getId()).getCrossBookingId());
	}

	@Test
	void saveHbciBookingsForAccountShouldIgnoreStaleBookingCoreTransferState() throws Exception {
		Class<?> accountProcessorClass = Class.forName("de.zft2.core.process.AccountProcessor");
		Object originalPropsTransfer = getStaticField(accountProcessorClass, "propsTransfer");
		Object originalAccountNumbersMap = getStaticField(accountProcessorClass, "accountNumbersMap");
		try {
			Properties isolatedTransferProperties = new Properties();
			Map<String, Collection<String>> staleAccountNumbersMap = new HashMap<>();
			staleAccountNumbersMap.put("Veraltetes Tagesgeld", List.of("DE22222222222222222222", "22222222"));
			setStaticField(accountProcessorClass, "propsTransfer", isolatedTransferProperties);
			setStaticField(accountProcessorClass, "accountNumbersMap", staleAccountNumbersMap);

			AccountTransactionService service = new AccountTransactionService();
			BankAccount account = createAccount("DE12345678901234567890", "12345678");
			BankAccount crossAccount = createAccount("DE22222222222222222222", "22222222");
			Recipient crossRecipient = dbController.insertOrUpdate(createRecipient("Max Mustermann", "DE12345678901234567890", "TESTDEFFXXX",
					"12345678", "50010517"));
			Booking existingCounterBooking = createBooking(crossAccount, "Umbuchung Tagesgeld", new BigDecimal("42.00"), Source.ONLINE);
			existingCounterBooking.setRecipientId(crossRecipient.getId());
			existingCounterBooking = dbController.insertOrUpdate(existingCounterBooking);

			UmsLine onlineRemoval = createUmsLine(createKonto("Max Mustermann", "DE22222222222222222222", "TESTDEFFXXX", "22222222", "50010517"),
					"Umbuchung Tagesgeld", new BigDecimal("-42.00"));

			service.saveHbciBookingsForAccount(account, List.of(onlineRemoval));

			List<Booking> accountBookings = dbController.getAllByParentFull(Booking.class, account.getId());
			Booking onlineBooking = accountBookings.stream().filter(booking -> booking.getSource() == Source.ONLINE_NEW).findFirst().orElseThrow();
			Booking linkedCounterBooking = dbController.getByIdFull(Booking.class, existingCounterBooking.getId());

			assertEquals(BookingType.REBOOKING_OUT, onlineBooking.getBookingType());
			assertEquals(BookingType.REBOOKING_IN, linkedCounterBooking.getBookingType());
			assertEquals(linkedCounterBooking.getId(), onlineBooking.getCrossBookingId());
			assertEquals(onlineBooking.getId(), linkedCounterBooking.getCrossBookingId());
		} finally {
			setStaticField(accountProcessorClass, "propsTransfer", originalPropsTransfer);
			setStaticField(accountProcessorClass, "accountNumbersMap", originalAccountNumbersMap);
		}
	}

	@Test
	void saveHbciBookingsForAccountShouldUseConfiguredTransferPropertiesForChangedCounterpartyAccount() {
		AccountTransactionService service = new AccountTransactionService();
		BankAccount account = createAccount("DE12345678901234567890", "12345678");
		BankAccount crossAccount = createAccount("DE22222222222222222222", "22222222");
		crossAccount.setAccountName("Tagesgeld fusioniert");
		crossAccount = dbController.insertOrUpdate(crossAccount);
		dbController.replaceBankAccountIdentifiers(crossAccount.getId(), List.of(
				new BankAccountIdentifier(0, crossAccount.getId(), AccountIdentifierType.ACCOUNT_TRANSFER, "DE33333333333333333333"),
				new BankAccountIdentifier(0, crossAccount.getId(), AccountIdentifierType.ACCOUNT_TRANSFER, "33333333"),
				new BankAccountIdentifier(0, crossAccount.getId(), AccountIdentifierType.ACCOUNT_TRANSFER, "DE22222222222222222222"),
				new BankAccountIdentifier(0, crossAccount.getId(), AccountIdentifierType.ACCOUNT_TRANSFER, "22222222")));
		Recipient crossRecipient = dbController.insertOrUpdate(createRecipient("Max Mustermann", "DE12345678901234567890", "TESTDEFFXXX",
				"12345678", "50010517"));
		Booking existingCounterBooking = createBooking(crossAccount, "Umbuchung Tagesgeld", new BigDecimal("42.00"), Source.ONLINE);
		existingCounterBooking.setRecipientId(crossRecipient.getId());
		existingCounterBooking = dbController.insertOrUpdate(existingCounterBooking);

		UmsLine onlineRemoval = createUmsLine(createKonto("Max Mustermann", "DE33333333333333333333", "TESTDEFFXXX", "33333333", "50010517"),
				"Umbuchung Tagesgeld", new BigDecimal("-42.00"));

		service.saveHbciBookingsForAccount(account, List.of(onlineRemoval));

		List<Booking> accountBookings = dbController.getAllByParentFull(Booking.class, account.getId());
		Booking onlineBooking = accountBookings.stream().filter(booking -> booking.getSource() == Source.ONLINE_NEW).findFirst().orElseThrow();
		Booking linkedCounterBooking = dbController.getByIdFull(Booking.class, existingCounterBooking.getId());

		assertEquals(BookingType.REBOOKING_OUT, onlineBooking.getBookingType());
		assertEquals(BookingType.REBOOKING_IN, linkedCounterBooking.getBookingType());
		assertEquals(crossAccount.getId(), onlineBooking.getCrossAccountId());
		assertEquals(linkedCounterBooking.getId(), onlineBooking.getCrossBookingId());
		assertEquals(onlineBooking.getId(), linkedCounterBooking.getCrossBookingId());
	}

	@Test
	void detectRebookingsShouldSummarizeSelectedAccountAndPersistOnlyAfterConfirmation() {
		AccountTransactionService service = new AccountTransactionService();
		LocalDate rebookingDate = LocalDate.of(2026, Month.JUNE, 1);
		BankAccount account = createAccount("DE12345678901234567890", "12345678");
		BankAccount crossAccount = createAccount("DE22222222222222222222", "22222222");
		Recipient recipientToCrossAccount = dbController.insertOrUpdate(createRecipient("Tagesgeld", "DE22222222222222222222", "TESTDEFFXXX",
				"22222222", "50010517"));
		Recipient recipientToAccount = dbController.insertOrUpdate(createRecipient("Girokonto", "DE12345678901234567890", "TESTDEFFXXX",
				"12345678", "50010517"));

		Booking removal = createBooking(account, "Umbuchung Tagesgeld", new BigDecimal("-42.00"), Source.ONLINE);
		removal.setDateBooking(rebookingDate);
		removal.setDateValue(rebookingDate);
		removal.setRecipientId(recipientToCrossAccount.getId());
		removal = dbController.insertOrUpdate(removal);
		Booking deposit = createBooking(crossAccount, "Umbuchung Tagesgeld", new BigDecimal("42.00"), Source.ONLINE);
		deposit.setDateBooking(rebookingDate.plusDays(3));
		deposit.setDateValue(rebookingDate.plusDays(3));
		deposit.setRecipientId(recipientToAccount.getId());
		deposit = dbController.insertOrUpdate(deposit);

		RebookingAssignmentSummary summary = service.detectRebookings(rebookingDate, rebookingDate, List.of(account));

		assertEquals(1, summary.pairCount());
		assertEquals(2, summary.accountSummaries().size());
		assertEquals(1, summary.accountSummaries().stream()
				.filter(accountSummary -> accountSummary.accountId() == account.getId() && accountSummary.foundRebookings() == 1).count());
		assertEquals(1, summary.accountSummaries().stream()
				.filter(accountSummary -> accountSummary.accountId() == crossAccount.getId() && accountSummary.foundRebookings() == 1).count());
		assertNull(dbController.getByIdFull(Booking.class, removal.getId()).getCrossBookingId());
		assertNull(dbController.getByIdFull(Booking.class, deposit.getId()).getCrossBookingId());

		assertEquals(1, service.persistDetectedRebookingLinks(summary));

		Booking linkedRemoval = dbController.getByIdFull(Booking.class, removal.getId());
		Booking linkedDeposit = dbController.getByIdFull(Booking.class, deposit.getId());
		assertEquals(BookingType.REBOOKING_OUT, linkedRemoval.getBookingType());
		assertEquals(BookingType.REBOOKING_IN, linkedDeposit.getBookingType());
		assertEquals(crossAccount.getId(), linkedRemoval.getCrossAccountId());
		assertEquals(account.getId(), linkedDeposit.getCrossAccountId());
		assertEquals(linkedDeposit.getId(), linkedRemoval.getCrossBookingId());
		assertEquals(linkedRemoval.getId(), linkedDeposit.getCrossBookingId());
	}

	@Test
	void detectRebookingsShouldLinkMissingRecipientOnOfflineAccount() {
		AccountTransactionService service = new AccountTransactionService();
		LocalDate rebookingDate = LocalDate.of(2026, Month.JUNE, 1);
		BankAccess fintsAccess = dbController.insertOrUpdate(TestDataFactory.createSampleBankAccess("50010517"));
		BankAccount fintsAccount = createAccount("DE12345678901234567890", "12345678");
		fintsAccount.setBankAccessId(fintsAccess.getId());
		fintsAccount = dbController.insertOrUpdate(fintsAccount);
		BankAccount offlineAccount = createAccount("DE22222222222222222222", "22222222");
		offlineAccount.setOfflineAccount(true);
		offlineAccount = dbController.insertOrUpdate(offlineAccount);
		Recipient recipientToOfflineAccount = dbController.insertOrUpdate(createRecipient("Tagesgeld",
				"DE22222222222222222222", "TESTDEFFXXX", "22222222", "50010517"));

		Booking withdrawal = createBooking(fintsAccount, "Umbuchung Tagesgeld", new BigDecimal("-42.00"), Source.ONLINE);
		withdrawal.setDateBooking(rebookingDate);
		withdrawal.setDateValue(rebookingDate);
		withdrawal.setRecipientId(recipientToOfflineAccount.getId());
		withdrawal = dbController.insertOrUpdate(withdrawal);
		Booking deposit = createBooking(offlineAccount, "Umbuchung Tagesgeld", new BigDecimal("42.00"), Source.ONLINE);
		deposit.setDateBooking(rebookingDate.plusDays(1));
		deposit.setDateValue(rebookingDate.plusDays(1));
		deposit = dbController.insertOrUpdate(deposit);

		RebookingAssignmentSummary summary = service.detectRebookings(rebookingDate, rebookingDate, List.of(fintsAccount));

		assertEquals(1, summary.pairCount());
		assertEquals(1, service.persistDetectedRebookingLinks(summary));

		Booking linkedWithdrawal = dbController.getByIdFull(Booking.class, withdrawal.getId());
		Booking linkedDeposit = dbController.getByIdFull(Booking.class, deposit.getId());
		assertEquals(BookingType.REBOOKING_OUT, linkedWithdrawal.getBookingType());
		assertEquals(BookingType.REBOOKING_IN, linkedDeposit.getBookingType());
		assertEquals(offlineAccount.getId(), linkedWithdrawal.getCrossAccountId());
		assertEquals(fintsAccount.getId(), linkedDeposit.getCrossAccountId());
		assertEquals(linkedDeposit.getId(), linkedWithdrawal.getCrossBookingId());
		assertEquals(linkedWithdrawal.getId(), linkedDeposit.getCrossBookingId());
	}

	@Test
	void adjustRebookingsShouldSkipForeignCurrencyBookings() {
		AccountTransactionService service = new AccountTransactionService();
		BankAccount account = createAccount("DE12345678901234567890", "12345678");
		BankAccount crossAccount = createAccount("DE22222222222222222222", "22222222");
		LocalDate rebookingDate = LocalDate.of(2026, Month.JUNE, 1);
		Booking removal = createBooking(account, "Umbuchung Tagesgeld", new BigDecimal("-42.00"), Source.ONLINE_NEW);
		removal.setDateBooking(rebookingDate);
		removal.setDateValue(rebookingDate);
		BookingForeignCurrencyDetails foreign = new BookingForeignCurrencyDetails();
		foreign.setForeignAmount(new BigDecimal("-50.00"));
		foreign.setForeignCurrency(Currency.USD);
		foreign.setExchangeRateToBaseCurrency(new BigDecimal("0.84"));
		removal.setForeignCurrencyDetails(foreign);
		removal = dbController.insertOrUpdate(removal);
		Booking deposit = createBooking(crossAccount, "Umbuchung Tagesgeld", new BigDecimal("42.00"), Source.ONLINE);
		deposit.setDateBooking(rebookingDate);
		deposit.setDateValue(rebookingDate);
		deposit = dbController.insertOrUpdate(deposit);

		assertEquals(0, service.adjustRebookings(account));
		assertNull(dbController.getByIdFull(Booking.class, removal.getId()).getCrossBookingId());
		assertNull(dbController.getByIdFull(Booking.class, deposit.getId()).getCrossBookingId());
	}

	@Test
	void detectMissingRebookingsShouldCreateManualNewCounterBookingAfterConfirmation() {
		AccountTransactionService service = new AccountTransactionService();
		LocalDate rebookingDate = LocalDate.of(2026, Month.JUNE, 1);
		BankAccount account = createAccount("DE12345678901234567890", "12345678");
		BankAccount targetAccount = createAccount("DE22222222222222222222", "22222222");
		Recipient recipientToTargetAccount = dbController.insertOrUpdate(createRecipient("Tagesgeld", "DE22222222222222222222", "TESTDEFFXXX",
				"22222222", "50010517"));

		Booking missingCounterSource = createBooking(account, "Umbuchung Tagesgeld", new BigDecimal("-42.00"), Source.ONLINE);
		missingCounterSource.setDateBooking(rebookingDate);
		missingCounterSource.setDateValue(rebookingDate);
		missingCounterSource.setRecipientId(recipientToTargetAccount.getId());
		missingCounterSource = dbController.insertOrUpdate(missingCounterSource);

		MissingRebookingCreationSummary summary = service.detectMissingRebookings(rebookingDate, rebookingDate, List.of(account));

		assertEquals(1, summary.candidateCount());
		assertEquals(1, summary.routeSummaries().size());
		MissingRebookingRouteSummary routeSummary = summary.routeSummaries().get(0);
		assertEquals(account.getId(), routeSummary.sourceAccountId());
		assertEquals(targetAccount.getId(), routeSummary.targetAccountId());
		assertEquals(1, routeSummary.missingRebookings());
		assertNull(dbController.getByIdFull(Booking.class, missingCounterSource.getId()).getCrossBookingId());
		assertEquals(0, dbController.getAllByParentFull(Booking.class, targetAccount.getId()).size());

		assertEquals(1, service.createMissingRebookings(summary));

		Booking linkedSource = dbController.getByIdFull(Booking.class, missingCounterSource.getId());
		List<Booking> targetBookings = dbController.getAllByParentFull(Booking.class, targetAccount.getId());
		assertEquals(1, targetBookings.size());
		Booking createdCounterBooking = targetBookings.get(0);
		assertEquals(Source.MANUELL_NEW, createdCounterBooking.getSource());
		assertEquals(new BigDecimal("42.00"), createdCounterBooking.getAmount());
		assertEquals(BookingType.REBOOKING_IN, createdCounterBooking.getBookingType());
		assertEquals(BookingType.REBOOKING_OUT, linkedSource.getBookingType());
		assertEquals(targetAccount.getId(), linkedSource.getCrossAccountId());
		assertEquals(account.getId(), createdCounterBooking.getCrossAccountId());
		assertEquals(createdCounterBooking.getId(), linkedSource.getCrossBookingId());
		assertEquals(linkedSource.getId(), createdCounterBooking.getCrossBookingId());
		assertEquals(account.getIban(), createdCounterBooking.getRecipient().getIban());
	}

	@ParameterizedTest
	@ValueSource(strings = {"rule", "split", "invalid"})
	void splitProtectionRejectsStaleCreationAndAssignmentPreviewsAndReportsSeparateCounts(String protection) {
		AccountTransactionService service = new AccountTransactionService();
		BankAccount source = createAccount("DE12345678901234567890", "Source");
		BankAccount target = createAccount("DE22222222222222222222", "Target");
		target.setOfflineAccount(true);
		dbController.insertOrUpdate(target);
		Booking parent = createBooking(source, "Loan payment", new BigDecimal("-42.00"), Source.ONLINE);
		parent.setCrossAccountId(target.getId());
		parent.setBookingType(BookingType.REBOOKING_OUT);
		dbController.insertOrUpdate(parent);
		Booking previewSource = dbController.getByIdFull(Booking.class, parent.getId());
		MissingRebookingCreationSummary stale = new MissingRebookingCreationSummary(
				List.of(new de.zft2.gbanking.rebooking.MissingRebookingCandidate(previewSource, source, target)), List.of());
		AutoSplitRule rule = new AutoSplitRule();
		rule.getBookingRule().setBankAccountList(List.of(source));
		rule.setItems(List.of(new Item(AmountType.FIXED, new BigDecimal("invalid".equals(protection) ? "50" : "10"),
				null, null, null, target.getId()), new Item(AmountType.REMAINDER, null, null, null, null)));
		AutoSplitService splits = new AutoSplitService();
		splits.saveRule(rule);
		if ("split".equals(protection)) {
			assertEquals(1, splits.apply(parent.getDateBooking(), parent.getDateBooking(), List.of(source)).splitBookings());
			dbController.delete(rule, null);
		} else if ("invalid".equals(protection)) {
			assertEquals(List.of(parent.getId()), splits.apply(parent.getDateBooking(), parent.getDateBooking(), List.of(source)).failedSplits());
		}
		GBankingException failure = assertThrows(GBankingException.class, () -> service.createMissingRebookings(stale));
		MissingRebookingCreationSummary protectedSummary = service.detectMissingRebookings(parent.getDateBooking(),
				parent.getDateBooking(), List.of(source));
		assertEquals(0, protectedSummary.candidateCount());
		assertEquals("split".equals(protection) ? 1 : 0, protectedSummary.splitBookingCount());
		assertEquals("split".equals(protection) ? 0 : 1, protectedSummary.pendingSplitBookingCount());
		assertEquals(protectedSummary.splitProtectionText(), failure.getMessage());
		assertEquals(0, service.detectRebookings(parent.getDateBooking(), parent.getDateBooking(), List.of(source)).pairCount());
		Booking deposit = dbController.insertOrUpdate(createBooking(target, "Existing full payment", new BigDecimal("42.00"), Source.ONLINE));
		RebookingAssignmentSummary stalePair = new RebookingAssignmentSummary(List.of(new DetectedRebookingPair(previewSource, deposit)), List.of());
		assertThrows(GBankingException.class, () -> service.persistDetectedRebookingLinks(stalePair));
		assertNull(dbController.getById(Booking.class, parent.getId()).getCrossBookingId());
		assertNull(dbController.getById(Booking.class, deposit.getId()).getCrossBookingId());
		assertEquals("split".equals(protection) ? 2 : 1, dbController.getAllByParentFull(Booking.class, target.getId()).size());
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void splitProtectionCountsSeparateExistingSplitsFromPendingRulesWithinTheSelectedScope(boolean manual) {
		BankAccount source = createAccount("DE12345678901234567890", "Source");
		BankAccount other = createAccount("DE22222222222222222222", "Other");
		AutoSplitRule rule = new AutoSplitRule();
		rule.getBookingRule().setBankAccountList(List.of(source, other));
		rule.setItems(List.of(new Item(AmountType.FIXED, BigDecimal.TEN, null, null, null),
				new Item(AmountType.REMAINDER, null, null, null, null)));
		AutoSplitService splits = new AutoSplitService();
		splits.saveRule(rule);
		Booking parent = dbController.insertOrUpdate(createBooking(source, "Already split", new BigDecimal("-42"), Source.ONLINE));
		if (manual) {
			new BookingSplitService().saveSplitBookings(parent, List.of(
					createBooking(source, "Part", new BigDecimal("-10"), Source.MANUELL_NEW),
					createBooking(source, "Rest", new BigDecimal("-32"), Source.MANUELL_NEW)), Map.of());
		} else {
			assertEquals(1, splits.apply(parent.getDateBooking(), parent.getDateBooking(), List.of(source)).splitBookings());
		}
		dbController.insertOrUpdate(createBooking(source, "Pending split", new BigDecimal("-42"), Source.ONLINE));
		dbController.insertOrUpdate(createBooking(other, "Outside selected account", new BigDecimal("-42"), Source.ONLINE));
		Booking outside = createBooking(source, "Outside selected date", new BigDecimal("-42"), Source.ONLINE);
		outside.setDateBooking(parent.getDateBooking().minusDays(1));
		outside.setDateValue(parent.getDateValue().minusDays(1));
		dbController.insertOrUpdate(outside);

		MissingRebookingCreationSummary summary = new AccountTransactionService().detectMissingRebookings(
				parent.getDateBooking(), parent.getDateBooking(), List.of(source));

		assertEquals(0, summary.candidateCount());
		assertEquals(1, summary.splitBookingCount());
		assertEquals(1, summary.pendingSplitBookingCount());
	}

	@Test
	void persistDetectedRebookingLinksShouldSkipSameAccountPairWithoutCancellation() {
		AccountTransactionService service = new AccountTransactionService();
		BankAccount account = createAccount("DE12345678901234567890", "12345678");
		Booking removal = dbController.insertOrUpdate(createBooking(account, "Selbstreferenz", new BigDecimal("-42.00"), Source.ONLINE));
		Booking deposit = dbController.insertOrUpdate(createBooking(account, "Selbstreferenz", new BigDecimal("42.00"), Source.ONLINE));
		RebookingAssignmentSummary summary = new RebookingAssignmentSummary(List.of(new DetectedRebookingPair(removal, deposit)), List.of());

		assertEquals(0, service.persistDetectedRebookingLinks(summary));

		Booking reloadedRemoval = dbController.getByIdFull(Booking.class, removal.getId());
		Booking reloadedDeposit = dbController.getByIdFull(Booking.class, deposit.getId());
		assertNull(reloadedRemoval.getCrossBookingId());
		assertNull(reloadedDeposit.getCrossBookingId());
		assertEquals(BookingType.REMOVAL, reloadedRemoval.getBookingType());
		assertEquals(BookingType.DEPOSIT, reloadedDeposit.getBookingType());
	}

	@Test
	void persistDetectedRebookingLinksShouldAllowSameAccountCancellationPair() {
		AccountTransactionService service = new AccountTransactionService();
		BankAccount account = createAccount("DE12345678901234567890", "12345678");
		Booking cancellation = createBooking(account, "Storno", new BigDecimal("-42.00"), Source.ONLINE);
		cancellation.setBookingType(BookingType.CANCEL);
		cancellation = dbController.insertOrUpdate(cancellation);
		Booking counterCancellation = createBooking(account, "Storno", new BigDecimal("42.00"), Source.ONLINE);
		counterCancellation.setBookingType(BookingType.CANCEL);
		counterCancellation = dbController.insertOrUpdate(counterCancellation);
		RebookingAssignmentSummary summary = new RebookingAssignmentSummary(List.of(new DetectedRebookingPair(cancellation, counterCancellation)),
				List.of());

		assertEquals(1, service.persistDetectedRebookingLinks(summary));

		Booking reloadedCancellation = dbController.getByIdFull(Booking.class, cancellation.getId());
		Booking reloadedCounterCancellation = dbController.getByIdFull(Booking.class, counterCancellation.getId());
		assertEquals(counterCancellation.getId(), reloadedCancellation.getCrossBookingId());
		assertEquals(cancellation.getId(), reloadedCounterCancellation.getCrossBookingId());
		assertEquals(account.getId(), reloadedCancellation.getCrossAccountId());
		assertEquals(account.getId(), reloadedCounterCancellation.getCrossAccountId());
		assertEquals(BookingType.CANCEL, reloadedCancellation.getBookingType());
		assertEquals(BookingType.CANCEL, reloadedCounterCancellation.getBookingType());
	}

	@Test
	void releaseRebookingLinksShouldClearOnlyCrossBookingIdsForSelectedBookingAndCounterBooking() {
		AccountTransactionService service = new AccountTransactionService();
		BankAccount account = createAccount("DE12345678901234567890", "12345678");
		BankAccount crossAccount = createAccount("DE22222222222222222222", "22222222");
		Booking removal = dbController.insertOrUpdate(createBooking(account, "Umbuchung Tagesgeld", new BigDecimal("-42.00"), Source.ONLINE));
		Booking deposit = dbController.insertOrUpdate(createBooking(crossAccount, "Umbuchung Tagesgeld", new BigDecimal("42.00"), Source.ONLINE));
		removal.setBookingType(BookingType.REBOOKING_OUT);
		removal.setCrossAccountId(crossAccount.getId());
		removal.setCrossBookingId(deposit.getId());
		deposit.setBookingType(BookingType.REBOOKING_IN);
		deposit.setCrossAccountId(account.getId());
		deposit.setCrossBookingId(removal.getId());
		dbController.insertOrUpdate(removal);
		dbController.insertOrUpdate(deposit);

		assertEquals(2, service.releaseRebookingLinks(List.of(removal)));

		Booking releasedRemoval = dbController.getByIdFull(Booking.class, removal.getId());
		Booking releasedDeposit = dbController.getByIdFull(Booking.class, deposit.getId());
		assertNull(releasedRemoval.getCrossBookingId());
		assertNull(releasedDeposit.getCrossBookingId());
		assertEquals(crossAccount.getId(), releasedRemoval.getCrossAccountId());
		assertEquals(account.getId(), releasedDeposit.getCrossAccountId());
		assertEquals(BookingType.REBOOKING_OUT, releasedRemoval.getBookingType());
		assertEquals(BookingType.REBOOKING_IN, releasedDeposit.getBookingType());
		assertEquals(new BigDecimal("-42.00"), releasedRemoval.getAmount());
		assertEquals(new BigDecimal("42.00"), releasedDeposit.getAmount());
	}

	@Test
	void createAndAddHbciJobShouldApplySupportedParamTypesAndQueueJob() throws Exception {
		BankAccessService hbciSupport = ServiceRegistry.getService(BankAccessService.class);
		AccountTransactionService service = new AccountTransactionService();
		HBCIHandler handle = mock(HBCIHandler.class);
		@SuppressWarnings("unchecked")
		HBCIJob<HBCIJobResult> job = mock(HBCIJob.class);

		when(hbciSupport.newHbciJob(handle, "TestJob")).thenReturn(job);

		Konto konto = createKonto("Name", "DE123", "BICCODE", "4711", "50010517");
		LocalDate startDate = LocalDate.of(2026, Month.JULY, 1);

		HBCIJob<?> createdJob = (HBCIJob<?>) invokePrivate(service, "createAndAddHbciJob",
				new Class<?>[] { HBCIHandler.class, String.class, Map.class },
				handle, "TestJob", Map.of("text", "value", "date", startDate, "count", Integer.valueOf(3), "konto", konto));

		assertEquals(job, createdJob);
		verify(job).setParam("text", "value");
		verify(job).setParam("date", Date.from(startDate.atStartOfDay(ZoneId.systemDefault()).toInstant()));
		verify(job).setParam("count", 3);
		verify(job).setParam("konto", konto);
		verify(job).addToQueue();
	}

	private BankAccount createAccount(String iban, String number) {
		BankAccount account = TestDataFactory.createImportedAccount(iban, number);
		return dbController.insertOrUpdate(account);
	}

	@Test
	void emptySuccessfulRetrievalShouldPersistTimestampAcrossFailuresAndDatabaseReopening() {
		AccountTransactionService service = new AccountTransactionService();
		BankAccount account = createAccount("DE12345678901234567890", "Source");
		assertNull(AccountTransactionService.getLastSuccessfulRetrievalAt());
		LocalDateTime before = LocalDateTime.now();
		AccountTransactionRetrievalResult result = service.persistExternalAccountData(account, null, List.of());
		assertTrue(result.successful());
		assertEquals(0, result.newBookingCount());
		LocalDateTime retrievedAt = AccountTransactionService.getLastSuccessfulRetrievalAt();
		assertNotNull(retrievedAt);
		assertTrue(!retrievedAt.isBefore(before) && !retrievedAt.isAfter(LocalDateTime.now()));
		for (AccountTransactionRetrievalResult failed : List.of(AccountTransactionRetrievalResult.failure(),
				AccountTransactionRetrievalResult.wrongPinFailure(), AccountTransactionRetrievalResult.cancelled("Cancelled"))) {
			service.persistExternalRetrievalStatus(account, failed);
			assertEquals(retrievedAt, AccountTransactionService.getLastSuccessfulRetrievalAt());
		}
		DBControllerTestUtil.closeAndNullifyConnection();
		database.controller();
		assertEquals(retrievedAt, AccountTransactionService.getLastSuccessfulRetrievalAt());
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void rolledBackRetrievalShouldNotReplaceLastSuccessfulTimestamp(boolean hasPreviousRetrieval) {
		AccountTransactionService service = new AccountTransactionService();
		BankAccount account = createAccount("DE12345678901234567890", "Source");
		if (hasPreviousRetrieval) {
			service.persistExternalAccountData(account, null, List.of());
		}
		LocalDateTime previous = AccountTransactionService.getLastSuccessfulRetrievalAt();
		assertThrows(GBankingException.class, () -> dbController.executeInTransaction(() -> {
			service.persistExternalAccountData(account, null, List.of());
			assertNotNull(AccountTransactionService.getLastSuccessfulRetrievalAt());
			throw new GBankingException("Rollback after retrieval");
		}));
		assertEquals(previous, AccountTransactionService.getLastSuccessfulRetrievalAt());
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void retrievedCancellationShouldMarkOldestOriginalBeforeTransferAndSplitRules(boolean split) {
		ServiceRegistry.getService(ImportPropertiesSynchronizationService.class).initializeAndSynchronize();
		BankAccount account = createAccount("DE12345678901234567890", "Source");
		Booking original = dbController.insertOrUpdate(createBooking(account, "Payment", new BigDecimal("-42"), Source.MANUELL));
		Booking retry = dbController.insertOrUpdate(createBooking(account, "Payment", new BigDecimal("-42"), Source.MANUELL));
		BankAccount target = createAccount("DE22222222222222222222", "Target");
		target.setOfflineAccount(true);
		dbController.insertOrUpdate(target);
		AutoRebookingRule transfer = new AutoRebookingRule();
		transfer.setTargetAccountId(target.getId());
		transfer.getBookingRule().setFilterPurposes(List.of("Retoure"));
		if (split) {
			AutoSplitRule rule = new AutoSplitRule();
			rule.setBookingRule(transfer.getBookingRule());
			rule.setItems(List.of(new Item(AmountType.REMAINDER, null, null, null, null)));
			dbController.insertOrUpdate(rule);
		} else {
			dbController.insertOrUpdate(transfer);
		}
		Booking incoming = createBooking(account,
				"Retoure SEPA Ueberweisung vom 09.04.2026 Rueckgabegrund: Test RETURN, Payment IBAN: DE11 RETOUREN",
				new BigDecimal("42"), Source.ONLINE);
		var result = new AccountTransactionService().persistExternalAccountData(account, null, List.of(incoming));
		assertEquals(1, result.newBookingCount());
		assertEquals(BookingType.CANCEL, dbController.getById(Booking.class, original.getId()).getBookingType());
		assertEquals(BookingType.CANCEL, dbController.getById(Booking.class, incoming.getId()).getBookingType());
		assertEquals(BookingType.REMOVAL, dbController.getById(Booking.class, retry.getId()).getBookingType());
		assertEquals(3, dbController.getAll(Booking.class).size());
		assertEquals(0, result.autoRebookingResult().created() + result.autoRebookingResult().splitBookings());
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void newlyRetrievedBookingsShouldApplyRulesWithoutCountingCounterpartsOrReapplyingDuplicates(boolean split) {
		BankAccount source = createAccount("DE12345678901234567890", "Source");
		BankAccount target = createAccount("DE22222222222222222222", "Target");
		target.setOfflineAccount(true);
		dbController.insertOrUpdate(target);
		AutoRebookingRule rule = new AutoRebookingRule();
		rule.setTargetAccountId(target.getId());
		rule.getBookingRule().setBankAccountList(List.of(source));
		rule.getBookingRule().setFilterPurposes(List.of("Savings"));
		if (split) {
			AutoSplitRule splitRule = new AutoSplitRule();
			splitRule.setBookingRule(rule.getBookingRule());
			splitRule.setItems(List.of(new Item(AmountType.FIXED, new BigDecimal("10"), null, null, null, target.getId()),
					new Item(AmountType.REMAINDER, null, null, null, null)));
			dbController.insertOrUpdate(splitRule);
		} else {
			dbController.insertOrUpdate(rule);
		}
		AccountTransactionService service = new AccountTransactionService();
		Booking incoming = createBooking(source, "Savings", new BigDecimal("-42"), Source.ONLINE);
		if (split) {
			incoming.setCrossAccountId(target.getId());
			incoming.setBookingType(BookingType.REBOOKING_OUT);
		}
		AccountTransactionRetrievalResult result = service.persistExternalAccountData(source, null, List.of(incoming));
		assertEquals(1, result.newBookingCount());
		assertEquals(1, split ? result.autoRebookingResult().splitBookings() : result.autoRebookingResult().created());
		assertEquals(2, dbController.getAll(Booking.class).size());
		if (split) {
			assertEquals(2, dbController.getSplitBookings(incoming.getId()).size());
			assertNull(dbController.getById(Booking.class, incoming.getId()).getCrossBookingId());
			assertEquals(new BigDecimal("10.00"), dbController.getAllByParentFull(Booking.class, target.getId()).get(0).getAmount());
		}
		Booking duplicate = createBooking(source, "Savings", new BigDecimal("-42"), Source.ONLINE);
		result = service.persistExternalAccountData(source, null, List.of(duplicate));
		assertEquals(0, result.newBookingCount());
		assertEquals(0, result.autoRebookingResult().created());
		assertEquals(0, result.autoRebookingResult().splitBookings());
		assertEquals(2, dbController.getAll(Booking.class).size());
	}

	@ParameterizedTest
	@ValueSource(ints = { 1, 2 })
	void enablebankingCoreMatchingShouldPreserveImportedDetailsAndAdditionalPayments(int importedCount) {
		BankAccount account = createAccount("DE12345678901234567890", "Source");
		String core = "Einzahlung 01 BankNorwegian Spar32";
		String purpose = core + " SecureGo plus IBAN: NO1234567816618 BIC: NORWNOK1XXX";
		Recipient recipient = dbController.insertOrUpdate(createRecipient("Max", "NO1234567816618", "NORWNOK1XXX", null, null));
		for (int index = 0; index < importedCount; index++) {
			Booking imported = createBooking(account, purpose, BigDecimal.TEN, Source.IMPORT);
			imported.setRecipientId(recipient.getId());
			dbController.insertOrUpdate(imported);
		}
		List<Booking> incoming = List.of(
				createBooking(account, core + "\nVon Max", BigDecimal.TEN, Source.ONLINE_NEW),
				createBooking(account, core + "\nVon Maria", BigDecimal.TEN, Source.ONLINE_NEW));
		for (Booking booking : incoming) {
			booking.setRecipient(createRecipient(null, recipient.getIban(), null, null, null));
			BookingAdditionalDetails details = new BookingAdditionalDetails();
			details.setInstref("ENABLEBANKING:" + booking.getPurpose());
			booking.setAdditionalDetails(details);
			booking.addExternalReference("ENABLEBANKING", "ENTRY_REFERENCE", booking.getPurpose());
		}
		AccountTransactionService service = new AccountTransactionService();
		assertEquals(2 - importedCount, service.persistExternalAccountData(account, null, incoming).newBookingCount());
		assertEquals(0, service.persistExternalAccountData(account, null, List.of(incoming.get(1), incoming.get(0))).newBookingCount());
		List<Booking> stored = dbController.getAllByParentFull(Booking.class, account.getId());
		assertEquals(2, stored.size());
		Booking imported = stored.stream().filter(booking -> booking.getSource() == Source.IMPORT).findFirst().orElseThrow();
		assertEquals(purpose, imported.getPurpose());
		assertEquals(recipient.getId(), imported.getRecipientId());
		assertEquals("NORWNOK1XXX", imported.getRecipient().getBic());
	}

	private static Booking createBooking(BankAccount account, String purpose, BigDecimal amount, Source source) {
		Booking booking = new Booking();
		booking.setAccountId(account.getId());
		booking.setDateBooking(LocalDate.now(ZoneId.systemDefault()));
		booking.setDateValue(LocalDate.now(ZoneId.systemDefault()));
		booking.setPurpose(purpose);
		booking.setAmount(amount);
		booking.setBookingType(amount.signum() < 0 ? BookingType.REMOVAL : BookingType.DEPOSIT);
		booking.setSource(source);
		booking.setUpdatedAt(LocalDate.now(ZoneId.systemDefault()));
		return booking;
	}

	private static Recipient createRecipient(String name, String iban, String bic, String number, String blz) {
		Recipient recipient = new Recipient();
		recipient.setName(name);
		recipient.setIban(iban);
		recipient.setBic(bic);
		recipient.setAccountNumber(number);
		recipient.setBlz(blz);
		recipient.setSource(Source.IMPORT);
		return recipient;
	}

	private static void insertInstitute(DBController dbController, String blz, String bic, String bankName) {
		int importHistoryId = dbController.insertOrUpdate(new ImportHistory("online-recipient-bank-lookup.csv")).getId();
		Institute institute = new Institute();
		institute.setBlz(blz);
		institute.setBic(bic);
		institute.setBankName(bankName);
		institute.setImportNumber(1);
		institute.setLastChanged(LocalDate.of(2026, Month.APRIL, 10));
		institute.setImportFile(importHistoryId);
		institute.setStateType(InstituteStatus.ACTIVE);
		dbController.insertOrUpdate(institute);
		InstituteLookupCache.clear();
	}

	private static UmsLine createUmsLine(Konto other, String usageLine, BigDecimal amount) {
		UmsLine umsLine = new UmsLine();
		umsLine.bdate = new Date();
		umsLine.valuta = new Date();
		umsLine.usage = List.of(usageLine);
		Value value = new Value();
		value.setCurr("EUR");
		value.setValue(amount);
		umsLine.value = value;
		umsLine.other = other;
		umsLine.instref = "INST-REF-1";
		umsLine.gvcode = "166";
		umsLine.text = "SEPA-Gutschrift";
		umsLine.primanota = "PN123";
		umsLine.addkey = "ADDKEY";
		umsLine.isStorno = false;
		umsLine.orig_value = new Value(new BigDecimal("123.45"), "EUR");
		umsLine.charge_value = new Value(new BigDecimal("1.23"), "EUR");
		umsLine.additional = "raw bank data";
		umsLine.isSepa = true;
		umsLine.isCamt = true;
		umsLine.saldo = new Saldo();
		umsLine.saldo.value = new Value(new BigDecimal("1000.00"), "EUR");
		return umsLine;
	}

	private static void setUmsLineDate(UmsLine umsLine, LocalDate date) {
		Date utilDate = Date.from(date.atStartOfDay(ZoneId.systemDefault()).toInstant());
		umsLine.bdate = utilDate;
		umsLine.valuta = utilDate;
	}

	private static Konto createKonto(String name, String iban, String bic, String number, String blz) {
		Konto konto = new Konto();
		konto.name = name;
		konto.iban = iban;
		konto.bic = bic;
		konto.number = number;
		konto.blz = blz;
		return konto;
	}

	private static Object invokePrivate(Object target, String methodName, Class<?>[] parameterTypes, Object... args) throws Exception {
		Method method = target.getClass().getDeclaredMethod(methodName, parameterTypes);
		method.setAccessible(true);
		return method.invoke(target, args);
	}

	private static Object getStaticField(Class<?> type, String fieldName) throws Exception {
		Field field = type.getDeclaredField(fieldName);
		field.setAccessible(true);
		return field.get(null);
	}

	private static void setStaticField(Class<?> type, String fieldName, Object value) throws Exception {
		Field field = type.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(null, value);
	}

}
