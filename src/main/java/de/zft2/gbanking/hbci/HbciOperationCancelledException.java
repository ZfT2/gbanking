package de.zft2.gbanking.hbci;

/**
 * Cancels one FinTS session without cancelling the surrounding background task.
 */
public final class HbciOperationCancelledException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public HbciOperationCancelledException() {
		super("FinTS operation cancelled by user");
	}
}
