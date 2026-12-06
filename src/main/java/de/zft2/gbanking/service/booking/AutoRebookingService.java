package de.zft2.gbanking.service.booking;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;

import de.zft2.gbanking.BaseMessages;
import de.zft2.gbanking.concurrent.CancellationSupport;
import de.zft2.gbanking.db.dao.AutoRebookingRule;
import de.zft2.gbanking.db.dao.BankAccess;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.enu.AccountState;
import de.zft2.gbanking.db.dao.enu.AccountType;
import de.zft2.gbanking.db.dao.enu.BookingType;
import de.zft2.gbanking.db.dao.enu.Currency;
import de.zft2.gbanking.db.dao.enu.Source;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.rebooking.RebookingLinkWriter;
import de.zft2.gbanking.rebooking.RebookingRules;
import de.zft2.gbanking.service.AbstractDbService;
import de.zft2.gbanking.service.BankingCapabilityService;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.util.Ranges;

public class AutoRebookingService extends AbstractDbService {

	public record Result(int created, List<Integer> conflicts, List<Integer> invalidRules,
			int splitBookings, List<Integer> invalidSplitRules, List<Integer> failedSplits) implements BaseMessages {
		public Result(int created, List<Integer> conflicts, List<Integer> invalidRules) {
			this(created, conflicts, invalidRules, 0, List.of(), List.of());
		}

		public Result {
			conflicts = List.copyOf(conflicts);
			invalidRules = List.copyOf(invalidRules);
			invalidSplitRules = List.copyOf(invalidSplitRules);
			failedSplits = List.copyOf(failedSplits);
		}

		public static Result empty() {
			return new Result(0, List.of(), List.of());
		}

		public boolean hasActivity() {
			return created > 0 || !conflicts.isEmpty() || !invalidRules.isEmpty()
					|| splitBookings > 0 || !invalidSplitRules.isEmpty() || !failedSplits.isEmpty();
		}

		public String summary() {
			return getText("UI_AUTO_REBOOKING_RESULT", created, conflicts.size(), invalidRules.size())
					+ (conflicts.isEmpty() ? "" : "\n" + getText("UI_AUTO_REBOOKING_CONFLICT_IDS", conflicts))
					+ (invalidRules.isEmpty() ? "" : "\n" + getText("UI_AUTO_REBOOKING_INVALID_IDS", invalidRules))
					+ "\n" + getText("UI_AUTO_SPLIT_RESULT", splitBookings, invalidSplitRules, failedSplits);
		}
	}

	private record CompiledRule(AutoRebookingRule assignment, Predicate<Booking> matches) {
	}

	private enum Mode {
		NEW_BOOKINGS, TRANSFERS, SPLITS
	}

	public List<BankAccount> eligibleTargets() {
		return dbController.getAll(BankAccount.class).stream().filter(account -> isEligibleTarget(account)).toList();
	}

	public boolean isEligibleTarget(BankAccount account) {
		if (!isUsableAccount(account)) {
			return false;
		}
		if (account.isOfflineAccount()) {
			return true;
		}
		BankAccess access = dbController.getBankAccessById(account.getBankAccessId());
		return access != null && access.isActive()
				&& !ServiceRegistry.getService(BankingCapabilityService.class).supportsAccountTransactions(account);
	}

	private static boolean isUsableAccount(BankAccount account) {
		return account != null && account.getId() > 0 && !account.isClosed()
				&& account.getAccountType() != AccountType.DEPOT
				&& (account.getAccountState() == null || account.getAccountState() == AccountState.ACTIVE);
	}

