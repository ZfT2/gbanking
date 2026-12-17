package de.zft2.gbanking.util;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Derives the national account number from an IBAN.
 *
 * <p>The BBAN of an IBAN is built from country specific fields. Only the field holding the national
 * account number is relevant for the account number, so its position and length are needed for every
 * country. The layouts use the ISO 13616 field notation, where {@code b} is the bank code, {@code s}
 * the branch code, {@code c} the account number and {@code x} the national check digits. The national
 * account number is the {@code c} field including the trailing national check digits, because these
 * digits belong to the account number in the national notation.
 */
public class IbanStructure {

	private static final String BBAN_BANK5_BRANCH5_ACCOUNT11_CHECK2 = "bbbbbssssscccccccccccxx";
	private static final String BBAN_BANK4_ACCOUNT16 = "bbbbcccccccccccccccc";
	private static final String BBAN_BANK4_ACCOUNT20 = "bbbbcccccccccccccccccccc";
	private static final String BBAN_BANK4_ACCOUNT9_CHECK1 = "bbbbcccccccccx";

	private static final int BBAN_START = 4;

	/** Position and length of the account number field within the BBAN. */
	private record AccountNumberRange(int start, int length) {
	}

	/** ISO 13616 field layouts of the BBAN, keyed by ISO 3166 country code. */
	private static final Map<String, String> BBAN_LAYOUTS = Map.ofEntries(
			Map.entry("AD", "bbbbsssscccccccccccc"),
			Map.entry("AE", "bbbcccccccccccccccc"),
			Map.entry("AL", "bbbssssxcccccccccccccccc"),
			Map.entry("AT", "bbbbbccccccccccc"),
			Map.entry("AZ", BBAN_BANK4_ACCOUNT20),
			Map.entry("BA", "bbbsssccccccccxx"),
			Map.entry("BE", "bbbcccccccxx"),
			Map.entry("BG", "bbbbssssttcccccccc"),
			Map.entry("BH", "bbbbcccccccccccccc"),
			Map.entry("BI", "bbbbbsssssccccccccccccc"),
			Map.entry("BR", "bbbbbbbbssssscccccccccctn"),
			Map.entry("BY", "bbbbaaaacccccccccccccccc"),
			Map.entry("CH", "bbbbbcccccccccccc"),
			Map.entry("CR", "0bbbcccccccccccccc"),
			Map.entry("CY", "bbbssssscccccccccccccccc"),
			Map.entry("CZ", "bbbbppppppcccccccccc"),
			Map.entry("DE", "bbbbbbbbcccccccccc"),
			Map.entry("DJ", "bbbbbsssssccccccccccccc"),
			Map.entry("DK", BBAN_BANK4_ACCOUNT9_CHECK1),
			Map.entry("DO", BBAN_BANK4_ACCOUNT20),
			Map.entry("EE", "bbsscccccccccccx"),
			Map.entry("EG", "bbbbssssccccccccccccccccc"),
			Map.entry("ES", "bbbbssssxxcccccccccc"),
			Map.entry("FI", "bbbbbbcccccccx"),
			Map.entry("FK", "bbcccccccccccc"),
			Map.entry("FO", BBAN_BANK4_ACCOUNT9_CHECK1),
			Map.entry("FR", BBAN_BANK5_BRANCH5_ACCOUNT11_CHECK2),
			Map.entry("GB", "bbbbsssssscccccccc"),
			Map.entry("GE", "bbcccccccccccccccc"),
			Map.entry("GI", "bbbbccccccccccccccc"),
			Map.entry("GL", BBAN_BANK4_ACCOUNT9_CHECK1),
			Map.entry("GR", "bbbsssscccccccccccccccc"),
			Map.entry("GT", "bbbbmmttcccccccccccccccc"),
			Map.entry("HN", BBAN_BANK4_ACCOUNT20),
			Map.entry("HR", "bbbbbbbcccccccccc"),
			Map.entry("HU", "bbbssssxcccccccccccccccx"),
			Map.entry("IE", "qqqqbbbbbbcccccccc"),
			Map.entry("IL", "bbbsssccccccccccccc"),
			Map.entry("IQ", "bbbbssscccccccccccc"),
			Map.entry("IS", "bbssttcccccciiiiiiiiii"),
			Map.entry("IT", "xbbbbbssssscccccccccccc"),
			Map.entry("JO", "bbbbsssscccccccccccccccccc"),
			Map.entry("KW", "bbbbcccccccccccccccccccccc"),
			Map.entry("KZ", "bbbccccccccccccc"),
			Map.entry("LB", BBAN_BANK4_ACCOUNT20),
			Map.entry("LC", "bbbbcccccccccccccccccccccccc"),
			Map.entry("LI", "bbbbbcccccccccccc"),
			Map.entry("LT", "bbbbbccccccccccc"),
			Map.entry("LU", "bbbccccccccccccc"),
			Map.entry("LV", "bbbbccccccccccccc"),
			Map.entry("LY", "bbbsssccccccccccccccc"),
			Map.entry("MC", BBAN_BANK5_BRANCH5_ACCOUNT11_CHECK2),
			Map.entry("MD", "bbcccccccccccccccccc"),
			Map.entry("ME", "bbbcccccccccccccxx"),
			Map.entry("MK", "bbbccccccccccxx"),
			Map.entry("MN", "bbbbcccccccccccc"),
			Map.entry("MR", BBAN_BANK5_BRANCH5_ACCOUNT11_CHECK2),
			Map.entry("MT", "bbbbssssscccccccccccccccccc"),
			Map.entry("MU", "bbbbbbsscccccccccccc000mmm"),
			Map.entry("NI", "aaaacccccccccccccccccccc"),
			Map.entry("NL", BBAN_BANK4_ACCOUNT9_CHECK1),
			Map.entry("NO", "bbbbccccccx"),
			Map.entry("OM", "bbbcccccccccccccccc"),
			Map.entry("PK", BBAN_BANK4_ACCOUNT16),
			Map.entry("PL", "bbbbbbbbcccccccccccccccc"),
			Map.entry("PS", "bbbbccccccccccccccccccccc"),
			Map.entry("PT", "bbbbsssscccccccccccxx"),
			Map.entry("QA", "bbbbccccccccccccccccccccc"),
			Map.entry("RO", BBAN_BANK4_ACCOUNT16),
			Map.entry("RS", "bbbcccccccccccccxx"),
			Map.entry("RU", "bbbbbbbbbsssssccccccccccccccc"),
			Map.entry("SA", "bbcccccccccccccccccc"),
			Map.entry("SC", "bbbbbbssccccccccccccccccmmm"),
			Map.entry("SD", "bbcccccccccccc"),
			Map.entry("SE", "bbbccccccccccccccccx"),
			Map.entry("SI", "bbsssccccccccxx"),
			Map.entry("SK", "bbbbppppppcccccccccc"),
			Map.entry("SM", "xbbbbbssssscccccccccccc"),
			Map.entry("SO", "bbbsssccccccccccccc"),
			Map.entry("ST", "bbbbssssccccccccccccc"),
			Map.entry("SV", BBAN_BANK4_ACCOUNT20),
			Map.entry("TL", "bbbccccccccccccccxx"),
			Map.entry("TN", "bbssscccccccccccccxx"),
			Map.entry("TR", "bbbbb0cccccccccccccccc"),
			Map.entry("UA", "bbbbbbccccccccccccccccccc"),
			Map.entry("VA", "bbbccccccccccccccc"),
			Map.entry("VG", BBAN_BANK4_ACCOUNT16),
			Map.entry("XK", "bbbbcccccccccccc"),
			Map.entry("YE", "bbbbsssscccccccccccccccccc"));

