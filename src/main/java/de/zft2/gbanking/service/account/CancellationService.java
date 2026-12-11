package de.zft2.gbanking.service.account;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import de.zft2.gbanking.BaseMessages;
import de.zft2.gbanking.concurrent.CancellationSupport;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.Setting;
import de.zft2.gbanking.db.dao.enu.BookingType;
import de.zft2.gbanking.db.dao.stock.StockTransactionCashLeg;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.service.AbstractDbService;
import de.zft2.gbanking.service.settings.SettingsStore;

public class CancellationService extends AbstractDbService {

	private static final Logger log = LogManager.getLogger(CancellationService.class);
	private static final String PATTERN_PREFIX = "pattern.accountCancel.";
	private static final Comparator<Booking> OLDEST_FIRST = Comparator
			.comparing((Booking booking) -> bookingDate(booking)).thenComparingInt(booking -> booking.getId());

	public record Snapshot(int id, int accountId, LocalDate dateBooking, LocalDate dateValue,
			BigDecimal amount, String purpose, BookingType type, Integer crossAccountId, Boolean technical) {
		static Snapshot of(Booking booking) {
			return new Snapshot(booking.getId(), booking.getAccountId(), booking.getDateBooking(), booking.getDateValue(),
					booking.getAmount(), booking.getPurpose(), booking.getBookingType(), booking.getCrossAccountId(),
					booking.getAdditionalDetails() == null ? null : booking.getAdditionalDetails().getStorno());
		}
	}

	public record Match(Snapshot cancellation, Snapshot original) {
	}

	public record Summary(List<Integer> accountIds, LocalDate from, LocalDate to, Set<Integer> anchorIds,
			List<Match> matches, Set<Integer> protectedIds) implements BaseMessages {
		public Summary {
			accountIds = List.copyOf(accountIds);
			anchorIds = Set.copyOf(anchorIds);
			matches = List.copyOf(matches);
			protectedIds = Set.copyOf(protectedIds);
		}

		public int pairCount() {
			return (int) matches.stream().filter(match -> match.original() != null).count();
		}

		public int technicalCount() {
			return matches.size() - pairCount();
		}

		public String protectionText() {
			return protectedIds.isEmpty() ? "" : getText("UI_CANCELLATION_PROTECTED", protectedIds.size());
		}
	}

	public Summary detect(LocalDate from, LocalDate to, Collection<BankAccount> accounts) {
		if (from == null || to == null || to.isBefore(from)) {
			throw new IllegalArgumentException("Invalid cancellation search dates.");
		}
		return detect(accounts.stream().map(account -> account.getId()).distinct().toList(), from, to, Set.of());
	}

	public Summary applyToNewBookings(Collection<Booking> bookings) {
		List<Booking> anchors = bookings.stream().filter(booking -> !booking.isPrenotification()).toList();
		List<Integer> accounts = anchors.stream().map(booking -> booking.getAccountId()).distinct().toList();
		Set<Integer> ids = new HashSet<>();
		anchors.forEach(booking -> ids.add(booking.getId()));
		return dbController.executeInTransaction(() -> {
			Summary summary = detect(accounts, null, null, ids);
			apply(summary);
			Set<Integer> marked = markedIds(summary);
			bookings.stream().filter(booking -> marked.contains(booking.getId()))
					.forEach(booking -> booking.setBookingType(BookingType.CANCEL));
			return summary;
		});
	}

	public int persist(Summary preview) {
		return dbController.executeInTransaction(() -> {
			Summary current = detect(preview.accountIds(), preview.from(), preview.to(), preview.anchorIds());
			if (!current.matches().equals(preview.matches()) || !current.protectedIds().equals(preview.protectedIds())) {
				throw new GBankingException(getText("ERROR_CANCELLATION_STALE"));
			}
			return apply(current);
		});
	}

	private Summary detect(List<Integer> accountIds, LocalDate from, LocalDate to, Set<Integer> anchorIds) {
		if (accountIds.isEmpty()) {
			return new Summary(accountIds, from, to, anchorIds, List.of(), Set.of());
		}
		Map<String, List<Pattern>> patterns = new HashMap<>();
		List<Booking> bookings = dbController.getBookingsByAccountIds(accountIds).stream()
				.filter(booking -> bookingDate(booking) != null && !booking.isPrenotification())
				.sorted(OLDEST_FIRST).toList();
		List<Integer> ids = bookings.stream().map(booking -> booking.getId()).toList();
		Set<Integer> protectedIds = new HashSet<>(dbController.getSplitParentIds(ids));
		protectedIds.addAll(dbController.getBookingIncomingLinkIds(ids));
		dbController.getAll(StockTransactionCashLeg.class).stream().filter(leg -> leg.getBookingId() != null)
				.forEach(leg -> protectedIds.add(leg.getBookingId()));
		Map<Integer, String> accountNames = new HashMap<>();
		dbController.getAll(BankAccount.class).forEach(account -> accountNames.put(account.getId(), account.getAccountName()));
		Set<Integer> used = new HashSet<>();
		Set<Integer> skipped = new HashSet<>();
		List<Match> matches = new ArrayList<>();
		for (Booking cancellation : bookings) {
			CancellationSupport.throwIfCancellationRequested();
			if (!isAnchor(cancellation, from, to, anchorIds) || used.contains(cancellation.getId())
					|| cancellation.getBookingType() == BookingType.CANCEL) {
				continue;
			}
			boolean technical = technicalCancellation(cancellation);
			Booking original = technical ? null : findOriginal(cancellation, bookings, used,
					patterns.computeIfAbsent(accountNames.get(cancellation.getAccountId()), name -> patterns(name)));
			if (original == null && !technical) {
				continue;
			}
			if (hasProtectedBooking(cancellation, original, protectedIds)) {
				skipped.add(cancellation.getId());
				continue;
			}
			matches.add(new Match(Snapshot.of(cancellation), original == null ? null : Snapshot.of(original)));
			used.add(cancellation.getId());
			if (original != null) {
				used.add(original.getId());
			}
		}
		return new Summary(accountIds, from, to, anchorIds, matches, skipped);
	}

