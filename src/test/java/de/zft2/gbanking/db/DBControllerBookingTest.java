package de.zft2.gbanking.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.Month;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import de.zft2.gbanking.concurrent.CancellationSupport;
import de.zft2.gbanking.db.dao.AutoRebookingRule;
import de.zft2.gbanking.db.dao.AutoSplitRule;
import de.zft2.gbanking.db.dao.BankAccess;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.BookingAdditionalDetails;
import de.zft2.gbanking.db.dao.BookingCreditCardDetails;
import de.zft2.gbanking.db.dao.BookingFee;
import de.zft2.gbanking.db.dao.BookingExternalReference;
import de.zft2.gbanking.db.dao.BookingForeignCurrencyDetails;
import de.zft2.gbanking.db.dao.BookingNoteDetails;
import de.zft2.gbanking.db.dao.BookingSepaDetails;
import de.zft2.gbanking.db.dao.Category;
import de.zft2.gbanking.db.dao.Recipient;
import de.zft2.gbanking.db.dao.enu.AccountState;
import de.zft2.gbanking.db.dao.enu.AccountType;
import de.zft2.gbanking.db.dao.enu.BookingType;
import de.zft2.gbanking.db.dao.enu.Currency;
import de.zft2.gbanking.db.dao.enu.SepaType;
import de.zft2.gbanking.db.dao.enu.Source;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.testdata.TestDataFactory;

class DBControllerBookingTest extends DBControllerIntegrationBaseTest {

	private static final String ADDITIONAL_SOURCE_TABLE = "bookingAdditionalSource";

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void externalReferencesShouldAccumulateWithoutChangingBookingIdentity(boolean batch) throws Exception {
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		BankAccount otherAccount = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		Booking booking = TestDataFactory.createSampleBooking(account.getId());
		booking.setSource(Source.MANUELL);
		booking.addExternalReference("FINTS", "INSTITUTE_REFERENCE", " AbC ");
		booking.addExternalReference("FINTS", "INSTITUTE_REFERENCE", " AbC ");
		booking.addExternalReference("FINTS", "INSTITUTE_REFERENCE", " abc ");
		booking.addExternalReference("FINTS", "END_TO_END_ID", "AbC");
		booking.addExternalReference("FINTS", "CUSTOMER_REFERENCE", " nonref ");
		Booking sameAccount = TestDataFactory.createSampleBooking(account.getId());
		sameAccount.addExternalReferences(booking.getExternalReferences());
		Booking other = TestDataFactory.createSampleBooking(otherAccount.getId());
		other.addExternalReferences(booking.getExternalReferences());
		if (batch) {
			db.insertAccountBookings(List.of(booking, sameAccount, other));
		} else {
			List.of(booking, sameAccount, other).forEach(item -> db.insertOrUpdate(item));
		}
		Set<BookingExternalReference> original = booking.getExternalReferences();
		assertEquals(3, original.size());
		assertTrue(new Booking(booking).getExternalReferences().isEmpty());
		assertEquals(original, db.getById(Booking.class, booking.getId()).getExternalReferences());
		assertTrue(db.getAllFull(Booking.class).stream().allMatch(item -> original.equals(item.getExternalReferences())));
		assertTrue(db.getBookingsByAccountIds(List.of(account.getId(), otherAccount.getId())).stream()
				.allMatch(item -> original.equals(item.getExternalReferences())));

		Booking editWithoutReferences = new Booking(booking);
		editWithoutReferences.setId(booking.getId());
		editWithoutReferences.setSource(Source.MANUELL);
		editWithoutReferences.setPurpose("Edited");
		db.insertOrUpdate(editWithoutReferences);
		assertEquals(original, db.getByIdFull(Booking.class, booking.getId()).getExternalReferences());
		booking.addExternalReference("PAYPAL", "TRANSACTION_ID", "original-id");
		db.appendBookingExternalReferences(List.of(booking));
		db.appendBookingExternalReferences(List.of(booking));
		assertEquals("Edited", db.getByIdFull(Booking.class, booking.getId()).getPurpose());
		assertEquals(4, countBookingDetailRows("bookingExternalReference", booking.getId()));
		assertEquals(3, countBookingDetailRows("bookingExternalReference", other.getId()));
		assertTrue(db.delete(booking, null));
		assertEquals(0, countBookingDetailRows("bookingExternalReference", booking.getId()));
	}