	public void saveRule(AutoRebookingRule rule) {
		dbController.executeInTransaction(() -> {
			if (!BookingRuleMatcher.hasValidFilters(rule.getBookingRule())) {
				throw new GBankingException(getText("ALERT_AUTO_REBOOKING_INVALID_FILTERS"));
			}
			BankAccount target = dbController.getById(BankAccount.class, rule.getTargetAccountId());
			if (!isEligibleTarget(target)) {
				throw new GBankingException(getText("ALERT_AUTO_REBOOKING_INVALID_TARGET"));
			}
			for (int sourceId : BookingRuleMatcher.allowedAccountIds(rule.getBookingRule())) {
				BankAccount storedSource = dbController.getById(BankAccount.class, sourceId);
				if (!canTransferBetween(storedSource, target)) {
					throw new GBankingException(getText("ALERT_AUTO_REBOOKING_INVALID_ROUTE"));
				}
			}
			dbController.insertOrUpdate(rule);
		});
	}

	public Result applyToNewBookings(Collection<Booking> bookings) {
		if (bookings == null || bookings.isEmpty()) {
			return Result.empty();
		}
		return dbController.executeInTransaction(() -> applyRules(
				() -> dbController.getAutoSplitCandidates(bookings.stream().map(booking -> booking.getId()).toList()), Mode.NEW_BOOKINGS));
	}

	public Result apply(LocalDate from, LocalDate to, Collection<BankAccount> accounts) {
		return applyScope(from, to, accounts, false);
	}

	Result applySplits(LocalDate from, LocalDate to, Collection<BankAccount> accounts) {
		return applyScope(from, to, accounts, true);
	}

	private Result applyScope(LocalDate from, LocalDate to, Collection<BankAccount> accounts, boolean splitsOnly) {
		if (from == null || to == null || Ranges.isReversed(from, to) || accounts == null || accounts.isEmpty()) {
			throw new GBankingException(getText("ALERT_AUTO_REBOOKING_INVALID_SCOPE"));
		}
		return dbController.executeInTransaction(() -> applyRules(
				() -> splitsOnly ? dbController.getAutoSplitCandidates(accounts.stream().map(account -> account.getId()).toList(), from, to)
						: dbController.getAutoRebookingCandidates(accounts.stream().map(account -> account.getId()).toList(), from, to),
				splitsOnly ? Mode.SPLITS : Mode.TRANSFERS));
	}

	private Result applyRules(Supplier<List<Booking>> candidates, Mode mode) {
		Set<Integer> invalidRules = new LinkedHashSet<>();
		List<CompiledRule> rules = compileRules(invalidRules);
		Set<Integer> invalidSplits = new LinkedHashSet<>();
		List<AutoSplitService.CompiledRule> splits = ServiceRegistry.getService(AutoSplitService.class).compileRules(invalidSplits);
		Predicate<Booking> reservedForSplit = ServiceRegistry.getService(AutoSplitService.class).matchingActiveRules();
		List<Integer> failedSplits = new ArrayList<>();
		Map<Integer, BankAccount> accounts = new HashMap<>();
		Map<Integer, Boolean> eligibleTargets = new HashMap<>();
		List<Integer> conflicts = new ArrayList<>();
		int created = 0;
		int splitBookings = 0;
		if (rules.isEmpty() && splits.isEmpty()) {
			return new Result(0, List.of(), new ArrayList<>(invalidRules), 0, new ArrayList<>(invalidSplits), List.of());
		}
		dbController.getAll(BankAccount.class).forEach(account -> accounts.put(account.getId(), account));
		for (CompiledRule rule : rules) {
			int id = rule.assignment().getTargetAccountId();
			eligibleTargets.computeIfAbsent(id, ignored -> isEligibleTarget(accounts.get(id)));
		}
		for (Booking booking : candidates.get()) {
			CancellationSupport.throwIfCancellationRequested();
			Result result = applyCandidate(booking, rules, splits, accounts, eligibleTargets, reservedForSplit, mode);
			created += result.created();
			splitBookings += result.splitBookings();
			conflicts.addAll(result.conflicts());
			invalidRules.addAll(result.invalidRules());
			failedSplits.addAll(result.failedSplits());
		}
		return new Result(created, conflicts, new ArrayList<>(invalidRules), splitBookings, new ArrayList<>(invalidSplits), failedSplits);
	}

