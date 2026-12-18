package de.zft2.gbanking.hbci;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

public final class HbciCancellation {

	private boolean requested;
	private boolean finished;
	private CompletableFuture<?> request;

	public synchronized boolean cancel() {
		if (finished || requested) {
			return false;
		}
		requested = true;
		closeRequest();
		notifyAll();
		return true;
	}

	public synchronized boolean isRequested() {
		return requested;
	}

	public synchronized void throwIfRequested() {
		if (requested) {
			throw new HbciOperationCancelledException();
		}
	}

	public synchronized <T> CompletableFuture<T> startRequest(Supplier<CompletableFuture<T>> sender) {
		throwIfRequested();
		CompletableFuture<T> result = sender.get();
		request = result;
		return result;
	}

	public synchronized void closeRequest() {
		if (request != null) {
			request.cancel(true);
			request = null;
		}
	}

	public synchronized void finish() {
		finished = true;
		closeRequest();
	}

	public synchronized void complete() {
		throwIfRequested();
		finish();
	}

	public synchronized void acceptBankResult() {
		requested = false;
		finish();
	}

	public synchronized void awaitDelay(int seconds) throws InterruptedException {
		long remaining = TimeUnit.SECONDS.toNanos(seconds);
		long deadline = System.nanoTime() + remaining;
		while (remaining > 0) {
			throwIfRequested();
			TimeUnit.NANOSECONDS.timedWait(this, remaining);
			remaining = deadline - System.nanoTime();
		}
		throwIfRequested();
	}
}
