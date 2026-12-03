package de.zft2.gbanking.gui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.MoneyTransfer;
import de.zft2.gbanking.gui.panel.action.PinAskDialog;
import de.zft2.gbanking.service.BankingCapabilityService;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.service.action.OpenActionsExecutionUtil;
import de.zft2.gbanking.service.action.OpenActionsExecutionUtil.ExecutionSummary;
import de.zft2.gbanking.service.action.OpenActionsSelection;
import de.zft2.gbanking.service.moneytransfer.MoneyTransferService;
import de.zft2.gbanking.testdata.TestDataFactory;
import javafx.concurrent.Task;

class PinRequestCoordinatorTest {

	@Test
	void requestPinsByBankAccessShouldRequestOnePinPerBankAccess() {
		List<Integer> requestedAccountIds = new ArrayList<>();
		PinRequestCoordinator coordinator = new PinRequestCoordinator(account -> {
			requestedAccountIds.add(account.getId());
			return new char[] { (char) ('0' + account.getId()) };
		});

		Map<Integer, char[]> pins = coordinator.requestPinsByBankAccess(
				List.of(account(1, 10), account(2, 10), account(3, 20)));

		assertEquals(List.of(1, 3), requestedAccountIds);
		assertEquals(List.of(10, 20), new ArrayList<>(pins.keySet()));
		assertArrayEquals(new char[] { '1' }, pins.get(10));
		assertArrayEquals(new char[] { '3' }, pins.get(20));
		PinRequestCoordinator.clearPins(pins);
	}

	@Test
	void requestPinsShouldClearPreviouslyEnteredPinsWhenCancelled() {
		char[] enteredPin = { '1', '2', '3', '4' };
		AtomicInteger requestCount = new AtomicInteger();
		PinRequestCoordinator coordinator = new PinRequestCoordinator(
				account -> requestCount.getAndIncrement() == 0 ? enteredPin : null);

		Map<Integer, BankAccount> accountsById = new LinkedHashMap<>();
		accountsById.put(1, account(1, 10));
		accountsById.put(2, account(2, 20));
		Map<Integer, char[]> pins = coordinator.requestPinsByAccountId(accountsById);

		assertTrue(pins.isEmpty());
		assertArrayEquals(new char[enteredPin.length], enteredPin);
	}

	@Test
	void requestPinsShouldClearPreviouslyEnteredPinsWhenPromptFails() {
		char[] enteredPin = { '1', '2', '3', '4' };
		AtomicInteger requestCount = new AtomicInteger();
		PinRequestCoordinator coordinator = new PinRequestCoordinator(account -> {
			if (requestCount.getAndIncrement() == 0) {
				return enteredPin;
			}
			throw new IllegalStateException();
		});
		List<BankAccount> accounts = List.of(account(1, 10), account(2, 20));

		assertThrows(IllegalStateException.class,
				() -> coordinator.requestPinsByBankAccess(accounts));
		assertArrayEquals(new char[enteredPin.length], enteredPin);
	}

	@Test
	void requestPinsByAccountShouldUseAccountsAsKeys() {
		BankAccount firstAccount = account(1, 10);
		BankAccount secondAccount = account(2, 10);
		PinRequestCoordinator coordinator = new PinRequestCoordinator(account -> new char[] { '1' });

		Map<BankAccount, char[]> pins = coordinator.requestPinsByAccount(List.of(firstAccount, secondAccount));

		assertEquals(List.of(firstAccount, secondAccount), new ArrayList<>(pins.keySet()));
		PinRequestCoordinator.clearPins(pins);
	}

	@Test
	void pinUtilitiesShouldCopyAndClearSecrets() {
		char[] pin = { '1', '2', '3', '4' };
		char[] copy = PinRequestCoordinator.copyPin(pin);
		PinRequestCoordinator coordinator = new PinRequestCoordinator(account -> pin);
		Map<Integer, char[]> pins = coordinator.requestPinsByAccountId(Map.of(99, account(1, 10)));

		assertNotSame(pin, copy);
		assertArrayEquals(pin, copy);
		assertNull(PinRequestCoordinator.copyPin(null));
		assertTrue(pins.containsKey(99));

		PinRequestCoordinator.clearPins(pins);
		assertTrue(pins.isEmpty());
		assertArrayEquals(new char[pin.length], pin);
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void transferRunShouldUseSharedExecutionAndFinallyClearOwnedPin(boolean fail) throws Exception {
		GBankingGui gui = mock(GBankingGui.class, CALLS_REAL_METHODS);
		MoneyTransferService transfers = mock(MoneyTransferService.class);
		BankingCapabilityService capabilities = mock(BankingCapabilityService.class);
		PinAskDialog dialog = mock(PinAskDialog.class);
		BankAccount account = account(1, 10);
		MoneyTransfer transfer = new MoneyTransfer();
		transfer.setAccountId(account.getId());
		when(transfers.retrieveOpenTransfers()).thenReturn(List.of(transfer));
		when(transfers.getAccountForOpenMoneytransfers(account.getId())).thenReturn(account);
		when(capabilities.requiresInteractiveCredential(account)).thenReturn(true);
		char[] ownedPin = {'1', '2', '3', '4'};
		when(dialog.requestPin(account.getBlz(), account.getBankName())).thenReturn(ownedPin);
		Field field = GBankingGui.class.getDeclaredField("moneyTransferService");
		field.setAccessible(true);
		field.set(gui, transfers);
		AtomicReference<Task<?>> taskReference = new AtomicReference<>();
		doAnswer(invocation -> {
			taskReference.set(invocation.getArgument(0));
			return null;
		}).when(gui).startBackgroundTask(any(), anyString());

		try (var services = mockStatic(ServiceRegistry.class); var execution = mockStatic(OpenActionsExecutionUtil.class)) {
			services.when(() -> ServiceRegistry.getService(BankingCapabilityService.class)).thenReturn(capabilities);
			execution.when(() -> OpenActionsExecutionUtil.execute(any(), any(), any())).thenAnswer(invocation -> {
				OpenActionsSelection selection = invocation.getArgument(0);
				Function<BankAccount, char[]> provider = invocation.getArgument(1);
				assertEquals(List.of(transfer), selection.transfers().stream().map(action -> action.moneyTransfer()).toList());
				assertSame(ownedPin, provider.apply(account));
				assertArrayEquals(new char[] {'1', '2', '3', '4'}, ownedPin);
				if (fail) {
					throw new IllegalStateException("Bank unavailable");
				}
				return new ExecutionSummary(List.of(), Set.of());
			});
			gui.executeTransfers(dialog);
			Task<?> task = taskReference.get();
			Method call = task.getClass().getDeclaredMethod("call");
			call.setAccessible(true);
			if (fail) {
				assertThrows(InvocationTargetException.class, () -> call.invoke(task));
			} else {
				call.invoke(task);
			}
		}

		verify(dialog).requestPin(account.getBlz(), account.getBankName());
		assertArrayEquals(new char[ownedPin.length], ownedPin);
	}

	private static BankAccount account(int id, int bankAccessId) {
		return TestDataFactory.createWithIdAndBankAccess(id, bankAccessId);
	}
}
