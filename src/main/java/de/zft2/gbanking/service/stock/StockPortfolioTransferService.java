package de.zft2.gbanking.service.stock;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.enu.BookingType;
import de.zft2.gbanking.db.dao.enu.StockSecurityLegRole;
import de.zft2.gbanking.db.dao.enu.Currency;
import de.zft2.gbanking.db.dao.enu.StockQuantityType;
import de.zft2.gbanking.db.dao.enu.StockTransactionStatus;
import de.zft2.gbanking.db.dao.enu.StockTransactionType;
import de.zft2.gbanking.db.dao.stock.StockCorporateActionMember;
import de.zft2.gbanking.db.dao.stock.StockSecurityExchangeLink;
import de.zft2.gbanking.db.dao.stock.StockSecurity;
import de.zft2.gbanking.db.dao.stock.StockTransaction;
import de.zft2.gbanking.db.dao.stock.StockTransactionCashLeg;
import de.zft2.gbanking.db.dao.stock.StockTransactionSecurityLeg;
import de.zft2.gbanking.db.dao.stock.StockTransferLink;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.service.AbstractDbService;
import de.zft2.gbanking.service.stock.StockPortfolioService.PortfolioSummary;
import de.zft2.gbanking.service.stock.StockPortfolioService.PositionKey;
import de.zft2.gbanking.service.stock.StockPortfolioService.PositionSummary;
import de.zft2.gbanking.service.stock.StockSecurityAdministrationService.SecurityDetails;

public class StockPortfolioTransferService extends AbstractDbService {

	private static final Comparator<StockTransaction> TRANSACTION_ORDER =
			Comparator.comparing(StockTransaction::getSettledAt).thenComparingInt(StockTransaction::getId);

	private final StockPortfolioService portfolios = new StockPortfolioService();

	public record PositionTransferPlan(int portfolioId, int otherPortfolioId, int transactionId,
			Integer counterpartId, boolean outgoing, LocalDate date, PositionSummary position) {
	}

	public PositionTransferPlan preparePositionTransfer(PortfolioSummary portfolio, PortfolioSummary other, int transactionId) {
		if (portfolio == null || other == null || portfolio.portfolioId() == other.portfolioId()) {
			throw new GBankingException("Bitte verschiedene Quell- und Zieldepots auswählen.");
		}
		StockTransaction transaction = dbController.getById(StockTransaction.class, transactionId);
		if (transaction == null || transaction.getPortfolioId() != portfolio.portfolioId()
				|| (transaction.getTransactionType() != StockTransactionType.DELIVERY_OUT
						&& transaction.getTransactionType() != StockTransactionType.DELIVERY_IN)) {
			throw new GBankingException("Bitte eine gültige Ein- oder Auslieferung auswählen.");
		}
		boolean outgoing = transaction.getTransactionType() == StockTransactionType.DELIVERY_OUT;
		DeliveryDay delivery = requireSingleDelivery(portfolio.portfolioId(), transaction);
		StockTransactionSecurityLeg leg = delivery.legs().get(0);
		LocalDate date = delivery.date();
		Integer counterpart = findPositionCounterpart(other.portfolioId(), outgoing, leg, date);
		return new PositionTransferPlan(portfolio.portfolioId(), other.portfolioId(), transactionId,
				counterpart, outgoing, date, deliveryPosition(portfolio, transaction, leg));
	}