	@Test
	void referenceWriteFailureShouldRollBackBookingBatchAndIds() throws Exception {
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		Booking first = TestDataFactory.createSampleBooking(account.getId());
		first.addExternalReference("FINTS", "INSTITUTE_REFERENCE", "accepted");
		Booking second = TestDataFactory.createSampleBooking(account.getId());
		second.addExternalReference("FINTS", "INSTITUTE_REFERENCE", "rejected");
		try (Statement statement = DBController.getConnection().createStatement()) {
			statement.execute("CREATE TRIGGER reject_reference BEFORE INSERT ON bookingExternalReference "
					+ "WHEN NEW.referenceValue = 'rejected' BEGIN SELECT RAISE(ABORT, 'reference rejected'); END");
		}
		assertThrows(GBankingException.class, () -> db.insertAccountBookings(List.of(first, second)));
		assertEquals(0, first.getId());
		assertEquals(0, second.getId());
		assertTrue(db.getAllByParentFull(Booking.class, account.getId()).isEmpty());
		db.insertOrUpdate(first);
		Set<BookingExternalReference> original = first.getExternalReferences();
		first.addExternalReference("FINTS", "CUSTOMER_REFERENCE", "also accepted");
		second.setId(first.getId());
		assertThrows(GBankingException.class, () -> db.appendBookingExternalReferences(List.of(first, second)));
		assertEquals(original, db.getByIdFull(Booking.class, first.getId()).getExternalReferences());
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void accountChangesShouldPreserveIncomingBookingRelations(boolean split) throws Exception {
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		BankAccount otherAccount = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		Booking target = TestDataFactory.createSampleBooking(account.getId());
		target.setSource(Source.MANUELL);
		db.insertOrUpdate(target);
		Booking dependent = TestDataFactory.createSampleBooking(split ? account.getId() : otherAccount.getId());
		dependent.setSource(Source.MANUELL);
		if (split) {
			dependent.setParentBookingId(target.getId());
		} else {
			dependent.setCrossAccountId(account.getId());
			dependent.setCrossBookingId(target.getId());
		}
		db.insertOrUpdate(dependent);

		try (PreparedStatement statement = DBController.getConnection().prepareStatement("UPDATE booking SET account_id = ? WHERE id = ?")) {
			statement.setInt(1, otherAccount.getId());
			statement.setInt(2, target.getId());
			SQLException exception = assertThrows(SQLException.class, () -> statement.executeUpdate());
			assertTrue(exception.getMessage().contains("invalid booking parent or cross-booking relation"));
		}
		assertEquals(account.getId(), db.getById(Booking.class, target.getId()).getAccountId());
		Booking unchanged = db.getById(Booking.class, dependent.getId());
		assertEquals(dependent.getAccountId(), unchanged.getAccountId());
		assertEquals(dependent.getParentBookingId(), unchanged.getParentBookingId());
		assertEquals(dependent.getCrossAccountId(), unchanged.getCrossAccountId());
		assertEquals(dependent.getCrossBookingId(), unchanged.getCrossBookingId());

		target.setPurpose("Edited without account change");
		db.insertOrUpdate(target);
		assertEquals(target.getPurpose(), db.getById(Booking.class, target.getId()).getPurpose());
		dependent.setParentBookingId(null);
		dependent.setCrossBookingId(null);
		dependent.setCrossAccountId(null);
		db.insertOrUpdate(dependent);
		target.setAccountId(otherAccount.getId());
		db.insertOrUpdate(target);
		assertEquals(otherAccount.getId(), db.getById(Booking.class, target.getId()).getAccountId());
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void selectedBookingReadsShouldReturnOnlySelectedRootBookingsWithFullDetails(boolean byAccount) {
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		BankAccount otherAccount = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		Recipient recipient = db.insertOrUpdate(TestDataFactory.createSampleRecipient01());
		Category category = db.insertOrUpdate(TestDataFactory.createSampleCategory("Selected"));
		Booking selected = TestDataFactory.createSampleBookingWithRecipient(account.getId(), recipient.getId());
		selected.setCategory(category);
		selected.setSepaDetails(createSepaDetails());
		selected.addExternalReference("FINTS", "INSTITUTE_REFERENCE", "selected-ref");
		db.insertOrUpdate(selected);
		Booking sameAccount = db.insertOrUpdate(TestDataFactory.createSampleBooking(account.getId()));
		db.insertOrUpdate(TestDataFactory.createSampleBooking(otherAccount.getId()));
		Booking child = TestDataFactory.createSampleBooking(account.getId());
		child.setSource(Source.MANUELL);
		child.setParentBookingId(selected.getId());
		db.insertOrUpdate(child);
		Function<List<Integer>, List<Booking>> read = byAccount
				? ids -> db.getBookingsByAccountIds(ids) : ids -> db.getBookingsByIds(ids);
		List<Integer> ids = byAccount
				? Arrays.asList(account.getId(), account.getId(), null, 0, Integer.MAX_VALUE)
				: Arrays.asList(selected.getId(), selected.getId(), child.getId(), null, 0, Integer.MAX_VALUE);

		List<Booking> bookings = read.apply(ids);

		assertEquals(byAccount ? 2 : 1, bookings.size());
		assertEquals(byAccount ? Set.of(selected.getId(), sameAccount.getId()) : Set.of(selected.getId()),
				bookings.stream().map(booking -> booking.getId()).collect(java.util.stream.Collectors.toSet()));
		Booking loaded = bookings.stream().filter(booking -> booking.getId() == selected.getId()).findFirst().orElseThrow();
		assertEquals(account.getAccountName(), loaded.getAccountName());
		assertEquals(recipient.getName(), loaded.getRecipient().getName());
		assertEquals(category.getFullName(), loaded.getCategory().getFullName());
		assertEquals("Customer", loaded.getSepaDetails().getCustomerRef());
		assertEquals(selected.getExternalReferences(), loaded.getExternalReferences());
		assertTrue(read.apply(List.of()).isEmpty());
	}

	@ParameterizedTest
	@CsvSource({"false,false", "false,true", "true,false", "true,true"})
	void automaticRuleReferencesShouldSupportSingleAndBatchPersistenceAndEditing(boolean batch, boolean split) {
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		Booking parent = db.insertOrUpdate(TestDataFactory.createSampleBooking(account.getId()));
		Booking booking = TestDataFactory.createSampleBooking(account.getId());
		booking.setSource(Source.MANUELL);
		if (split) {
			booking.setParentBookingId(parent.getId());
			booking.setSplitRuleId(db.insertOrUpdate(new AutoSplitRule()).getId());
		} else {
			AutoRebookingRule rule = new AutoRebookingRule();
			rule.setTargetAccountId(account.getId());
			db.insertOrUpdate(rule);
			booking.setAutoRebookingRuleId(rule.getId());
		}
		Consumer<Booking> save = batch ? item -> db.insertAll(Set.of(item)) : item -> db.insertOrUpdate(item);
		save.accept(booking);
		Booking edited = new Booking(db.getByIdFull(Booking.class, booking.getId()));
		edited.setId(booking.getId());
		edited.setSource(booking.getSource());
		edited.setPurpose("Edited");
		save.accept(edited);
		Booking reloaded = db.getById(Booking.class, booking.getId());
		assertEquals(booking.getSplitRuleId(), reloaded.getSplitRuleId());
		assertEquals(booking.getAutoRebookingRuleId(), reloaded.getAutoRebookingRuleId());
		assertEquals("Edited", reloaded.getPurpose());
		edited.setSplitRuleId(null);
		edited.setAutoRebookingRuleId(null);
		save.accept(edited);
		reloaded = db.getByIdFull(Booking.class, booking.getId());
		assertNull(reloaded.getSplitRuleId());
		assertNull(reloaded.getAutoRebookingRuleId());
		if (split) {
			edited.setSplitRuleId(Integer.MAX_VALUE);
		} else {
			edited.setAutoRebookingRuleId(Integer.MAX_VALUE);
		}
		assertThrows(GBankingException.class, () -> save.accept(edited));
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void additionalSourceShouldSupportSingleAndBatchPersistenceAndCascadeDeletion(boolean batch) throws Exception {
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		Booking booking = TestDataFactory.createSampleBooking(account.getId());
		Consumer<Booking> save = batch ? item -> db.insertAll(Set.of(item)) : item -> db.insertOrUpdate(item);
		booking.setAdditionalSource("initial.pdf");
		save.accept(booking);
		Booking reloaded = db.getByIdFull(Booking.class, booking.getId());
		assertEquals("initial.pdf", new Booking(reloaded).getAdditionalSource());
		booking.setAdditionalSource("updated.pdf");
		save.accept(booking);
		assertEquals("updated.pdf", db.getById(Booking.class, booking.getId()).getAdditionalSource());
		assertEquals(1, countBookingDetailRows(ADDITIONAL_SOURCE_TABLE, booking.getId()));
		booking.setAdditionalSource(" ");
		save.accept(booking);
		assertNull(db.getByIdFull(Booking.class, booking.getId()).getAdditionalSource());
		assertEquals(0, countBookingDetailRows(ADDITIONAL_SOURCE_TABLE, booking.getId()));
		booking.setAdditionalSource("retained.pdf");
		save.accept(booking);
		assertTrue(db.delete(booking, null));
		assertEquals(0, countBookingDetailRows(ADDITIONAL_SOURCE_TABLE, booking.getId()));
	}

	// ------------------------------------------------------------
	// Tests - Booking insertion
	// ------------------------------------------------------------

	@Test
	void insertBooking_shouldWork() throws Exception {

		BankAccess ba = TestDataFactory.createSampleBankAccess("44444444");
		db.insertOrUpdate(ba);
		BankAccount acc = TestDataFactory.createSampleAccount(ba.getId());
		db.insertOrUpdate(acc);

		Booking booking = TestDataFactory.createSampleBooking(acc.getId());
		db.insertOrUpdate(booking);

		assertTrue(booking.getId() > 0);
		assertBookingDetailCounts(booking.getId(), 0, 0, 0, 0);

		assertEquals("Miete", booking.getPurpose());
		assertEquals(new BigDecimal("1200.00"), booking.getAmount());
		assertEquals(BookingType.REMOVAL, booking.getBookingType());
		assertEquals(Source.ONLINE, booking.getSource());

		assertEquals(TestDataFactory.SAMPLE_BOOKING_DATE, booking.getDateBooking());
		assertEquals(TestDataFactory.SAMPLE_BOOKING_DATE, booking.getDateValue());
	}

	@Test
	void insertBookingWithSepaInformation_shouldWork() {

		BankAccess ba = TestDataFactory.createSampleBankAccess("44444444");
		db.insertOrUpdate(ba);
		BankAccount acc = TestDataFactory.createSampleAccount(ba.getId());
		db.insertOrUpdate(acc);

		Booking booking = TestDataFactory.createSampleBooking(acc.getId());
		booking.setSepaDetails(createSepaDetails());

		db.insertOrUpdate(booking);

		assertTrue(booking.getId() > 0);

		assertEquals("Miete", booking.getPurpose());
		assertEquals(new BigDecimal("1200.00"), booking.getAmount());
		assertEquals(BookingType.REMOVAL, booking.getBookingType());
		assertEquals(Source.ONLINE, booking.getSource());
		assertEquals(TestDataFactory.SAMPLE_BOOKING_DATE, booking.getDateBooking());
		assertEquals(TestDataFactory.SAMPLE_BOOKING_DATE, booking.getDateValue());

		assertBookingSepaInfo(booking, "Customer");
	}

	@Test
	void insertBookingWithSepaAndAdditionalInformation_shouldPersistInSubTables() throws Exception {

		BankAccess ba = TestDataFactory.createSampleBankAccess("44444444");
		db.insertOrUpdate(ba);
		BankAccount acc = TestDataFactory.createSampleAccount(ba.getId());
		db.insertOrUpdate(acc);

		Booking booking = TestDataFactory.createSampleBooking(acc.getId());
		booking.setSepaDetails(createSepaDetails());
		booking.setAdditionalDetails(createAdditionalDetails());
		booking.setCreditCardDetails(createCreditCardDetails());
		booking.setForeignCurrencyDetails(createForeignCurrencyDetails());
		booking.setFee(createFee());
		booking.setNoteDetails(createNoteDetails("Beleg anfordern", true));

		db.insertOrUpdate(booking);
		BookingSepaDetails updatedSepaDetails = booking.getSepaDetails();
		assertNotNull(updatedSepaDetails);
		updatedSepaDetails.setCustomerRef("Customer-Updated");
		booking.setSepaDetails(updatedSepaDetails);
		BookingAdditionalDetails updatedAdditionalDetails = booking.getAdditionalDetails();
		assertNotNull(updatedAdditionalDetails);
		updatedAdditionalDetails.setInstref("INST-2");
		booking.setAdditionalDetails(updatedAdditionalDetails);
		db.insertOrUpdate(booking);

		Booking reloaded = db.getByIdFull(Booking.class, booking.getId());

		assertBookingSepaInfo(reloaded);
		assertBookingAdditionalInfo(reloaded);
		assertBookingAdditionalCreditcardInfo(reloaded);
		assertNotNull(reloaded.getNoteDetails());
		assertEquals("Beleg anfordern", reloaded.getNoteDetails().getNote());
		assertTrue(reloaded.getNoteDetails().isReviewRequired());

		assertFalse(tableHasColumn("booking", "sepaCustomerRef"));
		assertFalse(tableHasColumn("booking", "addInstref"));
		assertTrue(tableHasColumn("bookingAdditionalSepa", "sepa_customer_ref"));
		assertTrue(tableHasColumn("bookingAdditionalSepa", "updatedAt"));
		assertTrue(tableHasColumn("bookingAdditionalNote", "note"));
		assertTrue(tableHasColumn("bookingAdditionalNote", "review_required"));
		assertTrue(tableHasColumn("bookingAdditionalNote", "updatedAt"));
		assertTrue(tableHasColumn("bookingAdditional", "add_instref"));
		assertTrue(tableHasColumn("bookingAdditional", "updatedAt"));
		assertTrue(tableHasColumn("bookingAdditionalCreditcard", "creditcard_transaction_date"));
		assertFalse(tableHasColumn("bookingAdditionalCreditcard", "creditcard_currency_rate"));
		assertTrue(tableHasColumn("bookingAdditionalCreditcard", "updatedAt"));
		assertTrue(tableHasColumn("bookingAdditionalForeigncurrency", "exchangeRateToBaseCurrency"));
		assertTrue(tableHasColumn("bookingAdditionalFee", "currency"));
		assertBookingDetailsStoredInSubTables(booking.getId());
		assertBookingFullUpdatedAtIsNewestDetailTimestamp(booking.getId());
	}

	private BookingSepaDetails createSepaDetails() {
		BookingSepaDetails details = new BookingSepaDetails();
		details.setCustomerRef("Customer");
		details.setCreditorId("sepaCreditor");
		details.setEndToEnd("EndToEnd");
		details.setMandate("sepaMandate");
		details.setPersonId("sepaPersonId");
		details.setPurpose("sepaPurpose");
		details.setType(SepaType.BANK_TRANSFER_ONLINE);
		return details;
	}

	private BookingAdditionalDetails createAdditionalDetails() {
		BookingAdditionalDetails details = new BookingAdditionalDetails();
		details.setInstref("INST-1");
		details.setGvcode("166");
		details.setText("SEPA CREDIT TRANSFER");
		details.setPrimanota("PN-1");
		details.setKey("KEY-1");
		details.setStorno(Boolean.TRUE);
		details.setRawData("RAW");
		details.setSepa(Boolean.TRUE);
		details.setCamt(Boolean.FALSE);
		details.setBankSaldo(new BigDecimal("3456.78"));
		return details;
	}

	private BookingCreditCardDetails createCreditCardDetails() {
		BookingCreditCardDetails details = new BookingCreditCardDetails();
		details.setTransactionDate(LocalDate.of(2022, Month.AUGUST, 14));
		details.setType("Einkauf");
		details.setMerchantArea("SZCZECIN");
		details.setMerchantCategory("Service Stations");
		return details;
	}

	private BookingForeignCurrencyDetails createForeignCurrencyDetails() {
		BookingForeignCurrencyDetails details = new BookingForeignCurrencyDetails();
		details.setForeignAmount(new BigDecimal("-182.52"));
		details.setForeignCurrency(Currency.PLN);
		details.setExchangeRateToBaseCurrency(new BigDecimal("0.214880561"));
		return details;
	}

	private BookingFee createFee() {
		BookingFee fee = new BookingFee();
		fee.setAmount(new BigDecimal("1.23"));
		fee.setCurrency(Currency.EUR);
		return fee;
	}

	private BookingNoteDetails createNoteDetails(String note, boolean reviewRequired) {
		BookingNoteDetails details = new BookingNoteDetails();
		details.setNote(note);
		details.setReviewRequired(reviewRequired);
		return details;
	}

	private void assertBookingAdditionalInfo(Booking reloaded) {
		BookingAdditionalDetails details = reloaded.getAdditionalDetails();
		assertNotNull(details);
		assertEquals("INST-2", details.getInstref());
		assertEquals("166", details.getGvcode());
		assertEquals("SEPA CREDIT TRANSFER", details.getText());
		assertEquals("PN-1", details.getPrimanota());
		assertEquals("KEY-1", details.getKey());
		assertEquals(Boolean.TRUE, details.getStorno());
		assertEquals("RAW", details.getRawData());
		assertEquals(Boolean.TRUE, details.getSepa());
		assertEquals(Boolean.FALSE, details.getCamt());
		assertEquals(new BigDecimal("3456.78"), details.getBankSaldo());
	}

	private void assertBookingAdditionalCreditcardInfo(Booking reloaded) {
		BookingCreditCardDetails details = reloaded.getCreditCardDetails();
		assertNotNull(details);
		assertEquals(LocalDate.of(2022, Month.AUGUST, 14), details.getTransactionDate());
		assertEquals("Einkauf", details.getType());
		assertEquals("SZCZECIN", details.getMerchantArea());
		assertEquals("Service Stations", details.getMerchantCategory());
		BookingForeignCurrencyDetails foreign = reloaded.getForeignCurrencyDetails();
		assertNotNull(foreign);
		assertEquals(0, new BigDecimal("-182.52").compareTo(foreign.getForeignAmount()));
		assertEquals(Currency.PLN, foreign.getForeignCurrency());
		assertEquals(0, new BigDecimal("0.214880561").compareTo(foreign.getExchangeRateToBaseCurrency()));
		assertNotNull(reloaded.getFee());
		assertEquals(new BigDecimal("1.23"), reloaded.getFee().getAmount());
		assertEquals(Currency.EUR, reloaded.getFee().getCurrency());
	}

	private void assertBookingSepaInfo(Booking reloaded) {
		assertBookingSepaInfo(reloaded, "Customer-Updated");
	}

	private void assertBookingSepaInfo(Booking booking, String customerRef) {
		BookingSepaDetails details = booking.getSepaDetails();
		assertNotNull(details);
		assertEquals(customerRef, details.getCustomerRef());
		assertEquals("sepaCreditor", details.getCreditorId());
		assertEquals("EndToEnd", details.getEndToEnd());
		assertEquals("sepaMandate", details.getMandate());
		assertEquals("sepaPersonId", details.getPersonId());
		assertEquals("sepaPurpose", details.getPurpose());
		assertEquals(SepaType.BANK_TRANSFER_ONLINE, details.getType());
	}

	@Test
	void insertBookingWithoutDetailData_shouldNotCreateSubTableRows() throws Exception {

		BankAccess ba = TestDataFactory.createSampleBankAccess("44444444");
		db.insertOrUpdate(ba);
		BankAccount acc = TestDataFactory.createSampleAccount(ba.getId());
		db.insertOrUpdate(acc);

		Booking booking = TestDataFactory.createSampleBooking(acc.getId());
		BookingSepaDetails sepaDetails = new BookingSepaDetails();
		sepaDetails.setCustomerRef(" ");
		sepaDetails.setPurpose("");
		booking.setSepaDetails(sepaDetails);
		BookingAdditionalDetails additionalDetails = new BookingAdditionalDetails();
		additionalDetails.setInstref(" ");
		additionalDetails.setText("");
		booking.setAdditionalDetails(additionalDetails);
		BookingCreditCardDetails creditCardDetails = new BookingCreditCardDetails();
		creditCardDetails.setType(" ");
		creditCardDetails.setMerchantArea("");
		booking.setCreditCardDetails(creditCardDetails);
		booking.setNoteDetails(createNoteDetails(" ", false));

		db.insertOrUpdate(booking);

		assertTrue(booking.getId() > 0);
		assertBookingDetailCounts(booking.getId(), 0, 0, 0, 0);

		Booking reloaded = db.getByIdFull(Booking.class, booking.getId());

		assertNull(reloaded.getSepaDetails());
		assertNull(reloaded.getAdditionalDetails());
		assertNull(reloaded.getCreditCardDetails());
		assertNull(reloaded.getNoteDetails());
	}

	@Test
	void updateBookingWithoutDetailData_shouldRemoveSubTableRows() throws Exception {

		BankAccess ba = TestDataFactory.createSampleBankAccess("44444444");
		db.insertOrUpdate(ba);
		BankAccount acc = TestDataFactory.createSampleAccount(ba.getId());
		db.insertOrUpdate(acc);

		Booking booking = TestDataFactory.createSampleBooking(acc.getId());
		booking.setSepaCustomerRef("Customer");
		BookingAdditionalDetails additionalDetails = new BookingAdditionalDetails();
		additionalDetails.setInstref("INST-1");
		booking.setAdditionalDetails(additionalDetails);
		BookingCreditCardDetails creditCardDetails = new BookingCreditCardDetails();
		creditCardDetails.setType("Einkauf");
		booking.setCreditCardDetails(creditCardDetails);
		booking.setNoteDetails(createNoteDetails("Prüfen", true));
		db.insertOrUpdate(booking);
		assertBookingDetailCounts(booking.getId(), 1, 1, 1, 1);

		booking.setSepaDetails(null);
		booking.setAdditionalDetails(null);
		booking.setCreditCardDetails(null);
		booking.setNoteDetails(null);
		db.insertOrUpdate(booking);

		assertBookingDetailCounts(booking.getId(), 0, 0, 0, 0);
	}

	@Test
	void deleteBooking_shouldCascadeToSubTables() throws Exception {

		BankAccess ba = TestDataFactory.createSampleBankAccess("44444444");
		db.insertOrUpdate(ba);
		BankAccount acc = TestDataFactory.createSampleAccount(ba.getId());
		db.insertOrUpdate(acc);

		Booking booking = TestDataFactory.createSampleBooking(acc.getId());
		booking.setSepaCustomerRef("Customer");
		BookingAdditionalDetails additionalDetails = new BookingAdditionalDetails();
		additionalDetails.setInstref("INST-1");
		booking.setAdditionalDetails(additionalDetails);
		BookingCreditCardDetails creditCardDetails = new BookingCreditCardDetails();
		creditCardDetails.setType("Einkauf");
		booking.setCreditCardDetails(creditCardDetails);
		booking.setNoteDetails(createNoteDetails("Prüfen", true));
		db.insertOrUpdate(booking);
		assertBookingDetailCounts(booking.getId(), 1, 1, 1, 1);

		boolean deleted = db.delete(booking, null);

		assertTrue(deleted);
		assertBookingDetailCounts(booking.getId(), 0, 0, 0, 0);
	}

	@Test
	void updateBookingAdditionalNote_shouldOnlyUpdateAnnotationForOnlineBooking() throws Exception {
		BankAccess ba = TestDataFactory.createSampleBankAccess("44444444");
		db.insertOrUpdate(ba);
		BankAccount acc = TestDataFactory.createSampleAccount(ba.getId());
		db.insertOrUpdate(acc);

		Booking booking = TestDataFactory.createSampleBooking(acc.getId());
		db.insertOrUpdate(booking);
		booking.setNoteDetails(createNoteDetails("Rechnung zuordnen", true));

		db.updateBookingAdditionalNote(booking);

		Booking reloaded = db.getByIdFull(Booking.class, booking.getId());
		assertEquals("Miete", reloaded.getPurpose());
		assertEquals(Source.ONLINE, reloaded.getSource());
		assertNotNull(reloaded.getNoteDetails());
		assertEquals("Rechnung zuordnen", reloaded.getNoteDetails().getNote());
		assertTrue(reloaded.getNoteDetails().isReviewRequired());
		assertBookingDetailCounts(booking.getId(), 0, 0, 1, 0);

		booking.setNoteDetails(null);
		db.updateBookingAdditionalNote(booking);

		reloaded = db.getByIdFull(Booking.class, booking.getId());
		assertNull(reloaded.getNoteDetails());
		assertBookingDetailCounts(booking.getId(), 0, 0, 0, 0);
	}
	
	// ------------------------------------------------------------
	// Tests - Booking update
	// ------------------------------------------------------------
	
	@Test
	void updateBookingSourceOneAccount_shouldPersistEveryBooking() {

		BankAccess ba = TestDataFactory.createSampleBankAccess("44444444");
		db.insertOrUpdate(ba);
		BankAccount acc01 = TestDataFactory.createSampleAccount(ba.getId());
		db.insertOrUpdate(acc01);
		
		Booking booking01 = TestDataFactory.createSampleBooking(acc01.getId());
		db.insertOrUpdate(booking01);
		Booking booking02 = TestDataFactory.createSampleBooking(acc01.getId());
		db.insertOrUpdate(booking02);
		
		BankAccount accountWithBookings = db.getByIdFull(BankAccount.class, acc01.getId());
		accountWithBookings.getBookings().forEach(booking -> booking.setSource(Source.MANUELL));

		int updatedRows = db.executeSimpleUpdate(List.of(accountWithBookings),
				StatementsConfig.StatementType.UPDATE_BOOKING_SOURCE, Booking.class);

		assertEquals(2, updatedRows);
		assertEquals(Source.MANUELL, db.getById(Booking.class, booking01.getId()).getSource());
		assertEquals(Source.MANUELL, db.getById(Booking.class, booking02.getId()).getSource());
	}
	
	@Test
	void updateBookingSourceMultipleAccounts_shouldPersistEveryBooking() {

		BankAccess ba = TestDataFactory.createSampleBankAccess("44444444");
		db.insertOrUpdate(ba);
		BankAccount acc01 = TestDataFactory.createSampleAccount(ba.getId());
		db.insertOrUpdate(acc01);

		BankAccount acc02 = TestDataFactory.createSampleAccount(ba.getId());
		db.insertOrUpdate(acc02);
		
		Booking booking01 = TestDataFactory.createSampleBooking(acc01.getId());
		db.insertOrUpdate(booking01);
		Booking booking02 = TestDataFactory.createSampleBooking(acc01.getId());
		db.insertOrUpdate(booking02);
		Booking booking03 = TestDataFactory.createSampleBooking(acc02.getId());
		db.insertOrUpdate(booking03);
		
		BankAccount firstAccountWithBookings = db.getByIdFull(BankAccount.class, acc01.getId());
		BankAccount secondAccountWithBookings = db.getByIdFull(BankAccount.class, acc02.getId());
		firstAccountWithBookings.getBookings().forEach(booking -> booking.setSource(Source.MANUELL));
		secondAccountWithBookings.getBookings().forEach(booking -> booking.setSource(Source.MANUELL));

		int updatedRows = db.executeSimpleUpdate(List.of(firstAccountWithBookings, secondAccountWithBookings),
				StatementsConfig.StatementType.UPDATE_BOOKING_SOURCE, Booking.class);

		assertEquals(3, updatedRows);
		assertEquals(Source.MANUELL, db.getById(Booking.class, booking01.getId()).getSource());
		assertEquals(Source.MANUELL, db.getById(Booking.class, booking02.getId()).getSource());
		assertEquals(Source.MANUELL, db.getById(Booking.class, booking03.getId()).getSource());
	}

	@Test
	void updateBookingsWithRecipients_shouldOnlyAssignMissingRecipient() {
		BankAccess ba = TestDataFactory.createSampleBankAccess("44444444");
		db.insertOrUpdate(ba);
		BankAccount acc = TestDataFactory.createSampleAccount(ba.getId());
		db.insertOrUpdate(acc);
		Recipient recipient01 = TestDataFactory.createRecipientWithParams("Max Mustermann", Source.ONLINE, "DE12345678001");
		db.insertOrUpdate(recipient01);
		Recipient recipient02 = TestDataFactory.createRecipientWithParams("Erika Mustermann", Source.ONLINE, "DE12345678002");
		db.insertOrUpdate(recipient02);

		Booking booking = TestDataFactory.createSampleBooking(acc.getId());
		db.insertOrUpdate(booking);

		assertTrue(db.updateBookingsWithRecipients(Map.of(recipient01, Set.of(booking.getId()))));
		assertEquals(recipient01.getId(), db.getByIdFull(Booking.class, booking.getId()).getRecipientId());

		Map<Recipient, Set<Integer>> invalidUpdate = Map.of(recipient02, Set.of(booking.getId()));
		assertThrows(GBankingException.class, () -> db.updateBookingsWithRecipients(invalidUpdate));
		assertEquals(recipient01.getId(), db.getByIdFull(Booking.class, booking.getId()).getRecipientId());
	}

	@Test
	void updateBookingsWithRecipients_shouldRollbackPartialUpdate() {
		BankAccess bankAccess = db.insertOrUpdate(TestDataFactory.createSampleBankAccess("44444444"));
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(bankAccess.getId()));
		Recipient currentRecipient = db.insertOrUpdate(
				TestDataFactory.createRecipientWithParams("Max Mustermann", Source.ONLINE, "DE12345678001"));
		Recipient newRecipient = db.insertOrUpdate(
				TestDataFactory.createRecipientWithParams("Erika Mustermann", Source.ONLINE, "DE12345678002"));
		Booking assignedBooking = db.insertOrUpdate(TestDataFactory.createSampleBooking(account.getId()));
		Booking unassignedBooking = db.insertOrUpdate(TestDataFactory.createSampleBooking2(account.getId()));
		db.updateBookingsWithRecipients(Map.of(currentRecipient, Set.of(assignedBooking.getId())));
		Map<Recipient, Set<Integer>> updates = Map.of(newRecipient,
				Set.of(assignedBooking.getId(), unassignedBooking.getId()));

		assertThrows(GBankingException.class, () -> db.updateBookingsWithRecipients(updates));

		assertEquals(currentRecipient.getId(), db.getById(Booking.class, assignedBooking.getId()).getRecipientId());
		assertEquals(0, db.getById(Booking.class, unassignedBooking.getId()).getRecipientId());
	}

	@Test
	void updateBookingsWithCategories_shouldRollbackPartialUpdate() {
		BankAccess bankAccess = db.insertOrUpdate(TestDataFactory.createSampleBankAccess("44444444"));
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(bankAccess.getId()));
		Category currentCategory = db.insertOrUpdate(TestDataFactory.createSampleCategory("Current"));
		Category newCategory = db.insertOrUpdate(TestDataFactory.createSampleCategory("New"));
		Booking booking = db.insertOrUpdate(TestDataFactory.createSampleBooking(account.getId()));
		db.updateBookingsWithCategories(Map.of(currentCategory, Set.of(booking.getId())));
		Map<Category, Set<Integer>> updates = Map.of(newCategory, Set.of(booking.getId(), Integer.MAX_VALUE));

		assertThrows(GBankingException.class, () -> db.updateBookingsWithCategories(updates));

		assertEquals(currentCategory.getId(), db.getById(Booking.class, booking.getId()).getCategoryId());
	}

	@Test
	void selectedBookingOperationsShouldProcessMultipleParameterChunks() throws Exception {
		BankAccess bankAccess = db.insertOrUpdate(TestDataFactory.createSampleBankAccess("44444444"));
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(bankAccess.getId()));
		Category category = db.insertOrUpdate(TestDataFactory.createSampleCategory("Bulk"));
		Set<Booking> bookings = new HashSet<>();
		for (int index = 0; index < 901; index++) {
			Booking booking = TestDataFactory.createSampleBooking(account.getId());
			booking.setPurpose("Bulk " + index);
			bookings.add(booking);
		}
		db.insertAll(bookings);
		Set<Integer> bookingIds = bookings.stream().map(Booking::getId).collect(java.util.stream.Collectors.toSet());

		assertTrue(db.updateBookingsWithCategories(Map.of(category, bookingIds)));

		List<Booking> storedBookings = db.getAll(Booking.class);
		assertEquals(901, storedBookings.size());
		assertTrue(storedBookings.stream().allMatch(booking -> booking.getCategoryId() == category.getId()));
		List<Integer> selectedIds = new ArrayList<>(bookingIds);
		selectedIds.addAll(Arrays.asList(selectedIds.get(0), Integer.MAX_VALUE, null, 0));
		List<Booking> selectedBookings = db.getBookingsByIds(selectedIds);
		assertEquals(901, selectedBookings.size());
		assertEquals(bookingIds, selectedBookings.stream().map(booking -> booking.getId()).collect(java.util.stream.Collectors.toSet()));
		BankAccount target = db.insertOrUpdate(TestDataFactory.createSampleAccount(bankAccess.getId()));
		Set<Integer> splitParentIds = Set.of(selectedBookings.get(0).getId(), selectedBookings.get(900).getId());
		for (Booking parent : selectedBookings.stream().filter(booking -> splitParentIds.contains(booking.getId())).toList()) {
			Booking transfer = new Booking();
			transfer.setAmount(BigDecimal.ONE);
			transfer.setCrossAccountId(target.getId());
			Booking remainder = new Booking();
			remainder.setAmount(parent.getAmount().subtract(BigDecimal.ONE));
			new de.zft2.gbanking.service.booking.BookingSplitService().saveSplitBookings(parent, List.of(transfer, remainder), Map.of());
		}
		var transfers = DatabaseQueryCounter.measure(() -> db.getSplitTransfers(selectedIds));
		assertEquals(2, transfers.queryCount());
		assertEquals(splitParentIds, transfers.result().stream().map(transfer -> transfer.parentId()).collect(java.util.stream.Collectors.toSet()));
		assertEquals(splitParentIds, db.getSplitParentIds(selectedIds));
		assertTrue(transfers.result().stream().allMatch(transfer -> transfer.counterpartId() != null && transfer.accountId() == target.getId()));
		try (var statement = DBController.getConnection().createStatement();
				var plan = statement.executeQuery("EXPLAIN QUERY PLAN " + String.format(DaoSqlStatements.dml("SQL_SELECT_SPLIT_TRANSFERS"),
						selectedBookings.get(0).getId()))) {
			StringBuilder details = new StringBuilder();
			while (plan.next()) {
				details.append(plan.getString("detail")).append('\n');
			}
			assertTrue(details.toString().contains("idx_booking_account (account_id=? AND parentBooking_id=?)"), details.toString());
		}
	}

