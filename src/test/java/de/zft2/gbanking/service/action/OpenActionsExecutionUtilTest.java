package de.zft2.gbanking.service.action;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import de.zft2.gbanking.concurrent.CancellationSupport;
import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.enu.OrderType;
import de.zft2.gbanking.db.dao.enu.AccountRetrievalStatus;
import de.zft2.gbanking.db.dao.enu.MoneyTransferStatus;
import de.zft2.gbanking.db.dao.MoneyTransfer;
import de.zft2.gbanking.service.account.AccountStatementAcknowledgementResult;
import de.zft2.gbanking.service.account.AccountStatementRetrievalResult;
import de.zft2.gbanking.service.account.AccountStatementService;
import de.zft2.gbanking.service.account.AccountTransactionRetrievalResult;
import de.zft2.gbanking.service.account.AccountTransactionService;
import de.zft2.gbanking.service.action.OpenActionsExecutionUtil.ActionStatus;
import de.zft2.gbanking.service.action.OpenActionsExecutionUtil.ActionType;
import de.zft2.gbanking.service.action.OpenActionsExecutionUtil.ExecutionSummary;
import de.zft2.gbanking.service.booking.BookingCategoryService;
import de.zft2.gbanking.service.GBankingService;
import de.zft2.gbanking.service.BankingCapabilityService;
import de.zft2.gbanking.service.moneytransfer.MoneyTransferService;
import de.zft2.gbanking.service.moneytransfer.MoneyTransferExecutionResult;
import de.zft2.gbanking.service.moneytransfer.MoneyTransferSettings;
import de.zft2.gbanking.service.settings.SettingsStore;
import de.zft2.gbanking.service.booking.AutoRebookingService;
import de.zft2.gbanking.testdata.TestDataFactory;
import de.zft2.gbanking.service.Service;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.service.ServiceStubbingUtil;



class OpenActionsExecutionUtilTest {

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();

	private static final List<Class<? extends Service>> SERVICES_TO_STUB = List.of(GBankingService.class, MoneyTransferService.class,
			AccountTransactionService.class, AccountStatementService.class, BookingCategoryService.class, BankingCapabilityService.class);

	@BeforeEach
	void setUp() {
		ServiceStubbingUtil.initStubbedServicesInContext(SERVICES_TO_STUB);
	}

	@AfterEach
	void tearDown() {
		ServiceStubbingUtil.unloadStubbedServicesInContext(SERVICES_TO_STUB);
	}

