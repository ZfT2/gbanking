package de.zft2.gbanking.util;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

public class TypeConverter {

	private static final Logger log = LogManager.getLogger(TypeConverter.class);

	private TypeConverter() {
	}

	public static final String DATE_PATTERN_SHORT = "dd.MM.yy";
	public static final String DATE_PATTERN_LONG = "dd.MM.yyyy";
	public static final String TIMESTAMP_PATTERN = "dd.MM.yy HH:mm:ss.SSS";

	public static final String ISO8601_PATTERN = "yyyy-MM-dd'T'HH:mm:ss.SSS";
	private static final DateTimeFormatter DATABASE_DATE = new DateTimeFormatterBuilder()
			.appendValue(ChronoField.YEAR, 4).appendPattern("-MM-dd")
			.toFormatter(Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);
	private static final DateTimeFormatter DATABASE_TIMESTAMP = new DateTimeFormatterBuilder()
			.append(DATABASE_DATE).appendPattern("'T'HH:mm:ss.SSS")
			.toFormatter(Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);
	private static final DateTimeFormatter DATABASE_UTC_TIMESTAMP = new DateTimeFormatterBuilder()
			.append(DATABASE_TIMESTAMP).appendLiteral('Z')
			.toFormatter(Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);

	private static final int YEARS_PER_CENTURY = 100;
	private static final int SHORT_DATE_BASE_YEAR = 1990;
	private static final DateTimeFormatter DATE_FORMATTER_SHORT = new DateTimeFormatterBuilder()
			.appendPattern("dd.MM.")
			.appendValueReduced(ChronoField.YEAR, 2, 2, SHORT_DATE_BASE_YEAR)
			.toFormatter();
	private static final DateTimeFormatter DATE_FORMATTER_LONG = DateTimeFormatter.ofPattern(DATE_PATTERN_LONG);

	public static String toDateStringShort(LocalDate date) {
		return date != null ? DATE_FORMATTER_SHORT.format(date) : null;
	}

	public static String toDateStringLong(LocalDate date) {
		return date != null ? DATE_FORMATTER_LONG.format(date) : null;
	}

	public static String toTimestampString(LocalDate date) {
		return toDateStringLong(date);
	}

	public static String toTimestampStringNow() {
		return toDateStringLong(LocalDate.now(ZoneId.systemDefault()));
	}

	public static java.sql.Date toSqlDate(LocalDate date) {
		return date != null ? java.sql.Date.valueOf(date) : null;
	}

	public static java.sql.Date toSqlDateNow() {
		return java.sql.Date.valueOf(LocalDate.now(ZoneId.systemDefault()));
	}

	public static java.sql.Timestamp toSqlTimestampNow() {
		return java.sql.Timestamp.valueOf(roundToMillis(LocalDateTime.now(ZoneId.systemDefault())));
	}

	public static LocalDate toLocalDateFromDateStrShort(String date) {
		return toLocalDate(DATE_FORMATTER_SHORT, date);
	}

	public static LocalDate toLocalDateFromDateStr(String date) {
		return toLocalDate(DATE_FORMATTER_LONG, date);
	}

	public static LocalDate toLocalDateFromDateStrFlexible(String date) {
		return toLocalDate(date, DATE_FORMATTER_SHORT, DATE_FORMATTER_LONG);
	}

	public static int expandTwoDigitYear(int year) {
		if (year < 0 || year >= YEARS_PER_CENTURY) {
			return year;
		}
		int centuryStart = SHORT_DATE_BASE_YEAR - SHORT_DATE_BASE_YEAR % YEARS_PER_CENTURY;
		int expandedYear = centuryStart + year;
		return expandedYear < SHORT_DATE_BASE_YEAR ? expandedYear + YEARS_PER_CENTURY : expandedYear;
	}

	public static LocalDate toLocalDateFromTimestampStr(String date) {
		return toLocalDateFromDateStr(date);
	}

	public static LocalDate toLocalDate(java.util.Date date) {
		if (date == null) {
			return null;
		}
		if (date instanceof java.sql.Date sqlDate) {
			return sqlDate.toLocalDate();
		}
		return date.toInstant().atZone(ZoneId.systemDefault()).toLocalDate();
	}

	public static java.util.Date toUtilDate(LocalDate date) {
		return date != null ? java.util.Date.from(date.atStartOfDay(ZoneId.systemDefault()).toInstant()) : null;
	}

	public static LocalDateTime toLocalDateTime(java.util.Date date, LocalDateTime fallback) {
		return date != null ? LocalDateTime.ofInstant(date.toInstant(), ZoneId.systemDefault()) : fallback;
	}

	public static String toDateTimeString(LocalDateTime dateTime) {
		return dateTime != null ? DATABASE_TIMESTAMP.format(roundToMillis(dateTime)) : null;
	}

	public static LocalDateTime toLocalDateTime(String value) {
		return value != null ? LocalDateTime.parse(value, DATABASE_TIMESTAMP) : null;
	}

	public static String toDateString(LocalDate date) {
		return date != null ? DATABASE_DATE.format(date) : null;
	}

	public static LocalDate toDate(String value) {
		return value != null ? LocalDate.parse(value, DATABASE_DATE) : null;
	}

	public static LocalDate toTimestampDate(String value) {
		LocalDateTime timestamp = toLocalDateTime(value);
		return timestamp != null ? timestamp.toLocalDate() : null;
	}

	public static String toUtcDateTimeString(OffsetDateTime value) {
		return value != null ? DATABASE_UTC_TIMESTAMP.format(
				roundToMillis(value.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime())) : null;
	}

	public static OffsetDateTime toOffsetDateTime(String value) {
		return value != null ? LocalDateTime.parse(value, DATABASE_UTC_TIMESTAMP).atOffset(ZoneOffset.UTC) : null;
	}

	private static LocalDateTime roundToMillis(LocalDateTime value) {
		return value.plusNanos(500_000).truncatedTo(ChronoUnit.MILLIS);
	}

	private static LocalDate toLocalDate(DateTimeFormatter formatter, String date) {
		return toLocalDate(date, formatter);
	}

	private static LocalDate toLocalDate(String date, DateTimeFormatter... formatters) {
		if (date == null) {
			return null;
		}

		for (DateTimeFormatter formatter : formatters) {
			try {
				return LocalDate.from(formatter.parse(date));
			} catch (Exception e) {
				// try next formatter
			}
		}

		log.error("Error parsing Date String to LocalDate: {}", date);
		return null;
	}

	public static LocalDate toLocalDateFromSqlDate(java.sql.Date sqlDate) {
		return sqlDate == null ? null : sqlDate.toLocalDate();
	}

	public static Boolean toBoolean(String boolValue) {
		Boolean result = null;
		if ("yes".equalsIgnoreCase(boolValue) || "ja".equalsIgnoreCase(boolValue) || "true".equalsIgnoreCase(boolValue) || "1".equalsIgnoreCase(boolValue)) {
			result = true;
		}
		if ("no".equalsIgnoreCase(boolValue) || "nein".equalsIgnoreCase(boolValue) || "false".equalsIgnoreCase(boolValue) || "0".equalsIgnoreCase(boolValue)) {
			result = false;
		}
		return result;
	}

}
