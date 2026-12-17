package de.zft2.gbanking.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class InputRulesTest {
	@ParameterizedTest
	@CsvSource({
			"IBAN, 'gb29 nwbk 6016 1331 9268 19', true",
			"IBAN, DE89370400440532013000, true",
			"IBAN, DE88370400440532013000, false",
			"IBAN, IQ20CBIQ861800101010500, true",
			"IBAN, SO061000001123123456789, true",
			"BIC, byla dem1xxx, false",
			"BIC, byledem1xxx, true",
			"BIC, DEUTDEFF, true",
			"BIC, DEUTDEFFXX, false",
			"BLZ, 01234567, true",
			"BLZ, 1234567, false",
			"BLZ, 1234567A, false",
			"BIC_OR_BLZ, 01234567, true",
			"BIC_OR_BLZ, DEUTDEFFXXX, true",
			"PORT, 65535, true",
			"PORT, 65536, false",
			"PORT, 0, false",
			"COUNTRY, de, true",
			"COUNTRY, ZZ, false",
			"CURRENCY, eur, true",
			"CURRENCY, XYZ, false",
			"ISIN, US0378331005, true",
			"ISIN, US0378331006, false",
			"ISIN, XS0971721963, true",
			"WKN, A0D9PT, true",
			"WKN, A0D9PI, false",
			"MIC, xetr, true",
			"MIC, XET!, false",
			"DATE, 29.02.2024, true",
			"DATE, 29.02.2023, false",
			"INTEGER, 2147483648, false",
			"DECIMAL, '1.234,56', true",
			"REGEX, '[', false"})
	void validatesCompleteNormalizedValues(String name, String value, boolean valid) throws ReflectiveOperationException {
		InputRules.Rule rule = (InputRules.Rule) InputRules.class.getField(name).get(null);
		assertTrue(rule.valid().test(rule.normalize().apply(value)) == valid, name + ": " + value);
	}

	@ParameterizedTest
	@CsvSource({"'https://bank.example/fints', true", "'bank.example/fints', true",
			"'HTTPS://bank.example/fints', true", "'bank.example/fints?type=pin', true",
			"'http://bank.example', false", "'http:bank.example', false", "'ftp://bank.example', false",
			"'bank.example:443/fints', false", "'user@bank.example/fints', false",
			"'bank.example/fints#fragment', false", "'bank example/fints', false", "'/fints', false",
			"'https://bank.example:443/fints', false", "'https://user@bank.example', false",
			"'https://bank.example/#fragment', false"})
	void validatesSeparateFintsEndpoint(String value, boolean valid) {
		assertTrue(InputRules.HTTPS_URL.valid().test(value) == valid);
		assertEquals(value, InputRules.HTTPS_URL.normalize().apply(value));
	}

	@ParameterizedTest
	@CsvSource({"0001234567, DE89370400440532013000, true", "12345678901, DE89370400440532013000, false",
			"ABC123, DE89370400440532013000, false", "ABC1234567890123, GB29NWBK60161331926819, true"})
	void restrictsNationalNumbersOnlyForGermanAccounts(String number, String iban, boolean valid) {
		assertTrue(InputRules.validAccountNumber(number, iban, "") == valid);
	}

	@ParameterizedTest
	@CsvSource({"DE, 3704004405320130000", "DE, 37040044053201300A",
			"ZZ, 370400440532013000", "GB, NWB160161331926819"})
	void rejectsCountryStructureEvenWithMatchingChecksum(String country, String bban) {
		String prefix = country + "00";
		String numeric = bban + prefix;
		StringBuilder digits = new StringBuilder();
		for (char value : numeric.toCharArray()) {
			digits.append(Character.digit(value, 36));
		}
		int check = 98 - new java.math.BigInteger(digits.toString()).mod(java.math.BigInteger.valueOf(97)).intValue();
		assertFalse(IbanCalculator.isValidIban(country + String.format("%02d", check) + bban));
	}
}