	private List<CompiledRule> compileRules(Set<Integer> invalidRules) {
		List<CompiledRule> rules = new ArrayList<>();
		for (AutoRebookingRule rule : dbController.getAllFull(AutoRebookingRule.class)) {
			if (rule.isActive()) {
				if (BookingRuleMatcher.hasValidFilters(rule.getBookingRule())) {
					rules.add(new CompiledRule(rule, BookingRuleMatcher.matching(rule.getBookingRule())));
				} else {
					invalidRules.add(rule.getId());
				}
			}
		}
		return rules;
	}

	private Result applyCandidate(Booking booking, List<CompiledRule> rules, List<AutoSplitService.CompiledRule> splits,
			Map<Integer, BankAccount> accounts, Map<Integer, Boolean> eligibleTargets, Predicate<Booking> reservedForSplit, Mode mode) {
		if (RebookingRules.hasCancellationSignal(booking) || booking.getForeignCurrencyDetails() != null) {
			return Result.empty();
		}
		List<CompiledRule> matches = rules.stream().filter(rule -> rule.matches().test(booking)).toList();
		List<AutoSplitService.CompiledRule> splitMatches = splits.stream().filter(rule -> rule.matches().test(booking)).toList();
		boolean splitReserved = reservedForSplit.test(booking);
		if (matches.size() > 1 || splitMatches.size() > 1 || !matches.isEmpty() && splitReserved) {
			return new Result(0, List.of(booking.getId()), List.of());
		}
		if (mode != Mode.TRANSFERS && !splitMatches.isEmpty()) {
			return applySplit(booking, splitMatches.get(0));
		}
		return mode == Mode.SPLITS || matches.isEmpty() || splitReserved || booking.getCrossAccountId() != null
				|| BookingType.isRebooking(booking.getBookingType()) ? Result.empty()
				: applySingleMatch(booking, matches.get(0).assignment(), accounts, eligibleTargets);
	}

	private Result applySplit(Booking booking, AutoSplitService.CompiledRule rule) {
		try {
			ServiceRegistry.getService(AutoSplitService.class).apply(booking, rule);
			return new Result(0, List.of(), List.of(), 1, List.of(), List.of());
		} catch (AutoSplitService.InvalidSplitException exception) {
			return new Result(0, List.of(), List.of(), 0, List.of(), List.of(booking.getId()));
		}
	}

	private Result applySingleMatch(Booking booking, AutoRebookingRule rule, Map<Integer, BankAccount> accounts,
			Map<Integer, Boolean> eligibleTargets) {
		BankAccount source = accounts.get(booking.getAccountId());
		BankAccount target = accounts.get(rule.getTargetAccountId());
		if (!Boolean.TRUE.equals(eligibleTargets.get(rule.getTargetAccountId())) || !canTransferBetween(source, target)) {
			return new Result(0, List.of(), List.of(rule.getId()));
		}
		Booking counterpart = new RebookingLinkWriter().linkWithCounterBooking(booking, source, target);
		if (counterpart == null) {
			throw new GBankingException(getText("ALERT_AUTO_REBOOKING_SAVE_FAILED", booking.getId()));
		}
		counterpart.setBookingType(counterpart.getAmount().signum() < 0 ? BookingType.AUTO_REBOOKING_OUT : BookingType.AUTO_REBOOKING_IN);
		counterpart.setSource(Source.REBOOKING_NEW);
		counterpart.setAutoRebookingRuleId(rule.getId());
		dbController.insertOrUpdate(counterpart);
		return new Result(1, List.of(), List.of());
	}

	static boolean canTransferBetween(BankAccount source, BankAccount target) {
		if (!isUsableAccount(source) || !isUsableAccount(target) || source.getId() == target.getId()) {
			return false;
		}
		Currency currency = source.getBaseCurrency();
		return currency != null && currency.equals(target.getBaseCurrency());
	}
}
