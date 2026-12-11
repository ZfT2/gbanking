package de.zft2.gbanking.service.moneytransfer;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.Function;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import de.zft2.gbanking.BaseMessages;
import de.zft2.gbanking.concurrent.CancellationSupport;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.MoneyTransfer;
import de.zft2.gbanking.db.dao.enu.AccountRetrievalStatus;
import de.zft2.gbanking.db.dao.enu.MoneyTransferStatus;
import de.zft2.gbanking.db.dao.enu.OrderType;
import de.zft2.gbanking.hbci.HbciStatusMessageExtractor;
import de.zft2.gbanking.service.BankingCapabilityService;
import de.zft2.gbanking.service.GBankingService;
import de.zft2.gbanking.service.HbciSessionRunner;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.service.account.AccountTransactionRetrievalResult;
import de.zft2.gbanking.service.account.AccountTransactionService;

/** Run-scoped follow-up retrievals. Credentials remain owned by the caller. */
public final class PostTransferAccountRefresh implements BaseMessages {

	private static final Logger log = LogManager.getLogger(PostTransferAccountRefresh.class);
	private static final String NOT_RUN = "UI_TRANSFER_REFRESH_NOT_RUN";
	private static final String FAILED = "UI_TRANSFER_REFRESH_FAILED";
	private final boolean enabled;
	private final Map<Integer, BankAccount> accounts = new LinkedHashMap<>();
	private final Map<Integer, AccountTransactionRetrievalResult> results = new LinkedHashMap<>();

	public PostTransferAccountRefresh(boolean enabled) {
		this.enabled = enabled;
	}

	public static boolean isImmediateTransfer(MoneyTransfer transfer) {
		OrderType type = transfer != null ? transfer.getOrderType() : null;
		return type == OrderType.TRANSFER || type == OrderType.URGENT_TRANSFER
				|| type == OrderType.REALTIME_TRANSFER || type == OrderType.FOREIGN_TRANSFER;
	}

	public void recordSuccess(MoneyTransfer transfer, BankAccount account) {
		if (enabled && isImmediateTransfer(transfer) && transfer.getMoneytransferStatus() == MoneyTransferStatus.SENT) {
			accounts.putIfAbsent(account.getId(), account);
		}
	}

	public void retrieve(Function<BankAccount, char[]> pinProvider, Set<Integer> blockedAccessIds, Runnable publish) {
		for (BankAccount account : accounts.values()) {
			AccountTransactionRetrievalResult result = retrieveOne(account, pinProvider, blockedAccessIds);
			results.put(account.getId(), result);
			if (result.wrongPin() && account.getBankAccessId() != null) {
				blockedAccessIds.add(account.getBankAccessId());
			}
			publish.run();
			if (result.status() == AccountRetrievalStatus.CANCELLED) {
				throw new CancellationException("Post-transfer transaction retrieval was cancelled");
			}
		}
	}

	private AccountTransactionRetrievalResult retrieveOne(BankAccount account, Function<BankAccount, char[]> pinProvider,
			Set<Integer> blockedAccessIds) {
		char[] pin = null;
		AccountTransactionRetrievalResult retrieval = null;
		try {
			CancellationSupport.throwIfCancellationRequested();
			if (blockedAccessIds.contains(account.getBankAccessId())) {
				return AccountTransactionRetrievalResult.wrongPinFailure(getText(NOT_RUN));
			}
			if (!ServiceRegistry.getService(BankingCapabilityService.class).supportsAccountTransactions(account)) {
				log.warn("Skipping post-transfer retrieval: account id {} does not support transaction retrieval.", account.getId());
				return AccountTransactionRetrievalResult.failure(getText(FAILED));
			}
			char[] original = pinProvider.apply(account);
			pin = original != null ? Arrays.copyOf(original, original.length) : null;
			CancellationSupport.throwIfCancellationRequested();
			retrieval = ServiceRegistry.getService(AccountTransactionService.class).retrieveAccountTransactionsWithResult(account, pin);
			if (retrieval.successful()) {
				account.setSessionRetrievalAt(LocalDateTime.now(ZoneId.systemDefault()));
				CancellationSupport.throwIfCancellationRequested();
				ServiceRegistry.getService(GBankingService.class).postRetriveActions(List.of(account));
			}
			return retrieval;
		} catch (CancellationException exception) {
			return preserveRetrievedBookings(AccountTransactionRetrievalResult.cancelled(getText(NOT_RUN)), retrieval);
		} catch (RuntimeException exception) {
			log.error("Post-transfer transaction retrieval failed for account id {}", account.getId(), exception);
			if (Thread.currentThread().isInterrupted()) {
				return preserveRetrievedBookings(AccountTransactionRetrievalResult.cancelled(getText(NOT_RUN)), retrieval);
			}
			AccountTransactionRetrievalResult failure = HbciStatusMessageExtractor.containsWrongPinFeedback(exception)
					? AccountTransactionRetrievalResult.wrongPinFailure(getText(FAILED))
					: AccountTransactionRetrievalResult.failure(getText(FAILED));
			return preserveRetrievedBookings(failure, retrieval);
		} finally {
			HbciSessionRunner.clearSecret(pin);
		}
	}

	private AccountTransactionRetrievalResult preserveRetrievedBookings(AccountTransactionRetrievalResult outcome,
			AccountTransactionRetrievalResult retrieval) {
		return retrieval == null ? outcome : new AccountTransactionRetrievalResult(outcome.status(), retrieval.newBookingCount(),
				retrieval.pendingBookingCount(), outcome.errorMessage(), retrieval.autoRebookingResult(), retrieval.cancellationProtection());
	}

	public List<Result> results() {
		return accounts.values().stream().map(account -> new Result(account.getId(), account.getAccountName(),
				results.getOrDefault(account.getId(), AccountTransactionRetrievalResult.cancelled(getText(NOT_RUN))))).toList();
	}

	public record Result(int accountId, String accountName, AccountTransactionRetrievalResult retrieval) implements BaseMessages {
		public String description() {
			String name = accountName != null && !accountName.isBlank() ? accountName : Integer.toString(accountId);
			String detail = retrieval.errorMessage();
			if (detail == null || detail.isBlank()) {
				detail = getText(retrieval.status() == AccountRetrievalStatus.CANCELLED ? NOT_RUN : FAILED);
			}
			String description = getText("UI_TRANSFER_REFRESH_RESULT", name, retrieval.successful() ? getText("UI_TRANSFER_REFRESH_SUCCESS") : detail);
			return retrieval.autoRebookingResult().hasActivity() ? description + "\n" + retrieval.autoRebookingResult().summary() : description;
		}
	}
}
