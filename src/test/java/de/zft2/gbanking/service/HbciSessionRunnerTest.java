package de.zft2.gbanking.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.kapott.hbci.exceptions.HBCI_Exception;
import org.kapott.hbci.manager.HBCIHandler;
import org.kapott.hbci.passport.HBCIPassport;

import de.zft2.gbanking.BaseMessagesDb;
import de.zft2.gbanking.concurrent.CancellationSupport;
import de.zft2.gbanking.db.dao.BankAccess;
import de.zft2.gbanking.hbci.GBankingHBCICallback;
import de.zft2.gbanking.service.bankaccess.BankAccessService;
import de.zft2.gbanking.testdata.TestDataFactory;

class HbciSessionRunnerTest {

	private static final List<Class<? extends Service>> SERVICES_TO_STUB = List.of(BankAccessService.class);

	@BeforeEach
	void setUp() {
		ServiceStubbingUtil.initStubbedServicesInContext(SERVICES_TO_STUB);
	}

	@AfterEach
	void tearDown() {
		ServiceStubbingUtil.unloadStubbedServicesInContext(SERVICES_TO_STUB);
	}

	@Test
	void run_shouldSerializeHbciOperationsForSameBankAccess() throws Exception {
		BankAccessService hbciSupport = ServiceRegistry.getService(BankAccessService.class);
		HbciSessionRunner runner = new HbciSessionRunner(ignored -> mock(GBankingHBCICallback.class));
		BankAccess bankAccess = TestDataFactory.createSampleBankAccess("10020030");
		CountDownLatch firstOperationStarted = new CountDownLatch(1);
		CountDownLatch releaseFirstOperation = new CountDownLatch(1);
		AtomicInteger activeOperations = new AtomicInteger();
		AtomicBoolean overlapped = new AtomicBoolean();
		AtomicBoolean holdOperation = new AtomicBoolean(true);

		doAnswer(invocation -> mock(HBCIPassport.class)).when(hbciSupport).initBankConnection(eq(bankAccess), any(GBankingHBCICallback.class));
		doAnswer(invocation -> mock(HBCIHandler.class)).when(hbciSupport).createHBCIHandler(eq(BaseMessagesDb.getVersion().getId()), any(HBCIPassport.class));

		ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			Future<Boolean> first = executor.submit(() -> runTrackedOperation(runner, bankAccess, activeOperations, overlapped,
					firstOperationStarted, releaseFirstOperation, holdOperation));
			assertTrue(firstOperationStarted.await(1, TimeUnit.SECONDS));

			CountDownLatch secondOperationStarted = new CountDownLatch(1);
			Future<Boolean> second = executor.submit(() -> runTrackedOperation(runner, bankAccess, activeOperations, overlapped,
					secondOperationStarted, new CountDownLatch(0), new AtomicBoolean(false)));

			assertFalse(secondOperationStarted.await(100, TimeUnit.MILLISECONDS));
			assertFalse(second.isDone());
			releaseFirstOperation.countDown();
			assertTrue(first.get(1, TimeUnit.SECONDS));
			assertTrue(second.get(1, TimeUnit.SECONDS));
			assertFalse(overlapped.get());
		} finally {
			executor.shutdownNow();
		}
	}

	@Test
	void run_shouldSerializeHbciOperationsAcrossDifferentBankAccesses() throws Exception {
		BankAccessService hbciSupport = ServiceRegistry.getService(BankAccessService.class);
		HbciSessionRunner runner = new HbciSessionRunner(ignored -> mock(GBankingHBCICallback.class));
		BankAccess firstBankAccess = TestDataFactory.createSampleBankAccess("10020030");
		BankAccess secondBankAccess = TestDataFactory.createSampleBankAccess("40050060");
		CountDownLatch firstOperationStarted = new CountDownLatch(1);
		CountDownLatch releaseFirstOperation = new CountDownLatch(1);
		AtomicInteger activeOperations = new AtomicInteger();
		AtomicBoolean overlapped = new AtomicBoolean();

		doAnswer(invocation -> mock(HBCIPassport.class)).when(hbciSupport).initBankConnection(any(BankAccess.class), any(GBankingHBCICallback.class));
		doAnswer(invocation -> mock(HBCIHandler.class)).when(hbciSupport).createHBCIHandler(eq(BaseMessagesDb.getVersion().getId()), any(HBCIPassport.class));

		ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			Future<Boolean> first = executor.submit(() -> runTrackedOperation(runner, firstBankAccess, activeOperations, overlapped,
					firstOperationStarted, releaseFirstOperation, new AtomicBoolean(true)));
			assertTrue(firstOperationStarted.await(1, TimeUnit.SECONDS));

			CountDownLatch secondOperationStarted = new CountDownLatch(1);
			Future<Boolean> second = executor.submit(() -> runTrackedOperation(runner, secondBankAccess, activeOperations, overlapped,
					secondOperationStarted, new CountDownLatch(0), new AtomicBoolean(false)));

			assertFalse(secondOperationStarted.await(100, TimeUnit.MILLISECONDS));
			assertFalse(second.isDone());
			releaseFirstOperation.countDown();
			assertTrue(first.get(1, TimeUnit.SECONDS));
			assertTrue(second.get(1, TimeUnit.SECONDS));
			assertFalse(overlapped.get());
		} finally {
			executor.shutdownNow();
		}
	}

	@Test
	void runShouldUseExplicitProtocolVersion() throws Exception {
		BankAccessService support = ServiceRegistry.getService(BankAccessService.class);
		BankAccess access = TestDataFactory.createSampleBankAccess("10020030");
		access.getFints().setHbciVersion("220");
		doAnswer(invocation -> mock(HBCIPassport.class)).when(support)
				.initBankConnection(eq(access), any(GBankingHBCICallback.class));
		doAnswer(invocation -> mock(HBCIHandler.class)).when(support)
				.createHBCIHandler(eq("220"), any(HBCIPassport.class));
		new HbciSessionRunner(ignored -> mock(GBankingHBCICallback.class)).run(access, null, session -> true);
		verify(support).createHBCIHandler(eq("220"), any(HBCIPassport.class));
	}

	@Test
	void clearSecretShouldOverwriteSecretCharsAndAcceptNull() {
		char[] secret = "12345".toCharArray();

		HbciSessionRunner.clearSecret(secret);
		HbciSessionRunner.clearSecret(null);

		assertArrayEquals(new char[] { '\0', '\0', '\0', '\0', '\0' }, secret);
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void cancellationShouldCleanUpAndKeepLocalAndWholeTaskCancellationDistinct(boolean cancelWholeTask) throws Exception {
		BankAccessService support = ServiceRegistry.getService(BankAccessService.class);
		BankAccess access = TestDataFactory.createSampleBankAccess("10020030");
		GBankingHBCICallback callback = mock(GBankingHBCICallback.class);
		HBCIPassport passport = mock(HBCIPassport.class);
		HBCIHandler handler = mock(HBCIHandler.class);
		AtomicBoolean local = new AtomicBoolean();
		AtomicBoolean wholeTask = new AtomicBoolean();
		when(callback.isCancellationRequested()).thenAnswer(invocation -> local.get());
		doAnswer(invocation -> passport).when(support).initBankConnection(eq(access), any(GBankingHBCICallback.class));
		doAnswer(invocation -> handler).when(support).createHBCIHandler(any(), eq(passport));
		HbciSessionRunner runner = new HbciSessionRunner(ignored -> callback);
		char[] secret = "123".toCharArray();
		Runnable operation = () -> CancellationSupport.runWithCancellation(() -> wholeTask.get(), () ->
			assertFalse(runner.runGuarded("test", 1, access, secret, session -> {
				local.set(true);
				wholeTask.set(cancelWholeTask);
				throw new HBCI_Exception("Connection cancelled");
			}, exception -> true, () -> false)));
		if (cancelWholeTask) {
			assertThrows(CancellationException.class, () -> operation.run());
		} else {
			operation.run();
			verify(callback).handleCancellation();
		}
		verify(handler).close();
		verify(passport).close();
		verify(callback).finishStatusDialog();
		assertArrayEquals(new char[3], secret);
		assertFalse(Thread.currentThread().isInterrupted());
		local.set(false);
		assertTrue(runner.<Boolean>run(access, null, session -> true));
	}

	private boolean runTrackedOperation(HbciSessionRunner runner, BankAccess bankAccess, AtomicInteger activeOperations, AtomicBoolean overlapped,
			CountDownLatch started, CountDownLatch release, AtomicBoolean holdOperation) throws Exception {
		return runner.run(bankAccess, null, session -> {
			if (activeOperations.incrementAndGet() > 1) {
				overlapped.set(true);
			}
			started.countDown();
			boolean isZero = true;
			if (holdOperation.get()) {
				isZero = release.await(1, TimeUnit.SECONDS);
			}
			activeOperations.decrementAndGet();
			return isZero;
		});
	}
}
