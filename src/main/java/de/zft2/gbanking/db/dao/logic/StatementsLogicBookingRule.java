package de.zft2.gbanking.db.dao.logic;

import static de.zft2.gbanking.util.TextValues.hasText;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import de.zft2.gbanking.db.DaoSqlStatements;
import de.zft2.gbanking.db.dao.BookingRule;
import de.zft2.gbanking.util.TypeConverter;

public class StatementsLogicBookingRule extends StatementsLogicDefault<BookingRule> {

	private static final int MAX_NAME_LENGTH = 40;
	private static final String RULE_PREFIX = "Regel:";

	@Override
	public BookingRule insertOrUpdateSingle(BookingRule bookingRule) {
		applyGeneratedNameIfBlank(bookingRule, null);
		BookingRule savedRule = super.insertOrUpdateSingle(bookingRule);
		syncPurposes(savedRule);
		syncBankAccounts(savedRule);
		return savedRule;
	}

	private void syncPurposes(BookingRule bookingRule) {
		try {
			deleteDetailsById(DaoSqlStatements.SQL_DELETE_RULEBOOKING_ADDITIONAL_PURPOSE, bookingRule);
			executeCachedBatchExactlyOnce(DaoSqlStatements.SQL_INSERT_RULEBOOKING_ADDITIONAL_PURPOSE,
					bookingRule.getFilterPurposes(), (purpose, statement) -> {
						statement.setInt(1, bookingRule.getId());
						statement.setString(2, purpose);
						statement.setTimestamp(3, TypeConverter.toSqlTimestampNow());
					});
		} catch (SQLException exception) {
			throw databaseFailure("Error saving purpose conditions for booking rule " + bookingRule.getId(), exception);
		}
	}

	private void syncBankAccounts(BookingRule bookingRule) {
		executeSqlDeleteStatement(DaoSqlStatements.SQL_DELETE_RULEBOOKING_BANKACCOUNT, bookingRule);

		Set<Integer> accountIds = getAccountIds(bookingRule);
		if (!accountIds.isEmpty()) {
			executeStatementList(DaoSqlStatements.SQL_INSERT_RULEBOOKING_BANKACCOUNT, accountIds, bookingRule, MnDao.class);
		}
	}

	private Set<Integer> getAccountIds(BookingRule bookingRule) {
		if (bookingRule.getBankAccountList() == null) {
			return Set.of();
		}
		return bookingRule.getBankAccountList().stream()
				.filter(account -> account != null && account.getId() > 0)
				.map(account -> account.getId())
				.collect(Collectors.toSet());
	}

	void applyGeneratedNameIfBlank(BookingRule bookingRule, String additionalNamePart) {
		if (bookingRule == null || hasText(bookingRule.getName())) {
			return;
		}

		bookingRule.setName(createUniqueGeneratedName(bookingRule, additionalNamePart));
	}

	private String createUniqueGeneratedName(BookingRule bookingRule, String additionalNamePart) {
		String generatedName = buildGeneratedName(bookingRule, additionalNamePart);
		Set<String> namesOfOtherRules = getNamesOfOtherRules(bookingRule.getId());
		String candidate = abbreviate(generatedName, MAX_NAME_LENGTH);
		int suffixCounter = 2;
		while (namesOfOtherRules.contains(candidate)) {
			String suffix = " (" + suffixCounter + ")";
			candidate = abbreviate(generatedName, MAX_NAME_LENGTH - suffix.length()) + suffix;
			suffixCounter++;
		}
		return candidate;
	}

	private String buildGeneratedName(BookingRule bookingRule, String additionalNamePart) {
		List<String> parts = new ArrayList<>();
		addDatePart(bookingRule, parts);
		addAmountPart(bookingRule, parts);
		addTextPart(parts, "Name", bookingRule.getFilterRecipientName());
		addTextPart(parts, "IBAN", bookingRule.getFilterRecipientIban());
		addTextPart(parts, "Kto.", bookingRule.getFilterRecipientAccountNumber());
		addTextPart(parts, "Zweck", String.join(" ", bookingRule.getFilterPurposes()));
		if (hasText(additionalNamePart)) {
			parts.add(additionalNamePart);
		}
		if (parts.isEmpty()) {
			return RULE_PREFIX;
		}
		return RULE_PREFIX + " " + String.join(" ", parts);
	}

	private void addDatePart(BookingRule bookingRule, List<String> parts) {
		if (bookingRule.getFilterDateFrom() == null && bookingRule.getFilterDateTo() == null) {
			return;
		}
		parts.add("Datum " + formatDate(bookingRule.getFilterDateFrom()) + " " + formatDate(bookingRule.getFilterDateTo()));
	}

	private void addAmountPart(BookingRule bookingRule, List<String> parts) {
		if (bookingRule.getFilterAmountFrom() == null && bookingRule.getFilterAmountTo() == null) {
			return;
		}
		parts.add("Betrag " + formatAmount(bookingRule.getFilterAmountFrom()) + " " + formatAmount(bookingRule.getFilterAmountTo()));
	}

	private void addTextPart(List<String> parts, String label, String value) {
		if (hasText(value)) {
			parts.add(label + " " + value.trim());
		}
	}

	private String formatDate(java.time.LocalDate date) {
		return date != null ? TypeConverter.toDateStringLong(date) : "";
	}

	private String formatAmount(BigDecimal amount) {
		return amount != null ? new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.GERMANY)).format(amount) : "";
	}

	private Set<String> getNamesOfOtherRules(int currentRuleId) {
		Set<String> names = new HashSet<>();
		for (BookingRule existingRule : getAll(BookingRule.class)) {
			if (existingRule != null && existingRule.getId() != currentRuleId) {
				names.add(existingRule.getName());
			}
		}
		return names;
	}

	private String abbreviate(String value, int maxLength) {
		if (value == null || value.length() <= maxLength) {
			return value;
		}
		if (maxLength <= 3) {
			return value.substring(0, maxLength);
		}
		return value.substring(0, maxLength - 3) + "...";
	}
}