	@Test
	void shouldExecuteEverySelectedActionInDisplayOrder() {
		GBankingService gBankingService = ServiceRegistry.getService(GBankingService.class);
		AccountTransactionService accountTransactionService = ServiceRegistry.getService(AccountTransactionService.class);

		BankAccount accountUpdates = account(1);
		BankAccount transferAccount = account(2);
		BankAccount scheduledInventory = account(3);
		BankAccount standingInventory = account(4);
		BankAccount statements = account(5);
		BankAccount receipts = account(6);
		MoneyTransfer transfer = new MoneyTransfer();
		OpenActionsSelection selection = new OpenActionsSelection(List.of(accountUpdates), List.of(new OpenTransferAction(transferAccount, transfer)),
				List.of(scheduledInventory), List.of(standingInventory), List.of(statements), List.of(receipts));
		when(accountTransactionService.retrieveAccountTransactionsWithResult(eq(accountUpdates), any(char[].class)))
				.thenReturn(AccountTransactionRetrievalResult.success());

		MoneyTransferService moneyTransferService = ServiceRegistry.getService(MoneyTransferService.class);
		when(moneyTransferService.executeTransferWithResult(eq(transfer), eq(transferAccount), any(char[].class)))
				.thenReturn(new MoneyTransferExecutionResult(true, false));
		when(moneyTransferService.retrieveMoneyTransferInventory(eq(scheduledInventory), eq(OrderType.SCHEDULED_TRANSFER), any(char[].class))).thenReturn(true);
		when(moneyTransferService.retrieveMoneyTransferInventory(eq(standingInventory), eq(OrderType.STANDING_ORDER), any(char[].class))).thenReturn(true);

		AccountStatementService accountStatementService = ServiceRegistry.getService(AccountStatementService.class);
		when(accountStatementService.retrieveAccountStatementsWithResult(eq(statements), any(char[].class)))
				.thenReturn(AccountStatementRetrievalResult.success(List.of()));
		when(accountStatementService.acknowledgeAccountStatementsWithResult(eq(receipts), any(char[].class)))
				.thenReturn(AccountStatementAcknowledgementResult.success(1));

		ExecutionSummary summary = OpenActionsExecutionUtil.execute(selection, account -> "1234".toCharArray());

		InOrder order = inOrder(accountTransactionService, gBankingService, moneyTransferService, accountStatementService);
		order.verify(accountTransactionService).retrieveAccountTransactionsWithResult(eq(accountUpdates), any(char[].class));
		order.verify(gBankingService).postRetriveActions(List.of(accountUpdates));
		order.verify(moneyTransferService).executeTransferWithResult(eq(transfer), eq(transferAccount), any(char[].class));
		order.verify(moneyTransferService).retrieveMoneyTransferInventory(eq(scheduledInventory), eq(OrderType.SCHEDULED_TRANSFER), any(char[].class));
		order.verify(moneyTransferService).retrieveMoneyTransferInventory(eq(standingInventory), eq(OrderType.STANDING_ORDER), any(char[].class));
		order.verify(accountStatementService).retrieveAccountStatementsWithResult(eq(statements), any(char[].class));
		order.verify(accountStatementService).acknowledgeAccountStatementsWithResult(eq(receipts), any(char[].class));
		order.verifyNoMoreInteractions();
		assertEquals(6, summary.successfulActions());
		assertEquals(0, summary.failedActions());
		assertEquals(0, summary.skippedActions());
		assertEquals(0, summary.cancelledActions());
		assertTrue(summary.blockedBankAccessIds().isEmpty());
		assertEquals(
				List.of(ActionType.ACCOUNT_UPDATE, ActionType.TRANSFER, ActionType.SCHEDULED_TRANSFER_INVENTORY, ActionType.STANDING_ORDER_INVENTORY,
						ActionType.ACCOUNT_STATEMENT, ActionType.ACCOUNT_STATEMENT_RECEIPT),
				summary.actionResults().stream().map(action -> action.actionType()).toList());
		assertTrue(summary.actionResults().stream().allMatch(action -> action.status() == ActionStatus.SUCCESSFUL));
	}

	@Test
	void shouldBlockRemainingActionsOfWrongPinBankAccessAndContinueOtherBankAccesses() {
		AccountTransactionService accountTransactionService = ServiceRegistry.getService(AccountTransactionService.class);

		BankAccount wrongPinAccount = account(1, 10);
		BankAccount blockedAccount = account(2, 10);
		BankAccount otherBankAccount = account(3, 20);
		MoneyTransfer blockedTransfer = new MoneyTransfer();
		OpenActionsSelection selection = new OpenActionsSelection(List.of(wrongPinAccount, blockedAccount, otherBankAccount),
				List.of(new OpenTransferAction(blockedAccount, blockedTransfer)), List.of(otherBankAccount), List.of(blockedAccount), List.of(blockedAccount),
				List.of(otherBankAccount));
		when(accountTransactionService.retrieveAccountTransactionsWithResult(eq(wrongPinAccount), any(char[].class)))
				.thenReturn(AccountTransactionRetrievalResult.wrongPinFailure());
		when(accountTransactionService.retrieveAccountTransactionsWithResult(eq(otherBankAccount), any(char[].class)))
				.thenReturn(AccountTransactionRetrievalResult.success());

		MoneyTransferService moneyTransferService = ServiceRegistry.getService(MoneyTransferService.class);
		when(moneyTransferService.retrieveMoneyTransferInventory(eq(otherBankAccount), eq(OrderType.SCHEDULED_TRANSFER), any(char[].class))).thenReturn(true);

		AccountStatementService accountStatementService = ServiceRegistry.getService(AccountStatementService.class);
		when(accountStatementService.acknowledgeAccountStatementsWithResult(eq(otherBankAccount), any(char[].class)))
				.thenReturn(AccountStatementAcknowledgementResult.success(1));

		ExecutionSummary summary = OpenActionsExecutionUtil.execute(selection, account -> "1234".toCharArray());

		verify(accountTransactionService, never()).retrieveAccountTransactionsWithResult(eq(blockedAccount), any(char[].class));
		verify(moneyTransferService, never()).executeTransferWithResult(eq(blockedTransfer), eq(blockedAccount), any(char[].class));
		verify(moneyTransferService, never()).retrieveMoneyTransferInventory(eq(blockedAccount), eq(OrderType.STANDING_ORDER), any(char[].class));
		verify(accountStatementService, never()).retrieveAccountStatementsWithResult(eq(blockedAccount), any(char[].class));
		verify(accountTransactionService).retrieveAccountTransactionsWithResult(eq(otherBankAccount), any(char[].class));
		verify(moneyTransferService).retrieveMoneyTransferInventory(eq(otherBankAccount), eq(OrderType.SCHEDULED_TRANSFER), any(char[].class));
		verify(accountStatementService).acknowledgeAccountStatementsWithResult(eq(otherBankAccount), any(char[].class));
		assertEquals(3, summary.successfulActions());
		assertEquals(1, summary.failedActions());
		assertEquals(4, summary.skippedActions());
		assertEquals(0, summary.cancelledActions());
		assertEquals(Set.of(10), summary.blockedBankAccessIds());
		assertEquals(
				List.of(ActionStatus.FAILED, ActionStatus.SKIPPED_WRONG_PIN, ActionStatus.SUCCESSFUL, ActionStatus.SKIPPED_WRONG_PIN, ActionStatus.SUCCESSFUL,
						ActionStatus.SKIPPED_WRONG_PIN, ActionStatus.SKIPPED_WRONG_PIN, ActionStatus.SUCCESSFUL),
				summary.actionResults().stream().map(action -> action.status()).toList());
	}