	private static final Map<String, AccountNumberRange> ACCOUNT_NUMBER_RANGES = buildAccountNumberRanges();

	/* SWIFT IBAN Registry BBAN character classes; lengths come from the layouts above. */
	private static final Map<String, String> BBAN_FORMATS = Map.ofEntries(
			Map.entry("AD", "[0-9]{8}[A-Z0-9]{12}"),
			Map.entry("AL", "[0-9]{8}[A-Z0-9]{16}"),
			Map.entry("AZ", "[A-Z]{4}[A-Z0-9]{20}"),
			Map.entry("BG", "[A-Z]{4}[0-9]{6}[A-Z0-9]{8}"),
			Map.entry("BH", "[A-Z]{4}[A-Z0-9]{14}"),
			Map.entry("BR", "[0-9]{23}[A-Z][A-Z0-9]"),
			Map.entry("BY", "[A-Z0-9]{4}[0-9]{4}[A-Z0-9]{16}"),
			Map.entry("CH", "[0-9]{5}[A-Z0-9]{12}"),
			Map.entry("CY", "[0-9]{8}[A-Z0-9]{16}"),
			Map.entry("DO", "[A-Z0-9]{4}[0-9]{20}"),
			Map.entry("FK", "[A-Z]{2}[0-9]{12}"),
			Map.entry("FR", "[0-9]{10}[A-Z0-9]{11}[0-9]{2}"),
			Map.entry("GB", "[A-Z]{4}[0-9]{14}"),
			Map.entry("GE", "[A-Z]{2}[0-9]{16}"),
			Map.entry("GI", "[A-Z]{4}[A-Z0-9]{15}"),
			Map.entry("GR", "[0-9]{7}[A-Z0-9]{16}"),
			Map.entry("GT", "[A-Z0-9]{24}"),
			Map.entry("HN", "[A-Z]{4}[0-9]{20}"),
			Map.entry("IE", "[A-Z]{4}[0-9]{14}"),
			Map.entry("IQ", "[A-Z]{4}[0-9]{15}"),
			Map.entry("IT", "[A-Z][0-9]{10}[A-Z0-9]{12}"),
			Map.entry("JO", "[A-Z]{4}[0-9]{4}[A-Z0-9]{18}"),
			Map.entry("KW", "[A-Z]{4}[A-Z0-9]{22}"),
			Map.entry("KZ", "[0-9]{3}[A-Z0-9]{13}"),
			Map.entry("LB", "[0-9]{4}[A-Z0-9]{20}"),
			Map.entry("LC", "[A-Z]{4}[A-Z0-9]{24}"),
			Map.entry("LI", "[0-9]{5}[A-Z0-9]{12}"),
			Map.entry("LU", "[0-9]{3}[A-Z0-9]{13}"),
			Map.entry("LV", "[A-Z]{4}[A-Z0-9]{13}"),
			Map.entry("MC", "[0-9]{10}[A-Z0-9]{11}[0-9]{2}"),
			Map.entry("MD", "[A-Z0-9]{20}"),
			Map.entry("MK", "[0-9]{3}[A-Z0-9]{10}[0-9]{2}"),
			Map.entry("MT", "[A-Z]{4}[0-9]{5}[A-Z0-9]{18}"),
			Map.entry("MU", "[A-Z]{4}[0-9]{19}[A-Z]{3}"),
			Map.entry("NI", "[A-Z]{4}[0-9]{20}"),
			Map.entry("NL", "[A-Z]{4}[0-9]{10}"),
			Map.entry("OM", "[0-9]{3}[A-Z0-9]{16}"),
			Map.entry("PK", "[A-Z]{4}[A-Z0-9]{16}"),
			Map.entry("PS", "[A-Z]{4}[A-Z0-9]{21}"),
			Map.entry("QA", "[A-Z]{4}[A-Z0-9]{21}"),
			Map.entry("RO", "[A-Z]{4}[A-Z0-9]{16}"),
			Map.entry("SA", "[0-9]{2}[A-Z0-9]{18}"),
			Map.entry("SC", "[A-Z]{4}[0-9]{20}[A-Z]{3}"),
			Map.entry("SM", "[A-Z][0-9]{10}[A-Z0-9]{12}"),
			Map.entry("SV", "[A-Z]{4}[0-9]{20}"),
			Map.entry("TR", "[0-9]{6}[A-Z0-9]{16}"),
			Map.entry("UA", "[0-9]{6}[A-Z0-9]{19}"),
			Map.entry("VG", "[A-Z]{4}[0-9]{16}"),
			Map.entry("YE", "[A-Z]{4}[0-9]{4}[A-Z0-9]{18}"));