	@Test
	void systemBooking_shouldRejectRecipientReplacementAfterInitialAssignment() {
		BankAccess ba = TestDataFactory.createSampleBankAccess("44444444");
		db.insertOrUpdate(ba);
		BankAccount acc = TestDataFactory.createSampleAccount(ba.getId());
		db.insertOrUpdate(acc);
		Recipient recipient01 = TestDataFactory.createRecipientWithParams("Max Mustermann", Source.ONLINE, "DE12345678001");
		db.insertOrUpdate(recipient01);
		Recipient recipient02 = TestDataFactory.createRecipientWithParams("Erika Mustermann", Source.ONLINE, "DE12345678002");
		db.insertOrUpdate(recipient02);

		Booking booking = TestDataFactory.createSampleBooking(acc.getId());
		db.insertOrUpdate(booking);
		db.updateBookingsWithRecipients(Map.of(recipient01, Set.of(booking.getId())));

		booking = db.getByIdFull(Booking.class, booking.getId());
		booking.setRecipientId(recipient02.getId());
		Booking bookingToUpdate = booking;
		assertThrows(GBankingException.class, () -> db.insertOrUpdate(bookingToUpdate));

		assertEquals(recipient01.getId(), db.getByIdFull(Booking.class, booking.getId()).getRecipientId());
	}