	private Integer findPositionCounterpart(int portfolioId, boolean outgoing, StockTransactionSecurityLeg leg, LocalDate date) {
		StockTransactionType opposite = outgoing ? StockTransactionType.DELIVERY_IN : StockTransactionType.DELIVERY_OUT;
		List<Integer> matches = deliveryDays(portfolioId, opposite, date).stream()
				.filter(day -> day.date().equals(date)).flatMap(day -> day.transactions().stream())
				.filter(candidate -> {
					List<StockTransactionSecurityLeg> legs = dbController.getAllByParent(StockTransactionSecurityLeg.class, candidate.getId());
					return legs.size() == 1 && legs.get(0).getSecurityId() == leg.getSecurityId()
							&& legs.get(0).getQuantityType() == leg.getQuantityType()
							&& legs.get(0).getQuantityE9() == -leg.getQuantityE9();
				}).map(candidate -> candidate.getId()).toList();
		if (matches.size() > 1) {
			throw new GBankingException("Mehrere passende Gegenbuchungen gefunden. Die Umbuchung ist nicht eindeutig.");
		}
		return matches.isEmpty() ? null : matches.get(0);
	}

	private PositionSummary deliveryPosition(PortfolioSummary portfolio, StockTransaction transaction, StockTransactionSecurityLeg leg) {
		List<PositionSummary> positions = transaction.getTransactionType() == StockTransactionType.DELIVERY_OUT
				? portfolios.positionsBeforeTransfer(portfolio, transaction)
				: portfolios.positionsAtTransferDate(portfolio, transaction.getSettledAt().toLocalDate());
		PositionSummary position = positions.stream()
				.filter(row -> row.securityId() == leg.getSecurityId() && row.quantityType() == leg.getQuantityType())
				.findFirst().orElse(null);
		StockSecurity security = dbController.getById(StockSecurity.class, leg.getSecurityId());
		BigDecimal quantity = BigDecimal.valueOf(leg.getQuantityE9(), 9).abs().stripTrailingZeros();
		BigDecimal price = leg.getPriceE8() != null ? BigDecimal.valueOf(leg.getPriceE8(), 8) : null;
		if (price == null && position != null) {
			price = position.acquisitionPrice();
		}
		Currency currency = leg.getPriceCurrency();
		if (currency == null) {
			currency = position != null ? position.currency() : security.getDefaultQuoteCurrency();
		}
		return new PositionSummary(portfolio.portfolioId(), security.getId(), security.getName(), null, null,
				leg.getQuantityType(), quantity, price, null, null, null, currency, null);
	}

	private DeliveryDay requireSingleDelivery(int portfolioId, StockTransaction transaction) {
		return deliveryDays(portfolioId, transaction.getTransactionType(), transaction.getSettledAt() != null
				? transaction.getSettledAt().toLocalDate() : null).stream()
				.filter(day -> day.ids().contains(transaction.getId()))
				.map(day -> new DeliveryDay(day.date(), List.of(transaction), day.legs().stream()
						.filter(leg -> leg.getTransactionId() == transaction.getId()).toList()))
				.filter(day -> day.legs().size() == 1).findFirst()
				.orElseThrow(() -> new GBankingException("Diese Lieferung kann nicht in eine Umbuchung umgewandelt werden."));
	}

	public void convertPositionDelivery(PortfolioSummary portfolio, PortfolioSummary other, PositionTransferPlan plan) {
		dbController.executeInTransaction(() -> {
			if (plan == null || !preparePositionTransfer(portfolio, other, plan.transactionId()).equals(plan)) {
				throw new GBankingException("Die Lieferung oder Gegenbuchung hat sich geändert. Bitte erneut prüfen.");
			}
			int counterpart;
			convertDeliveries(List.of(plan.transactionId()),
					plan.outgoing() ? StockTransactionType.TRANSFER_OUT : StockTransactionType.TRANSFER_IN, null);
			if (plan.counterpartId() == null) {
				counterpart = portfolios.persistTransferSide(other, plan.position(), plan.position().quantity(),
						plan.date(), !plan.outgoing());
			} else {
				counterpart = plan.counterpartId();
				convertDeliveries(List.of(counterpart),
						plan.outgoing() ? StockTransactionType.TRANSFER_IN : StockTransactionType.TRANSFER_OUT, null);
			}
			requireNonNegativeHistory(portfolio.portfolioId(), List.of(plan.position()), plan.date());
			requireNonNegativeHistory(other.portfolioId(), List.of(plan.position()), plan.date());
			StockTransferLink link = new StockTransferLink();
			link.setOutgoingTransactionId(plan.outgoing() ? plan.transactionId() : counterpart);
			link.setIncomingTransactionId(plan.outgoing() ? counterpart : plan.transactionId());
			dbController.insertOrUpdate(link);
			return null;
		});
	}

