package de.zft2.gbanking.service.booking;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import de.zft2.gbanking.db.dao.AutoSplitRule;
import de.zft2.gbanking.db.dao.AutoSplitRule.AmountType;
import de.zft2.gbanking.db.dao.AutoSplitRule.Item;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.Category;
import de.zft2.gbanking.db.dao.enu.BookingType;
import de.zft2.gbanking.db.dao.enu.Source;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.service.AbstractDbService;
import de.zft2.gbanking.service.ServiceRegistry;

public class AutoSplitService extends AbstractDbService {

	private static final Logger log = LogManager.getLogger(AutoSplitService.class);

	static final class InvalidSplitException extends GBankingException {
		private static final long serialVersionUID = 1L;

		InvalidSplitException(String message) {
			super(message);
		}
	}

	private static final Pattern GERMAN_AMOUNT = Pattern.compile("(?:0|[1-9]\\d*|[1-9]\\d{0,2}(?:\\.\\d{3})+)(?:,\\d{1,2})?");
	private static final Pattern GROUP_NAME = Pattern.compile("[a-zA-Z][a-zA-Z0-9]*");

	record CompiledRule(AutoSplitRule rule, Predicate<Booking> matches, List<Pattern> purposes) {
	}

	public AutoRebookingService.Result apply(LocalDate from, LocalDate to, Collection<BankAccount> accounts) {
		return ServiceRegistry.getService(AutoRebookingService.class).applySplits(from, to, accounts);
	}

	public void saveRule(AutoSplitRule rule) {
		dbController.executeInTransaction(() -> {
			validateRule(rule);
			dbController.insertOrUpdate(rule);
		});
	}

	public List<AutoSplitRule> rulesTargetingAccount(int accountId) {
		return dbController.getAllByParent(AutoSplitRule.class, accountId, "SQL_SELECT_RULEAUTOSPLITS_BY_TARGET_ACCOUNT");
	}

	public Predicate<Booking> matchingActiveRules() {
		List<Predicate<Booking>> filters = new ArrayList<>();
		for (AutoSplitRule rule : dbController.getAllFull(AutoSplitRule.class)) {
			if (rule.isActive()) {
				if (BookingRuleMatcher.hasValidFilters(rule.getBookingRule())) {
					filters.add(BookingRuleMatcher.matching(rule.getBookingRule()));
				} else {
					// Invalid filters must not permit full-amount transfers within their scope.
					Set<Integer> accounts = BookingRuleMatcher.allowedAccountIds(rule.getBookingRule());
					filters.add(booking -> accounts.isEmpty() || accounts.contains(booking.getAccountId()));
					log.warn("Invalid filters in split rule {}; reserving its account scope.", rule.getId());
				}
			}
		}
		return booking -> filters.stream().anyMatch(filter -> filter.test(booking));
	}

	public Set<Integer> protectedBookingIds(Collection<Booking> bookings) {
		return protectedBookingIds(bookings, matchingActiveRules());
	}

	public Set<Integer> protectedBookingIds(Collection<Booking> bookings, Predicate<Booking> matches) {
		Set<Integer> protectedIds = dbController.getSplitParentIds(bookings.stream().map(booking -> booking.getId()).toList());
		bookings.stream().filter(matches).forEach(booking -> protectedIds.add(booking.getId()));
		return protectedIds;
	}

	private void validateRule(AutoSplitRule rule) {
		if (!BookingRuleMatcher.hasValidFilters(rule.getBookingRule()) || rule.getItems().size() < 2) {
			throw invalidConfiguration();
		}
		for (int index = 0; index < rule.getItems().size(); index++) {
			validateItem(rule, rule.getItems().get(index), index);
		}
	}

	private void validateItem(AutoSplitRule rule, Item item, int index) {
		boolean valid = switch (item.amountType()) {
		case FIXED, PERCENTAGE -> item.amountValue() != null && item.amountValue().signum() > 0
				&& item.regexGroup() == null
				&& (item.amountType() != AmountType.PERCENTAGE || item.amountValue().compareTo(new BigDecimal("100")) <= 0);
		case REGEX -> item.amountValue() == null && item.regexGroup() != null
				&& GROUP_NAME.matcher(item.regexGroup()).matches() && rule.getBookingRule().isFilterPurposeIsRegex()
				&& !rule.getBookingRule().getFilterPurposes().isEmpty();
		case REMAINDER -> index == rule.getItems().size() - 1 && item.amountValue() == null && item.regexGroup() == null;
		};
		if (!valid || item.categoryId() != null && dbController.getById(Category.class, item.categoryId()) == null) {
			throw invalidConfiguration();
		}
		if (item.amountType() == AmountType.REGEX && rule.getBookingRule().getFilterPurposes().stream()
				.noneMatch(expression -> definesGroup(expression, item.regexGroup()))) {
			throw new InvalidSplitException(getText("ALERT_AUTO_SPLIT_UNKNOWN_GROUP", index + 1, item.regexGroup()));
		}
		if (item.targetAccountId() != null) {
			BankAccount target = validatedTarget(item.targetAccountId());
			for (int sourceId : BookingRuleMatcher.allowedAccountIds(rule.getBookingRule())) {
				validateRoute(dbController.getById(BankAccount.class, sourceId), target);
			}
		}
	}

	private static boolean definesGroup(String expression, String group) {
		// The leading empty alternative permits inspecting real groups without sample input.
		Matcher probe = Pattern.compile("|" + expression).matcher("");
		probe.matches();
		try {
			probe.start(group);
			return true;
		} catch (IllegalArgumentException exception) {
			return false;
		}
	}