	@Test
	void shouldSkipSameAccessTransfersAndQueuedRefreshAfterTransferPinFailure() {
		BankAccount first = account(1, 10);
		BankAccount failed = account(2, 10);
		BankAccount skipped = account(3, 10);
		BankAccount other = account(4, 20);
		List<OpenTransferAction> actions = List.of(first, failed, skipped, other).stream()
				.map(account -> new OpenTransferAction(account, transfer(account, OrderType.TRANSFER, MoneyTransferStatus.SENT))).toList();
		OpenActionsSelection selection = new OpenActionsSelection(List.of(), actions, List.of(first, other), List.of(), List.of(), List.of());
		MoneyTransferService transfers = ServiceRegistry.getService(MoneyTransferService.class);
		AccountTransactionService transactions = ServiceRegistry.getService(AccountTransactionService.class);
		when(transfers.executeTransferWithResult(any(), any(), any())).thenAnswer(invocation ->
				new MoneyTransferExecutionResult(invocation.getArgument(1) != failed, invocation.getArgument(1) == failed));
		when(ServiceRegistry.getService(BankingCapabilityService.class).supportsAccountTransactions(any())).thenReturn(true);
		when(transactions.retrieveAccountTransactionsWithResult(eq(other), any())).thenReturn(AccountTransactionRetrievalResult.success());
		when(transfers.retrieveMoneyTransferInventory(eq(other), eq(OrderType.SCHEDULED_TRANSFER), any())).thenReturn(true);
		AtomicInteger pinRequests = new AtomicInteger();

		ExecutionSummary summary = OpenActionsExecutionUtil.execute(selection, selected -> {
			pinRequests.incrementAndGet();
			return new char[] {'1'};
		});

		assertEquals(List.of(ActionStatus.SUCCESSFUL, ActionStatus.FAILED, ActionStatus.SKIPPED_WRONG_PIN,
				ActionStatus.SUCCESSFUL, ActionStatus.SKIPPED_WRONG_PIN, ActionStatus.SUCCESSFUL),
				summary.actionResults().stream().map(action -> action.status()).toList());
		assertEquals(Set.of(10), summary.blockedBankAccessIds());
		assertEquals(5, pinRequests.get());
		verify(transfers, never()).executeTransferWithResult(any(), eq(skipped), any());
		verify(transactions, never()).retrieveAccountTransactionsWithResult(eq(first), any());
		verify(transactions).retrieveAccountTransactionsWithResult(eq(other), any());
		assertEquals(List.of(AccountRetrievalStatus.WRONG_PIN, AccountRetrievalStatus.SUCCESS),
				summary.transferRefreshResults().stream().map(result -> result.retrieval().status()).toList());
	}