	static boolean hasValidFormat(String electronicIban) {
		String country = electronicIban.substring(0, 2);
		String layout = BBAN_LAYOUTS.get(country);
		String bban = electronicIban.substring(BBAN_START);
		return layout != null && bban.length() == layout.length()
				&& Pattern.matches(BBAN_FORMATS.getOrDefault(country, "[0-9]+"), bban);
	}

	private IbanStructure() {
		/* This utility class should not be instantiated */
	}

	/**
	 * Returns the national account number contained in the given IBAN.
	 *
	 * @param iban the IBAN in electronic or print format
	 * @return the national account number, or {@code null} if the country is unknown or the IBAN is
	 *         malformed
	 */
	public static String extractAccountNumber(String iban) {
		String normalizedIban = normalizeIban(iban);
		if (normalizedIban == null) {
			return null;
		}
		AccountNumberRange range = ACCOUNT_NUMBER_RANGES.get(normalizedIban.substring(0, 2));
		if (range == null) {
			return null;
		}
		int start = BBAN_START + range.start();
		int end = start + range.length();
		if (end > normalizedIban.length()) {
			return null;
		}
		return normalizedIban.substring(start, end);
	}

	/**
	 * Returns the IBAN in electronic format, or {@code null} if the value is not a valid IBAN.
	 *
	 * @param iban the IBAN in electronic or print format
	 * @return the normalized IBAN
	 */
	public static String normalizeIban(String iban) {
		String normalized = IbanCalculator.toElectronicFormat(iban);
		return IbanCalculator.isValidIban(normalized) ? normalized : null;
	}

	private static Map<String, AccountNumberRange> buildAccountNumberRanges() {
		Map<String, AccountNumberRange> ranges = new LinkedHashMap<>();
		BBAN_LAYOUTS.forEach((country, layout) -> {
			AccountNumberRange range = parseAccountNumberRange(layout);
			if (range != null) {
				ranges.put(country, range);
			}
		});
		return Map.copyOf(ranges);
	}

	private static AccountNumberRange parseAccountNumberRange(String layout) {
		int accountStart = layout.indexOf('c');
		if (accountStart < 0) {
			return null;
		}
		int accountEnd = layout.lastIndexOf('c');
		// The national check digits belong to the account number in the national notation.
		while (accountEnd + 1 < layout.length() && layout.charAt(accountEnd + 1) == 'x') {
			accountEnd++;
		}
		return new AccountNumberRange(accountStart, accountEnd - accountStart + 1);
	}
}