	public record TransferPlan(int sourceId, int targetId, List<Integer> outgoingIds, List<Integer> incomingIds,
			List<LocalDate> dates, List<PositionSummary> positions, LocalDate cutoff, boolean initialIncoming) {
		public TransferPlan {
			outgoingIds = List.copyOf(outgoingIds);
			incomingIds = List.copyOf(incomingIds);
			dates = List.copyOf(dates);
			positions = List.copyOf(positions);
		}
	}

	private record DeliverySearch(LocalDate cutoff, boolean initialIncoming) {
		private int incomingStarts(List<DeliveryDay> incoming) {
			return initialIncoming ? Math.min(1, incoming.size()) : incoming.size();
		}
	}

	public record DeliveryDifference(String securityName, StockQuantityType quantityType, BigDecimal expected,
			BigDecimal outgoing, BigDecimal incoming, int securityId, String isin, String wkn) {
		public BigDecimal outgoingDifference() { return outgoing.subtract(expected); }
		public BigDecimal incomingDifference() { return incoming.subtract(expected); }

		public boolean quantitiesMatch() {
			if (expected.signum() <= 0 || (outgoing.signum() == 0 && incoming.signum() == 0)) {
				return false;
			}
			return (outgoing.signum() == 0 || outgoingDifference().signum() == 0)
					&& (incoming.signum() == 0 || incomingDifference().signum() == 0);
		}
	}

	public record DeliveryComparison(LocalDate cutoff, List<DeliveryDifference> differences) {
		public DeliveryComparison {
			differences = List.copyOf(differences);
		}
	}

	public DeliveryComparison compareDeliveries(PortfolioSummary source, PortfolioSummary target, LocalDate date) {
		List<DeliveryDay> incoming = deliveryDays(target.portfolioId(), StockTransactionType.DELIVERY_IN, date);
		List<DeliveryDay> outgoing = outgoingDays(source.portfolioId(), incoming, date);
		LocalDate cutoff = date != null ? date : comparisonDate(outgoing, incoming);
		List<PositionSummary> positions = outgoing.isEmpty() ? portfolios.positionsAtTransferDate(source, cutoff)
				: portfolios.positionsBeforeTransfer(source, outgoing.get(0).transactions().get(0));
		if (date == null && !incoming.isEmpty()) {
			DeliveryDay initial = completeDelivery(incoming, 0, positionQuantities(positions));
			incoming = List.of(initial != null ? initial : incoming.get(0));
			if (initial != null && outgoing.isEmpty()) {
				cutoff = initial.lastDate();
				positions = portfolios.positionsAtTransferDate(source, cutoff);
			}
		}
		Map<PositionKey, Long> expected = positionQuantities(positions);
		Map<PositionKey, Long> out = deliveryQuantities(outgoing);
		Map<PositionKey, Long> in = deliveryQuantities(incoming);
		Set<PositionKey> keys = new HashSet<>(expected.keySet());
		keys.addAll(out.keySet());
		keys.addAll(in.keySet());
		Map<Integer, SecurityDetails> securities = new StockSecurityAdministrationService().getSecurities().stream()
				.collect(Collectors.toMap(SecurityDetails::securityId, Function.identity()));
		List<DeliveryDifference> differences = keys.stream()
				.filter(key -> !expected.getOrDefault(key, 0L).equals(out.getOrDefault(key, 0L))
						|| !expected.getOrDefault(key, 0L).equals(in.getOrDefault(key, 0L)))
				.map(key -> {
					SecurityDetails security = securities.get(key.securityId());
					return new DeliveryDifference(security.name(), key.quantityType(), decimalQuantity(expected, key),
							decimalQuantity(out, key), decimalQuantity(in, key), key.securityId(), security.isin(), security.wkn());
				})
				.sorted(Comparator.comparing(DeliveryDifference::securityName).thenComparing(DeliveryDifference::quantityType)).toList();
		return new DeliveryComparison(cutoff, differences);
	}