	@Test
	void shouldBlockReceiptAfterWrongPinFromStatementAndContinueOtherBankAccess() {

		BankAccount wrongPinAccount = account(1, 10);
		BankAccount sameBankAccess = account(2, 10);
		BankAccount otherBankAccess = account(3, 20);
		OpenActionsSelection selection = new OpenActionsSelection(List.of(), List.of(), List.of(), List.of(), List.of(wrongPinAccount),
				List.of(sameBankAccess, otherBankAccess));

		AccountStatementService accountStatementService = ServiceRegistry.getService(AccountStatementService.class);
		when(accountStatementService.retrieveAccountStatementsWithResult(eq(wrongPinAccount), any(char[].class)))
				.thenReturn(AccountStatementRetrievalResult.wrongPinFailure());
		when(accountStatementService.acknowledgeAccountStatementsWithResult(eq(otherBankAccess), any(char[].class)))
				.thenReturn(AccountStatementAcknowledgementResult.success(1));

		ExecutionSummary summary = OpenActionsExecutionUtil.execute(selection, account -> "1234".toCharArray());

		verify(accountStatementService, never()).acknowledgeAccountStatementsWithResult(eq(sameBankAccess), any(char[].class));
		verify(accountStatementService).acknowledgeAccountStatementsWithResult(eq(otherBankAccess), any(char[].class));
		assertEquals(1, summary.successfulActions());
		assertEquals(1, summary.failedActions());
		assertEquals(1, summary.skippedActions());
		assertEquals(0, summary.cancelledActions());
		assertEquals(Set.of(10), summary.blockedBankAccessIds());
	}

	@Test
	void shouldSummarizeOrdinaryFailuresWithoutBlockingBankAccess() {

		BankAccount account = account(1, 10);
		MoneyTransfer transfer = new MoneyTransfer();
		OpenActionsSelection selection = new OpenActionsSelection(List.of(), List.of(new OpenTransferAction(account, transfer)), List.of(account), List.of(),
				List.of(), List.of());

		MoneyTransferService moneyTransferService = ServiceRegistry.getService(MoneyTransferService.class);
		when(moneyTransferService.executeTransferWithResult(eq(transfer), eq(account), any(char[].class)))
				.thenReturn(new MoneyTransferExecutionResult(false, false));
		when(moneyTransferService.retrieveMoneyTransferInventory(eq(account), eq(OrderType.SCHEDULED_TRANSFER), any(char[].class))).thenReturn(true);

		ExecutionSummary summary = OpenActionsExecutionUtil.execute(selection, selected -> "1234".toCharArray());

		verify(moneyTransferService).executeTransferWithResult(eq(transfer), eq(account), any(char[].class));
		verify(moneyTransferService).retrieveMoneyTransferInventory(eq(account), eq(OrderType.SCHEDULED_TRANSFER), any(char[].class));
		assertEquals(1, summary.successfulActions());
		assertEquals(1, summary.failedActions());
		assertEquals(0, summary.skippedActions());
		assertEquals(0, summary.cancelledActions());
		assertTrue(summary.blockedBankAccessIds().isEmpty());
	}

