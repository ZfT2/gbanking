package de.zft2.gbanking.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Month;
import java.time.OffsetDateTime;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class TypeConverterTest {

	@Test
	void shouldBridgeLegacyDatesAtTheSystemTimeZoneBoundary() {
		LocalDateTime dateTime = LocalDateTime.of(2026, Month.JULY, 1, 14, 35);
		java.util.Date legacy = java.util.Date.from(dateTime.atZone(ZoneId.systemDefault()).toInstant());

		assertEquals(dateTime, TypeConverter.toLocalDateTime(legacy, null));
		assertEquals(dateTime, TypeConverter.toLocalDateTime(null, dateTime));
		assertEquals(dateTime.toLocalDate(), TypeConverter.toLocalDate(TypeConverter.toUtilDate(dateTime.toLocalDate())));
		assertNull(TypeConverter.toUtilDate(null));
	}

	@Test
	void shouldParseAndFormatDates() {
		LocalDate date = LocalDate.of(2026, Month.APRIL, 10);

		assertEquals("10.04.26", TypeConverter.toDateStringShort(date));
		assertEquals("10.04.2026", TypeConverter.toDateStringLong(date));
		assertEquals(date, TypeConverter.toLocalDateFromDateStr("10.04.2026"));
		assertEquals(date, TypeConverter.toLocalDateFromDateStrShort("10.04.26"));
		assertEquals(date, TypeConverter.toLocalDateFromDateStrFlexible("10.04.26"));
		assertEquals(date, TypeConverter.toLocalDateFromDateStrFlexible("10.04.2026"));
	}

	@Test
	void shouldResolveTwoDigitYearsUsing1990AsBoundary() {
		assertEquals(LocalDate.of(2089, Month.DECEMBER, 31), TypeConverter.toLocalDateFromDateStrShort("31.12.89"));
		assertEquals(LocalDate.of(1990, Month.JANUARY, 1), TypeConverter.toLocalDateFromDateStrShort("01.01.90"));
		assertEquals(LocalDate.of(1999, Month.MAY, 20), TypeConverter.toLocalDateFromDateStrShort("20.05.99"));
		assertEquals(2089, TypeConverter.expandTwoDigitYear(89));
		assertEquals(1990, TypeConverter.expandTwoDigitYear(90));
		assertEquals(1999, TypeConverter.expandTwoDigitYear(1999));
	}

	@Test
	void shouldReturnNullForInvalidDateStrings() {
		assertNull(TypeConverter.toLocalDateFromDateStr("2026-04-10"));
		assertNull(TypeConverter.toLocalDateFromDateStrShort("10/04/26"));
		assertNull(TypeConverter.toLocalDateFromDateStr(null));
		assertNull(TypeConverter.toLocalDateFromDateStrFlexible("10/04/2026"));
	}

	@Test
	void shouldConvertBooleans() {
		assertTrue(TypeConverter.toBoolean("yes"));
		assertTrue(TypeConverter.toBoolean("Ja"));
		assertTrue(TypeConverter.toBoolean("1"));
		assertFalse(TypeConverter.toBoolean("no"));
		assertFalse(TypeConverter.toBoolean("Nein"));
		assertFalse(TypeConverter.toBoolean("0"));
		assertNull(TypeConverter.toBoolean("maybe"));
	}

	@Test
	void shouldConvertSqlDatesAndDateTimesWithoutTimeZoneRoundTrip() {
		LocalDate date = LocalDate.of(2026, Month.APRIL, 10);
		LocalDateTime dateTime = LocalDateTime.of(2026, Month.APRIL, 10, 14, 35);

		assertEquals(date, TypeConverter.toLocalDate(java.sql.Date.valueOf(date)));
		assertEquals(java.sql.Date.valueOf(date), TypeConverter.toSqlDate(date));
		assertEquals(dateTime, TypeConverter.toLocalDateTime(TypeConverter.toDateTimeString(dateTime)));
		assertNull(TypeConverter.toLocalDate((java.util.Date) null));
		assertNull(TypeConverter.toDateTimeString(null));
		assertNull(TypeConverter.toLocalDateTime((String) null));
	}

	@ParameterizedTest
	@CsvSource({
			"2026-12-31T23:59:59.999499999, 2026-12-31T23:59:59.999",
			"2026-12-31T23:59:59.999500000, 2027-01-01T00:00:00.000",
			"2026-04-10T14:35:12.123500001, 2026-04-10T14:35:12.124",
			"2026-04-10T14:35, 2026-04-10T14:35:00.000"
	})
	void roundsLocalTimestampsToCanonicalMilliseconds(String input, String expected) {
		assertEquals(expected, TypeConverter.toDateTimeString(LocalDateTime.parse(input)));
		assertEquals(LocalDateTime.parse(expected), TypeConverter.toLocalDateTime(expected));
	}

	@Test
	void normalizesOffsetsWithoutReinterpretingLocalTimes() {
		OffsetDateTime input = OffsetDateTime.parse("2026-01-01T00:30:00.1235+02:00");
		String stored = TypeConverter.toUtcDateTimeString(input);
		assertEquals("2025-12-31T22:30:00.124Z", stored);
		assertEquals(input.toInstant().plusNanos(500_000), TypeConverter.toOffsetDateTime(stored).toInstant());
		assertEquals("2026-01-01T00:30:00.124", TypeConverter.toDateTimeString(input.toLocalDateTime()));
		assertThrows(DateTimeException.class,
				() -> TypeConverter.toOffsetDateTime("2026-04-10T14:35:00.000+00:00"));
		assertThrows(DateTimeException.class,
				() -> TypeConverter.toDateTimeString(LocalDateTime.of(9999, 12, 31, 23, 59, 59, 999_500_000)));
	}

	@ParameterizedTest
	@ValueSource(strings = {"2025-02-29", "2024-02-30", "26-04-10", "2026-04-10T00:00:00.000", ""})
	void rejectsInvalidOrNoncanonicalStoredDates(String value) {
		assertThrows(DateTimeException.class, () -> TypeConverter.toDate(value));
	}

	@ParameterizedTest
	@ValueSource(strings = {" ", "2026-04-10 14:35:00.000", "2026-04-10T14:35:00",
			"2026-04-10T14:35:00.0000", "2026-04-10T24:00:00.000", "2025-02-29T14:35:00.000"})
	void rejectsInvalidOrNoncanonicalStoredTimestamps(String value) {
		assertThrows(DateTimeException.class, () -> TypeConverter.toLocalDateTime(value));
		assertThrows(DateTimeException.class, () -> TypeConverter.toOffsetDateTime(value + "Z"));
	}
}