	private static LocalDate comparisonDate(List<DeliveryDay> outgoing, List<DeliveryDay> incoming) {
		if (!outgoing.isEmpty()) {
			return outgoing.get(outgoing.size() - 1).date();
		}
		return incoming.isEmpty() ? LocalDate.now(ZoneId.systemDefault()) : incoming.get(0).date();
	}

	private static Map<PositionKey, Long> deliveryQuantities(List<DeliveryDay> days) {
		Map<PositionKey, Long> quantities = new HashMap<>();
		days.forEach(day -> day.quantities().forEach((key, quantity) -> quantities.merge(key, quantity, Math::addExact)));
		return quantities;
	}

	private static BigDecimal decimalQuantity(Map<PositionKey, Long> quantities, PositionKey key) {
		return BigDecimal.valueOf(quantities.getOrDefault(key, 0L), 9).stripTrailingZeros();
	}

	public TransferPlan findExistingDeliveries(PortfolioSummary source, PortfolioSummary target, LocalDate preferredDate) {
		List<TransferPlan> plans = transferPlans(source, target, preferredDate);
		List<TransferPlan> preferred = preferredDate == null ? List.of()
				: plans.stream().filter(plan -> plan.dates().contains(preferredDate)).toList();
		List<TransferPlan> candidates = preferred.isEmpty() ? plans : preferred;
		if (candidates.size() > 1) {
			throw new GBankingException("Mehrere vollständige Depotüberträge gefunden. Bitte ein eindeutiges Transaktionsdatum angeben.");
		}
		return candidates.isEmpty() ? null : candidates.get(0);
	}

	public void transferManually(PortfolioSummary source, PortfolioSummary target, LocalDate date, BigDecimal exchangeRate) {
		if (findExistingDeliveries(source, target, date) != null) {
			throw new GBankingException("Inzwischen wurden passende Lieferungen gefunden. Bitte den Depotübertrag erneut prüfen.");
		}
		portfolios.transferPortfolio(source, target, date, exchangeRate);
	}

	public void transferExistingDeliveries(PortfolioSummary source, PortfolioSummary target, TransferPlan plan,
			LocalDate overrideDate, BigDecimal exchangeRate) {
		dbController.executeInTransaction(() -> {
			if (plan == null || !transferPlans(source, target,
					new DeliverySearch(plan.cutoff(), plan.initialIncoming())).contains(plan)) {
				throw new GBankingException("Die Lieferungen oder Bestände haben sich geändert. Bitte den Depotübertrag erneut prüfen.");
			}
			LocalDate date = overrideDate != null ? overrideDate : plan.dates().get(0);
			convertDeliveries(plan.outgoingIds(), StockTransactionType.TRANSFER_OUT, overrideDate);
			convertDeliveries(plan.incomingIds(), StockTransactionType.TRANSFER_IN, overrideDate);
			completeTransferSides(source, target, plan, date);
			LocalDate cutoff = date.isAfter(plan.cutoff()) ? date : plan.cutoff();
			requireNonNegativeHistory(source.portfolioId(), plan.positions(), cutoff);
			requireNonNegativeHistory(target.portfolioId(), plan.positions(), cutoff);
			BankAccount sourceAccount = portfolios.requireSettlementAccount(source);
			BankAccount targetAccount = portfolios.requireSettlementAccount(target);
			if (!settlementBalanceAlreadyTransferred(sourceAccount, targetAccount)) {
				portfolios.transferSettlementBalance(sourceAccount, targetAccount, date, exchangeRate);
			}
			return null;
		});
	}