	@Test
	void shouldReportUnstartedActionsAsCancelled() {
		GBankingService gBankingService = ServiceRegistry.getService(GBankingService.class);
		AccountTransactionService accountTransactionService = ServiceRegistry.getService(AccountTransactionService.class);

		BankAccount completedAccount = account(1, 10);
		BankAccount cancelledAccount = account(2, 20);
		MoneyTransfer cancelledTransfer = new MoneyTransfer();
		OpenActionsSelection selection = new OpenActionsSelection(List.of(completedAccount, cancelledAccount),
				List.of(new OpenTransferAction(cancelledAccount, cancelledTransfer)), List.of(), List.of(), List.of(), List.of());
		AtomicBoolean cancellationRequested = new AtomicBoolean();
		when(accountTransactionService.retrieveAccountTransactionsWithResult(eq(completedAccount), any(char[].class))).thenAnswer(invocation -> {
			cancellationRequested.set(true);
			return AccountTransactionRetrievalResult.success();
		});
		AtomicReference<ExecutionSummary> summaryReference = new AtomicReference<>();

		assertThrows(CancellationException.class, () -> CancellationSupport.runWithCancellation(() -> cancellationRequested.get(),
				() -> summaryReference.set(OpenActionsExecutionUtil.execute(selection, account -> "1234".toCharArray()))));

		verify(accountTransactionService).retrieveAccountTransactionsWithResult(eq(completedAccount), any(char[].class));
		verify(accountTransactionService, never()).retrieveAccountTransactionsWithResult(eq(cancelledAccount), any(char[].class));

		MoneyTransferService moneyTransferService = ServiceRegistry.getService(MoneyTransferService.class);
		verify(moneyTransferService, never()).executeTransferWithResult(eq(cancelledTransfer), eq(cancelledAccount), any(char[].class));
		verify(gBankingService, never()).postRetriveActions(List.of(completedAccount, cancelledAccount));
		ExecutionSummary summary = summaryReference.get();
		assertEquals(1, summary.successfulActions());
		assertEquals(0, summary.failedActions());
		assertEquals(0, summary.skippedActions());
		assertEquals(2, summary.cancelledActions());
		assertEquals(List.of(ActionStatus.SUCCESSFUL, ActionStatus.CANCELLED, ActionStatus.CANCELLED),
				summary.actionResults().stream().map(action -> action.status()).toList());
	}

	@ParameterizedTest
	@EnumSource(value = OrderType.class, names = {"TRANSFER", "URGENT_TRANSFER", "REALTIME_TRANSFER", "FOREIGN_TRANSFER"})
	void shouldRefreshEachAccountOnceAfterAllTransfersAndBeforeInventory(OrderType type) {
		BankAccount first = account(1, 10);
		BankAccount second = account(2, 20);
		MoneyTransfer firstTransfer = transfer(first, type, MoneyTransferStatus.SENT);
		MoneyTransfer secondTransfer = transfer(first, type, MoneyTransferStatus.SENT);
		MoneyTransfer thirdTransfer = transfer(second, type, MoneyTransferStatus.SENT);
		OpenActionsSelection selection = new OpenActionsSelection(List.of(first),
				List.of(new OpenTransferAction(first, firstTransfer), new OpenTransferAction(first, secondTransfer),
						new OpenTransferAction(second, thirdTransfer)), List.of(first), List.of(), List.of(), List.of());
		MoneyTransferService transfers = ServiceRegistry.getService(MoneyTransferService.class);
		AccountTransactionService transactions = ServiceRegistry.getService(AccountTransactionService.class);
		GBankingService banking = ServiceRegistry.getService(GBankingService.class);
		AutoRebookingService.Result rules = new AutoRebookingService.Result(1, List.of(), List.of());
		char[] firstPin = "1234".toCharArray();
		char[] secondPin = "5678".toCharArray();
		when(ServiceRegistry.getService(BankingCapabilityService.class).supportsAccountTransactions(any())).thenReturn(true);
		when(transfers.executeTransferWithResult(any(), any(), any())).thenAnswer(invocation -> {
			BankAccount selected = invocation.getArgument(1);
			assertArrayEquals(selected == first ? firstPin : secondPin, invocation.getArgument(2));
			return new MoneyTransferExecutionResult(true, false);
		});
		when(transactions.retrieveAccountTransactionsWithResult(any(), any())).thenAnswer(invocation -> {
			BankAccount selected = invocation.getArgument(0);
			assertArrayEquals(selected == first ? firstPin : secondPin, invocation.getArgument(1));
			return AccountTransactionRetrievalResult.success(2, 1).withAutoRebookingResult(rules);
		});
		when(transfers.retrieveMoneyTransferInventory(eq(first), eq(OrderType.SCHEDULED_TRANSFER), any())).thenReturn(true);

		ExecutionSummary summary = OpenActionsExecutionUtil.execute(selection, selected -> selected == first ? firstPin : secondPin);

		InOrder order = inOrder(transfers, transactions, banking);
		order.verify(transactions).retrieveAccountTransactionsWithResult(eq(first), any());
		order.verify(banking).postRetriveActions(List.of(first));
		order.verify(transfers).executeTransferWithResult(eq(firstTransfer), eq(first), any());
		order.verify(transfers).executeTransferWithResult(eq(secondTransfer), eq(first), any());
		order.verify(transfers).executeTransferWithResult(eq(thirdTransfer), eq(second), any());
		order.verify(transactions).retrieveAccountTransactionsWithResult(eq(first), any());
		order.verify(banking).postRetriveActions(List.of(first));
		order.verify(transactions).retrieveAccountTransactionsWithResult(eq(second), any());
		order.verify(banking).postRetriveActions(List.of(second));
		order.verify(transfers).retrieveMoneyTransferInventory(eq(first), eq(OrderType.SCHEDULED_TRANSFER), any());
		assertEquals(List.of(1, 2), summary.transferRefreshResults().stream().map(result -> result.accountId()).toList());
		assertTrue(summary.transferRefreshResults().stream().allMatch(result -> result.description().contains(rules.summary())));
		assertEquals(5, summary.successfulActions());
		assertFalse(summary.hasProblems());
		assertNotNull(first.getSessionRetrievalAt());
		assertNotNull(second.getSessionRetrievalAt());
		ArgumentCaptor<char[]> pins = ArgumentCaptor.forClass(char[].class);
		verify(transfers, times(3)).executeTransferWithResult(any(), any(), pins.capture());
		pins.getAllValues().forEach(pin -> assertArrayEquals(new char[pin.length], pin));
		ArgumentCaptor<char[]> retrievalPins = ArgumentCaptor.forClass(char[].class);
		verify(transactions, times(3)).retrieveAccountTransactionsWithResult(any(), retrievalPins.capture());
		// The ordinary pre-transfer retrieval owns its copy; the shared follow-up clears both later copies.
		retrievalPins.getAllValues().subList(1, 3).forEach(pin -> assertArrayEquals(new char[pin.length], pin));
		assertArrayEquals("1234".toCharArray(), firstPin);
		assertArrayEquals("5678".toCharArray(), secondPin);
	}

