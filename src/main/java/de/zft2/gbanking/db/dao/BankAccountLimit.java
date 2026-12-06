package de.zft2.gbanking.db.dao;

import java.time.LocalDateTime;
import java.util.Objects;

/**
 * Account limit reported by the bank in the FinTS user parameter data (UPD). The type follows FinTS:
 * E = per order, T = daily, W = weekly, M = monthly, Z = rolling period of {@code days} days.
 */
public record BankAccountLimit(String limitType, long amountMinor, Integer days, LocalDateTime createdAt) {

	public BankAccountLimit {
		if (limitType == null || limitType.length() != 1 || (days != null && days <= 0)) {
			throw new IllegalArgumentException("A single-character limit type and positive days are required.");
		}
		Objects.requireNonNull(createdAt, "createdAt");
	}
}