	private void completeTransferSides(PortfolioSummary source, PortfolioSummary target, TransferPlan plan, LocalDate date) {
		for (PositionSummary position : plan.positions()) {
			if (plan.outgoingIds().isEmpty()) {
				portfolios.persistTransferSide(source, position, position.quantity(), date, true);
			}
			if (plan.incomingIds().isEmpty()) {
				portfolios.persistTransferSide(target, position, position.quantity(), date, false);
			}
		}
	}

	private boolean settlementBalanceAlreadyTransferred(BankAccount source, BankAccount target) {
		return source.getBalance() != null && source.getBalance().signum() == 0
				&& dbController.getAllByParent(Booking.class, source.getId()).stream()
						.anyMatch(booking -> (booking.getBookingType() == BookingType.REBOOKING_OUT
								|| booking.getBookingType() == BookingType.AUTO_REBOOKING_OUT)
								&& Integer.valueOf(target.getId()).equals(booking.getCrossAccountId())
								&& booking.getAmount() != null && booking.getAmount().signum() < 0
								&& !booking.isPrenotification());
	}

	private List<TransferPlan> transferPlans(PortfolioSummary source, PortfolioSummary target, LocalDate cutoff) {
		return transferPlans(source, target, new DeliverySearch(cutoff, cutoff == null));
	}

	private List<TransferPlan> transferPlans(PortfolioSummary source, PortfolioSummary target, DeliverySearch search) {
		if (source == null || target == null || source.portfolioId() == target.portfolioId()) {
			throw new GBankingException("Bitte verschiedene Quell- und Zieldepots auswählen.");
		}
		List<DeliveryDay> incoming = deliveryDays(target.portfolioId(), StockTransactionType.DELIVERY_IN, search.cutoff());
		List<DeliveryDay> outgoing = outgoingDays(source.portfolioId(), incoming, search.cutoff());
		List<TransferPlan> plans = new ArrayList<>();
		for (int index = 0; index < outgoing.size(); index++) {
			DeliveryDay day = outgoing.get(index);
			List<PositionSummary> positions = portfolios.positionsBeforeTransfer(source, day.transactions().get(0));
			DeliveryDay complete = completeDelivery(outgoing, index, positionQuantities(positions));
			if (complete != null && clearsSourcePortfolio(source, complete)) {
				addPlans(plans, source, target, complete, incoming, positions, search);
			}
		}
		if (plans.isEmpty()) {
			addIncomingPlans(plans, source, target, outgoing, incoming, search);
		}
		// A later partial delivery is not a second transfer when it belongs to a complete earlier sequence.
		return plans.stream().filter(plan -> plans.stream().noneMatch(other -> other != plan
				&& other.outgoingIds().size() > plan.outgoingIds().size()
				&& other.outgoingIds().containsAll(plan.outgoingIds()))).toList();
	}

	private void addIncomingPlans(List<TransferPlan> plans, PortfolioSummary source, PortfolioSummary target,
			List<DeliveryDay> outgoing, List<DeliveryDay> incoming, DeliverySearch search) {
		for (int index = 0; index < search.incomingStarts(incoming); index++) {
			List<PositionSummary> positions = portfolios.positionsAtTransferDate(source,
					search.cutoff() != null ? search.cutoff() : incoming.get(index).date());
			DeliveryDay complete = completeDelivery(incoming, index, positionQuantities(positions));
			if (complete == null) {
				continue;
			}
			LocalDate date = search.cutoff() != null ? search.cutoff() : complete.lastDate();
			if (outgoing.stream().noneMatch(day -> !day.date().isAfter(date))
					&& positionQuantities(positions).equals(positionQuantities(portfolios.positionsAtTransferDate(source, date)))) {
				plans.add(plan(source, target, null, complete, positions, search));
			}
		}
	}