	@ParameterizedTest
	@CsvSource({"SCHEDULED_TRANSFER,SENT,true", "STANDING_ORDER,INVENTORY,true", "TRANSFER,ERROR,false",
			"TRANSFER,UNCERTAIN,false", "REALTIME_TRANSFER,ERROR,true", "TRANSFER,NEW,true", "TRANSFER,SENT,false"})
	void shouldNotRefreshExcludedOrUnconfirmedTransfers(OrderType type, MoneyTransferStatus status, boolean successful) {
		BankAccount account = account(1);
		MoneyTransfer transfer = transfer(account, type, status);
		when(ServiceRegistry.getService(MoneyTransferService.class).executeTransferWithResult(eq(transfer), eq(account), any()))
				.thenReturn(new MoneyTransferExecutionResult(successful, false));

		ExecutionSummary summary = OpenActionsExecutionUtil.execute(transferSelection(account, transfer), selected -> new char[] {'1'});

		assertTrue(summary.transferRefreshResults().isEmpty());
		verify(ServiceRegistry.getService(AccountTransactionService.class), never()).retrieveAccountTransactionsWithResult(any(), any());
	}

	@Test
	void shouldKeepRefreshDisabledAcrossSettingInitialization() {
		assertTrue(MoneyTransferSettings.isTransactionRefreshEnabled());
		var setting = SettingsStore.current().find(MoneyTransferSettings.REFRESH_TRANSACTIONS).orElseThrow();
		setting.setValue("false");
		database.controller().insertOrUpdate(setting);
		MoneyTransferSettings.ensureSettingsExist();
		assertFalse(MoneyTransferSettings.isTransactionRefreshEnabled());
		BankAccount account = account(1);
		MoneyTransfer transfer = transfer(account, OrderType.TRANSFER, MoneyTransferStatus.SENT);
		when(ServiceRegistry.getService(MoneyTransferService.class).executeTransferWithResult(eq(transfer), eq(account), any()))
				.thenReturn(new MoneyTransferExecutionResult(true, false));

		ExecutionSummary summary = OpenActionsExecutionUtil.execute(transferSelection(account, transfer), selected -> new char[] {'1'});

		assertTrue(summary.transferRefreshResults().isEmpty());
		verify(ServiceRegistry.getService(AccountTransactionService.class), never()).retrieveAccountTransactionsWithResult(any(), any());
	}

