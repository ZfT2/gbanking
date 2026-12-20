package de.zft2.gbanking.util;

import java.util.Objects;

import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.enu.AccountType;
import de.zft2.gbanking.mapper.HbciMapper;

public final class BankAccountIdentity {

	private BankAccountIdentity() {
	}

	public static boolean compatibleRoles(BankAccount first, BankAccount second) {
		AccountType firstType = first.getAccountType();
		AccountType secondType = second.getAccountType();
		if (firstType == null || firstType == AccountType.UNKNOWN_ACCOUNT) {
			return true;
		}
		return secondType == null || secondType == AccountType.UNKNOWN_ACCOUNT
				|| (firstType == AccountType.DEPOT) == (secondType == AccountType.DEPOT);
	}

	public static boolean matches(BankAccount first, BankAccount second) {
		String firstSubnumber = HbciMapper.normalizeAccountNumber(first.getSubnumber());
		String secondSubnumber = HbciMapper.normalizeAccountNumber(second.getSubnumber());
		if (!compatibleRoles(first, second)
				|| firstSubnumber != null && secondSubnumber != null && !Objects.equals(firstSubnumber, secondSubnumber)) {
			return false;
		}
		String firstKey = HbciMapper.accountReferenceKey(first);
		return sameIdentifier(first.getProviderAccountId(), second.getProviderAccountId())
				|| sameIdentifier(first.getIban(), second.getIban())
				|| firstKey != null && firstKey.equals(HbciMapper.accountReferenceKey(second));
	}

	private static boolean sameIdentifier(String first, String second) {
		return first != null && second != null && !first.isBlank() && first.trim().equalsIgnoreCase(second.trim());
	}
}