	private boolean clearsSourcePortfolio(PortfolioSummary source, DeliveryDay delivery) {
		StockTransaction last = delivery.transactions().get(delivery.transactions().size() - 1);
		List<StockTransactionSecurityLeg> lastLegs = delivery.legs().stream()
				.filter(leg -> leg.getTransactionId() == last.getId()).toList();
		DeliveryDay lastMovement = new DeliveryDay(last.getSettledAt().toLocalDate(), List.of(last), lastLegs);
		return positionQuantities(portfolios.positionsBeforeTransfer(source, last)).equals(lastMovement.quantities());
	}

	private static void addPlans(List<TransferPlan> plans, PortfolioSummary source, PortfolioSummary target,
			DeliveryDay outgoing, List<DeliveryDay> incoming, List<PositionSummary> positions, DeliverySearch search) {
		Map<PositionKey, Long> quantities = positionQuantities(positions);
		if (quantities.isEmpty() || quantities.values().stream().anyMatch(quantity -> quantity <= 0)) {
			return;
		}
		List<DeliveryDay> matches = new ArrayList<>();
		for (int index = 0; index < search.incomingStarts(incoming); index++) {
			DeliveryDay complete = completeDelivery(incoming, index, quantities);
			if (complete != null) {
				matches.add(complete);
			}
		}
		for (DeliveryDay day : matches) {
			plans.add(plan(source, target, outgoing, day, positions, search));
		}
		if (matches.isEmpty()) {
			boolean partial = incoming.stream().anyMatch(day -> day.quantities().keySet().stream().anyMatch(quantities::containsKey));
			if (partial) {
				return;
			}
			plans.add(plan(source, target, outgoing, null, positions, search));
		}
	}

	private static TransferPlan plan(PortfolioSummary source, PortfolioSummary target, DeliveryDay outgoing,
			DeliveryDay incoming, List<PositionSummary> positions, DeliverySearch search) {
		List<LocalDate> dates = Stream.of(outgoing, incoming).filter(day -> day != null)
				.flatMap(day -> day.transactions().stream()).map(transaction -> transaction.getSettledAt().toLocalDate())
				.distinct().sorted().toList();
		return new TransferPlan(source.portfolioId(), target.portfolioId(),
				outgoing != null ? outgoing.ids() : List.of(), incoming != null ? incoming.ids() : List.of(),
				dates, positions, search.cutoff() != null ? search.cutoff() : dates.get(dates.size() - 1), search.initialIncoming());
	}

	private static DeliveryDay completeDelivery(List<DeliveryDay> days, int start, Map<PositionKey, Long> expected) {
		Map<PositionKey, Long> quantities = new HashMap<>();
		List<StockTransaction> transactions = new ArrayList<>();
		List<StockTransactionSecurityLeg> legs = new ArrayList<>();
		for (int index = start; index < days.size(); index++) {
			DeliveryDay day = days.get(index);
			day.quantities().forEach((key, quantity) -> quantities.merge(key, quantity, Math::addExact));
			if (quantities.entrySet().stream().anyMatch(entry -> entry.getValue() > expected.getOrDefault(entry.getKey(), 0L))) {
				return null;
			}
			transactions.addAll(day.transactions());
			legs.addAll(day.legs());
			if (!expected.isEmpty() && quantities.equals(expected)) {
				return new DeliveryDay(days.get(start).date(), transactions, legs);
			}
		}
		return null;
	}