	@ParameterizedTest
	@ValueSource(strings = {"failure", "exception", "wrongPin", "wrongPinException", "cancelled", "postProcessing"})
	void shouldReportRefreshFailuresWithoutChangingTransfersOrRetrying(String outcome) {
		BankAccount first = account(1, 10);
		BankAccount sameAccess = account(2, 10);
		BankAccount otherAccess = account(3, 20);
		List<OpenTransferAction> actions = List.of(first, sameAccess, otherAccess).stream()
				.map(account -> new OpenTransferAction(account, transfer(account, OrderType.TRANSFER, MoneyTransferStatus.SENT))).toList();
		OpenActionsSelection selection = new OpenActionsSelection(List.of(), actions, List.of(first), List.of(), List.of(), List.of());
		MoneyTransferService transfers = ServiceRegistry.getService(MoneyTransferService.class);
		AccountTransactionService transactions = ServiceRegistry.getService(AccountTransactionService.class);
		when(transfers.executeTransferWithResult(any(), any(), any())).thenReturn(new MoneyTransferExecutionResult(true, false));
		when(transfers.retrieveMoneyTransferInventory(eq(first), eq(OrderType.SCHEDULED_TRANSFER), any())).thenReturn(true);
		when(ServiceRegistry.getService(BankingCapabilityService.class).supportsAccountTransactions(any())).thenReturn(true);
		if (outcome.equals("postProcessing")) {
			doThrow(new IllegalStateException("Post-processing failed")).when(ServiceRegistry.getService(GBankingService.class)).postRetriveActions(List.of(first));
		}
		AtomicReference<char[]> failedPin = new AtomicReference<>();
		when(transactions.retrieveAccountTransactionsWithResult(any(), any())).thenAnswer(invocation -> {
			if (invocation.getArgument(0) != first) {
				return AccountTransactionRetrievalResult.success();
			}
			failedPin.set(invocation.getArgument(1));
			return switch (outcome) {
			case "exception" -> throw new IllegalStateException("Bank unavailable");
			case "wrongPinException" -> throw new IllegalStateException("PIN gesperrt");
			case "wrongPin" -> AccountTransactionRetrievalResult.wrongPinFailure();
			case "cancelled" -> AccountTransactionRetrievalResult.cancelled("Cancelled");
			case "postProcessing" -> AccountTransactionRetrievalResult.success(2, 1)
					.withAutoRebookingResult(new AutoRebookingService.Result(1, List.of(), List.of()));
			default -> AccountTransactionRetrievalResult.failure();
			};
		});

		ExecutionSummary summary = OpenActionsExecutionUtil.execute(selection, selected -> new char[] {'1', '2'});

		assertEquals(3, summary.transferRefreshResults().size());
		assertTrue(summary.hasProblems());
		assertFalse(summary.transferRefreshResults().get(0).description().contains("<unknown"));
		assertTrue(actions.stream().allMatch(action -> action.moneyTransfer().getMoneytransferStatus() == MoneyTransferStatus.SENT));
		verify(transfers, times(3)).executeTransferWithResult(any(), any(), any());
		assertArrayEquals(new char[2], failedPin.get());
		boolean blocked = outcome.startsWith("wrongPin");
		boolean cancelled = outcome.equals("cancelled");
		verify(transactions, times(blocked || cancelled ? 0 : 1)).retrieveAccountTransactionsWithResult(eq(sameAccess), any());
		verify(transactions, times(cancelled ? 0 : 1)).retrieveAccountTransactionsWithResult(eq(otherAccess), any());
		verify(transfers, times(blocked || cancelled ? 0 : 1))
				.retrieveMoneyTransferInventory(eq(first), eq(OrderType.SCHEDULED_TRANSFER), any());
		assertEquals(blocked ? Set.of(10) : Set.of(), summary.blockedBankAccessIds());
		assertEquals(0, summary.failedActions());
		assertEquals(blocked ? 1 : 0, summary.skippedActions());
		assertEquals(cancelled ? 1 : 0, summary.cancelledActions());
		assertEquals(outcome.equals("postProcessing"), summary.transferRefreshResults().get(0).retrieval().autoRebookingResult().hasActivity());
		assertEquals(outcome.equals("postProcessing") ? 2 : 0, summary.transferRefreshResults().get(0).retrieval().newBookingCount());
	}

