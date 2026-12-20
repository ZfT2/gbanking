package de.zft2.gbanking.service.bankaccess;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.math.BigDecimal;
import java.time.Month;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.kapott.hbci.GV.HBCIJob;
import org.kapott.hbci.GV_Result.GVRAccInfo;
import org.kapott.hbci.GV_Result.GVRAccInfo.AccInfo;
import org.kapott.hbci.callback.HBCICallback;
import org.kapott.hbci.comm.Comm;
import org.kapott.hbci.manager.HBCIHandler;
import org.kapott.hbci.manager.HBCIUtils;
import org.kapott.hbci.manager.HBCIUtilsInternal;
import org.kapott.hbci.passport.HBCIPassport;
import org.kapott.hbci.passport.HBCIPassportPinTanDB;
import org.kapott.hbci.status.HBCIExecStatus;
import org.kapott.hbci.structures.Konto;
import org.mockito.MockedConstruction;

import de.zft2.gbanking.BaseMessagesDb;
import de.zft2.gbanking.cache.InstituteLookupCache;
import de.zft2.gbanking.db.dao.BankAccess;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.Bpd;
import de.zft2.gbanking.db.dao.BusinessCase;
import de.zft2.gbanking.db.dao.ImportHistory;
import de.zft2.gbanking.db.dao.Institute;
import de.zft2.gbanking.db.dao.enu.AccountState;
import de.zft2.gbanking.db.dao.enu.AccountType;
import de.zft2.gbanking.db.dao.enu.HbciEncodingFilterType;
import de.zft2.gbanking.db.dao.enu.InstituteStatus;
import de.zft2.gbanking.db.dao.enu.Source;
import de.zft2.gbanking.db.dao.Upd;
import de.zft2.gbanking.db.DBController;
import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.hbci.GBankingHBCICallback;
import de.zft2.gbanking.hbci.CancellablePinTanComm;
import de.zft2.gbanking.hbci.HbciCancellation;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.mapper.HbciMapper;
import de.zft2.gbanking.paypal.PaypalAccountService;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.service.ServiceStubbingUtil;
import de.zft2.gbanking.service.stock.StockPortfolioFinTsService;
import de.zft2.gbanking.testdata.TestDataFactory;
import de.zft2.gbanking.testdata.HbciParameterTestDataFactory;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BankAccessServiceIntegrationTest {

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();

	private final DBController dbController = database.controller();

	@ParameterizedTest
	@CsvSource({ "NEW, false", "DEPOT, false", "CURRENT_ACCOUNT, false", "DEPOT, true", "CURRENT_ACCOUNT, true" })
	void combinedAccountShouldKeepBothRolesAndExistingDataAcrossRefreshes(String existingRole, boolean refresh) {
		Konto combined = createKonto("DE44100200300000000001", "10020030", "1");
		combined.type = "Kontokorrent/Depot";
		combined.acctype = "3";
		combined.allowedGVs = List.of("HKWPD", "HKKAZ", "HKCAZ");
		combined.bic = null;
		Konto neighbour = createKonto("DE44200300400000000002", "20030040", "2");
		neighbour.bic = "OTHRDEFFXXX";
		Konto separateCash = createKonto(combined.iban, combined.blz, combined.number);
		separateCash.bic = null;
		separateCash.type = refresh ? "Sonstiges Konto" : "Verrechnungskonto";
		separateCash.acctype = "90";
		AccessSetup setup = prepareAccess(!"NEW".equals(existingRole), refresh
				? new Konto[] { separateCash, combined, neighbour } : new Konto[] { combined, neighbour, separateCash });
		BankAccount existing = null;
		BankAccount parent = dbController.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		StockPortfolioFinTsService portfolios = new StockPortfolioFinTsService();
		if (!"NEW".equals(existingRole)) {
			existing = HbciMapper.mapKontoToBankAccount("Test Bank", combined);
			existing.setBankAccessId(setup.access().getId());
			existing.setAccountType(AccountType.valueOf(existingRole));
			existing.setAccountName("My account");
			existing.setAccountState(AccountState.INACTIVE);
			existing.setBalance(new BigDecimal("42.00"));
			existing.setParentAccountId(parent.getId());
			existing.setClosedAt(LocalDate.now().plusYears(1));
			existing = dbController.insertOrUpdate(existing);
			dbController.insertOrUpdate(TestDataFactory.createSampleBooking(existing.getId()));
			if (existing.getAccountType() == AccountType.DEPOT) {
				portfolios.ensurePortfolio(existing.getId(), parent.getId());
			}
		}
		storeInstitute("10020030", "LOCLDEFFXXX");
		saveRetrievedAccounts(setup, refresh);
		List<BankAccount> firstAccounts = dbController.getAllByParent(BankAccount.class, setup.access().getId());
		Map<AccountType, Integer> roleIds = new LinkedHashMap<>();
		firstAccounts.stream().filter(account -> combined.iban.equals(account.getIban()))
				.forEach(account -> {
					assertNotEquals(AccountType.UNKNOWN_ACCOUNT, account.getAccountType());
					assertEquals(account.getAccountType().name().equals(existingRole) ? null : "LOCLDEFFXXX", account.getBic());
					roleIds.put(account.getAccountType() == AccountType.DEPOT
							? AccountType.DEPOT : AccountType.CURRENT_ACCOUNT, account.getId());
				});
		assertEquals(2, roleIds.size());
		assertFalse(roleIds.get(AccountType.DEPOT).equals(roleIds.get(AccountType.CURRENT_ACCOUNT)));
		assertEquals("OTHRDEFFXXX", neighbour.bic);
		assertEquals(3, firstAccounts.size());
		assertTrue(dbController.getBankAccountWithBusinessCases(roleIds.get(AccountType.CURRENT_ACCOUNT))
				.getAllowedBusinessCases().stream().map(businessCase -> businessCase.getCaseValue()).toList()
				.containsAll(List.of("HKKAZ", "HKCCS")));
		try (MockedConstruction<GBankingHBCICallback> ignored = mockConstruction(GBankingHBCICallback.class)) {
			for (int attempt = 0; attempt < 2; attempt++) {
				assertTrue(setup.service().refreshBankAccessParameterData(setup.access(), "1234".toCharArray()));
			}
		}
		List<BankAccount> stored = dbController.getAllByParent(BankAccount.class, setup.access().getId());
		assertEquals(3, stored.size());
		for (BankAccount account : stored) {
			if (combined.iban.equals(account.getIban())) {
				assertEquals(roleIds.get(account.getAccountType() == AccountType.DEPOT
						? AccountType.DEPOT : AccountType.CURRENT_ACCOUNT), account.getId());
			}
		}
		if (existing != null) {
			BankAccount preserved = dbController.getById(BankAccount.class, existing.getId());
			assertEquals(existing.getAccountType(), preserved.getAccountType());
			assertEquals(existing.getAccountName(), preserved.getAccountName());
			assertEquals(existing.getBalance(), preserved.getBalance());
			assertEquals(existing.getParentAccountId(), preserved.getParentAccountId());
			assertEquals(existing.getClosedAt(), preserved.getClosedAt());
			assertEquals(existing.getAccountState(), preserved.getAccountState());
			assertEquals(1, dbController.getAllByParent(Booking.class, existing.getId()).size());
			if (existing.getAccountType() == AccountType.DEPOT) {
				assertEquals(parent.getId(), portfolios.findPortfolioForAccount(existing.getId()).settlementAccountId());
			}
		}
	}

	@Test
	void reportedPortfolioShouldNotHideMissingCashAccountWithSameIdentifiers() {
		BankAccess access = dbController.insertOrUpdate(TestDataFactory.createSampleBankAccess("10020030"));
		BankAccount cash = storeReviewAccount(access, "10020030", "FIRSTBIC", "1");
		BankAccount depot = dbController.getById(BankAccount.class, cash.getId());
		depot.setId(0);
		depot.setAccountType(AccountType.DEPOT);
		dbController.insertOrUpdate(depot);
		access.setReturnedAccounts(List.of(depot));
		assertEquals(List.of(cash.getId()), new BankAccountClosureService().findMissingAccounts(access)
				.stream().map(account -> account.getId()).toList());
	}

	@BeforeEach
	void prepareCacheAndServices() {
		InstituteLookupCache.clear();
		ServiceRegistry.setService(PaypalAccountService.class, mock(PaypalAccountService.class));
	}

	@AfterEach
	void resetServices() {
		InstituteLookupCache.clear();
		ServiceRegistry.removeService(BankAccessService.class);
		ServiceRegistry.removeService(PaypalAccountService.class);
	}

	@Test
	void initBankConnectionShouldKeepGuiCallbackAndBindCancellableTransport() {
		HBCIUtils.doneThread();
		BankAccess access = TestDataFactory.createSampleBankAccess("10020030");
		access.getFints().setFilterType(HbciEncodingFilterType.BASE64);
		GBankingHBCICallback callback = mock(GBankingHBCICallback.class);
		HbciCancellation cancellation = new HbciCancellation();
		when(callback.getCancellation()).thenReturn(cancellation);
		HBCIPassportPinTanDB passport = null;
		try {
			passport = (HBCIPassportPinTanDB) new BankAccessService().initBankConnection(access, callback);
			HBCIUtilsInternal.getCallback().status(passport, HBCICallback.STATUS_MSG_SEND, (Object[]) null);
			verify(callback).status(passport, HBCICallback.STATUS_MSG_SEND, (Object[]) null);
			Comm communication = passport.getComm();
			assertInstanceOf(CancellablePinTanComm.class, communication);
			CompletableFuture<Void> pending = cancellation.startRequest(() -> new CompletableFuture<>());
			communication.close();
			assertTrue(pending.isCancelled());
		} finally {
			if (passport != null) {
				passport.close();
			}
			HBCIUtils.doneThread();
		}
	}

	@Test
	void initBankAccess_shouldLoadPersistedAccessAndAttachPin() {
		BankAccessService service = new BankAccessService();
		BankAccess bankAccess = dbController.insertOrUpdate(TestDataFactory.createSampleBankAccess("10020030"));
		BankAccount account = TestDataFactory.createSampleAccount(bankAccess.getId());
		char[] pin = "1234".toCharArray();

		BankAccess initializedAccess = service.initBankAccess(account, pin);

		assertNotNull(initializedAccess);
		assertEquals(bankAccess.getId(), initializedAccess.getId());
		assertEquals("10020030", initializedAccess.getFints().getBlz());
		assertSame(pin, initializedAccess.getPin());
	}

	@Test
	void missingAccountReviewShouldUseBankIdentifiersAndTheCompleteResponse() {
		BankAccess access = dbController.insertOrUpdate(TestDataFactory.createSampleBankAccess("10020030"));
		BankAccount returned = storeReviewAccount(access, "10020030", "FIRSTBIC", "1");
		BankAccount absent = storeReviewAccount(access, "10020030", "OTHERBIC", "2");
		BankAccount bicFallback = storeReviewAccount(access, null, "firstbic", "3");
		storeReviewAccount(access, "99999999", "FIRSTBIC", "4");
		storeReviewAccount(access, null, "UNKNOWNBIC", "5");
		returned.setSelected(false);
		access.setReturnedAccounts(List.of(returned));
		access.setAccounts(List.of());
		BankAccountClosureService service = new BankAccountClosureService();
		assertEquals(List.of(absent.getId(), bicFallback.getId()),
				service.findMissingAccounts(access).stream().map(account -> account.getId()).toList());
		assertNull(dbController.getById(BankAccount.class, absent.getId()).getClosedAt());
		access.setReturnedAccounts(List.of());
		assertEquals(List.of(returned.getId(), absent.getId(), bicFallback.getId()),
				service.findMissingAccounts(access).stream().map(account -> account.getId()).toList());
	}

	@Test
	void closureReviewShouldApplyOnlyConfirmedDatesAndRollBackFailedChanges() {
		BankAccess access = dbController.insertOrUpdate(TestDataFactory.createSampleBankAccess("10020030"));
		BankAccount account = storeReviewAccount(access, "10020030", "FIRSTBIC", "1");
		BankAccountClosureService service = new BankAccountClosureService();
		LocalDate date = LocalDate.of(2026, Month.JUNE, 15);
		service.saveClosureDates(Map.of(account.getId(), date));
		assertEquals(date, dbController.getById(BankAccount.class, account.getId()).getClosedAt());
		Map<Integer, LocalDate> dates = new LinkedHashMap<>();
		dates.put(account.getId(), null);
		dates.put(Integer.MAX_VALUE, date);
		assertThrows(GBankingException.class, () -> service.saveClosureDates(dates));
		assertEquals(date, dbController.getById(BankAccount.class, account.getId()).getClosedAt());
		dates.remove(Integer.MAX_VALUE);
		service.saveClosureDates(dates);
		assertNull(dbController.getById(BankAccount.class, account.getId()).getClosedAt());
	}

	private BankAccount storeReviewAccount(BankAccess access, String blz, String bic, String number) {
		BankAccount account = TestDataFactory.createSampleAccount(access.getId());
		account.setBlz(blz);
		account.setBic(bic);
		account.setIban(null);
		account.setNumber(number);
		return dbController.insertOrUpdate(account);
	}

	@Test
	void saveBankAccessAccountsToDB_shouldPersistAccountsAsActiveOnlineAccountsWithBusinessCases() {
		BankAccessService service = new BankAccessService();
		BankAccess bankAccess = dbController.insertOrUpdate(TestDataFactory.createSampleBankAccess("20030040"));
		BankAccount account = TestDataFactory.createSampleAccount(null);
		account.setOfflineAccount(true);
		account.setAccountState(null);
		account.setAllowedBusinessCases(List.of(TestDataFactory.createBusinessCase("HKCCS"), TestDataFactory.createBusinessCase("HKIPZ")));
		bankAccess.setAccounts(List.of(account));

		boolean result = service.saveBankAccessAccountsToDB(bankAccess);

		List<BankAccount> accounts = dbController.getAllByParent(BankAccount.class, bankAccess.getId());
		assertTrue(result);
		assertEquals(1, accounts.size());
		assertEquals(bankAccess.getId(), accounts.get(0).getBankAccessId());
		assertFalse(accounts.get(0).isOfflineAccount());
		assertEquals(AccountState.ACTIVE, accounts.get(0).getAccountState());
		assertEquals(2, dbController.getAll(BusinessCase.class).size());
	}

	@Test
	void deleteBankAccessFromDB_shouldKeepAccountsAsManualAndRemoveAccess() {
		BankAccessService service = new BankAccessService();
		BankAccess bankAccess = dbController.insertOrUpdate(TestDataFactory.createSampleBankAccess("30040050"));
		BankAccount account = TestDataFactory.createSampleAccount(bankAccess.getId());
		account.setSource(Source.ONLINE);
		account = dbController.insertOrUpdate(account);
		bankAccess.setAccounts(List.of(account));

		boolean result = service.deleteBankAccessFromDB(bankAccess);

		BankAccount reloadedAccount = dbController.getByIdFull(BankAccount.class, account.getId());
		assertTrue(result);
		assertNull(dbController.getBankAccessByBlz("30040050"));
		assertEquals(Source.MANUELL, reloadedAccount.getSource());
	}

	@Test
	void addNewBankAccess_shouldPopulatePassportDataReuseExistingAccessAndClearPin() {
		BankAccessService bankAccessService = ServiceStubbingUtil.spyService(BankAccessService.class);
		BankAccess existingAccess = dbController.insertOrUpdate(TestDataFactory.createSampleBankAccess("40050060"));
		BankAccess bankAccess = TestDataFactory.createSampleBankAccess(null);
		char[] pin = "12345".toCharArray();
		bankAccess.setPin(pin);
		HBCIPassport passport = mock(HBCIPassport.class);
		HBCIHandler handle = mock(HBCIHandler.class);
		HBCIExecStatus status = mock(HBCIExecStatus.class);
		Properties bpd = HbciParameterTestDataFactory.buildCapabilityBpd("HKCCS");
		Properties upd = HbciParameterTestDataFactory.buildCapabilityUpd("HKCCS");
		Konto konto = createKonto("DE44400500601234567890", "40050060", "123456789");

		when(passport.getAccounts()).thenReturn(new Konto[] { konto });
		when(passport.getBLZ()).thenReturn("40050060");
		when(passport.getBPD()).thenReturn(bpd);
		when(passport.getUPD()).thenReturn(upd);
		when(passport.getInstName()).thenReturn("Mock Bank");
		when(status.isOK()).thenReturn(true);
		when(handle.execute()).thenReturn(status);
		doReturn(passport).when(bankAccessService).initBankConnection(any(BankAccess.class), any(GBankingHBCICallback.class));
		doReturn(handle).when(bankAccessService).createHBCIHandler(eq(BaseMessagesDb.getVersion().getId()), same(passport));

		try (MockedConstruction<GBankingHBCICallback> callbacks = mockConstruction(GBankingHBCICallback.class)) {
			boolean result = bankAccessService.addNewBankAccess(bankAccess);

			assertTrue(result);
			assertEquals(existingAccess.getId(), bankAccess.getId());
			assertEquals("40050060", bankAccess.getFints().getBlz());
			assertEquals("Mock Bank", bankAccess.getBankName());
			assertSame(bpd, bankAccess.getFints().getBpd());
			assertSame(upd, bankAccess.getFints().getUpd());
			assertEquals(1, bankAccess.getAccounts().size());
			assertEquals(konto.iban, bankAccess.getAccounts().get(0).getIban());
			assertEquals(konto.number, bankAccess.getAccounts().get(0).getNumber());
			assertArrayEquals(new char[] { '\0', '\0', '\0', '\0', '\0' }, pin);
			verify(callbacks.constructed().get(0)).startStatusDialog();
			verify(callbacks.constructed().get(0)).finishStatusDialog();
			verify(passport).close();
		}
	}

	@Test
	void refreshBankAccessParameterData_shouldPersistPassportDataAccountsAndClearPin() {
		BankAccessService bankAccessService = ServiceStubbingUtil.spyService(BankAccessService.class);
		BankAccess bankAccess = dbController.insertOrUpdate(TestDataFactory.createSampleBankAccess("50060070"));
		char[] pin = "56789".toCharArray();
		HBCIPassport passport = mock(HBCIPassport.class);
		HBCIHandler handle = mock(HBCIHandler.class);
		Properties bpd = HbciParameterTestDataFactory.buildCapabilityBpd("HKCDE");
		Properties upd = HbciParameterTestDataFactory.buildCapabilityUpd("HKCDE");
		Konto konto = createKonto("DE44500600701234567890", "50060070", "987654321");

		when(passport.getAccounts()).thenReturn(new Konto[] { konto });
		when(passport.getBLZ()).thenReturn("50060070");
		when(passport.getCountry()).thenReturn("DE");
		when(passport.getHost()).thenReturn("https://fints.example.test");
		when(passport.getPort()).thenReturn(443);
		when(passport.getUserId()).thenReturn("refresh-user");
		when(passport.getCustomerId()).thenReturn("refresh-customer");
		when(passport.getHBCIVersion()).thenReturn("300");
		when(passport.getBPDVersion()).thenReturn("2");
		when(passport.getUPDVersion()).thenReturn("3");
		when(passport.getFilterType()).thenReturn(HbciEncodingFilterType.BASE64.toString());
		when(passport.getBPD()).thenReturn(bpd);
		when(passport.getUPD()).thenReturn(upd);
		when(passport.getInstName()).thenReturn("Refresh Bank");
		doReturn(passport).when(bankAccessService).initBankConnection(any(BankAccess.class), any(GBankingHBCICallback.class));
		doReturn(handle).when(bankAccessService).createHBCIHandler(eq(BaseMessagesDb.getVersion().getId()), same(passport));

		try (MockedConstruction<GBankingHBCICallback> callbacks = mockConstruction(GBankingHBCICallback.class)) {
			boolean result = bankAccessService.refreshBankAccessParameterData(bankAccess, pin);

			assertTrue(result);
			assertEquals("Refresh Bank", bankAccess.getBankName());
			assertEquals("https://fints.example.test", bankAccess.getFints().getHbciURL());
			assertEquals("2", bankAccess.getFints().getBpdVersion());
			assertEquals("3", bankAccess.getFints().getUpdVersion());
			assertSame(bpd, bankAccess.getFints().getBpd());
			assertSame(upd, bankAccess.getFints().getUpd());
			assertEquals(1, dbController.getAllByParent(BankAccount.class, bankAccess.getId()).size());
			assertEquals(1, dbController.getAllByParent(Bpd.class, bankAccess.getId()).size());
			assertEquals(2, dbController.getAllByParent(Upd.class, bankAccess.getId()).size());
			assertArrayEquals(new char[] { '\0', '\0', '\0', '\0', '\0' }, pin);
			verify(handle).refreshXPD(HBCIHandler.REFRESH_BPD + HBCIHandler.REFRESH_UPD);
			verify(passport).saveChanges();
			verify(callbacks.constructed().get(0)).startStatusDialog();
			verify(callbacks.constructed().get(0)).finishStatusDialog();
			verify(passport).close();
		}
	}

	@Test
	void refreshBankAccessParameterData_shouldReclassifyExistingPortfolioWithoutIban() {
		BankAccessService bankAccessService = ServiceStubbingUtil.spyService(BankAccessService.class);
		BankAccess bankAccess = dbController.insertOrUpdate(TestDataFactory.createSampleBankAccess("51061070"));
		BankAccount existingAccount = TestDataFactory.createSampleAccount(bankAccess.getId());
		existingAccount.setIban(null);
		existingAccount.setBlz("51061070");
		existingAccount.setNumber("30001");
		existingAccount.setSubnumber("01");
		existingAccount.setAccountType(AccountType.UNKNOWN_ACCOUNT);
		existingAccount.setClosedAt(LocalDate.of(2025, Month.DECEMBER, 31));
		existingAccount.setAccountState(AccountState.INACTIVE);
		existingAccount = dbController.insertOrUpdate(existingAccount);

		HBCIPassport passport = mock(HBCIPassport.class);
		HBCIHandler handle = mock(HBCIHandler.class);
		Konto portfolioAccount = createKonto(null, "51061070", "00030001");
		portfolioAccount.subnumber = "01";
		portfolioAccount.type = "Wertpapierdepot";
		portfolioAccount.acctype = "30";
		portfolioAccount.allowedGVs = List.of("HKWPD");
		when(passport.getAccounts()).thenReturn(new Konto[] { portfolioAccount });
		when(passport.getBLZ()).thenReturn("51061070");
		doReturn(passport).when(bankAccessService).initBankConnection(any(BankAccess.class), any(GBankingHBCICallback.class));
		doReturn(handle).when(bankAccessService).createHBCIHandler(eq(BaseMessagesDb.getVersion().getId()), same(passport));

		try (MockedConstruction<GBankingHBCICallback> ignored = mockConstruction(GBankingHBCICallback.class)) {
			assertTrue(bankAccessService.refreshBankAccessParameterData(bankAccess, "56789".toCharArray()));
		}

		List<BankAccount> storedAccounts = dbController.getAllByParent(BankAccount.class, bankAccess.getId());
		assertEquals(1, storedAccounts.size());
		assertEquals(existingAccount.getId(), storedAccounts.get(0).getId());
		assertEquals(AccountType.DEPOT, storedAccounts.get(0).getAccountType());
		assertEquals(existingAccount.getClosedAt(), storedAccounts.get(0).getClosedAt());
		assertEquals(AccountState.INACTIVE, storedAccounts.get(0).getAccountState());
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void addNewBankAccess_shouldAttachReportedReferenceAccountToPortfolio(boolean combined) {
		BankAccessService bankAccessService = ServiceStubbingUtil.spyService(BankAccessService.class);
		BankAccess bankAccess = TestDataFactory.createSampleBankAccess("60070080");
		bankAccess.setPin("12345".toCharArray());
		HBCIPassport passport = mock(HBCIPassport.class);
		HBCIHandler handle = mock(HBCIHandler.class);
		HBCIExecStatus status = mock(HBCIExecStatus.class);
		@SuppressWarnings("unchecked")
		HBCIJob<GVRAccInfo> accountInfoJob = mock(HBCIJob.class);
		GVRAccInfo accountInfoResult = mock(GVRAccInfo.class);
		Konto portfolioAccount = createKonto(null, "60070080", "30001");
		portfolioAccount.type = combined ? "Kontokorrent/Depot" : "Wertpapierdepot";
		portfolioAccount.acctype = combined ? "3" : "30";
		portfolioAccount.allowedGVs = combined ? List.of("HKWPD", "HKKAZ") : List.of("HKWPD", "HKKIF", "HKKAZ");
		Konto duplicatePortfolio = createKonto(null, "60070080", "30001");
		duplicatePortfolio.type = "Wertpapierdepot";
		duplicatePortfolio.acctype = "30";
		duplicatePortfolio.allowedGVs = List.of("HKWPD", "HKKIF");
		Konto settlementAccount = createKonto("DE4460070080000040001", "60070080", "40001");
		settlementAccount.type = "Sonstiges Konto";
		settlementAccount.acctype = "90";
		AccInfo accountInfo = new AccInfo();
		accountInfo.refAccount = settlementAccount;

		when(passport.getAccounts()).thenReturn(combined
				? new Konto[] { portfolioAccount, settlementAccount, duplicatePortfolio }
				: new Konto[] { portfolioAccount, settlementAccount });
		when(passport.getBLZ()).thenReturn("60070080");
		when(passport.getInstName()).thenReturn("Portfolio Bank");
		when(status.isOK()).thenReturn(true);
		when(handle.execute()).thenReturn(status);
		when(accountInfoJob.getJobResult()).thenReturn(accountInfoResult);
		when(accountInfoResult.isOK()).thenReturn(true);
		when(accountInfoResult.getEntries()).thenReturn(new AccInfo[] { accountInfo });
		doReturn(passport).when(bankAccessService).initBankConnection(any(BankAccess.class), any(GBankingHBCICallback.class));
		doReturn(handle).when(bankAccessService).createHBCIHandler(eq(BaseMessagesDb.getVersion().getId()), same(passport));
		doReturn(accountInfoJob).when(bankAccessService).newHbciJob(same(handle), eq("AccInfo"));

		try (MockedConstruction<GBankingHBCICallback> ignored = mockConstruction(GBankingHBCICallback.class)) {
			assertTrue(bankAccessService.addNewBankAccess(bankAccess));
		}

		BankAccount mappedPortfolio = bankAccess.getAccounts().stream()
				.filter(account -> account.getAccountType() == AccountType.DEPOT).findFirst().orElseThrow();
		assertEquals(combined ? 3 : 2, bankAccess.getAccounts().size());
		assertEquals(!combined, portfolioAccount.allowedGVs.contains("HKKIF"));
		assertEquals(AccountType.DEPOT, mappedPortfolio.getAccountType());
		assertEquals(AccountType.DEPOT_ACCOUNT, bankAccess.getAccounts().get(combined ? 2 : 1).getAccountType());
		assertEquals(HbciMapper.accountReferenceKey(settlementAccount), mappedPortfolio.getProviderReferenceAccountKey());
		verify(accountInfoJob).setParam("my", portfolioAccount);
		verify(accountInfoJob).addToQueue();
	}

	@ParameterizedTest
	@CsvSource(value = {
			"false, NULL, LOCLDEFFXXX, LOCLDEFFXXX",
			"true, '', LOCLDEFFXXX, LOCLDEFFXXX",
			"false, '  ', LOCLDEFFXXX, LOCLDEFFXXX",
			"true, BANKDEFFXXX, LOCLDEFFXXX, BANKDEFFXXX",
			"false, NULL, NULL, NULL"
	}, nullValues = "NULL")
	void addNewBankAccess_shouldPersistBankBicOrFallbackWithoutExtraRequest(boolean existingAccess,
			String bankBic, String localBic, String expectedBic) {
		storeInstitute("10020030", localBic);
		Konto konto = createKonto("DE44100200301234567890", "10020030", "1234567890");
		konto.bic = bankBic;
		AccessSetup setup = prepareAccess(existingAccess, konto);

		saveRetrievedAccounts(setup, false);

		BankAccount stored = dbController.getAllByParent(BankAccount.class, setup.access().getId()).get(0);
		assertEquals(expectedBic, stored.getBic());
		assertEquals(expectedBic, konto.bic);
		assertEquals(expectedBic != null, stored.isSEPAAccount());
		assertTrue(setup.passport().getUPD().isEmpty());
	}

	@ParameterizedTest
	@CsvSource(value = {
			"NULL, DE44100200301234567890, DE, LOCLDEFFXXX",
			"10020030, NULL, DE, LOCLDEFFXXX",
			"10020030, DE44200300401234567890, DE, NULL",
			"10020030, FR7630006000011234567890189, FR, NULL",
			"NULL, NULL, DE, NULL"
	}, nullValues = "NULL")
	void addNewBankAccess_shouldUseOnlyUnambiguousGermanAccountBankCodes(String blz, String iban,
			String country, String expectedBic) {
		storeInstitute("10020030", "LOCLDEFFXXX");
		Konto konto = createKonto(iban, blz, "1234567890");
		konto.country = country;
		konto.bic = null;
		AccessSetup setup = prepareAccess(false, konto);

		saveRetrievedAccounts(setup, false);

		BankAccount stored = dbController.getAllByParent(BankAccount.class, setup.access().getId()).get(0);
		assertEquals(expectedBic, stored.getBic());
		assertEquals(expectedBic != null && iban != null, stored.isSEPAAccount());
	}

	@Test
	void addNewBankAccess_shouldUseEachAccountsBankInsteadOfAccessBank() {
		storeInstitute("10020030", "FRSTDEFFXXX");
		storeInstitute("20030040", "NEXTDEFFXXX");
		Konto first = createKonto("DE44100200300000000001", "10020030", "1");
		Konto second = createKonto("DE44200300400000000002", "20030040", "2");
		first.bic = null;
		second.bic = null;
		AccessSetup setup = prepareAccess(false, first, second);

		saveRetrievedAccounts(setup, false);

		assertEquals(List.of("FRSTDEFFXXX", "NEXTDEFFXXX"),
				setup.access().getAccounts().stream().map(account -> account.getBic()).toList());
	}

	@ParameterizedTest
	@NullAndEmptySource
	@ValueSource(strings = { "STORDEFFXXX" })
	void refreshBankAccessParameterData_shouldPreserveExistingBicWithoutUsingItForNewAccounts(String storedBic) {
		storeInstitute("10020030", "LOCLDEFFXXX");
		Konto konto = createKonto(null, "10020030", "1234567890");
		konto.subnumber = "01";
		Konto newAccount = createKonto("DE44100200300000000002", "10020030", "2");
		newAccount.bic = null;
		AccessSetup setup = prepareAccess(true, konto, newAccount);
		BankAccount existing = HbciMapper.mapKontoToBankAccount("Test Bank", konto);
		existing.setBankAccessId(setup.access().getId());
		existing.setAccountState(AccountState.ACTIVE);
		existing.setBic(storedBic);
		dbController.insertOrUpdate(existing);
		konto.number = "001234567890";
		konto.bic = null;

		saveRetrievedAccounts(setup, true);

		List<BankAccount> stored = dbController.getAllByParent(BankAccount.class, setup.access().getId());
		assertEquals(2, stored.size());
		assertEquals(existing.getId(), stored.get(0).getId());
		assertEquals(storedBic == null || storedBic.isBlank() ? null : storedBic, stored.get(0).getBic());
		assertEquals("LOCLDEFFXXX", stored.get(1).getBic());
	}

	@ParameterizedTest
	@CsvSource(value = {
			"false, BANKDEFFXXX, BANKDEFFXXX, 10020030, DE, BANKDEFFXXX",
			"true, BANKDEFFXXX, ' bankdeff ', 10020030, DE, BANKDEFFXXX",
			"true, BANKDEFFXXX, BANKDEFF123, 10020030, DE, LOCLDEFFXXX",
			"false, NULL, BANKDEFFXXX, 10020030, DE, BANKDEFFXXX",
			"false, NULL, BANKDEFFXXX, 20030040, DE, LOCLDEFFXXX",
			"false, NULL, BANKFRPPXXX, 10020030, FR, LOCLDEFFXXX",
			"true, NULL, invalid, 10020030, DE, LOCLDEFFXXX"
	}, nullValues = "NULL")
	void existingAccess_shouldUseOnlyUnambiguousCurrentBicsFromTheSameBank(boolean refresh,
			String firstBic, String secondBic, String secondBlz, String secondCountry, String expectedBic) {
		storeInstitute("10020030", "LOCLDEFFXXX");
		Konto missing = createKonto("DE44100200300000000001", "10020030", "1");
		Konto first = createKonto(null, "10020030", "2");
		Konto second = createKonto(null, secondBlz, "3");
		missing.bic = null;
		first.bic = firstBic;
		second.bic = secondBic;
		second.country = secondCountry;
		AccessSetup setup = prepareAccess(true, missing, first, second);

		saveRetrievedAccounts(setup, refresh);

		BankAccount stored = dbController.getAllByParent(BankAccount.class, setup.access().getId()).stream()
				.filter(account -> missing.iban.equals(account.getIban())).findFirst().orElseThrow();
		assertEquals(expectedBic, stored.getBic());
		assertEquals(expectedBic, missing.bic);
		assertTrue(stored.isSEPAAccount());
		assertEquals(secondBic, second.bic);
		assertTrue(setup.passport().getUPD().isEmpty());
	}

	private AccessSetup prepareAccess(boolean existing, Konto... accounts) {
		BankAccessService service = ServiceStubbingUtil.spyService(BankAccessService.class);
		BankAccess access = TestDataFactory.createSampleBankAccess("10020030");
		if (existing) {
			access = dbController.insertOrUpdate(access);
		}
		access.setPin("1234".toCharArray());
		HBCIPassport passport = mock(HBCIPassport.class);
		HBCIHandler handler = mock(HBCIHandler.class);
		when(passport.getAccounts()).thenReturn(accounts);
		when(passport.getBLZ()).thenReturn("10020030");
		when(passport.getCountry()).thenReturn("DE");
		when(passport.getInstName()).thenReturn("Test Bank");
		when(passport.getBPD()).thenReturn(new Properties());
		when(passport.getUPD()).thenReturn(new Properties());
		Properties supportedJobs = new Properties();
		supportedJobs.setProperty("SEPAInfo", "1");
		when(handler.getSupportedLowlevelJobs()).thenReturn(supportedJobs);
		HBCIExecStatus status = mock(HBCIExecStatus.class);
		when(status.isOK()).thenReturn(true);
		when(handler.execute()).thenReturn(status);
		doReturn(passport).when(service).initBankConnection(any(BankAccess.class), any(GBankingHBCICallback.class));
		doReturn(handler).when(service).createHBCIHandler(any(String.class), same(passport));
		return new AccessSetup(service, access, passport, handler);
	}

	private void saveRetrievedAccounts(AccessSetup setup, boolean refresh) {
		try (MockedConstruction<GBankingHBCICallback> ignored = mockConstruction(GBankingHBCICallback.class)) {
			if (refresh) {
				assertTrue(setup.service().refreshBankAccessParameterData(setup.access(), "1234".toCharArray()));
			} else {
				assertTrue(setup.service().addNewBankAccess(setup.access()));
				assertTrue(setup.service().saveBankAccessAccountsToDB(setup.access()));
			}
		}
		verify(setup.service(), never()).newHbciJob(setup.handler(), "SEPAInfo");
		verify(setup.handler(), times(refresh ? 0 : 1)).execute();
	}

	private void storeInstitute(String blz, String bic) {
		Institute institute = new Institute();
		institute.setBlz(blz);
		institute.setBankName("Bank " + blz);
		institute.setBic(bic);
		institute.setImportNumber(1);
		institute.setLastChanged(LocalDate.of(2026, Month.JANUARY, 1));
		institute.setImportFile(dbController.insertOrUpdate(new ImportHistory("bic-" + blz + ".csv")).getId());
		institute.setStateType(InstituteStatus.ACTIVE);
		dbController.insertOrUpdate(institute);
	}

	private record AccessSetup(BankAccessService service, BankAccess access, HBCIPassport passport, HBCIHandler handler) {
	}

	private static Konto createKonto(String iban, String blz, String number) {
		Konto konto = new Konto();
		konto.country = "DE";
		konto.blz = blz;
		konto.number = number;
		konto.iban = iban;
		konto.bic = "BANKDEFFXXX";
		konto.name = "John Doe";
		konto.type = "Girokonto";
		konto.acctype = "0";
		konto.curr = "EUR";
		konto.allowedGVs = List.of("HKCCS", "HKIPZ");
		return konto;
	}
}
