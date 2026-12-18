package de.zft2.gbanking.hbci;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

class HbciCancellationTest {

	@Test
	void cancellationShouldWakeStatusDelayWithoutInterruptingWorker() throws Exception {
		HbciCancellation cancellation = new HbciCancellation();
		CountDownLatch waiting = new CountDownLatch(1);
		var worker = Executors.newSingleThreadExecutor();
		try {
			var result = worker.submit(() -> {
				synchronized (cancellation) {
					waiting.countDown();
					assertThrows(HbciOperationCancelledException.class, () -> cancellation.awaitDelay(60));
				}
				return Thread.currentThread().isInterrupted();
			});
			assertTrue(waiting.await(3, TimeUnit.SECONDS));
			assertTrue(cancellation.cancel());
			assertFalse(result.get(3, TimeUnit.SECONDS));
			assertThrows(HbciOperationCancelledException.class, () -> cancellation.complete());
			cancellation.acceptBankResult();
			cancellation.throwIfRequested();
			assertFalse(cancellation.cancel());
		} finally {
			worker.shutdownNow();
		}
	}

	@Test
	void completedPersistencePhaseShouldRejectLateCancellation() {
		HbciCancellation cancellation = new HbciCancellation();
		cancellation.complete();
		assertFalse(cancellation.cancel());
		cancellation.throwIfRequested();
	}
}