	private BankAccount validatedTarget(int accountId) {
		BankAccount target = dbController.getById(BankAccount.class, accountId);
		if (!ServiceRegistry.getService(AutoRebookingService.class).isEligibleTarget(target)) {
			throw new InvalidSplitException(getText("ALERT_AUTO_REBOOKING_INVALID_TARGET"));
		}
		return target;
	}

	private void validateRoute(BankAccount source, BankAccount target) {
		if (!AutoRebookingService.canTransferBetween(source, target)) {
			throw new InvalidSplitException(getText("ALERT_AUTO_REBOOKING_INVALID_ROUTE"));
		}
	}

	List<CompiledRule> compileRules(Collection<Integer> invalidRules) {
		List<CompiledRule> compiled = new ArrayList<>();
		for (AutoSplitRule rule : dbController.getAllFull(AutoSplitRule.class)) {
			if (rule.isActive()) {
				try {
					validateRule(rule);
					List<Pattern> purposes = rule.getBookingRule().isFilterPurposeIsRegex()
							? rule.getBookingRule().getFilterPurposes().stream()
									.map(value -> Pattern.compile(value, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)).toList()
							: List.of();
					compiled.add(new CompiledRule(rule, BookingRuleMatcher.matching(rule.getBookingRule()), purposes));
				} catch (InvalidSplitException exception) {
					invalidRules.add(rule.getId());
				}
			}
		}
		return compiled;
	}

	void apply(Booking parent, CompiledRule rule) {
		BankAccount account = dbController.getById(BankAccount.class, parent.getAccountId());
		if (account == null || account.getBaseCurrency() == null || parent.getAmount() == null || parent.getAmount().signum() == 0) {
			throw invalidAmounts();
		}
		List<Booking> children = createChildren(parent, rule, account.getBaseCurrency().getMinorUnitDigits());
		for (Booking child : children) {
			if (child.getCrossAccountId() != null) {
				validateRoute(account, validatedTarget(child.getCrossAccountId()));
			}
		}
		if (parent.getCrossAccountId() != null && children.stream()
				.noneMatch(child -> parent.getCrossAccountId().equals(child.getCrossAccountId()))) {
			throw new InvalidSplitException(getText("ALERT_AUTO_SPLIT_CONFLICTING_TARGET", parent.getId()));
		}
		if (parent.getCrossAccountId() != null || BookingType.isRebooking(parent.getBookingType())) {
			parent.setCrossAccountId(null);
			parent.setCrossAccountName(null);
			parent.setAutoRebookingRuleId(null);
			parent.setBookingType(parent.getAmount().signum() < 0 ? BookingType.REMOVAL : BookingType.DEPOSIT);
			dbController.insertOrUpdate(parent);
		}
		ServiceRegistry.getService(BookingSplitService.class).saveSplitBookings(parent, children, Map.of());
	}

	private List<Booking> createChildren(Booking parent, CompiledRule rule, int scale) {
		List<Booking> children = new ArrayList<>();
		BigDecimal total = parent.getAmount().abs();
		BigDecimal allocated = BigDecimal.ZERO;
		for (Item item : rule.rule().getItems()) {
			BigDecimal amount = switch (item.amountType()) {
			case FIXED -> item.amountValue();
			case PERCENTAGE -> total.multiply(item.amountValue()).movePointLeft(2).setScale(scale, RoundingMode.HALF_UP);
			case REGEX -> capturedAmount(parent.getPurpose(), rule.purposes(), item.regexGroup());
			case REMAINDER -> total.subtract(allocated);
			};
			try {
				amount = amount.setScale(scale, RoundingMode.UNNECESSARY);
			} catch (ArithmeticException exception) {
				throw invalidAmounts();
			}
			if (amount.signum() <= 0 || allocated.add(amount).compareTo(total) > 0) {
				throw invalidAmounts();
			}
			allocated = allocated.add(amount);
			Booking child = new Booking();
			child.setAmount(parent.getAmount().signum() < 0 ? amount.negate() : amount);
			child.setPurpose(item.purpose() == null ? parent.getPurpose() : item.purpose());
			child.setRecipient(parent.getRecipient());
			child.setCategory(item.categoryId() == null ? null : dbController.getByIdFull(Category.class, item.categoryId()));
			child.setSplitRuleId(rule.rule().getId());
			child.setSource(Source.SPLIT_RULE);
			child.setCrossAccountId(item.targetAccountId());
			children.add(child);
		}
		if (allocated.compareTo(total) != 0) {
			throw invalidAmounts();
		}
		return children;
	}

	private BigDecimal capturedAmount(String purpose, List<Pattern> patterns, String group) {
		String captured = null;
		for (Pattern pattern : patterns) {
			Matcher matcher = pattern.matcher(purpose == null ? "" : purpose);
			while (matcher.find()) {
				String value = groupValue(matcher, group);
				if (value != null) {
					if (captured != null || !GERMAN_AMOUNT.matcher(value).matches()) {
						throw invalidAmounts();
					}
					captured = value;
				}
			}
		}
		if (captured == null) {
			throw invalidAmounts();
		}
		return new BigDecimal(captured.replace(".", "").replace(',', '.'));
	}

	private static String groupValue(Matcher matcher, String group) {
		try {
			return matcher.group(group);
		} catch (IllegalArgumentException exception) {
			// Other purpose filters need not declare this group.
			return null;
		}
	}

	private InvalidSplitException invalidConfiguration() {
		return new InvalidSplitException(getText("ALERT_AUTO_SPLIT_INVALID_CONFIGURATION"));
	}

	private InvalidSplitException invalidAmounts() {
		return new InvalidSplitException(getText("ALERT_AUTO_SPLIT_INVALID_AMOUNTS"));
	}
}