	private List<DeliveryDay> outgoingDays(int portfolioId, List<DeliveryDay> incoming, LocalDate cutoff) {
		if (incoming.isEmpty()) {
			return deliveryDays(portfolioId, StockTransactionType.DELIVERY_OUT, cutoff);
		}
		LocalDate date = cutoff != null ? cutoff : incoming.get(0).date();
		Set<Integer> additions = dbController.getAllByParent(StockTransactionSecurityLeg.class, portfolioId,
				StockPortfolioService.SQL_SELECT_SECURITY_LEGS_BY_PORTFOLIO).stream()
				.filter(leg -> leg.getLegRole() != StockSecurityLegRole.REFERENCE && leg.getQuantityE9() > 0)
				.map(leg -> leg.getTransactionId()).collect(Collectors.toSet());
		StockTransaction lastAddition = dbController.getAllByParent(StockTransaction.class, portfolioId).stream()
				.filter(transaction -> transaction.getTransactionStatus() == StockTransactionStatus.SETTLED
						&& transaction.getTransactionType() != StockTransactionType.DELIVERY_OUT
						&& additions.contains(transaction.getId()) && !transaction.getSettledAt().toLocalDate().isAfter(date))
				.max(TRANSACTION_ORDER).orElse(null);
		// Earlier deliveries cannot belong to a complete transfer of the subsequently increased holdings.
		return deliveryDays(portfolioId, StockTransactionType.DELIVERY_OUT, cutoff, lastAddition);
	}

	private List<DeliveryDay> deliveryDays(int portfolioId, StockTransactionType type, LocalDate cutoff) {
		return deliveryDays(portfolioId, type, cutoff, null);
	}

	private List<DeliveryDay> deliveryDays(int portfolioId, StockTransactionType type, LocalDate cutoff, StockTransaction after) {
		List<StockTransaction> transactions = dbController.getAllByParent(StockTransaction.class, portfolioId);
		Map<Integer, List<StockTransactionSecurityLeg>> legs = dbController.getAllByParent(StockTransactionSecurityLeg.class,
				portfolioId, StockPortfolioService.SQL_SELECT_SECURITY_LEGS_BY_PORTFOLIO).stream()
				.collect(Collectors.groupingBy(leg -> leg.getTransactionId()));
		Set<Integer> blocked = blockedTransactions(transactions);
		Map<LocalDate, List<StockTransaction>> days = transactions.stream()
				.filter(transaction -> transaction.getTransactionType() == type
						&& transaction.getTransactionStatus() == StockTransactionStatus.SETTLED
						&& !blocked.contains(transaction.getId()))
				.filter(transaction -> cutoff == null || !transaction.getSettledAt().toLocalDate().isAfter(cutoff))
				.filter(transaction -> after == null || TRANSACTION_ORDER.compare(transaction, after) > 0)
				.filter(transaction -> validLegs(legs.getOrDefault(transaction.getId(), List.of()), type))
				.sorted(TRANSACTION_ORDER)
				.collect(Collectors.groupingBy(transaction -> transaction.getSettledAt().toLocalDate()));
		return days.entrySet().stream().sorted(Map.Entry.comparingByKey())
				.map(entry -> new DeliveryDay(entry.getKey(), entry.getValue(), entry.getValue().stream()
						.flatMap(transaction -> legs.get(transaction.getId()).stream()).toList())).toList();
	}

	private Set<Integer> blockedTransactions(List<StockTransaction> transactions) {
		Set<Integer> blocked = dbController.getAll(StockTransactionCashLeg.class).stream()
				.map(leg -> leg.getTransactionId()).collect(Collectors.toCollection(HashSet::new));
		dbController.getAll(StockCorporateActionMember.class).forEach(member -> blocked.add(member.getTransactionId()));
		Set<Integer> exchangeLegs = new HashSet<>();
		for (StockSecurityExchangeLink link : dbController.getAll(StockSecurityExchangeLink.class)) {
			exchangeLegs.add(link.getSourceLegId());
			exchangeLegs.add(link.getTargetLegId());
		}
		dbController.getAll(StockTransactionSecurityLeg.class).stream().filter(leg -> exchangeLegs.contains(leg.getId()))
				.forEach(leg -> blocked.add(leg.getTransactionId()));
		transactions.stream().filter(transaction -> transaction.getReversalOfTransactionId() != null).forEach(transaction -> {
			blocked.add(transaction.getId());
			blocked.add(transaction.getReversalOfTransactionId());
		});
		return blocked;
	}