	@Test
	void manualBooking_shouldAllowRecipientReplacement() {
		BankAccess ba = TestDataFactory.createSampleBankAccess("44444444");
		db.insertOrUpdate(ba);
		BankAccount acc = TestDataFactory.createSampleAccount(ba.getId());
		db.insertOrUpdate(acc);
		Recipient recipient01 = TestDataFactory.createRecipientWithParams("Max Mustermann", Source.MANUELL, "DE12345678001");
		db.insertOrUpdate(recipient01);
		Recipient recipient02 = TestDataFactory.createRecipientWithParams("Erika Mustermann", Source.MANUELL, "DE12345678002");
		db.insertOrUpdate(recipient02);

		Booking booking = TestDataFactory.createSampleBooking(acc.getId());
		booking.setSource(Source.MANUELL);
		booking.setRecipientId(recipient01.getId());
		db.insertOrUpdate(booking);

		booking.setRecipientId(recipient02.getId());
		db.insertOrUpdate(booking);

		assertEquals(recipient02.getId(), db.getByIdFull(Booking.class, booking.getId()).getRecipientId());
	}
	
	@Test
	void insertMultipleBookings01_shouldWork() {

		BankAccess ba = TestDataFactory.createSampleBankAccess("44444444");
		db.insertOrUpdate(ba);
		BankAccount acc = TestDataFactory.createSampleAccount(ba.getId());
		db.insertOrUpdate(acc);

		Booking booking01 = TestDataFactory.createSampleBooking(acc.getId());
		booking01.setSepaDetails(createSepaDetails());
		
		Booking booking02 = TestDataFactory.createSampleBooking2(acc.getId());

		boolean result = db.insertAccountBookings(Arrays.asList(booking01, booking02));

		assertTrue(result);
		assertTrue(booking01.getId() > 0);
		assertTrue(booking02.getId() > 0);
		assertNotEquals(booking01.getId(), booking02.getId());
		
		List<Booking> bookingList = db.getAllByParentFull(Booking.class, acc.getId());
		
		booking01 = findById(bookingList, booking01.getId());

		assertEquals("Miete", booking01.getPurpose());
		assertEquals(new BigDecimal("1200.00"), booking01.getAmount());
		assertEquals(BookingType.REMOVAL, booking01.getBookingType());
		assertEquals(Source.ONLINE, booking01.getSource());
		assertEquals(TestDataFactory.SAMPLE_BOOKING_DATE, booking01.getDateBooking());
		assertEquals(TestDataFactory.SAMPLE_BOOKING_DATE, booking01.getDateValue());

		assertBookingSepaInfo(booking01, "Customer");
		
		booking02 = findById(bookingList, booking02.getId());
		
		assertEquals("Kreditrate", booking02.getPurpose());
		assertEquals(new BigDecimal("400.00"), booking02.getAmount());
		assertEquals(BookingType.REMOVAL, booking02.getBookingType());
		assertEquals(Source.ONLINE, booking02.getSource());
	}