	private static Booking findOriginal(Booking cancellation, List<Booking> bookings, Set<Integer> used, List<Pattern> patterns) {
		List<String> texts = originalTexts(cancellation, patterns);
		return texts.isEmpty() ? null : bookings.stream().filter(candidate -> !used.contains(candidate.getId())
				&& isOriginal(candidate, cancellation, texts)).findFirst().orElse(null);
	}

	private static boolean isAnchor(Booking booking, LocalDate from, LocalDate to, Set<Integer> ids) {
		if (from == null) {
			return ids.contains(booking.getId());
		}
		LocalDate date = bookingDate(booking);
		return !date.isBefore(from) && !date.isAfter(to);
	}

	private static boolean isProtected(Booking booking, Set<Integer> protectedIds) {
		return booking.getCrossBookingId() != null || booking.getParentBookingId() != null
				|| booking.getForeignCurrencyDetails() != null || protectedIds.contains(booking.getId());
	}

	private static boolean hasProtectedBooking(Booking cancellation, Booking original, Set<Integer> protectedIds) {
		return isProtected(cancellation, protectedIds) || original != null && isProtected(original, protectedIds);
	}

	private static boolean isOriginal(Booking original, Booking cancellation, List<String> texts) {
		return original.getId() != cancellation.getId() && original.getAccountId() == cancellation.getAccountId()
				&& original.getBookingType() != BookingType.CANCEL && !technicalCancellation(original)
				&& original.getAmount() != null && cancellation.getAmount() != null
				&& cancellation.getAmount().signum() != 0
				&& original.getAmount().compareTo(cancellation.getAmount().negate()) == 0
				&& Math.abs(ChronoUnit.DAYS.between(bookingDate(original), bookingDate(cancellation))) <= 3
				&& original.getPurpose() != null && texts.stream().anyMatch(text -> original.getPurpose().contains(text));
	}

	private static LocalDate bookingDate(Booking booking) {
		return booking.getDateBooking() != null ? booking.getDateBooking() : booking.getDateValue();
	}

	private static boolean technicalCancellation(Booking booking) {
		return booking.getAdditionalDetails() != null && Boolean.TRUE.equals(booking.getAdditionalDetails().getStorno());
	}

	private List<Pattern> patterns(String accountName) {
		List<Pattern> patterns = new ArrayList<>();
		for (Setting setting : SettingsStore.current().getAll()) {
			boolean applicable = (PATTERN_PREFIX + "DEFAULT").equals(setting.getAttribute())
					|| (PATTERN_PREFIX + accountName).equals(setting.getAttribute());
			if (!applicable || setting.getValue() == null) {
				continue;
			}
			for (String expression : setting.getValue().split(";")) {
				if (!expression.isBlank()) {
					patterns.add(compilePattern(expression, setting.getAttribute()));
				}
			}
		}
		return patterns;
	}

	private Pattern compilePattern(String expression, String attribute) {
		try {
			Pattern pattern = Pattern.compile(expression);
			if (pattern.matcher("").groupCount() < 1) {
				throw new GBankingException(getText("ERROR_CANCELLATION_PATTERN", attribute));
			}
			return pattern;
		} catch (PatternSyntaxException exception) {
			throw new GBankingException(getText("ERROR_CANCELLATION_PATTERN", attribute), exception);
		}
	}

	private static List<String> originalTexts(Booking booking, List<Pattern> patterns) {
		if (booking.getPurpose() == null) {
			return List.of();
		}
		List<String> texts = new ArrayList<>();
		for (Pattern pattern : patterns) {
			var matcher = pattern.matcher(booking.getPurpose());
			if (matcher.find() && matcher.group(1) != null && !matcher.group(1).isBlank()) {
				texts.add(matcher.group(1));
			}
		}
		return texts;
	}

	private int apply(Summary summary) {
		Set<Integer> ids = markedIds(summary);
		for (Booking booking : dbController.getBookingsByIds(ids)) {
			CancellationSupport.throwIfCancellationRequested();
			booking.setBookingType(BookingType.CANCEL);
			if (dbController.insertOrUpdate(booking) == null) {
				throw new GBankingException(getText("ERROR_CANCELLATION_SAVE"));
			}
		}
		log.info("Marked {} cancellation booking(s): {} pattern pair(s), {} technical flag(s); {} protected case(s).",
				ids.size(), summary.pairCount(), summary.technicalCount(), summary.protectedIds().size());
		return ids.size();
	}

	private static Set<Integer> markedIds(Summary summary) {
		Set<Integer> ids = new HashSet<>();
		for (Match match : summary.matches()) {
			ids.add(match.cancellation().id());
			if (match.original() != null) {
				ids.add(match.original().id());
			}
		}
		return ids;
	}
}