	@Test
	void shouldSkipUnsupportedRefreshWithoutRequestingAnotherPin() {
		BankAccount account = account(1);
		MoneyTransfer transfer = transfer(account, OrderType.TRANSFER, MoneyTransferStatus.SENT);
		when(ServiceRegistry.getService(MoneyTransferService.class).executeTransferWithResult(eq(transfer), eq(account), any()))
				.thenReturn(new MoneyTransferExecutionResult(true, false));
		AtomicInteger requests = new AtomicInteger();

		ExecutionSummary summary = OpenActionsExecutionUtil.execute(transferSelection(account, transfer), selected -> {
			requests.incrementAndGet();
			return new char[] {'1'};
		});

		assertEquals(1, requests.get());
		assertEquals(AccountRetrievalStatus.FAILED, summary.transferRefreshResults().get(0).retrieval().status());
		verify(ServiceRegistry.getService(AccountTransactionService.class), never()).retrieveAccountTransactionsWithResult(any(), any());
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void shouldNotStartRefreshAfterCancellationAndShouldClearTransferCopy(boolean interrupt) {
		BankAccount account = account(1);
		MoneyTransfer transfer = transfer(account, OrderType.TRANSFER, MoneyTransferStatus.SENT);
		AtomicBoolean cancelled = new AtomicBoolean();
		AtomicReference<char[]> operationPin = new AtomicReference<>();
		AtomicReference<ExecutionSummary> latest = new AtomicReference<>();
		when(ServiceRegistry.getService(MoneyTransferService.class).executeTransferWithResult(eq(transfer), eq(account), any())).thenAnswer(invocation -> {
			operationPin.set(invocation.getArgument(2));
			if (interrupt) {
				Thread.currentThread().interrupt();
			} else {
				cancelled.set(true);
			}
			return new MoneyTransferExecutionResult(true, false);
		});
		OpenActionsSelection selection = transferSelection(account, transfer);

		try {
			assertThrows(CancellationException.class, () -> CancellationSupport.runWithCancellation(() -> cancelled.get(),
					() -> OpenActionsExecutionUtil.execute(selection, selected -> new char[] {'1'}, summary -> latest.set(summary))));
		} finally {
			Thread.interrupted();
		}

		assertArrayEquals(new char[1], operationPin.get());
		assertEquals(1, latest.get().successfulActions());
		assertEquals(AccountRetrievalStatus.CANCELLED, latest.get().transferRefreshResults().get(0).retrieval().status());
		verify(ServiceRegistry.getService(AccountTransactionService.class), never()).retrieveAccountTransactionsWithResult(any(), any());
	}

	@Test
	void shouldClearTransferCopyWhenExecutionThrowsBeforeSessionStart() {
		BankAccount account = account(1);
		OpenActionsSelection selection = transferSelection(account, transfer(account, OrderType.TRANSFER, MoneyTransferStatus.NEW));
		AtomicReference<char[]> operationPin = new AtomicReference<>();
		when(ServiceRegistry.getService(MoneyTransferService.class).executeTransferWithResult(any(), any(), any())).thenAnswer(invocation -> {
			operationPin.set(invocation.getArgument(2));
			throw new IllegalStateException("Cannot initialize bank access");
		});

		assertThrows(IllegalStateException.class, () -> OpenActionsExecutionUtil.execute(selection, selected -> new char[] {'1'}));

		assertArrayEquals(new char[1], operationPin.get());
		verify(ServiceRegistry.getService(AccountTransactionService.class), never()).retrieveAccountTransactionsWithResult(any(), any());
	}

	private MoneyTransfer transfer(BankAccount account, OrderType type, MoneyTransferStatus status) {
		MoneyTransfer transfer = new MoneyTransfer();
		transfer.setAccountId(account.getId());
		transfer.setOrderType(type);
		transfer.setMoneytransferStatus(status);
		return transfer;
	}

	private OpenActionsSelection transferSelection(BankAccount account, MoneyTransfer transfer) {
		return new OpenActionsSelection(List.of(), List.of(new OpenTransferAction(account, transfer)), List.of(), List.of(), List.of(), List.of());
	}

	private BankAccount account(int id) {
		return account(id, id);
	}

	private BankAccount account(int id, int bankAccessId) {
		return TestDataFactory.createWithIdAndBankAccess(id, bankAccessId);
	}
}
