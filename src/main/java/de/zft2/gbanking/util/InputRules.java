package de.zft2.gbanking.util;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;

import de.zft2.gbanking.db.dao.enu.Currency;
import de.zft2.gbanking.exception.GBankingException;

/** Reusable complete-value rules; editing intermediate values remains unrestricted. */
public final class InputRules {
	public record Rule(UnaryOperator<String> normalize, Predicate<String> valid, String messageKey) {
	}

	private static final UnaryOperator<String> UNCHANGED = value -> value;
	private static final UnaryOperator<String> CODE = value -> value.strip().toUpperCase(Locale.ROOT);
	private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("dd.MM.uuuu")
			.withResolverStyle(ResolverStyle.STRICT);
	private static final Set<String> COUNTRIES = Set.copyOf(Arrays.asList(Locale.getISOCountries()));
	private static final Set<String> CURRENCIES = Arrays.stream(Currency.values())
			.map(currency -> currency.name()).collect(Collectors.toUnmodifiableSet());

	public static final Rule REQUIRED = new Rule(UNCHANGED, value -> !value.isBlank(), "UI_VALIDATION_REQUIRED");
	public static final Rule IBAN = optional(value -> IbanCalculator.toElectronicFormat(value),
			value -> IbanCalculator.isValidIban(value), "UI_VALIDATION_IBAN");
	public static final Rule BIC = pattern(CODE, "[A-Z]{4}[A-Z]{2}[A-Z0-9]{2}([A-Z0-9]{3})?", "UI_VALIDATION_BIC");
	public static final Rule BLZ = pattern(value -> value.strip(), "[0-9]{8}", "UI_VALIDATION_BLZ");
	public static final Rule BIC_OR_BLZ = optional(CODE, value -> BIC.valid().test(value) || BLZ.valid().test(value), "UI_VALIDATION_BIC_OR_BLZ");
	public static final Rule COUNTRY = optional(CODE, value -> COUNTRIES.contains(value) || "XK".equals(value), "UI_VALIDATION_COUNTRY");
	public static final Rule CURRENCY = optional(CODE, value -> CURRENCIES.contains(value), "UI_VALIDATION_CURRENCY");
	public static final Rule PORT = optional(value -> value.strip(), value -> validPort(value), "UI_VALIDATION_PORT");
	public static final Rule VERSION = pattern(value -> value.strip(), "[0-9]{1,3}", "UI_VALIDATION_VERSION");
	public static final Rule HTTPS_URL = optional(value -> value.strip(), value -> validFintsUrl(value), "UI_VALIDATION_URL");
	public static final Rule INTEGER = optional(UNCHANGED, value -> validInteger(value), "UI_VALIDATION_NUMBER");
	public static final Rule DECIMAL = optional(UNCHANGED, value -> validDecimal(value), "UI_VALIDATION_NUMBER");
	public static final Rule DATE = optional(UNCHANGED, value -> validDate(value), "UI_VALIDATION_DATE");
	public static final Rule ISIN = optional(CODE, value -> validIsin(value), "UI_VALIDATION_ISIN");
	public static final Rule WKN = pattern(CODE, "[A-HJ-NP-Z0-9]{6}", "UI_VALIDATION_WKN");
	public static final Rule MIC = pattern(CODE, "[A-Z0-9]{4}", "UI_VALIDATION_MIC");
	public static final Rule RULE_NAME = optional(UNCHANGED, value -> value.length() <= 40, "UI_VALIDATION_RULE_NAME");
	public static final Rule REGEX = optional(UNCHANGED, value -> validRegex(value), "UI_VALIDATION_REGEX");

	private InputRules() {
	}

	public static boolean validAccountNumber(String value, String iban, String blz) {
		boolean german = iban != null && CODE.apply(iban).startsWith("DE") || blz != null && !blz.isBlank();
		return !german || value == null || value.isBlank() || value.strip().matches("[0-9]{1,10}");
	}

	public static boolean validAmount(BigDecimal amount, Currency currency) {
		try {
			Amounts.toMinorUnits(amount, currency);
			return true;
		} catch (GBankingException exception) {
			return false;
		}
	}

	private static Rule optional(UnaryOperator<String> normalize, Predicate<String> valid, String key) {
		return new Rule(normalize, value -> value.isBlank() || valid.test(value), key);
	}

	private static Rule pattern(UnaryOperator<String> normalize, String regex, String key) {
		Pattern pattern = Pattern.compile(regex);
		return optional(normalize, value -> pattern.matcher(value).matches(), key);
	}

	private static boolean validPort(String value) {
		if (!value.matches("[0-9]{1,5}")) {
			return false;
		}
		int port = Integer.parseInt(value);
		return port >= 1 && port <= 65535;
	}

	private static boolean validFintsUrl(String value) {
		try {
			URI uri = new URI(value);
			if (uri.getScheme() == null) {
				uri = new URI("https://" + value);
			}
			return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
					&& uri.getUserInfo() == null && uri.getFragment() == null && uri.getPort() == -1;
		} catch (URISyntaxException exception) {
			return false;
		}
	}

	private static boolean validInteger(String value) {
		try {
			Integer.parseInt(value.strip());
			return true;
		} catch (NumberFormatException exception) {
			return false;
		}
	}

	private static boolean validDecimal(String value) {
		try {
			return DecimalText.parseGermanAmount(value) != null;
		} catch (NumberFormatException exception) {
			return false;
		}
	}

	private static boolean validDate(String value) {
		try {
			LocalDate.parse(value.strip(), DATE_FORMAT);
			return true;
		} catch (DateTimeParseException exception) {
			return false;
		}
	}

	private static boolean validRegex(String value) {
		try {
			Pattern.compile(value);
			return true;
		} catch (PatternSyntaxException exception) {
			return false;
		}
	}

	private static boolean validIsin(String value) {
		if (!value.matches("[A-Z]{2}[A-Z0-9]{9}[0-9]")) {
			return false;
		}
		StringBuilder digits = new StringBuilder();
		for (char character : value.toCharArray()) {
			digits.append(Character.digit(character, 36));
		}
		int sum = 0;
		boolean twice = false;
		for (int index = digits.length() - 1; index >= 0; index--) {
			int digit = digits.charAt(index) - '0';
			int weighted = twice ? digit * 2 : digit;
			sum += weighted / 10 + weighted % 10;
			twice = !twice;
		}
		return sum % 10 == 0;
	}
}
