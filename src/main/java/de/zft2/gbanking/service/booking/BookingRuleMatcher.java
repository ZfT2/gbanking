package de.zft2.gbanking.service.booking;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.BookingRule;
import de.zft2.gbanking.util.Ranges;

public final class BookingRuleMatcher {

	private static final Logger log = LogManager.getLogger(BookingRuleMatcher.class);

	private BookingRuleMatcher() {
	}

	public static boolean hasValidFilters(BookingRule rule) {
		if (Ranges.isReversed(rule.getFilterDateFrom(), rule.getFilterDateTo())
				|| Ranges.isReversed(rule.getFilterAmountFrom(), rule.getFilterAmountTo())) {
			return false;
		}
		try {
			if (rule.isFilterRecipientIsRegex() && rule.getFilterRecipientName() != null) {
				Pattern.compile(rule.getFilterRecipientName());
			}
			if (rule.isFilterPurposeIsRegex()) {
				for (String purpose : rule.getFilterPurposes()) {
					Pattern.compile(purpose);
				}
			}
			return true;
		} catch (PatternSyntaxException exception) {
			log.warn("Invalid regular expression in booking rule {}", rule.getId(), exception);
			return false;
		}
	}

	public static Predicate<Booking> matching(BookingRule rule) {
		Set<Integer> accounts = allowedAccountIds(rule);
		List<Predicate<Booking>> filters = new ArrayList<>();
		addRangeFilters(filters, rule.getFilterAmountFrom(), rule.getFilterAmountTo(), booking -> booking.getAmount());
		addRangeFilters(filters, rule.getFilterDateFrom(), rule.getFilterDateTo(), booking -> booking.getDateBooking());
		addTextFilters(rule, filters);
		Predicate<Booking> conditions = combineFilters(rule.getJoinType(), filters);
		return booking -> booking != null && (accounts.isEmpty() || accounts.contains(booking.getAccountId()))
				&& conditions.test(booking);
	}

	private static <T extends Comparable<? super T>> void addRangeFilters(List<Predicate<Booking>> filters,
			T from, T to, Function<Booking, T> value) {
		// Bounds stay separate to preserve the semantics of OR rules.
		if (from != null) {
			filters.add(booking -> value.apply(booking) != null && value.apply(booking).compareTo(from) >= 0);
		}
		if (to != null) {
			filters.add(booking -> value.apply(booking) != null && value.apply(booking).compareTo(to) <= 0);
		}
	}

	private static void addTextFilters(BookingRule rule, List<Predicate<Booking>> filters) {
		List<Predicate<Booking>> purposeFilters = new ArrayList<>();
		for (String purpose : rule.getFilterPurposes()) {
			addTextFilter(purposeFilters, purpose, rule.isFilterPurposeIsRegex(), booking -> booking.getPurpose());
		}
		if (!purposeFilters.isEmpty()) {
			filters.add(combineFilters(rule.getJoinTypePurpose(), purposeFilters));
		}
		addTextFilter(filters, rule.getFilterRecipientName(), rule.isFilterRecipientIsRegex(),
				booking -> booking.getRecipient() != null ? booking.getRecipient().getName() : null);
		addTextFilter(filters, rule.getFilterRecipientIban(), false,
				booking -> booking.getRecipient() != null ? booking.getRecipient().getIban() : null);
		addTextFilter(filters, rule.getFilterRecipientAccountNumber(), false,
				booking -> booking.getRecipient() != null ? booking.getRecipient().getAccountNumber() : null);
	}

	private static void addTextFilter(List<Predicate<Booking>> filters, String filter, boolean regex, Function<Booking, String> valueOfBooking) {
		if (filter == null) {
			return;
		}
		// The matcher is created once per rule, not once per evaluated booking.
		Predicate<String> textMatcher = createTextMatcher(filter, regex);
		filters.add(booking -> {
			String value = valueOfBooking.apply(booking);
			return value != null && textMatcher.test(value);
		});
	}

	private static Predicate<String> createTextMatcher(String filter, boolean regex) {
		if (!regex) {
			String lowerCaseFilter = filter.toLowerCase(Locale.ROOT);
			return value -> value.toLowerCase(Locale.ROOT).contains(lowerCaseFilter);
		}
		try {
			return Pattern.compile(filter, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).asPredicate();
		} catch (PatternSyntaxException ex) {
			log.warn("Invalid regex for booking rule filter: {}", filter, ex);
			return value -> false;
		}
	}

	private static Predicate<Booking> combineFilters(BookingRule.JoinType joinType, List<Predicate<Booking>> filters) {
		if (filters.isEmpty()) {
			return booking -> true;
		}

		if (joinType == BookingRule.JoinType.AND) {
			return booking -> filters.stream().allMatch(filter -> filter.test(booking));
		}

		return booking -> filters.stream().anyMatch(filter -> filter.test(booking));
	}

	static Set<Integer> allowedAccountIds(BookingRule rule) {
		return rule.getBankAccountList() == null ? Set.of() : rule.getBankAccountList().stream()
				.filter(account -> account != null && account.getId() > 0).map(account -> account.getId()).collect(Collectors.toSet());
	}

}