	@Test
	void insertMultipleEqualBookingsShouldPreserveEachInstance() {
		BankAccess bankAccess = db.insertOrUpdate(TestDataFactory.createSampleBankAccess("44444444"));
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(bankAccess.getId()));
		Booking firstBooking = TestDataFactory.createSampleBooking(account.getId());
		Booking secondBooking = new Booking(firstBooking);
		secondBooking.setSource(firstBooking.getSource());

		assertEquals(firstBooking, secondBooking);
		assertTrue(db.insertAccountBookings(List.of(firstBooking, secondBooking)));
		assertTrue(firstBooking.getId() > 0);
		assertTrue(secondBooking.getId() > 0);
		assertNotEquals(firstBooking.getId(), secondBooking.getId());
		assertEquals(2, db.getAllByParent(Booking.class, account.getId()).size());
	}

	@Test
	void insertMultipleBookingsShouldRejectUnknownUpdateIds() {
		BankAccess bankAccess = db.insertOrUpdate(TestDataFactory.createSampleBankAccess("44444444"));
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(bankAccess.getId()));
		Booking booking = TestDataFactory.createSampleBooking(account.getId());
		booking.setId(Integer.MAX_VALUE);
		Set<Booking> bookings = Set.of(booking);

		assertThrows(GBankingException.class, () -> db.insertAll(bookings));

		assertTrue(db.getAllByParent(Booking.class, account.getId()).isEmpty());
	}

	@Test
	void fullBookingList_shouldBatchReferencesAndReuseJoinedRelations() {
		BankAccess bankAccess = db.insertOrUpdate(TestDataFactory.createSampleBankAccess("44444444"));
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(bankAccess.getId()));
		Recipient recipient = TestDataFactory.createSampleRecipient01();
		recipient.setAccountNumber("4711");
		recipient.setBlz("10010010");
		recipient.setBank("Testbank");
		recipient.setNote("Bevorzugter Empfänger");
		recipient.setDefault(true);
		recipient = db.insertOrUpdate(recipient);
		Category category = db.insertOrUpdate(TestDataFactory.createSampleCategory("Wohnen:Miete"));
		Recipient expectedRecipient = db.getById(Recipient.class, recipient.getId());
		Category expectedCategory = db.getById(Category.class, category.getId());

		Booking firstBooking = TestDataFactory.createSampleBookingWithRecipient(account.getId(), recipient.getId());
		firstBooking.setCategory(category);
		firstBooking.addExternalReference("FINTS", "INSTITUTE_REFERENCE", "first");
		db.insertOrUpdate(firstBooking);
		Booking secondBooking = TestDataFactory.createSampleBookingWithRecipient(account.getId(), recipient.getId());
		secondBooking.setCategory(category);
		secondBooking.addExternalReference("FINTS", "INSTITUTE_REFERENCE", "second");
		db.insertOrUpdate(secondBooking);

		DatabaseQueryCounter.Measurement<List<Booking>> listMeasurement = DatabaseQueryCounter.measure(
				() -> db.getAllByParentFull(Booking.class, account.getId()));

		assertEquals(2, listMeasurement.queryCount());
		assertEquals(2, listMeasurement.result().size());
		for (Booking booking : listMeasurement.result()) {
			assertBookingRelations(booking, expectedRecipient, expectedCategory);
			assertEquals(1, booking.getExternalReferences().size());
		}

		DatabaseQueryCounter.Measurement<Booking> byIdMeasurement = DatabaseQueryCounter.measure(
				() -> db.getByIdFull(Booking.class, firstBooking.getId()));

		assertEquals(2, byIdMeasurement.queryCount());
		assertEquals(firstBooking.getExternalReferences(), byIdMeasurement.result().getExternalReferences());
		assertBookingRelations(byIdMeasurement.result(), expectedRecipient, expectedCategory);
	}

	@Test
	void getByIdFull_shouldPreserveCancellationDuringRelationLoading() {
		BankAccess bankAccess = db.insertOrUpdate(TestDataFactory.createSampleBankAccess("44444444"));
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(bankAccess.getId()));
		Recipient recipient = db.insertOrUpdate(TestDataFactory.createSampleRecipient01());
		Booking booking = db.insertOrUpdate(TestDataFactory.createSampleBookingWithRecipient(account.getId(), recipient.getId()));
		AtomicInteger cancellationChecks = new AtomicInteger();

		assertThrows(CancellationException.class,
				() -> CancellationSupport.runWithCancellation(() -> cancellationChecks.incrementAndGet() >= 3,
						() -> db.getByIdFull(Booking.class, booking.getId())));
	}
	
	@Test
	void insertMultipleBookings02_shouldWork() {

		BankAccess ba = TestDataFactory.createSampleBankAccess("44444444");
		db.insertOrUpdate(ba);
		BankAccount acc = TestDataFactory.createSampleAccount(ba.getId());
		db.insertOrUpdate(acc);

		Booking booking01 = TestDataFactory.createSampleBooking(acc.getId());
		booking01.setSepaDetails(createSepaDetails());
		
		Booking booking02 = TestDataFactory.createSampleBooking2(acc.getId());

		Set<Booking> bookingSet = db.insertAll(new HashSet<>(Arrays.asList(booking01, booking02)));

		assertNotNull(bookingSet);
		assertTrue(booking01.getId() > 0);
		assertTrue(booking02.getId() > 0);
		assertNotEquals(booking01.getId(), booking02.getId());
	
		booking01 = findById(bookingSet, booking01.getId());

		assertEquals("Miete", booking01.getPurpose());
		assertEquals(new BigDecimal("1200.00"), booking01.getAmount());
		assertEquals(BookingType.REMOVAL, booking01.getBookingType());
		assertEquals(Source.ONLINE, booking01.getSource());
		assertEquals(TestDataFactory.SAMPLE_BOOKING_DATE, booking01.getDateBooking());
		assertEquals(TestDataFactory.SAMPLE_BOOKING_DATE, booking01.getDateValue());

		assertBookingSepaInfo(booking01, "Customer");
		
		booking02 = findById(bookingSet, booking02.getId());
		
		assertEquals("Kreditrate", booking02.getPurpose());
		assertEquals(new BigDecimal("400.00"), booking02.getAmount());
		assertEquals(BookingType.REMOVAL, booking02.getBookingType());
		assertEquals(Source.ONLINE, booking02.getSource());
	}

	@Test
	void insertAllShouldPersistUpdateAndRemoveForeignCurrencyAndFeeDetails() {
		BankAccess bankAccess = db.insertOrUpdate(TestDataFactory.createSampleBankAccess("44444444"));
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(bankAccess.getId()));
		Booking booking = TestDataFactory.createSampleBooking(account.getId());
		booking.setForeignCurrencyDetails(createForeignCurrencyDetails());
		booking.setFee(createFee());

		db.insertAll(Set.of(booking));

		Booking storedBooking = db.getByIdFull(Booking.class, booking.getId());
		assertForeignCurrencyAndFee(storedBooking, "-182.52", "0.214880561", "1.23");

		BookingForeignCurrencyDetails updatedForeignDetails = storedBooking.getForeignCurrencyDetails();
		updatedForeignDetails.setForeignAmount(new BigDecimal("-192.34"));
		updatedForeignDetails.setExchangeRateToBaseCurrency(new BigDecimal("0.214880579"));
		storedBooking.setForeignCurrencyDetails(updatedForeignDetails);
		BookingFee updatedFee = storedBooking.getFee();
		updatedFee.setAmount(new BigDecimal("1.25"));
		storedBooking.setFee(updatedFee);
		db.insertAll(Set.of(storedBooking));

		storedBooking = db.getByIdFull(Booking.class, booking.getId());
		assertForeignCurrencyAndFee(storedBooking, "-192.34", "0.214880579", "1.25");

		storedBooking.setForeignCurrencyDetails(null);
		storedBooking.setFee(null);
		db.insertAll(Set.of(storedBooking));

		Booking bookingWithoutDetails = db.getByIdFull(Booking.class, booking.getId());
		assertNull(bookingWithoutDetails.getForeignCurrencyDetails());
		assertNull(bookingWithoutDetails.getFee());
	}

	private static void assertForeignCurrencyAndFee(Booking booking, String foreignAmount, String exchangeRate,
			String feeAmount) {
		BookingForeignCurrencyDetails foreignDetails = booking.getForeignCurrencyDetails();
		assertNotNull(foreignDetails);
		assertEquals(0, new BigDecimal(foreignAmount).compareTo(foreignDetails.getForeignAmount()));
		assertEquals(Currency.PLN, foreignDetails.getForeignCurrency());
		assertEquals(0, new BigDecimal(exchangeRate).compareTo(foreignDetails.getExchangeRateToBaseCurrency()));
		assertNotNull(booking.getFee());
		assertEquals(0, new BigDecimal(feeAmount).compareTo(booking.getFee().getAmount()));
		assertEquals(Currency.EUR, booking.getFee().getCurrency());
	}
	
	@Test
	void findCrossBooking_shouldWork() {

		BankAccess ba = TestDataFactory.createSampleBankAccess("44444444");
		db.insertOrUpdate(ba);
		
		BankAccount acc01 = TestDataFactory.createAccountWithParams(ba.getId(), "Girokonto 01", Source.ONLINE, AccountType.CURRENT_ACCOUNT, AccountState.ACTIVE, "Max Mustermann", "DE12345678001");
		db.insertOrUpdate(acc01);
		BankAccount acc02 = TestDataFactory.createAccountWithParams(ba.getId(), "Tagesgeld 01", Source.ONLINE, AccountType.OVERNIGHT_MONEY, AccountState.ACTIVE, "Max Mustermann", "DE12345678002");
		db.insertOrUpdate(acc02);
		
		Recipient recipient01 = TestDataFactory.createRecipientWithParams("Max Mustermann", Source.ONLINE, "DE12345678002");
		db.insertOrUpdate(recipient01);
		Booking booking01 = TestDataFactory.createBookingWithParams(acc01.getId(), recipient01.getId(), "Umbuchung auf TG", -500, BookingType.REMOVAL);
		db.insertOrUpdate(booking01);
		booking01 = db.getByIdFull(Booking.class, booking01.getId());
		
		Recipient recipient02 = TestDataFactory.createRecipientWithParams("Max Mustermann", Source.ONLINE, "DE12345678001");
		db.insertOrUpdate(recipient02);
		Booking booking02 = TestDataFactory.createBookingWithParams(acc02.getId(), recipient02.getId(), "Umbuchung auf TG", 500, BookingType.DEPOSIT);
		db.insertOrUpdate(booking02);
		booking02 = db.getByIdFull(Booking.class, booking02.getId());
		
		Booking rebookingToCheck = db.findCrossBooking(booking01);

		assertEquals(booking02.getPurpose(), rebookingToCheck.getPurpose());
		assertEquals(booking02.getAmount(), rebookingToCheck.getAmount()/*.multiply(new BigDecimal(-1))*/);
		assertEquals(BookingType.REMOVAL, booking01.getBookingType());
		assertEquals(BookingType.DEPOSIT, booking02.getBookingType());
		assertEquals(BookingType.DEPOSIT, rebookingToCheck.getBookingType());
		assertEquals(Source.ONLINE, booking01.getSource());
		assertEquals(Source.ONLINE, rebookingToCheck.getSource());
		assertEquals(TestDataFactory.SAMPLE_BOOKING_DATE, rebookingToCheck.getDateBooking());
		assertEquals(TestDataFactory.SAMPLE_BOOKING_DATE, rebookingToCheck.getDateValue());
		for (BookingType type : List.of(BookingType.AUTO_REBOOKING_IN, BookingType.AUTO_REBOOKING_OUT)) {
			booking02.setBookingType(type);
			db.insertOrUpdate(booking02);
			assertNull(db.findCrossBooking(booking01));
		}
	}

	@Test
	void findCrossBooking_shouldReturnNewestCandidate() {
		BankAccess bankAccess = db.insertOrUpdate(TestDataFactory.createSampleBankAccess("55555555"));
		BankAccount sourceAccount = TestDataFactory.createAccountWithParams(bankAccess.getId(), "Source", Source.ONLINE,
				AccountType.CURRENT_ACCOUNT, AccountState.ACTIVE, "Max Mustermann", "DE12345678011");
		db.insertOrUpdate(sourceAccount);
		BankAccount targetAccount = TestDataFactory.createAccountWithParams(bankAccess.getId(), "Target", Source.ONLINE,
				AccountType.OVERNIGHT_MONEY, AccountState.ACTIVE, "Max Mustermann", "DE12345678012");
		db.insertOrUpdate(targetAccount);

		Recipient sourceRecipient = TestDataFactory.createRecipientWithParams("Target", Source.ONLINE, targetAccount.getIban());
		db.insertOrUpdate(sourceRecipient);
		Booking sourceBooking = TestDataFactory.createBookingWithParams(sourceAccount.getId(), sourceRecipient.getId(),
				"Source booking", -500, BookingType.REMOVAL);
		db.insertOrUpdate(sourceBooking);
		sourceBooking = db.getByIdFull(Booking.class, sourceBooking.getId());

		Recipient targetRecipient = TestDataFactory.createRecipientWithParams("Source", Source.ONLINE, sourceAccount.getIban());
		db.insertOrUpdate(targetRecipient);
		Booking olderCandidate = TestDataFactory.createBookingWithParams(targetAccount.getId(), targetRecipient.getId(),
				"Older candidate", 500, BookingType.DEPOSIT);
		db.insertOrUpdate(olderCandidate);
		Booking newerCandidate = TestDataFactory.createBookingWithParams(targetAccount.getId(), targetRecipient.getId(),
				"Newer candidate", 500, BookingType.DEPOSIT);
		db.insertOrUpdate(newerCandidate);

		Booking crossBooking = db.findCrossBooking(sourceBooking);

		assertNotNull(crossBooking);
		assertEquals(newerCandidate.getId(), crossBooking.getId());
		assertEquals("Newer candidate", crossBooking.getPurpose());
	}

	private boolean tableHasColumn(String tableName, String columnName) throws SQLException {
		try (Statement stmt = DBController.getConnection().createStatement();
				ResultSet rs = stmt.executeQuery("PRAGMA table_info(" + tableName + ")")) {
			while (rs.next()) {
				if (columnName.equals(rs.getString("name"))) {
					return true;
				}
			}
		}
		return false;
	}

	private void assertBookingDetailsStoredInSubTables(int bookingId) throws SQLException {
		String sql = """
				SELECT bse.sepa_customer_ref, bse.updatedAt AS sepaUpdatedAt,
					bad.add_instref, bad.bankSaldoMinor, bad.updatedAt AS additionalUpdatedAt,
					baf.foreignAmountMinor, baf.foreignCurrency, baf.exchangeRateToBaseCurrency,
					baf.updatedAt AS foreignUpdatedAt, bfe.amountMinor AS feeAmountMinor, bfe.currency AS feeCurrency,
					bfe.updatedAt AS feeUpdatedAt, bac.updatedAt AS creditcardUpdatedAt,
					bno.note, bno.review_required, bno.updatedAt AS noteUpdatedAt
				FROM bookingAdditionalSepa bse
				JOIN bookingAdditional bad ON bad.booking_id = bse.booking_id
				JOIN bookingAdditionalCreditcard bac ON bac.booking_id = bse.booking_id
				JOIN bookingAdditionalForeigncurrency baf ON baf.booking_id = bse.booking_id
				JOIN bookingAdditionalFee bfe ON bfe.booking_id = bse.booking_id
				JOIN bookingAdditionalNote bno ON bno.booking_id = bse.booking_id
				WHERE bse.booking_id = ?
				""";
		try (PreparedStatement ps = DBController.getConnection().prepareStatement(sql)) {
			ps.setInt(1, bookingId);
			try (ResultSet rs = ps.executeQuery()) {
				assertTrue(rs.next());
				assertEquals("Customer-Updated", rs.getString("sepa_customer_ref"));
				assertEquals("INST-2", rs.getString("add_instref"));
				assertEquals(345678, rs.getLong("bankSaldoMinor"));
				assertEquals(-18252, rs.getLong("foreignAmountMinor"));
				assertEquals(Currency.PLN.getDbStateId(), rs.getInt("foreignCurrency"));
				assertEquals(0, new BigDecimal("0.214880561").compareTo(rs.getBigDecimal("exchangeRateToBaseCurrency")));
				assertEquals(123, rs.getLong("feeAmountMinor"));
				assertEquals(Currency.EUR.getDbStateId(), rs.getInt("feeCurrency"));
				assertEquals("Beleg anfordern", rs.getString("note"));
				assertTrue(rs.getBoolean("review_required"));
				assertNotNull(rs.getString("sepaUpdatedAt"));
				assertNotNull(rs.getString("additionalUpdatedAt"));
				assertNotNull(rs.getString("creditcardUpdatedAt"));
				assertNotNull(rs.getString("foreignUpdatedAt"));
				assertNotNull(rs.getString("feeUpdatedAt"));
				assertNotNull(rs.getString("noteUpdatedAt"));
				assertFalse(rs.next());
			}
		}
	}

	private void assertBookingFullUpdatedAtIsNewestDetailTimestamp(int bookingId) throws SQLException {
		String sql = """
				SELECT b.updatedAt AS bookingUpdatedAt,
					bse.updatedAt AS sepaUpdatedAt,
					bad.updatedAt AS additionalUpdatedAt,
					bac.updatedAt AS creditcardUpdatedAt,
					baf.updatedAt AS foreignUpdatedAt,
					bfe.updatedAt AS feeUpdatedAt,
					bno.updatedAt AS noteUpdatedAt,
					bf.updatedAt AS fullUpdatedAt
				FROM booking b
				LEFT JOIN bookingAdditionalSepa bse ON bse.booking_id = b.id
				LEFT JOIN bookingAdditional bad ON bad.booking_id = b.id
				LEFT JOIN bookingAdditionalCreditcard bac ON bac.booking_id = b.id
				LEFT JOIN bookingAdditionalForeigncurrency baf ON baf.booking_id = b.id
				LEFT JOIN bookingAdditionalFee bfe ON bfe.booking_id = b.id
				LEFT JOIN bookingAdditionalNote bno ON bno.booking_id = b.id
				JOIN bookingFull bf ON bf.id = b.id
				WHERE b.id = ?
				""";
		try (PreparedStatement ps = DBController.getConnection().prepareStatement(sql)) {
			ps.setInt(1, bookingId);
			try (ResultSet rs = ps.executeQuery()) {
				assertTrue(rs.next());
				String bookingUpdatedAt = rs.getString("bookingUpdatedAt");
				String sepaUpdatedAt = rs.getString("sepaUpdatedAt");
				String additionalUpdatedAt = rs.getString("additionalUpdatedAt");
				String creditcardUpdatedAt = rs.getString("creditcardUpdatedAt");
				String noteUpdatedAt = rs.getString("noteUpdatedAt");
				String foreignUpdatedAt = rs.getString("foreignUpdatedAt");
				String feeUpdatedAt = rs.getString("feeUpdatedAt");
				String newestUpdatedAt = newest(bookingUpdatedAt, sepaUpdatedAt, additionalUpdatedAt,
						creditcardUpdatedAt, noteUpdatedAt, foreignUpdatedAt, feeUpdatedAt);

				assertEquals(newestUpdatedAt, rs.getString("fullUpdatedAt"));
			}
		}
	}

	private static void assertBookingRelations(Booking booking, Recipient expectedRecipient, Category expectedCategory) {
		Recipient recipient = booking.getRecipient();
		assertNotNull(recipient);
		assertEquals(expectedRecipient.getId(), recipient.getId());
		assertEquals(expectedRecipient.getName(), recipient.getName());
		assertEquals(expectedRecipient.getIban(), recipient.getIban());
		assertEquals(expectedRecipient.getBic(), recipient.getBic());
		assertEquals(expectedRecipient.getAccountNumber(), recipient.getAccountNumber());
		assertEquals(expectedRecipient.getBlz(), recipient.getBlz());
		assertEquals(expectedRecipient.getBank(), recipient.getBank());
		assertEquals(expectedRecipient.getSource(), recipient.getSource());
		assertEquals(expectedRecipient.getNote(), recipient.getNote());
		assertEquals(expectedRecipient.isDefault(), recipient.isDefault());
		assertEquals(expectedRecipient.getUpdatedAt(), recipient.getUpdatedAt());

		Category category = booking.getCategory();
		assertNotNull(category);
		assertEquals(expectedCategory.getId(), category.getId());
		assertEquals(expectedCategory.getName(), category.getName());
		assertEquals(expectedCategory.getParentId(), category.getParentId());
		assertEquals(expectedCategory.getFullName(), category.getFullName());
		assertEquals(expectedCategory.getUpdatedAt(), category.getUpdatedAt());
	}

	private String newest(String first, String... others) {
		String newest = first;
		for (String candidate : others) {
			if (candidate != null && candidate.compareTo(newest) > 0) {
				newest = candidate;
			}
		}
		return newest;
	}

	private void assertBookingDetailCounts(int bookingId, int expectedSepaCount, int expectedAdditionalCount, int expectedNoteCount,
			int expectedCreditcardCount)
			throws SQLException {
		assertEquals(expectedSepaCount, countBookingDetailRows("bookingAdditionalSepa", bookingId));
		assertEquals(expectedAdditionalCount, countBookingDetailRows("bookingAdditional", bookingId));
		assertEquals(expectedNoteCount, countBookingDetailRows("bookingAdditionalNote", bookingId));
		assertEquals(expectedCreditcardCount, countBookingDetailRows("bookingAdditionalCreditcard", bookingId));
	}

	private int countBookingDetailRows(String tableName, int bookingId) throws SQLException {
		String sql = "SELECT COUNT(*) AS count FROM " + tableName + " WHERE booking_id = ?";
		try (PreparedStatement ps = DBController.getConnection().prepareStatement(sql)) {
			ps.setInt(1, bookingId);
			try (ResultSet rs = ps.executeQuery()) {
				assertTrue(rs.next());
				return rs.getInt("count");
			}
		}
	}

}
