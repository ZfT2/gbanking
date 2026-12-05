package de.zft2.gbanking.db.dao;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Objects;

import de.zft2.gbanking.util.Amounts;

public record BankAccountBalanceSnapshot(int accountId, long amountMinor, String balanceType, String source,
		LocalDate bankDate, LocalDateTime retrievedAt) {

	public BankAccountBalanceSnapshot {
		if (accountId <= 0 || balanceType == null || balanceType.isBlank() || source == null || source.isBlank()) {
			throw new IllegalArgumentException("A persisted account, balance type and source are required.");
		}
		Objects.requireNonNull(retrievedAt, "retrievedAt");
	}

	public static BankAccountBalanceSnapshot of(BankAccount account, BigDecimal amount, String balanceType,
			String source, LocalDate bankDate) {
		return new BankAccountBalanceSnapshot(account.getId(), Amounts.toMinorUnits(amount, account.getBaseCurrency()),
				balanceType, source, bankDate, LocalDateTime.now());
	}
}
