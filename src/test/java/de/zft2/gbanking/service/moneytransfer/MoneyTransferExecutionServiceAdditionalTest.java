package de.zft2.gbanking.service.moneytransfer;

import static de.zft2.gbanking.testdata.DateAssertions.assertToday;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Month;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.kapott.hbci.GV.HBCIJob;
import org.kapott.hbci.GV_Result.GVRDauerEdit;
import org.kapott.hbci.GV_Result.GVRInstUebSEPA;
import org.kapott.hbci.GV_Result.GVRStatus;
import org.kapott.hbci.GV_Result.HBCIJobResult;
import org.kapott.hbci.GV_Result.HBCIJobResultImpl;
import org.kapott.hbci.exceptions.HBCI_Exception;
import org.kapott.hbci.callback.HBCICallbackConsole;
import org.kapott.hbci.manager.HBCIHandler;
import org.kapott.hbci.manager.HBCIUtils;
import org.kapott.hbci.passport.HBCIPassport;
import org.kapott.hbci.passport.HBCIPassportInternal;
import org.kapott.hbci.status.HBCIDialogStatus;
import org.kapott.hbci.status.HBCIExecStatus;
import org.kapott.hbci.status.HBCIMsgStatus;
import org.kapott.hbci.status.HBCIRetVal;
import org.kapott.hbci.status.HBCIStatus;
import org.kapott.hbci.structures.Konto;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;

