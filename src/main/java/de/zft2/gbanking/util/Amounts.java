package de.zft2.gbanking.util;

import java.math.BigDecimal;
import java.math.RoundingMode;

import de.zft2.gbanking.db.dao.enu.Currency;
import de.zft2.gbanking.exception.GBankingException;

/**
 * Central helper for the comparison and normalization of monetary amounts.
 *
 * <p>
 * The methods clarify how a missing amount is treated: a missing amount is either never equal to
 * a present one or it counts as zero. Both variants are needed in the application, so they are
 * offered under explicit names instead of a single method with a flag.
 * </p>
 */
public final class Amounts {

	private static final int CURRENCY_SCALE = 2;

	private Amounts() {
	}

	public static long toMinorUnits(BigDecimal amount, Currency currency) {
		if (amount == null || currency == null) {
			throw new GBankingException("Für einen Geldbetrag fehlen Betrag oder Währung.");
		}
		try {
			return amount.movePointRight(currency.getMinorUnitDigits()).longValueExact();
		} catch (ArithmeticException exception) {
			throw new GBankingException("Der Betrag kann in " + currency
					+ " nicht ohne Genauigkeitsverlust oder Wertebereichsüberschreitung gespeichert werden.", exception);
		}
	}

	public static BigDecimal fromMinorUnits(long amount, Currency currency) {
		return BigDecimal.valueOf(amount, currency.getMinorUnitDigits());
	}

	public static String decimalText(BigDecimal value) {
		return value == null ? null : value.stripTrailingZeros().toPlainString();
	}

	public static BigDecimal parseDecimal(String value, String field) {
		try {
			return value == null ? null : new BigDecimal(value);
		} catch (NumberFormatException exception) {
			throw new GBankingException("Ungültiger Dezimalwert für " + field + ".", exception);
		}
	}

	public static void requirePositive(BigDecimal value, String field) {
		if (value == null || value.signum() <= 0) {
			throw new GBankingException("Für " + field + " ist ein positiver Dezimalwert erforderlich.");
		}
	}

	public static void requireOrdered(BigDecimal lower, BigDecimal upper) {
		if (lower != null && upper != null && lower.compareTo(upper) > 0) {
			throw new GBankingException("Die untere Betragsgrenze darf die obere Betragsgrenze nicht überschreiten.");
		}
	}

	/**
	 * Compares two amounts. A missing amount is never equal to a present one.
	 *
	 * @param left  the first amount, may be {@code null}
	 * @param right the second amount, may be {@code null}
	 * @return {@code true} if both amounts are present and have the same value
	 */
	public static boolean sameAmount(BigDecimal left, BigDecimal right) {
		return left != null && right != null && left.compareTo(right) == 0;
	}

	/**
	 * Compares two amounts. Two missing amounts are considered equal.
	 *
	 * @param left  the first amount, may be {@code null}
	 * @param right the second amount, may be {@code null}
	 * @return {@code true} if both amounts are missing or have the same value
	 */
	public static boolean sameAmountIncludingMissing(BigDecimal left, BigDecimal right) {
		return left == null ? right == null : right != null && left.compareTo(right) == 0;
	}

	/**
	 * Rounds the amount to the currency scale. A missing amount is normalized to zero.
	 *
	 * @param amount the amount to normalize, may be {@code null}
	 * @return the rounded amount, never {@code null}
	 */
	public static BigDecimal normalizeAmount(BigDecimal amount) {
		return amount == null ? BigDecimal.ZERO : amount.setScale(CURRENCY_SCALE, RoundingMode.HALF_UP);
	}

	/**
	 * Compares two amounts rounded to the currency scale. A missing amount counts as zero.
	 *
	 * @param left  the first amount, may be {@code null}
	 * @param right the second amount, may be {@code null}
	 * @return {@code true} if both normalized amounts have the same value
	 */
	public static boolean sameRoundedAmount(BigDecimal left, BigDecimal right) {
		return normalizeAmount(left).compareTo(normalizeAmount(right)) == 0;
	}
}