	private static boolean validLegs(List<StockTransactionSecurityLeg> legs, StockTransactionType type) {
		return !legs.isEmpty() && legs.stream().allMatch(leg -> leg.getLegRole() == StockSecurityLegRole.POSITION
				&& (type == StockTransactionType.DELIVERY_OUT ? leg.getQuantityE9() < 0 : leg.getQuantityE9() > 0));
	}

	private static Map<PositionKey, Long> positionQuantities(List<PositionSummary> positions) {
		Map<PositionKey, Long> quantities = new HashMap<>();
		for (PositionSummary position : positions) {
			if (position.quantity().signum() != 0) {
				quantities.put(new PositionKey(position.securityId(), position.quantityType()),
						StockNumericValues.toScaledLong(position.quantity(), 9, RoundingMode.UNNECESSARY));
			}
		}
		return quantities;
	}

	private void convertDeliveries(List<Integer> ids, StockTransactionType type, LocalDate overrideDate) {
		for (int id : ids) {
			StockTransaction transaction = dbController.getById(StockTransaction.class, id);
			transaction.setTransactionType(type);
			if (overrideDate != null) {
				transaction.setTradeAt(overrideDate.atStartOfDay());
				transaction.setSettledAt(overrideDate.atStartOfDay());
				if (transaction.getSettlementDueAt() != null) {
					transaction.setSettlementDueAt(overrideDate.atStartOfDay());
				}
				if (transaction.getCashValueAt() != null) {
					transaction.setCashValueAt(overrideDate.atStartOfDay());
				}
			}
			dbController.insertOrUpdate(transaction);
		}
	}

	private void requireNonNegativeHistory(int portfolioId, List<PositionSummary> positions, LocalDate cutoff) {
		Set<PositionKey> affected = positionQuantities(positions).keySet();
		Map<PositionKey, Long> quantities = new HashMap<>();
		Map<Integer, List<StockTransactionSecurityLeg>> legs = dbController.getAllByParent(StockTransactionSecurityLeg.class,
				portfolioId, StockPortfolioService.SQL_SELECT_SECURITY_LEGS_BY_PORTFOLIO).stream()
				.collect(Collectors.groupingBy(leg -> leg.getTransactionId()));
		List<StockTransaction> transactions = dbController.getAllByParent(StockTransaction.class, portfolioId).stream()
				.filter(transaction -> transaction.getTransactionStatus() == StockTransactionStatus.SETTLED)
				.filter(transaction -> !transaction.getSettledAt().toLocalDate().isAfter(cutoff))
				.sorted(TRANSACTION_ORDER).toList();
		for (StockTransaction transaction : transactions) {
			for (StockTransactionSecurityLeg leg : legs.getOrDefault(transaction.getId(), List.of())) {
				PositionKey key = new PositionKey(leg.getSecurityId(), leg.getQuantityType());
				if (affected.contains(key) && leg.getLegRole() != StockSecurityLegRole.REFERENCE
						&& quantities.merge(key, leg.getQuantityE9(), Math::addExact) < 0) {
					throw new GBankingException("Das Übertragungsdatum würde einen negativen Depotbestand erzeugen.");
				}
			}
		}
	}

	private record DeliveryDay(LocalDate date, List<StockTransaction> transactions, List<StockTransactionSecurityLeg> legs) {
		private LocalDate lastDate() {
			return transactions.get(transactions.size() - 1).getSettledAt().toLocalDate();
		}

		private List<Integer> ids() {
			return transactions.stream().map(transaction -> transaction.getId()).toList();
		}

		private Map<PositionKey, Long> quantities() {
			Map<PositionKey, Long> quantities = new HashMap<>();
			for (StockTransactionSecurityLeg leg : legs) {
				quantities.merge(new PositionKey(leg.getSecurityId(), leg.getQuantityType()), Math.abs(leg.getQuantityE9()), Math::addExact);
			}
			return quantities;
		}
	}
}