import de.zft2.gbanking.BaseMessagesDb;
import de.zft2.gbanking.db.dao.BankAccess;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.enu.ForeignChargeBearer;
import de.zft2.gbanking.db.dao.enu.MoneyTransferStatus;
import de.zft2.gbanking.db.dao.enu.OrderType;
import de.zft2.gbanking.db.dao.enu.SepaCancellationCode;
import de.zft2.gbanking.db.dao.enu.SepaOrderStatus;
import de.zft2.gbanking.db.dao.enu.StandingorderMode;
import de.zft2.gbanking.db.dao.MoneyTransfer;
import de.zft2.gbanking.db.dao.MoneyTransferForeign;
import de.zft2.gbanking.db.dao.MoneyTransferProtocol;
import de.zft2.gbanking.db.dao.Recipient;
import de.zft2.gbanking.db.DBController;
import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.hbci.GBankingHBCICallback;
import de.zft2.gbanking.hbci.HbciOperationCancelledException;
import de.zft2.gbanking.messages.Messages;
import de.zft2.gbanking.service.bankaccess.BankAccessService;
import de.zft2.gbanking.service.BankingCapabilityService;
import de.zft2.gbanking.service.GBankingService;
import de.zft2.gbanking.service.Service;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.service.ServiceStubbingUtil;
import de.zft2.gbanking.testdata.TestDataFactory;
import de.zft2.gbanking.testdata.HbciParameterTestDataFactory;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MoneyTransferExecutionServiceAdditionalTest {

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();

	private static final List<Class<? extends Service>> SERVICES_TO_STUB = List.of(GBankingService.class, BankAccessService.class,
			MoneyTransferService.class);

	private final DBController dbController = database.controller();

	@BeforeEach
	void setUp() {
		ServiceStubbingUtil.initStubbedServicesInContext(SERVICES_TO_STUB);
	}

	@AfterEach
	void tearDown() {
		ServiceStubbingUtil.unloadStubbedServicesInContext(SERVICES_TO_STUB);
		ServiceRegistry.removeService(BankingCapabilityService.class);
	}

	@Test
	void supportsTransferOrderType_shouldRejectWhenNoBusinessCasesAreConfigured() {
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();

		BankAccess bankAccess = insertBankAccessWithBpd("HKCCS", "HKIPZ");
		BankAccount bankAccount = TestDataFactory.createForBankAccess(bankAccess.getId());

		assertFalse(service.supportsTransferOrderType(bankAccount, OrderType.TRANSFER));
		bankAccount.setAllowedBusinessCases(List.of());
		assertFalse(service.supportsTransferOrderType(bankAccount, OrderType.REALTIME_TRANSFER));
	}

	@Test
	void supportsTransferOrderType_shouldRejectNullAndBlankOnlyBusinessCases() {
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		BankAccess bankAccess = insertBankAccessWithBpd("HKCCS");
		BankAccount bankAccount = TestDataFactory.createForBankAccess(bankAccess.getId());
		bankAccount.setAllowedBusinessCases(List.of(TestDataFactory.createBusinessCase(null), TestDataFactory.createBusinessCase("   ")));

		assertFalse(service.supportsTransferOrderType(null, OrderType.TRANSFER));
		assertFalse(service.supportsTransferOrderType(bankAccount, null));
		assertFalse(service.supportsTransferOrderType(bankAccount, OrderType.TRANSFER));
	}

	@Test
	void supportsTransferOrderType_shouldAcceptAlternativeHbciBusinessCaseCodes() {
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		BankAccess bankAccess = insertBankAccessWithBpd("HKCCS", "HKIPZ", "HKEIL", "HKCSE", "HKCDE", "HKAUB");
		BankAccount bankAccount = TestDataFactory.createForBankAccess(bankAccess.getId());
		bankAccount.setAllowedBusinessCases(List.of(TestDataFactory.createBusinessCase("hkccs"), TestDataFactory.createBusinessCase("HKIPZ"), TestDataFactory.createBusinessCase(" hkcse "),
				TestDataFactory.createBusinessCase("HKCDE"), TestDataFactory.createBusinessCase("HKAUB"), TestDataFactory.createBusinessCase("HKEIL")));

		assertTrue(service.supportsTransferOrderType(bankAccount, OrderType.TRANSFER));
		assertTrue(service.supportsTransferOrderType(bankAccount, OrderType.REALTIME_TRANSFER));
		assertTrue(service.supportsTransferOrderType(bankAccount, OrderType.URGENT_TRANSFER));
		assertTrue(service.supportsTransferOrderType(bankAccount, OrderType.SCHEDULED_TRANSFER));
		assertTrue(service.supportsTransferOrderType(bankAccount, OrderType.STANDING_ORDER));
		assertTrue(service.supportsTransferOrderType(bankAccount, OrderType.FOREIGN_TRANSFER));
	}

	@Test
	void createTransferJob_shouldConfigureScheduledTransferJob() throws Exception {
		BankAccessService hbciSupport = ServiceRegistry.getService(BankAccessService.class);
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		HBCIHandler handle = mock(HBCIHandler.class);
		@SuppressWarnings("unchecked")
		HBCIJob<HBCIJobResult> job = mock(HBCIJob.class);
		when(hbciSupport.newHbciJob(handle, "TermUebSEPA")).thenReturn(job);

		LocalDate executionDate = LocalDate.of(2026, Month.MAY, 10);
		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.SCHEDULED_TRANSFER);
		moneyTransfer.setExecutionDate(executionDate);
		Konto senderAccount = new Konto();
		Konto recipientAccount = createRecipientAccount();

		HBCIJob<?> createdJob = (HBCIJob<?>) invokePrivate(service, "createTransferJob",
				new Class<?>[] { HBCIHandler.class, MoneyTransfer.class, Konto.class, Konto.class }, handle, moneyTransfer, senderAccount, recipientAccount);

		assertSame(job, createdJob);
		verify(job).setParam("src", senderAccount);
		verify(job).setParam("dst", recipientAccount);
		verify(job).setParam("btg.value", "12.34");
		verify(job).setParam("btg.curr", "EUR");
		verify(job).setParam("usage", "Test purpose");
		verify(job).setParam("date", toUtilDate(executionDate));
	}

	@Test
	void createTransferJob_shouldConfigureStandingOrderParams() throws Exception {
		BankAccessService hbciSupport = ServiceRegistry.getService(BankAccessService.class);
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		HBCIHandler handle = mock(HBCIHandler.class);
		@SuppressWarnings("unchecked")
		HBCIJob<HBCIJobResult> job = mock(HBCIJob.class);
		when(hbciSupport.newHbciJob(handle, "DauerSEPANew")).thenReturn(job);

		LocalDate firstDate = LocalDate.of(2026, Month.JUNE, 30);
		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.STANDING_ORDER);
		moneyTransfer.setExecutionDate(firstDate);
		moneyTransfer.setExecutionDay(31);
		moneyTransfer.setStandingorderMode(StandingorderMode.ANNUALLY);

		invokePrivate(service, "createTransferJob", new Class<?>[] { HBCIHandler.class, MoneyTransfer.class, Konto.class, Konto.class }, handle,
				moneyTransfer, new Konto(), new Konto());

		verify(job).setParam("firstdate", toUtilDate(firstDate));
		verify(job).setParam("timeunit", "M");
		verify(job).setParam("turnus", "12");
		verify(job).setParam("execday", "31");
	}

	@Test
	void createTransferJob_shouldConfigureScheduledTransferEditJob() throws Exception {
		BankAccessService hbciSupport = ServiceRegistry.getService(BankAccessService.class);
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		HBCIHandler handle = mock(HBCIHandler.class);
		@SuppressWarnings("unchecked")
		HBCIJob<HBCIJobResult> job = mock(HBCIJob.class);
		when(hbciSupport.newHbciJob(handle, "TermUebSEPAEdit")).thenReturn(job);
		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.SCHEDULED_TRANSFER);
		moneyTransfer.setExecutionDate(LocalDate.of(2026, Month.JUNE, 30));
		moneyTransfer.setMoneytransferStatus(MoneyTransferStatus.CHANGED);
		moneyTransfer.setBankOrderId("scheduled-edit-1");

		invokePrivate(service, "createTransferJob", new Class<?>[] { HBCIHandler.class, MoneyTransfer.class, Konto.class, Konto.class }, handle,
				moneyTransfer, new Konto(), new Konto());

		verify(job).setParam("orderid", "scheduled-edit-1");
	}

	@Test
	void createTransferJob_shouldConfigureStandingOrderDeleteJob() throws Exception {
		BankAccessService hbciSupport = ServiceRegistry.getService(BankAccessService.class);
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		HBCIHandler handle = mock(HBCIHandler.class);
		@SuppressWarnings("unchecked")
		HBCIJob<HBCIJobResult> job = mock(HBCIJob.class);
		when(hbciSupport.newHbciJob(handle, "DauerSEPADel")).thenReturn(job);
		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.STANDING_ORDER);
		moneyTransfer.setExecutionDate(LocalDate.of(2026, Month.JUNE, 30));
		moneyTransfer.setExecutionDay(15);
		moneyTransfer.setStandingorderMode(StandingorderMode.MONTHLY);
		moneyTransfer.setMoneytransferStatus(MoneyTransferStatus.DELETE_PENDING);
		moneyTransfer.setBankOrderId("standing-delete-1");

		invokePrivate(service, "createTransferJob", new Class<?>[] { HBCIHandler.class, MoneyTransfer.class, Konto.class, Konto.class }, handle,
				moneyTransfer, new Konto(), new Konto());

		verify(job).setParam("orderid", "standing-delete-1");
	}

	@Test
	void resolveJobName_shouldMapAllExistingBankOrderOperations() throws Exception {
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();

		assertEquals("TermUebSEPAEdit", invokePrivate(service, "resolveJobName",
				new Class<?>[] { OrderType.class, BankOrderOperation.class }, OrderType.SCHEDULED_TRANSFER, BankOrderOperation.EDIT));
		assertEquals("TermUebSEPADel", invokePrivate(service, "resolveJobName",
				new Class<?>[] { OrderType.class, BankOrderOperation.class }, OrderType.SCHEDULED_TRANSFER, BankOrderOperation.DELETE));
		assertEquals("DauerSEPAEdit", invokePrivate(service, "resolveJobName",
				new Class<?>[] { OrderType.class, BankOrderOperation.class }, OrderType.STANDING_ORDER, BankOrderOperation.EDIT));
		assertEquals("DauerSEPADel", invokePrivate(service, "resolveJobName",
				new Class<?>[] { OrderType.class, BankOrderOperation.class }, OrderType.STANDING_ORDER, BankOrderOperation.DELETE));
	}

	@Test
	void createTransferJob_shouldConfigureForeignTransferJob() throws Exception {
		BankAccessService hbciSupport = ServiceRegistry.getService(BankAccessService.class);
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		HBCIHandler handle = mock(HBCIHandler.class);
		@SuppressWarnings("unchecked")
		HBCIJob<HBCIJobResult> job = mock(HBCIJob.class);
		when(hbciSupport.newHbciJob(handle, "UebForeign")).thenReturn(job);

		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.FOREIGN_TRANSFER);
		moneyTransfer.setCurrency("USD");
		moneyTransfer.getRecipient().setBank("Foreign Recipient Bank");
		MoneyTransferForeign foreignTransfer = new MoneyTransferForeign();
		foreignTransfer.setRecipientCountry("US");
		foreignTransfer.setRecipientAccountNumber("123456789");
		foreignTransfer.setRecipientBankCode("021000021");
		foreignTransfer.setRecipientSubAccount("01");
		foreignTransfer.setChargeBearer(ForeignChargeBearer.SENDER);
		moneyTransfer.setForeignTransfer(foreignTransfer);

		HBCIJob<?> createdJob = (HBCIJob<?>) invokePrivate(service, "createTransferJob",
				new Class<?>[] { HBCIHandler.class, MoneyTransfer.class, Konto.class, Konto.class }, handle, moneyTransfer, new Konto(), new Konto());

		assertSame(job, createdJob);
		verify(job).setParam("btg.curr", "USD");
		verify(job).setParam("dst.kiname", "Foreign Recipient Bank");
		verify(job).setParam("kostentraeger", "2");
	}

	@Test
	void createTransferJob_shouldConfigureUrgentTransferJob() throws Exception {
		BankAccessService hbciSupport = ServiceRegistry.getService(BankAccessService.class);
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		HBCIHandler handle = mock(HBCIHandler.class);
		@SuppressWarnings("unchecked")
		HBCIJob<HBCIJobResult> job = mock(HBCIJob.class);
		when(hbciSupport.newHbciJob(handle, "UebEil")).thenReturn(job);

		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.URGENT_TRANSFER);
		invokePrivate(service, "createTransferJob", new Class<?>[] { HBCIHandler.class, MoneyTransfer.class, Konto.class, Konto.class }, handle,
				moneyTransfer, new Konto(), new Konto());

		verify(job).setParam("name", "Recipient Name");
		verify(job).setParam("usage0", "Test purpose");
		verify(job, never()).setParam("usage", "Test purpose");
	}

	@Test
	void createTransferJob_shouldRejectIncompleteStandingOrder() {
		BankAccessService hbciSupport = ServiceRegistry.getService(BankAccessService.class);
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		HBCIHandler handle = mock(HBCIHandler.class);
		@SuppressWarnings("unchecked")
		HBCIJob<HBCIJobResult> job = mock(HBCIJob.class);
		when(hbciSupport.newHbciJob(handle, "DauerSEPANew")).thenReturn(job);
		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.STANDING_ORDER);
		moneyTransfer.setExecutionDate(LocalDate.of(2026, Month.JUNE, 30));
		moneyTransfer.setExecutionDay(null);
		moneyTransfer.setStandingorderMode(StandingorderMode.MONTHLY);

		Konto sender = new Konto();
		Konto recipient = new Konto();

		GBankingException exception = assertThrows(GBankingException.class, () -> {
			invokePrivate(service, "createTransferJob",
					new Class<?>[] { HBCIHandler.class, MoneyTransfer.class, Konto.class, Konto.class }, handle, moneyTransfer, sender, recipient);
		});
		assertTrue(exception.getMessage().contains(fieldLabel("UI_LABEL_DAY")));
	}

	@Test
	void createTransferJob_shouldRejectIncompleteScheduledTransferWithFieldName() {
		BankAccessService hbciSupport = ServiceRegistry.getService(BankAccessService.class);
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		HBCIHandler handle = mock(HBCIHandler.class);
		@SuppressWarnings("unchecked")
		HBCIJob<HBCIJobResult> job = mock(HBCIJob.class);
		when(hbciSupport.newHbciJob(handle, "TermUebSEPA")).thenReturn(job);
		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.SCHEDULED_TRANSFER);
		moneyTransfer.setExecutionDate(null);

		Konto sender = new Konto();
		Konto recipient = new Konto();

		GBankingException exception = assertThrows(GBankingException.class, () -> invokePrivate(service, "createTransferJob",
				new Class<?>[] { HBCIHandler.class, MoneyTransfer.class, Konto.class, Konto.class }, handle, moneyTransfer, sender, recipient));
		assertTrue(exception.getMessage().contains(fieldLabel("UI_LABEL_EXECUTION_DATE")));
	}

	@Test
	void createTransferJob_shouldRejectIncompleteForeignTransferWithFieldName() {
		BankAccessService hbciSupport = ServiceRegistry.getService(BankAccessService.class);
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		HBCIHandler handle = mock(HBCIHandler.class);
		@SuppressWarnings("unchecked")
		HBCIJob<HBCIJobResult> job = mock(HBCIJob.class);
		when(hbciSupport.newHbciJob(handle, "UebForeign")).thenReturn(job);
		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.FOREIGN_TRANSFER);
		moneyTransfer.getRecipient().setBank(null);

		Konto sender = new Konto();
		Konto recipient = new Konto();

		GBankingException exception = assertThrows(GBankingException.class, () -> invokePrivate(service, "createTransferJob",
				new Class<?>[] { HBCIHandler.class, MoneyTransfer.class, Konto.class, Konto.class }, handle, moneyTransfer, sender, recipient));
		assertTrue(exception.getMessage().contains(fieldLabel("UI_LABEL_BANK")));
	}

	@Test
	void createTransferJob_shouldRejectIncompleteUrgentTransferWithFieldName() {
		BankAccessService hbciSupport = ServiceRegistry.getService(BankAccessService.class);
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		HBCIHandler handle = mock(HBCIHandler.class);
		@SuppressWarnings("unchecked")
		HBCIJob<HBCIJobResult> job = mock(HBCIJob.class);
		when(hbciSupport.newHbciJob(handle, "UebEil")).thenReturn(job);
		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.URGENT_TRANSFER);
		moneyTransfer.getRecipient().setName(null);

		Konto sender = new Konto();
		Konto recipient = new Konto();

		GBankingException exception = assertThrows(GBankingException.class, () -> invokePrivate(service, "createTransferJob",
				new Class<?>[] { HBCIHandler.class, MoneyTransfer.class, Konto.class, Konto.class }, handle, moneyTransfer, sender, recipient));
		assertTrue(exception.getMessage().contains(fieldLabel("UI_LABEL_TRANSFER_RECIPIENT")));
	}

	@Test
	void createRecipientAccount_shouldMapRecipientFieldsToHbciKonto() throws Exception {
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.TRANSFER);

		Konto recipientAccount = (Konto) invokePrivate(service, "createRecipientAccount", new Class<?>[] { MoneyTransfer.class }, moneyTransfer);

		assertEquals("Recipient Name", recipientAccount.name);
		assertEquals("DE12345678901234567890", recipientAccount.iban);
		assertEquals("TESTDEFFXXX", recipientAccount.bic);
		assertEquals("DE", recipientAccount.country);
	}

	@Test
	void createRecipientAccount_shouldMapGermanIbanToNationalFieldsForUrgentTransfer() throws Exception {
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.URGENT_TRANSFER);
		moneyTransfer.getRecipient().setIban("DE89370400440532013000");
		moneyTransfer.getRecipient().setBic(null);

		Konto recipientAccount = (Konto) invokePrivate(service, "createRecipientAccount", new Class<?>[] { MoneyTransfer.class }, moneyTransfer);

		assertEquals("DE89370400440532013000", recipientAccount.iban);
		assertEquals("37040044", recipientAccount.blz);
		assertEquals("0532013000", recipientAccount.number);
		assertEquals("DE", recipientAccount.country);
	}

	@Test
	void createRecipientAccount_shouldMapForeignNationalAccountFields() throws Exception {
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.FOREIGN_TRANSFER);
		moneyTransfer.getRecipient().setIban(null);
		MoneyTransferForeign foreignTransfer = new MoneyTransferForeign();
		foreignTransfer.setRecipientCountry("US");
		foreignTransfer.setRecipientAccountNumber("123456789");
		foreignTransfer.setRecipientBankCode("021000021");
		foreignTransfer.setRecipientSubAccount("01");
		moneyTransfer.setForeignTransfer(foreignTransfer);

		Konto recipientAccount = (Konto) invokePrivate(service, "createRecipientAccount", new Class<?>[] { MoneyTransfer.class }, moneyTransfer);

		assertEquals("US", recipientAccount.country);
		assertEquals("123456789", recipientAccount.number);
		assertEquals("021000021", recipientAccount.blz);
		assertEquals("01", recipientAccount.subnumber);
	}

	@Test
	void standingOrderHelpers_shouldMapModesAndFormatExecutionDays() throws Exception {
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();

		assertEquals("1", invokePrivate(service, "determineStandingOrderTurnus", new Class<?>[] { StandingorderMode.class }, StandingorderMode.MONTHLY));
		assertEquals("2", invokePrivate(service, "determineStandingOrderTurnus", new Class<?>[] { StandingorderMode.class }, StandingorderMode.BIMONTHLY));
		assertEquals("3", invokePrivate(service, "determineStandingOrderTurnus", new Class<?>[] { StandingorderMode.class }, StandingorderMode.QUARTERLY));
		assertEquals("6",
				invokePrivate(service, "determineStandingOrderTurnus", new Class<?>[] { StandingorderMode.class }, StandingorderMode.SEMI_ANNUALLY));
		assertEquals("12", invokePrivate(service, "determineStandingOrderTurnus", new Class<?>[] { StandingorderMode.class }, StandingorderMode.ANNUALLY));

		assertEquals("01", invokePrivate(service, "formatStandingOrderExecutionDay", new Class<?>[] { Integer.class }, 1));
		assertEquals("09", invokePrivate(service, "formatStandingOrderExecutionDay", new Class<?>[] { Integer.class }, 9));
		assertEquals("30", invokePrivate(service, "formatStandingOrderExecutionDay", new Class<?>[] { Integer.class }, 30));
		assertEquals("31", invokePrivate(service, "formatStandingOrderExecutionDay", new Class<?>[] { Integer.class }, 31));
		assertEquals("31", invokePrivate(service, "formatStandingOrderExecutionDay", new Class<?>[] { Integer.class }, 99));
		assertNull(invokePrivate(service, "formatStandingOrderExecutionDay", new Class<?>[] { Integer.class }, new Object[] { null }));
	}

	@Test
	void updateMoneyTransferAfterExecution_shouldSetTransferSentAndExecutionDate() throws Exception {
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.TRANSFER);
		LocalDate before = LocalDate.now(ZoneId.systemDefault());

		applyExecutionOutcome(service, moneyTransfer, BankOrderOperation.CREATE, mock(GBankingHBCICallback.class),
				mock(HBCIExecStatus.class), null, "SUCCESS");

		assertEquals(MoneyTransferStatus.SENT, moneyTransfer.getMoneytransferStatus());
		assertToday(before, moneyTransfer.getExecutionDate());
	}

	@Test
	void updateMoneyTransferAfterExecution_shouldExtractInstantPaymentResponse() throws Exception {
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.REALTIME_TRANSFER);
		GVRInstUebSEPA result = new GVRInstUebSEPA();
		result.setOrderId("instant-4711");
		result.setOrderStatus("3");
		result.setCancellationCode("4");

		Object response = applyExecutionOutcome(service, moneyTransfer, BankOrderOperation.CREATE, mock(GBankingHBCICallback.class),
				mock(HBCIExecStatus.class), result, "SUCCESS");

		assertEquals("instant-4711", moneyTransfer.getBankOrderId());
		assertEquals(SepaOrderStatus.PROCESSING, invokePrivate(response, "sepaOrderStatus", new Class<?>[0]));
		assertEquals(SepaCancellationCode.RECALL, invokePrivate(response, "sepaCancellationCode", new Class<?>[0]));
	}

	@Test
	void assessExecution_shouldMarkSuccessfulJobWithFailedDialogEndAsUncertain() throws Exception {
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.REALTIME_TRANSFER);
		GVRInstUebSEPA result = successfulInstantPaymentResult("instant-4711", "3");
		HBCIExecStatus executionStatus = createDialogEndFailureStatus();
		Object bankResponse = invokePrivate(service, "extractBankResponse",
				new Class<?>[] { BankOrderOperation.class, HBCIJobResult.class }, BankOrderOperation.CREATE, result);

		Object outcome = invokePrivate(service, "assessExecution",
				new Class<?>[] { BankOrderOperation.class, HBCIExecStatus.class, HBCIJobResult.class, bankResponse.getClass(), boolean.class,
						boolean.class },
				BankOrderOperation.CREATE, executionStatus, result, bankResponse, false, false);
		applyExecutionOutcome(service, moneyTransfer, BankOrderOperation.CREATE, mock(GBankingHBCICallback.class),
				executionStatus, result, outcome.toString());

		assertEquals("UNCERTAIN", outcome.toString());
		assertEquals(MoneyTransferStatus.UNCERTAIN, moneyTransfer.getMoneytransferStatus());
		assertEquals("instant-4711", moneyTransfer.getBankOrderId());
		assertTrue(((String) invokePrivate(bankResponse, "hbciJobId", new Class<?>[0])).matches("\\d{8}/dialog-1/2/4"));
	}

	@Test
	void assessExecution_shouldHonorFinalRejectedInstantPaymentStatus() throws Exception {
		HBCIExecStatus executionStatus = mock(HBCIExecStatus.class);
		when(executionStatus.isOK()).thenReturn(true);

		assertEquals("FAILURE",
				assessExecution(BankOrderOperation.CREATE, executionStatus, successfulInstantPaymentResult("instant-4711", "6"), false));
	}

	@Test
	void executeTransfer_shouldNotResubmitUncertainOrderAndShouldClearPin() {
		char[] pin = "secret".toCharArray();
		HbciTransferFixture fixture = prepareHbciTransfer(pin);
		fixture.moneyTransfer().setMoneytransferStatus(MoneyTransferStatus.UNCERTAIN);
		dbController.insertOrUpdate(fixture.moneyTransfer());

		assertFalse(new MoneyTransferExecutionService().executeTransfer(fixture.moneyTransfer(), fixture.bankAccount(), pin));

		verify(fixture.handle(), never()).execute();
		assertArrayCleared(pin);
	}

	@Test
	void finTsStatusProtocolService_shouldResolveAcceptedOrderAndPersistReference() {
		BankAccount account = dbController.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		Recipient recipient = dbController.insertOrUpdate(new Recipient("Recipient Name", "DE12345678901234567890", "TESTDEFFXXX", null, null,
				"Testbank", de.zft2.gbanking.db.dao.enu.Source.MONEYTRANSFER));
		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.REALTIME_TRANSFER);
		moneyTransfer.setAccountId(account.getId());
		moneyTransfer.setRecipientId(recipient.getId());
		moneyTransfer.setMoneytransferStatus(MoneyTransferStatus.UNCERTAIN);
		moneyTransfer = dbController.insertOrUpdate(moneyTransfer);

		HBCIHandler handler = mock(HBCIHandler.class);
		Properties supportedJobs = new Properties();
		supportedJobs.setProperty(FinTsStatusProtocolService.JOB_NAME, "1");
		when(handler.getSupportedLowlevelJobs()).thenReturn(supportedJobs);
		HBCIExecStatus executionStatus = mock(HBCIExecStatus.class);
		when(executionStatus.isOK()).thenReturn(true);
		when(handler.execute()).thenReturn(executionStatus);
		GVRStatus result = successfulStatusResult("dialog-1", "2", "4", "0020");
		@SuppressWarnings("unchecked")
		HBCIJob<GVRStatus> job = mock(HBCIJob.class);
		when(job.getJobResult()).thenReturn(result);
		doReturn(job).when(ServiceRegistry.getService(BankAccessService.class)).newHbciJob(handler, FinTsStatusProtocolService.JOB_NAME);
		String hbciJobId = "20260918/dialog-1/2/4";

		MoneyTransferStatusResolution resolution = new FinTsStatusProtocolService().retrieveStatus(handler,
				mock(GBankingHBCICallback.class), moneyTransfer, hbciJobId);

		assertTrue(resolution.requestSuccessful());
		assertEquals(MoneyTransferStatus.SENT, resolution.resolvedStatus());
		assertEquals(MoneyTransferStatus.SENT, dbController.getByIdFull(MoneyTransfer.class, moneyTransfer.getId()).getMoneytransferStatus());
		MoneyTransferProtocol protocol = dbController.getAllByParent(MoneyTransferProtocol.class, moneyTransfer.getId()).get(0);
		assertEquals(hbciJobId, protocol.getHbciJobId());
		assertEquals(MoneyTransferStatus.SENT, protocol.getMoneytransferStatus());
		verify(job).setParam("jobid", hbciJobId);
		verify(job).addToQueue();
	}

	@ParameterizedTest
	@CsvSource({"UNCERTAIN,7,SENT,COMPLETED", "SENT,6,SENT,FAILED"})
	void instantPaymentStatusService_shouldRetrieveAndPersistFinalStatus(MoneyTransferStatus initialStatus, String statusCode,
			MoneyTransferStatus expectedStatus, SepaOrderStatus expectedSepaStatus) {
		BankAccount account = dbController.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		Recipient recipient = dbController.insertOrUpdate(new Recipient("Recipient Name", "DE12345678901234567890", "TESTDEFFXXX", null, null,
				"Testbank", de.zft2.gbanking.db.dao.enu.Source.MONEYTRANSFER));
		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.REALTIME_TRANSFER);
		moneyTransfer.setAccountId(account.getId());
		moneyTransfer.setRecipientId(recipient.getId());
		moneyTransfer.setMoneytransferStatus(initialStatus);
		moneyTransfer = dbController.insertOrUpdate(moneyTransfer);
		moneyTransfer.setBankOrderId("instant-4711");

		HBCIHandler handler = mock(HBCIHandler.class);
		Properties supportedJobs = new Properties();
		supportedJobs.setProperty(InstantPaymentStatusService.JOB_NAME, "1");
		when(handler.getSupportedLowlevelJobs()).thenReturn(supportedJobs);
		Properties restrictions = new Properties();
		restrictions.setProperty("suppformats", "urn:iso:std:iso:20022:tech:xsd:pain.001.001.03");
		when(handler.getLowlevelJobRestrictions(InstantPaymentStatusService.JOB_NAME)).thenReturn(restrictions);
		HBCIExecStatus executionStatus = mock(HBCIExecStatus.class);
		when(executionStatus.isOK()).thenReturn(true);
		when(handler.execute()).thenReturn(executionStatus);

		@SuppressWarnings("unchecked")
		HBCIJob<HBCIJobResult> job = mock(HBCIJob.class);
		HBCIJobResult result = mock(HBCIJobResult.class);
		Properties resultData = new Properties();
		resultData.setProperty("content.orderid", "instant-4711");
		resultData.setProperty("content.orderstatus", statusCode);
		resultData.setProperty("content.ccode", "4");
		when(result.getResultData()).thenReturn(resultData);
		when(result.isOK()).thenReturn(true);
		when(job.getJobResult()).thenReturn(result);
		BankAccessService bankAccessService = ServiceRegistry.getService(BankAccessService.class);
		when(bankAccessService.newLowlevelHbciJob(handler, InstantPaymentStatusService.JOB_NAME)).thenReturn(job);
		Konto senderAccount = new Konto();
		senderAccount.iban = "DE44500105175407324931";
		senderAccount.bic = "INGDDEFFXXX";
		GBankingHBCICallback callback = mock(GBankingHBCICallback.class);

		InstantPaymentStatusService statusService = new InstantPaymentStatusService();
		MoneyTransferStatusResolution resolution = statusService.retrieveStatusIfNecessary(handler, callback, moneyTransfer, senderAccount,
				SepaOrderStatus.PROCESSING, null);
		assertEquals(expectedSepaStatus == SepaOrderStatus.COMPLETED ? MoneyTransferStatus.SENT : MoneyTransferStatus.ERROR, resolution.resolvedStatus());
		assertTrue(statusService.retrieveStatus(handler, callback, moneyTransfer, senderAccount));

		verify(job, times(2)).setParam("My.iban", senderAccount.iban);
		verify(job, times(2)).setParam("formats.format", "urn:iso:std:iso:20022:tech:xsd:pain.001.001.03");
		verify(job, times(2)).setParam("orderid", "instant-4711");
		verify(job, times(2)).addToQueue();
		verify(callback, times(2)).registerJobDescription(same(job), anyString());
		MoneyTransferProtocol protocol = dbController.getAllByParent(MoneyTransferProtocol.class, moneyTransfer.getId()).get(0);
		assertEquals("instant-4711", protocol.getBankOrderId());
		assertEquals(expectedSepaStatus, protocol.getSepaOrderStatus());
		assertEquals(SepaCancellationCode.RECALL, protocol.getSepaCancellationCode());
		assertEquals(2, dbController.getAllByParent(MoneyTransferProtocol.class, moneyTransfer.getId()).size());
		assertEquals(expectedStatus, moneyTransfer.getMoneytransferStatus());
		assertEquals(expectedStatus, dbController.getByIdFull(MoneyTransfer.class, moneyTransfer.getId()).getMoneytransferStatus());
	}

	@Test
	void instantPaymentStatusService_shouldRestoreMissingBpdAsNullAfterFailedRefresh() {
		HBCIHandler handler = mock(HBCIHandler.class);
		HBCIPassportInternal passport = mock(HBCIPassportInternal.class);
		when(handler.getSupportedLowlevelJobs()).thenReturn(new Properties());
		when(handler.getPassport()).thenReturn(passport);
		MoneyTransfer transfer = new MoneyTransfer();
		transfer.setBankOrderId("instant-4711");

		assertFalse(new InstantPaymentStatusService().retrieveStatus(handler, null, transfer, null));

		verify(passport).setBPD(null);
		verify(passport).saveChanges();
	}

	@Test
	void instantPaymentStatusService_shouldRefreshLegacyBpdWhenBankRequestsStatusQuery() throws Exception {
		InstantPaymentStatusService service = new InstantPaymentStatusService();
		HBCIHandler handler = mock(HBCIHandler.class);
		Properties supportedJobs = new Properties();
		supportedJobs.setProperty(InstantPaymentStatusService.JOB_NAME, "1");
		when(handler.getSupportedLowlevelJobs()).thenReturn(new Properties(), supportedJobs);

		HBCIPassport passport = mock(HBCIPassport.class);
		when(passport.getBPD()).thenReturn(new Properties());
		when(handler.getPassport()).thenReturn(passport);
		HBCIDialogStatus refreshStatus = mock(HBCIDialogStatus.class);
		when(refreshStatus.isOK()).thenReturn(true);
		when(handler.refreshXPD(HBCIHandler.REFRESH_BPD)).thenReturn(refreshStatus);

		HBCIStatus jobStatus = new HBCIStatus();
		jobStatus.addRetVal(new HBCIRetVal(null, null, null, "3045", "Status query required", null));
		HBCIJobResult initialResult = mock(HBCIJobResult.class);
		when(initialResult.getJobStatus()).thenReturn(jobStatus);

		boolean refreshWhenUnsupported = (boolean) invokePrivate(service, "requiresStatusRequest",
				new Class<?>[] { SepaOrderStatus.class, HBCIJobResult.class }, null, initialResult);
		boolean supported = (boolean) invokePrivate(service, "ensureStatusRequestSupported",
				new Class<?>[] { HBCIHandler.class, boolean.class }, handler, refreshWhenUnsupported);

		assertTrue(supported);
		verify(handler).refreshXPD(HBCIHandler.REFRESH_BPD);
	}

	@Test
	void retrieveInstantPaymentStatuses_shouldRejectRegularTransfersAndClearPin() {
		char[] pin = "secret".toCharArray();

		int successfulRequests = new MoneyTransferExecutionService().retrieveInstantPaymentStatuses(
				List.of(createMoneyTransfer(OrderType.TRANSFER)), new BankAccount(), pin);

		assertEquals(0, successfulRequests);
		assertArrayEquals(new char[pin.length], pin);
	}

	@Test
	void updateMoneyTransferAfterExecution_shouldNotOverwriteScheduledExecutionDate() throws Exception {
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.SCHEDULED_TRANSFER);
		LocalDate executionDate = LocalDate.of(2026, Month.JULY, 15);
		moneyTransfer.setExecutionDate(executionDate);

		applyExecutionOutcome(service, moneyTransfer, BankOrderOperation.CREATE, mock(GBankingHBCICallback.class),
				mock(HBCIExecStatus.class), null, "SUCCESS");

		assertEquals(MoneyTransferStatus.SENT, moneyTransfer.getMoneytransferStatus());
		assertEquals(executionDate, moneyTransfer.getExecutionDate());
	}

	@Test
	void updateMoneyTransferAfterExecution_shouldSetErrorAndReportStatusFailure() throws Exception {
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.TRANSFER);
		GBankingHBCICallback callback = mock(GBankingHBCICallback.class);
		HBCIExecStatus status = mock(HBCIExecStatus.class);
		when(status.getErrorString()).thenReturn("bank rejected order");

		applyExecutionOutcome(service, moneyTransfer, BankOrderOperation.CREATE, callback, status, null, "FAILURE");

		assertEquals(MoneyTransferStatus.ERROR, moneyTransfer.getMoneytransferStatus());
		verify(callback).handleFailure("bank rejected order");
	}

	@Test
	void persistExecutionResult_shouldFinalizeSuccessfulStandingOrderEdit() throws Exception {
		BankAccount account = dbController.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		Recipient recipient = dbController.insertOrUpdate(new Recipient("Recipient Name", "DE12345678901234567890", "TESTDEFFXXX", null, null,
				"Testbank", de.zft2.gbanking.db.dao.enu.Source.MONEYTRANSFER));
		MoneyTransfer predecessor = createPersistableStandingOrder(account, recipient, MoneyTransferStatus.INVENTORY);
		predecessor.setBankOrderId("standing-old-1");
		predecessor = dbController.insertOrUpdate(predecessor);
		int predecessorId = predecessor.getId();
		MoneyTransfer changedTransfer = createPersistableStandingOrder(account, recipient, MoneyTransferStatus.CHANGED);
		changedTransfer.setBankOrderId("standing-old-1");
		changedTransfer.setHistoryorderId(predecessorId);
		changedTransfer = dbController.insertOrUpdate(changedTransfer);
		int changedTransferId = changedTransfer.getId();
		GVRDauerEdit result = new GVRDauerEdit();
		result.setOrderId("standing-new-1");
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();

		Object bankResponse = applyExecutionOutcome(service, changedTransfer, BankOrderOperation.EDIT,
				mock(GBankingHBCICallback.class), mock(HBCIExecStatus.class), result, "SUCCESS");
		LocalDateTime start = LocalDateTime.now();
		Object communicationState = createCommunicationState(start, start.plusSeconds(1));
		MoneyTransferProtocolEvaluator.Evaluation evaluation = MoneyTransferProtocolEvaluator.evaluate(true, "accepted", false, null, false);
		invokePrivate(service, "persistExecutionResult",
				new Class<?>[] { MoneyTransfer.class, BankOrderOperation.class, boolean.class, communicationState.getClass(),
						MoneyTransferStatus.class, MoneyTransferProtocolEvaluator.Evaluation.class, bankResponse.getClass() },
				changedTransfer, BankOrderOperation.EDIT, true, communicationState, MoneyTransferStatus.INVENTORY, evaluation, bankResponse);

		List<MoneyTransfer> transfers = dbController.getAllByParent(MoneyTransfer.class, account.getId());
		assertEquals(MoneyTransferStatus.SUPERSEDED,
				transfers.stream().filter(transfer -> transfer.getId() == predecessorId).findFirst().orElseThrow().getMoneytransferStatus());
		MoneyTransfer current = transfers.stream().filter(transfer -> transfer.getId() == changedTransferId).findFirst().orElseThrow();
		assertEquals(MoneyTransferStatus.INVENTORY, current.getMoneytransferStatus());
		assertEquals("standing-new-1", current.getBankOrderId());
		assertEquals(MoneyTransferStatus.INVENTORY,
				dbController.getAllByParent(MoneyTransferProtocol.class, current.getId()).get(0).getMoneytransferStatus());
	}

	@Test
	void updateMoneyTransferAfterExecution_shouldKeepFailedDeletePendingAndCompleteSuccessfulDelete() throws Exception {
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.SCHEDULED_TRANSFER);
		moneyTransfer.setMoneytransferStatus(MoneyTransferStatus.DELETE_PENDING);
		GBankingHBCICallback callback = mock(GBankingHBCICallback.class);
		HBCIExecStatus failedStatus = mock(HBCIExecStatus.class);
		when(failedStatus.getErrorString()).thenReturn("bank rejected deletion");

		applyExecutionOutcome(service, moneyTransfer, BankOrderOperation.DELETE, callback, failedStatus, null, "FAILURE");
		assertEquals(MoneyTransferStatus.DELETE_PENDING, moneyTransfer.getMoneytransferStatus());

		applyExecutionOutcome(service, moneyTransfer, BankOrderOperation.DELETE, callback, mock(HBCIExecStatus.class), null, "SUCCESS");
		assertEquals(MoneyTransferStatus.DELETED, moneyTransfer.getMoneytransferStatus());
	}

	@Test
	void applyRecipientNameFromVoP_shouldPersistCorrectedRecipientAndAssignItToOrder() throws Exception {
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		Recipient originalRecipient = dbController.insertOrUpdate(new Recipient("Wrong Recipient", "DE12345678901234567890", "TESTDEFFXXX", null, null,
				"Testbank", de.zft2.gbanking.db.dao.enu.Source.MANUELL));
		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.TRANSFER);
		moneyTransfer.setRecipient(originalRecipient);
		moneyTransfer.setRecipientId(originalRecipient.getId());
		GBankingHBCICallback callback = mock(GBankingHBCICallback.class);
		when(callback.getConfirmedRecipientName()).thenReturn("Correct Recipient");

		invokePrivate(service, "applyRecipientNameFromVoP", new Class<?>[] { MoneyTransfer.class, GBankingHBCICallback.class }, moneyTransfer, callback);

		assertEquals("Correct Recipient", moneyTransfer.getRecipient().getName());
		assertEquals(moneyTransfer.getRecipient().getId(), moneyTransfer.getRecipientId());
		assertEquals(1, dbController.getAll(Recipient.class).size());
	}

	@Test
	void executeTransfer_shouldRunHbciOrderAfterCallbackAndPersistSentStatus() {
		char[] pin = "1234".toCharArray();
		HbciTransferFixture fixture = prepareHbciTransfer(pin);
		MoneyTransfer moneyTransfer = fixture.moneyTransfer();
		Recipient recipient = moneyTransfer.getRecipient();
		HBCIJob<HBCIJobResult> job = fixture.job();
		stubSuccessfulExecution(fixture);

		try (MockedConstruction<GBankingHBCICallback> callbacks = mockConstruction(GBankingHBCICallback.class)) {
			MoneyTransferExecutionResult result = new MoneyTransferExecutionService().executeTransferWithResult(moneyTransfer, fixture.bankAccount(), pin);

			ArgumentCaptor<Konto> recipientCaptor = ArgumentCaptor.forClass(Konto.class);
			assertEquals(new MoneyTransferExecutionResult(true, false), result);
			assertArrayCleared(pin);
			verify(job).setParam("src", fixture.senderAccount());
			verify(job).setParam(eq("dst"), recipientCaptor.capture());
			verify(job).setParam("btg.value", "12.34");
			verify(job).setParam("btg.curr", "EUR");
			verify(job).setParam("usage", "Test purpose");
			verify(job).addToQueue();
			verify(fixture.handle()).execute();
			verify(callbacks.constructed().get(0)).startStatusDialog();
			verify(callbacks.constructed().get(0)).finishStatusDialog();
			verify(fixture.passport()).close();
			assertEquals(recipient.getIban(), recipientCaptor.getValue().iban);
			assertEquals(recipient.getBic(), recipientCaptor.getValue().bic);
			assertEquals(recipient.getName(), recipientCaptor.getValue().name);
			assertExecutionResult(fixture, MoneyTransferStatus.SENT);
			List<MoneyTransferProtocol> protocols = dbController.getAllByParent(MoneyTransferProtocol.class, moneyTransfer.getId());
			assertNotNull(protocols.get(0).getTimeStart());
			assertNotNull(protocols.get(0).getTimeFinish());
			assertEquals(de.zft2.gbanking.db.dao.enu.MoneyTransferProtocolResultStatus.SUCCESS, protocols.get(0).getResultStatus());
			assertTrue(protocols.get(0).isPinOk());
			assertNull(protocols.get(0).getProtocolText());
		}
	}

	@ParameterizedTest
	@CsvSource({"status, 9942: Anmeldedaten sind ungueltig", "job, PIN gesperrt",
			"exception, PIN gesperrt", "initialization, 9942: Anmeldedaten sind ungueltig"})
	void executeTransferWithResult_shouldPropagateInvalidCredentialsAndClearPin(String source, String feedback) {
		char[] pin = "1234".toCharArray();
		HbciTransferFixture fixture = prepareHbciTransfer(pin);
		HBCIExecStatus status = mock(HBCIExecStatus.class);
		HBCIJobResult result = mock(HBCIJobResult.class);
		HBCIStatus jobStatus = mock(HBCIStatus.class);
		when(result.getJobStatus()).thenReturn(jobStatus);
		when(fixture.job().getJobResult()).thenReturn(result);
		when(fixture.handle().execute()).thenReturn(status);
		switch (source) {
		case "status" -> when(status.getErrorString()).thenReturn(feedback);
		case "job" -> when(jobStatus.toString()).thenReturn(feedback);
		case "exception" -> when(fixture.handle().execute()).thenThrow(new HBCI_Exception(feedback));
		case "initialization" -> doThrow(new HBCI_Exception(feedback)).when(ServiceRegistry.getService(BankAccessService.class))
				.initBankAccess(any(BankAccount.class), same(pin));
		default -> throw new IllegalArgumentException(source);
		}

		try (var callbacks = mockConstruction(GBankingHBCICallback.class)) {
			assertEquals(new MoneyTransferExecutionResult(false, true),
					new MoneyTransferExecutionService().executeTransferWithResult(fixture.moneyTransfer(), fixture.bankAccount(), pin));
			if (source.equals("exception")) {
				verify(callbacks.constructed().get(0)).handleException(any(HBCI_Exception.class));
				assertExecutionResult(fixture, MoneyTransferStatus.UNCERTAIN);
			}
		}
		assertArrayCleared(pin);
	}

	@Test
	void executeTransfer_shouldExcludeRejectedInstantStatusFromSuccessfulFollowUps() {
		char[] pin = "1234".toCharArray();
		HbciTransferFixture fixture = prepareHbciTransfer(pin);
		fixture.moneyTransfer().setOrderType(OrderType.REALTIME_TRANSFER);
		dbController.insertOrUpdate(fixture.moneyTransfer());
		when(ServiceRegistry.getService(BankingCapabilityService.class).supportsTransferOrderType(any(BankAccount.class), eq(OrderType.REALTIME_TRANSFER)))
				.thenReturn(true);
		doReturn(fixture.job()).when(ServiceRegistry.getService(BankAccessService.class)).newHbciJob(fixture.handle(), "InstUebSEPA");
		stubSuccessfulExecution(fixture);
		when(fixture.job().getJobResult()).thenReturn(successfulInstantPaymentResult("instant-4711", "3"));

		try (var callbacks = mockConstruction(GBankingHBCICallback.class);
				var statuses = mockConstruction(InstantPaymentStatusService.class, (service, context) ->
						when(service.retrieveStatusIfNecessary(any(), any(), any(), any(), any(), any()))
								.thenReturn(new MoneyTransferStatusResolution(true, MoneyTransferStatus.ERROR)))) {
			assertFalse(new MoneyTransferExecutionService().executeTransfer(fixture.moneyTransfer(), fixture.bankAccount(), pin));
			assertEquals(1, statuses.constructed().size());
		}

		verify(fixture.handle()).execute();
		assertExecutionResult(fixture, MoneyTransferStatus.SENT);
		assertArrayCleared(pin);
	}

	@Test
	void executeTransfer_shouldBlockNewOrderBeforeSendingAndKeepItUncertainAfterAbort() {
		char[] pin = "1234".toCharArray();
		HbciTransferFixture fixture = prepareHbciTransfer(pin);
		AtomicReference<MoneyTransferStatus> statusWhileSending = new AtomicReference<>();
		when(fixture.handle().execute()).thenAnswer(invocation -> {
			statusWhileSending.set(loadPersistedStatus(fixture));
			return mock(HBCIExecStatus.class);
		});
		when(fixture.job().getJobResult()).thenThrow(new IllegalStateException("connection lost"));
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		MoneyTransfer transfer = fixture.moneyTransfer();
		BankAccount account = fixture.bankAccount();

		try (MockedConstruction<GBankingHBCICallback> callbacks = mockConstruction(GBankingHBCICallback.class)) {
			assertThrows(IllegalStateException.class, () -> service.executeTransfer(transfer, account, pin));
			verify(callbacks.constructed().get(0)).handleException(any(IllegalStateException.class));
		}

		assertEquals(MoneyTransferStatus.UNCERTAIN, statusWhileSending.get());
		assertExecutionResult(fixture, MoneyTransferStatus.UNCERTAIN);
		assertArrayCleared(pin);
	}

	@Test
	void executeTransfer_shouldNotResubmitOrderLockedInDatabaseFromOutdatedInstance() {
		char[] pin = "1234".toCharArray();
		HbciTransferFixture fixture = prepareHbciTransfer(pin);
		MoneyTransfer outdatedInstance = dbController.getById(MoneyTransfer.class, fixture.moneyTransfer().getId());
		HBCIExecStatus executionStatus = mock(HBCIExecStatus.class);
		when(fixture.handle().execute()).thenReturn(executionStatus);
		when(fixture.job().getJobResult()).thenThrow(new IllegalStateException("connection lost"));
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		MoneyTransfer transfer = fixture.moneyTransfer();
		BankAccount account = fixture.bankAccount();

		try (MockedConstruction<GBankingHBCICallback> callbacks = mockConstruction(GBankingHBCICallback.class)) {
			assertThrows(IllegalStateException.class, () -> service.executeTransfer(transfer, account, pin));
			assertFalse(service.executeTransfer(outdatedInstance, fixture.bankAccount(), pin));
			assertEquals(1, callbacks.constructed().size());
		}

		verify(fixture.handle()).execute();
		assertEquals(MoneyTransferStatus.NEW, outdatedInstance.getMoneytransferStatus());
		assertExecutionResult(fixture, MoneyTransferStatus.UNCERTAIN);
	}

	@Test
	void executeTransfer_shouldNotSubmitOrderLockedAfterEarlyStatusCheck() {
		char[] pin = "1234".toCharArray();
		HbciTransferFixture fixture = prepareHbciTransfer(pin);
		doAnswer(invocation -> {
			lockByConcurrentExecution(fixture);
			return fixture.senderAccount();
		}).when(ServiceRegistry.getService(MoneyTransferService.class)).getSenderAccount(eq(fixture.passport()), any(BankAccount.class));

		try (MockedConstruction<GBankingHBCICallback> ignored = mockConstruction(GBankingHBCICallback.class)) {
			assertFalse(new MoneyTransferExecutionService().executeTransfer(fixture.moneyTransfer(), fixture.bankAccount(), pin));
		}

		verify(fixture.handle(), never()).execute();
		assertEquals(MoneyTransferStatus.UNCERTAIN, loadPersistedStatus(fixture));
		assertTrue(dbController.getAllByParent(MoneyTransferProtocol.class, fixture.moneyTransfer().getId()).isEmpty());
	}

	@Test
	void executeTransfer_shouldNotOverwriteOrderLockedDuringBankAccessInitialization() {
		char[] pin = "1234".toCharArray();
		HbciTransferFixture fixture = prepareHbciTransfer(pin);
		doAnswer(invocation -> {
			lockByConcurrentExecution(fixture);
			return null;
		}).when(ServiceRegistry.getService(BankAccessService.class)).initBankAccess(any(BankAccount.class), same(pin));

		assertFalse(new MoneyTransferExecutionService().executeTransfer(fixture.moneyTransfer(), fixture.bankAccount(), pin));

		assertEquals(MoneyTransferStatus.UNCERTAIN, loadPersistedStatus(fixture));
		assertArrayCleared(pin);
	}

	@Test
	void executeTransfer_shouldNotDowngradePersistedResultWhenSessionCleanupFails() {
		char[] pin = "1234".toCharArray();
		HbciTransferFixture fixture = prepareHbciTransfer(pin);
		stubSuccessfulExecution(fixture);
		doThrow(new IllegalStateException("close failed")).when(fixture.passport()).close();
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		MoneyTransfer transfer = fixture.moneyTransfer();
		BankAccount account = fixture.bankAccount();

		try (MockedConstruction<GBankingHBCICallback> callbacks = mockConstruction(GBankingHBCICallback.class)) {
			assertThrows(IllegalStateException.class, () -> service.executeTransfer(transfer, account, pin));
			verify(callbacks.constructed().get(0)).finishStatusDialog();
		}

		assertExecutionResult(fixture, MoneyTransferStatus.SENT);
	}

	@Test
	void assessExecution_shouldReleaseNewOrderOnlyIfItCannotHaveBeenExecuted() throws Exception {
		// hbci4j logs the bank error code, which requires an initialized thread context
		HBCIUtils.initThread(new Properties(), new HBCICallbackConsole());
		try {
			HBCIExecStatus responseLost = createExecutionStatus(successfulMessageStatus(), new HBCIMsgStatus(), null);
			HBCIJobResultImpl noResponse = new HBCIJobResultImpl();
			HBCIJobResultImpl rejected = new HBCIJobResultImpl();
			rejected.jobStatus.addRetVal(new HBCIRetVal(null, null, null, "9010", "rejected", null));

			assertEquals("UNCERTAIN", assessExecution(BankOrderOperation.CREATE, responseLost, noResponse, false));
			assertEquals("FAILURE", assessExecution(BankOrderOperation.CREATE, responseLost, noResponse, true));
			assertEquals("FAILURE", assessExecution(BankOrderOperation.CREATE, new HBCIExecStatus(), noResponse, false));
			assertEquals("FAILURE", assessExecution(BankOrderOperation.CREATE, responseLost, rejected, false));
			assertEquals("FAILURE", assessExecution(BankOrderOperation.EDIT, responseLost, noResponse, false));
		} finally {
			HBCIUtils.doneThread();
		}
	}

	@ParameterizedTest
	@CsvSource({"NEW, TRANSFER", "CHANGED, SCHEDULED_TRANSFER", "DELETE_PENDING, SCHEDULED_TRANSFER"})
	void localCancellationAfterSubmissionShouldBlockResubmission(MoneyTransferStatus initialStatus, OrderType type) {
		char[] pin = "123".toCharArray();
		HbciTransferFixture fixture = prepareHbciTransfer(pin);
		MoneyTransfer transfer = fixture.moneyTransfer();
		transfer.setOrderType(type);
		transfer.setMoneytransferStatus(initialStatus);
		transfer.setBankOrderId("existing-order");
		transfer.setExecutionDate(LocalDate.now().plusDays(1));
		dbController.insertOrUpdate(transfer);
		BankingCapabilityService capability = ServiceRegistry.getService(BankingCapabilityService.class);
		doReturn(true).when(capability).supportsTransferOrderType(any(), any());
		doReturn(true).when(capability).supportsBankOrderOperation(any(), any(), any());
		doReturn(fixture.job()).when(ServiceRegistry.getService(BankAccessService.class)).newHbciJob(eq(fixture.handle()), anyString());
		AtomicBoolean cancelled = new AtomicBoolean();
		try (MockedConstruction<GBankingHBCICallback> callbacks = mockConstruction(GBankingHBCICallback.class,
				(callback, context) -> when(callback.isCancellationRequested()).thenAnswer(invocation -> cancelled.get()))) {
			when(fixture.handle().execute()).thenAnswer(invocation -> {
				cancelled.set(true);
				throw new HbciOperationCancelledException();
			});
			MoneyTransferExecutionService service = new MoneyTransferExecutionService();
			assertThrows(HbciOperationCancelledException.class, () -> service.executeTransfer(transfer, fixture.bankAccount(), pin));
			assertExecutionResult(fixture, MoneyTransferStatus.UNCERTAIN);
			assertFalse(service.executeTransfer(transfer, fixture.bankAccount(), null));
			verify(fixture.handle()).execute();
			verify(callbacks.constructed().get(0)).handleCancellation();
			assertArrayEquals(new char[3], pin);
		}
	}

	@Test
	void lateCancellationShouldPreserveSuccessfulBankResponseWithoutFurtherStatusRequests() {
		char[] pin = "123".toCharArray();
		HbciTransferFixture fixture = prepareHbciTransfer(pin);
		stubSuccessfulExecution(fixture);
		AtomicBoolean cancelled = new AtomicBoolean();
		HBCIExecStatus status = createExecutionStatus(successfulMessageStatus(), successfulMessageStatus(), new HBCIMsgStatus());
		try (MockedConstruction<GBankingHBCICallback> callbacks = mockConstruction(GBankingHBCICallback.class,
				(callback, context) -> when(callback.isCancellationRequested()).thenAnswer(invocation -> cancelled.get()))) {
			when(fixture.handle().execute()).thenAnswer(invocation -> {
				cancelled.set(true);
				return status;
			});
			assertTrue(new MoneyTransferExecutionService().executeTransfer(fixture.moneyTransfer(), fixture.bankAccount(), pin));
			assertExecutionResult(fixture, MoneyTransferStatus.SENT);
			verify(callbacks.constructed().get(0)).acceptBankResult();
			verify(fixture.handle()).execute();
		}
	}

	private HbciTransferFixture prepareHbciTransfer(char[] pin) {
		BankingCapabilityService bankingCapabilityService = mock(BankingCapabilityService.class);
		ServiceRegistry.setService(BankingCapabilityService.class, bankingCapabilityService);
		BankAccount bankAccount = dbController.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		Recipient recipient = dbController.insertOrUpdate(new Recipient("Recipient Name", "DE12345678901234567890", "TESTDEFFXXX", null, null,
				"Testbank", de.zft2.gbanking.db.dao.enu.Source.MANUELL));
		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.TRANSFER);
		moneyTransfer.setAccountId(bankAccount.getId());
		moneyTransfer.setRecipientId(recipient.getId());
		moneyTransfer.setRecipient(recipient);
		moneyTransfer.setMoneytransferStatus(MoneyTransferStatus.NEW);
		dbController.insertOrUpdate(moneyTransfer);

		BankAccessService hbciSupport = ServiceRegistry.getService(BankAccessService.class);
		BankAccess bankAccess = TestDataFactory.createSampleBankAccess("10020030");
		HBCIPassport passport = mock(HBCIPassport.class);
		HBCIHandler handle = mock(HBCIHandler.class);
		Konto senderAccount = new Konto();
		@SuppressWarnings("unchecked")
		HBCIJob<HBCIJobResult> job = mock(HBCIJob.class);

		doReturn(bankAccess).when(hbciSupport).initBankAccess(any(BankAccount.class), same(pin));
		doReturn(true).when(bankingCapabilityService).supportsTransferOrderType(any(BankAccount.class), eq(OrderType.TRANSFER));
		doReturn(passport).when(hbciSupport).initBankConnection(eq(bankAccess), any(GBankingHBCICallback.class));
		doReturn(handle).when(hbciSupport).createHBCIHandler(eq(BaseMessagesDb.getVersion().getId()), same(passport));
		doReturn(senderAccount).when(ServiceRegistry.getService(MoneyTransferService.class)).getSenderAccount(eq(passport), any(BankAccount.class));
		doReturn(job).when(hbciSupport).newHbciJob(handle, "UebSEPA");
		return new HbciTransferFixture(bankAccount, moneyTransfer, passport, handle, job, senderAccount);
	}

	private static void stubSuccessfulExecution(HbciTransferFixture fixture) {
		HBCIExecStatus status = mock(HBCIExecStatus.class);
		HBCIJobResult jobResult = mock(HBCIJobResult.class);
		when(status.isOK()).thenReturn(true);
		when(jobResult.isOK()).thenReturn(true);
		when(fixture.handle().execute()).thenReturn(status);
		when(fixture.job().getJobResult()).thenReturn(jobResult);
	}

	private void assertExecutionResult(HbciTransferFixture fixture, MoneyTransferStatus expectedStatus) {
		assertEquals(expectedStatus, fixture.moneyTransfer().getMoneytransferStatus());
		assertEquals(expectedStatus, loadPersistedStatus(fixture));
		List<MoneyTransferProtocol> protocols = dbController.getAllByParent(MoneyTransferProtocol.class, fixture.moneyTransfer().getId());
		assertEquals(1, protocols.size());
		assertEquals(expectedStatus, protocols.get(0).getMoneytransferStatus());
	}

	private MoneyTransferStatus loadPersistedStatus(HbciTransferFixture fixture) {
		return dbController.getAllByParent(MoneyTransfer.class, fixture.bankAccount().getId()).get(0).getMoneytransferStatus();
	}

	/** Simulates a concurrent execution that locks the order in the database while the passed instance is still unchanged. */
	private void lockByConcurrentExecution(HbciTransferFixture fixture) {
		MoneyTransfer concurrentInstance = dbController.getById(MoneyTransfer.class, fixture.moneyTransfer().getId());
		concurrentInstance.setMoneytransferStatus(MoneyTransferStatus.UNCERTAIN);
		dbController.insertOrUpdate(concurrentInstance);
	}

	private static String assessExecution(BankOrderOperation operation, HBCIExecStatus status, HBCIJobResult jobResult, boolean abortedByUser)
			throws Exception {
		MoneyTransferExecutionService service = new MoneyTransferExecutionService();
		Object bankResponse = invokePrivate(service, "extractBankResponse", new Class<?>[] { BankOrderOperation.class, HBCIJobResult.class },
				operation, jobResult);
		return invokePrivate(service, "assessExecution",
				new Class<?>[] { BankOrderOperation.class, HBCIExecStatus.class, HBCIJobResult.class, bankResponse.getClass(), boolean.class,
						boolean.class },
				operation, status, jobResult, bankResponse, abortedByUser, false).toString();
	}

	private static MoneyTransfer createMoneyTransfer(OrderType orderType) {
		MoneyTransfer moneyTransfer = new MoneyTransfer();
		moneyTransfer.setOrderType(orderType);
		moneyTransfer.setAmount(new BigDecimal("12.34"));
		moneyTransfer.setPurpose("Test purpose");
		Recipient recipient = new Recipient();
		recipient.setName("Recipient Name");
		recipient.setIban("DE12345678901234567890");
		recipient.setBic("TESTDEFFXXX");
		moneyTransfer.setRecipient(recipient);
		return moneyTransfer;
	}

	private static MoneyTransfer createPersistableStandingOrder(BankAccount account, Recipient recipient, MoneyTransferStatus status) {
		MoneyTransfer moneyTransfer = createMoneyTransfer(OrderType.STANDING_ORDER);
		moneyTransfer.setAccountId(account.getId());
		moneyTransfer.setRecipient(recipient);
		moneyTransfer.setRecipientId(recipient.getId());
		moneyTransfer.setExecutionDate(LocalDate.of(2026, Month.AUGUST, 1));
		moneyTransfer.setExecutionDay(15);
		moneyTransfer.setStandingorderMode(StandingorderMode.MONTHLY);
		moneyTransfer.setMoneytransferStatus(status);
		return moneyTransfer;
	}

	private static Konto createRecipientAccount() {
		Konto recipientAccount = new Konto();
		recipientAccount.name = "Recipient Name";
		recipientAccount.iban = "DE12345678901234567890";
		recipientAccount.bic = "TESTDEFFXXX";
		return recipientAccount;
	}

	private BankAccess insertBankAccessWithBpd(String... businessCases) {
		BankAccess bankAccess = dbController.insertOrUpdate(TestDataFactory.createSampleBankAccess("10020030"));
		bankAccess.getFints().setBpd(HbciParameterTestDataFactory.buildCapabilityBpd(businessCases));
		dbController.insertOrUpdatePD(bankAccess);
		return bankAccess;
	}

	private static Date toUtilDate(LocalDate date) {
		return Date.from(date.atStartOfDay(ZoneId.systemDefault()).toInstant());
	}

	private static void assertArrayCleared(char[] secret) {
		for (char value : secret) {
			assertEquals('\0', value);
		}
	}

	private static String fieldLabel(String key) {
		return Messages.getInstance().getMessage(key);
	}

	private static Object createCommunicationState(LocalDateTime start, LocalDateTime finish) throws Exception {
		Class<?> stateType = Class.forName(MoneyTransferExecutionService.class.getName() + "$CommunicationState");
		var constructor = stateType.getDeclaredConstructor();
		constructor.setAccessible(true);
		Object state = constructor.newInstance();
		setField(state, "start", start);
		setField(state, "finish", finish);
		return state;
	}

	private static GVRInstUebSEPA successfulInstantPaymentResult(String orderId, String orderStatus) {
		GVRInstUebSEPA result = new GVRInstUebSEPA();
		result.setOrderId(orderId);
		result.setOrderStatus(orderStatus);
		result.storeResult("basic.dialogid", "dialog-1");
		result.storeResult("basic.msgnum", "2");
		result.storeResult("basic.segnum", "4");
		result.jobStatus.addRetVal(new HBCIRetVal("4", null, null, "0010", "accepted", null));
		return result;
	}

	private static GVRStatus successfulStatusResult(String dialogId, String messageNumber, String segmentNumber, String code) {
		GVRStatus result = new GVRStatus();
		result.jobStatus.addRetVal(new HBCIRetVal(null, null, null, "0010", "status available", null));
		GVRStatus.Entry entry = new GVRStatus.Entry();
		entry.dialogid = dialogId;
		entry.msgnum = messageNumber;
		entry.retval = new HBCIRetVal(segmentNumber, null, null, code, "order status", null);
		result.addEntry(entry);
		return result;
	}

	private static HBCIExecStatus createDialogEndFailureStatus() {
		return createExecutionStatus(successfulMessageStatus(), successfulMessageStatus(), new HBCIMsgStatus());
	}

	private static HBCIExecStatus createExecutionStatus(HBCIMsgStatus initStatus, HBCIMsgStatus messageStatus, HBCIMsgStatus endStatus) {
		HBCIDialogStatus dialogStatus = new HBCIDialogStatus();
		dialogStatus.setInitStatus(initStatus);
		dialogStatus.setMsgStatus(new HBCIMsgStatus[] { messageStatus });
		dialogStatus.setEndStatus(endStatus);
		HBCIExecStatus executionStatus = new HBCIExecStatus();
		executionStatus.addDialogStatus("customer-1", dialogStatus);
		return executionStatus;
	}

	private static HBCIMsgStatus successfulMessageStatus() {
		HBCIMsgStatus status = new HBCIMsgStatus();
		status.globStatus.addRetVal(new HBCIRetVal(null, null, null, "0010", "OK", null));
		return status;
	}

	@SuppressWarnings({ "rawtypes", "unchecked" })
	private static Object applyExecutionOutcome(MoneyTransferExecutionService service, MoneyTransfer moneyTransfer,
			BankOrderOperation operation, GBankingHBCICallback callback, HBCIExecStatus status, HBCIJobResult jobResult,
			String outcomeName) throws Exception {
		Object bankResponse = invokePrivate(service, "extractBankResponse",
				new Class<?>[] { BankOrderOperation.class, HBCIJobResult.class }, operation, jobResult);
		Class<? extends Enum> outcomeType = (Class<? extends Enum>) Class.forName(
				MoneyTransferExecutionService.class.getName() + "$ExecutionOutcome");
		Object outcome = Enum.valueOf(outcomeType, outcomeName);
		invokePrivate(service, "updateMoneyTransferAfterExecution",
				new Class<?>[] { MoneyTransfer.class, BankOrderOperation.class, GBankingHBCICallback.class,
						HBCIExecStatus.class, HBCIJobResult.class, outcomeType, bankResponse.getClass() },
				moneyTransfer, operation, callback, status, jobResult, outcome, bankResponse);
		return bankResponse;
	}

	private static void setField(Object target, String name, Object value) throws Exception {
		var field = target.getClass().getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}

	private static Object invokePrivate(Object target, String methodName, Class<?>[] parameterTypes, Object... args) throws Exception {
		Method method = target.getClass().getDeclaredMethod(methodName, parameterTypes);
		method.setAccessible(true);
		try {
			return method.invoke(target, args);
		} catch (InvocationTargetException e) {
			Throwable cause = e.getCause();
			if (cause instanceof RuntimeException runtimeException) {
				throw runtimeException;
			}
			if (cause instanceof Exception exception) {
				throw exception;
			}
			throw e;
		}
	}

	private record HbciTransferFixture(BankAccount bankAccount, MoneyTransfer moneyTransfer, HBCIPassport passport, HBCIHandler handle,
			HBCIJob<HBCIJobResult> job, Konto senderAccount) {
	}
}
