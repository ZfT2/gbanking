package de.zft2.gbanking.file.imp;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import de.zft2.core.dto.Booking.Typ;
import de.zft2.core.dto.Counterpart;
import de.zft2.gbanking.BaseMessagesDb;
import de.zft2.gbanking.concurrent.ProgressCalculation;
import de.zft2.gbanking.concurrent.ProgressReporter;
import de.zft2.gbanking.concurrent.ProgressReporters;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.enu.AccountType;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.file.imp.dto.ImportBankAccount;
import de.zft2.gbanking.file.imp.dto.ImportBooking;
import de.zft2.gbanking.mapper.ImportDaoMapper;
import de.zft2.gbanking.rebooking.RebookingRules;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.service.account.BookingDuplicateReviewHandler;
import de.zft2.gbanking.service.account.CancellationService;
import de.zft2.gbanking.service.booking.AutoRebookingService;
import de.zft2.gbanking.service.importproperties.ImportPropertiesSynchronizationService;
import de.zft2.gbanking.util.AppPaths;

abstract class AbstractBookingImportBean implements BaseMessagesDb {

	private static final Logger log = LogManager.getLogger(AbstractBookingImportBean.class);

	protected static final int PROGRESS_ACCOUNTS_START = 0;
	protected static final int PROGRESS_ACCOUNTS_END = 5;
	protected static final int PROGRESS_BOOKINGS_START = PROGRESS_ACCOUNTS_END;
	protected static final int PROGRESS_BOOKINGS_END = 90;
	protected static final int PROGRESS_RECIPIENTS_START = PROGRESS_BOOKINGS_END;
	protected static final int PROGRESS_CATEGORIES_START = 98;
	protected static final int PROGRESS_FINISHED = 100;
	protected static final int PROGRESS_RECORDS_START = 10;
	protected static final int PROGRESS_RECORDS_END = 90;

	private final ProgressReporter progressReporter;
	private final BankAccount contextAccount;
	private final ImportedBankNameCorrectionHandler bankNameCorrectionHandler;
	private final ImportedBookingReferenceWriter bookingReferenceWriter;
	private final ImportStatisticsCollector importStatistics = new ImportStatisticsCollector();
	private AutoRebookingService.Result autoRebookingResult = AutoRebookingService.Result.empty();
	private String cancellationProtectionText = "";
	private final ImportedBookingPersistence bookingPersistence = new ImportedBookingPersistence();
	private final Map<String, BankAccount> accountsByIban = new HashMap<>();
	private final Map<String, BankAccount> accountsByNumber = new HashMap<>();
	private final Map<String, BankAccount> accountsByName = new HashMap<>();
	private final Map<String, BankAccount> accountsByBlzAndNumber = new HashMap<>();
	private int currentProgress = -1;
	private BookingDuplicateReviewHandler duplicateReviewHandler;

	public void setDuplicateReviewHandler(BookingDuplicateReviewHandler handler) {
		duplicateReviewHandler = handler;
	}

	protected void reviewBookings(Collection<Booking> bookings) {
		bookingPersistence.review(bookings, duplicateReviewHandler);
	}

	protected Map<Booking, ImportedBookingPersistence.Result> persistReviewedBookings(Collection<Booking> bookings) {
		Map<Booking, ImportedBookingPersistence.Result> results = new IdentityHashMap<>();
		List<Booking> inserted = new ArrayList<>();
		for (Booking booking : bookings) {
			ImportedBookingPersistence.Result result = bookingPersistence.persist(booking);
			results.put(booking, result);
			if (!result.existing() && !result.skipped() && result.booking() != null) {
				inserted.add(result.booking());
			}
		}
		detectCancellations(inserted);
		return results;
	}

	protected void detectCancellations(Collection<Booking> bookings) {
		cancellationProtectionText = ServiceRegistry.getService(CancellationService.class).applyToNewBookings(bookings).protectionText();
	}

	public String getCancellationProtectionText() {
		return cancellationProtectionText;
	}

	protected AbstractBookingImportBean(ProgressReporter progressReporter, BankAccount contextAccount) {
		this(progressReporter, contextAccount, null);
	}

	protected AbstractBookingImportBean(ProgressReporter progressReporter, BankAccount contextAccount,
			ImportedBankNameCorrectionHandler bankNameCorrectionHandler) {
		this.progressReporter = ProgressReporters.orNone(progressReporter);
		this.contextAccount = contextAccount;
		this.bankNameCorrectionHandler = bankNameCorrectionHandler;
		this.bookingReferenceWriter = new ImportedBookingReferenceWriter();
	}

	protected Path prepareImportFile(String importFile, String messageKey) {
		clearImportStatistics();
		autoRebookingResult = AutoRebookingService.Result.empty();
		cancellationProtectionText = "";
		bookingPersistence.reset();
		resetProgress();
		updateWorkerState(1, messageKey, importFile);

		Path importPath = AppPaths.resolveInApplicationDirectory(importFile);
		log.info("Starting booking import. file={}", importPath.getFileName());
		log.debug("Booking import path: {}", importPath);
		if (!Files.exists(importPath)) {
			throw new GBankingException("File not found: " + importFile);
		}

		loadAccountLookupMaps();
		return importPath;
	}

	protected void finishImport() {
		updateWorkerState(100, "UI_PROGRESS_FINISH");
		log.info("Finished booking import. {}", importStatistics::summary);
	}

	protected boolean hasContextAccount() {
		return contextAccount != null;
	}

	protected BankAccount getContextAccount() {
		return contextAccount;
	}

	protected void registerAccount(BankAccount account) {
		if (account == null || account.getAccountType() == AccountType.DEPOT) {
			return;
		}
		putAccount(accountsByIban, account.getIban(), account);
		putAccount(accountsByNumber, account.getNumber(), account);
		putAccount(accountsByName, account.getAccountName(), account);
		putAccount(accountsByBlzAndNumber, blzAndNumber(account.getBlz(), account.getNumber()), account);
	}

	protected BankAccount lookupByIban(String iban) {
		return lookup(accountsByIban, iban);
	}

	protected BankAccount lookupByIbanSuffix(String iban) {
		String normalizedIban = normalizeKey(iban);
		if (normalizedIban == null) {
			return null;
		}
		for (Map.Entry<String, BankAccount> entry : accountsByNumber.entrySet()) {
			if (normalizedIban.endsWith(entry.getKey())) {
				return entry.getValue();
			}
		}
		return null;
	}

	protected BankAccount lookupByNumber(String number) {
		return lookup(accountsByNumber, number);
	}

	protected BankAccount lookupByName(String name) {
		return lookup(accountsByName, name);
	}

	protected BankAccount lookupByBlzAndNumber(String blz, String number) {
		return lookup(accountsByBlzAndNumber, blzAndNumber(blz, number));
	}

	protected String blzAndNumber(String blz, String number) {
		String normalizedBlz = normalizeKey(blz);
		String normalizedNumber = normalizeKey(number);
		return normalizedBlz != null && normalizedNumber != null ? normalizedBlz + "/" + normalizedNumber : null;
	}

	protected boolean matchesIdentifier(String left, String right) {
		String normalizedLeft = normalizeKey(left);
		String normalizedRight = normalizeKey(right);
		return normalizedLeft != null && normalizedLeft.equals(normalizedRight);
	}

	protected boolean matchesIbanSuffix(String iban, String accountNumber) {
		String normalizedIban = normalizeKey(iban);
		String normalizedAccountNumber = normalizeKey(accountNumber);
		return normalizedIban != null && normalizedAccountNumber != null && normalizedIban.endsWith(normalizedAccountNumber);
	}

	protected void importBookings(Collection<ImportBankAccount> importAccounts, Map<ImportBankAccount, BankAccount> accountsByImportAccount,
			List<Booking> importedBookings) {
		if (importAccounts == null || importAccounts.isEmpty()) {
			return;
		}

		processBookingsWithBookingCore(importAccounts);
		Map<de.zft2.core.dto.Booking, Integer> crossBookingMap = new IdentityHashMap<>();
		Map<ImportBooking, Booking> mappedBookings = new IdentityHashMap<>();
		List<Booking> reviewBookings = new ArrayList<>();
		for (ImportBankAccount importAccount : importAccounts) {
			BankAccount account = accountsByImportAccount.get(importAccount);
			if (account == null) {
				throw new GBankingException("No database account resolved for imported account " + importAccount.getAccountName() + ".");
			}
			for (ImportBooking incoming : importAccount.getBookings()) {
				Booking booking = ImportDaoMapper.maptoBookingDao(incoming, account.getId(),
						resolveCrossAccountId(incoming, account.getId()), incoming.getSource(), account.getBaseCurrency());
				mappedBookings.put(incoming, booking);
				reviewBookings.add(booking);
			}
		}
		reviewBookings(reviewBookings);
		Map<Booking, ImportedBookingPersistence.Result> persistedBookings = persistReviewedBookings(reviewBookings);

		for (ImportBankAccount importAccount : importAccounts) {
			BankAccount account = accountsByImportAccount.get(importAccount);
			FileImportBean.ImportAccountStatistics statistics = statisticsFor(account.getAccountName(),
					bookingPersistence.existingBookingCount(account.getId()));

			for (ImportBooking importBooking : importAccount.getBookings()) {
				Booking bookingDao = mappedBookings.get(importBooking);
				importBooking(crossBookingMap, importBooking, persistedBookings.get(bookingDao), importedBookings, statistics);
			}
		}
	}

	protected ImportBankAccount toImportAccount(BankAccount account) {
		ImportBankAccount importAccount = new ImportBankAccount();
		importAccount.setAccountName(account.getAccountName());
		importAccount.setNamePP(account.getAccountName());
		importAccount.setIban(account.getIban());
		importAccount.setBic(account.getBic());
		importAccount.setNumber(account.getNumber());
		importAccount.setSubnumber(account.getSubnumber());
		importAccount.setBankName(account.getBankName());
		importAccount.setBlz(account.getBlz());
		importAccount.setOwnerName(account.getOwnerName());
		importAccount.setOwnerName2(account.getOwnerName2());
		importAccount.setCountry(account.getCountry());
		importAccount.setCurrency(account.getCurrency());
		importAccount.setBalance(account.getBalance());
		importAccount.setAccountType(account.getAccountType());
		importAccount.setAccountState(account.getAccountState());
		importAccount.setSource(account.getSource());
		importAccount.setOfflineAccount(account.isOfflineAccount());
		return importAccount;
	}

	protected void postProcessImportedBookings(Collection<Booking> importedBookings) {
		if (importedBookings == null || importedBookings.isEmpty()) {
			return;
		}
		updateWorkerState(PROGRESS_RECIPIENTS_START, "UI_PROGRESS_IMPORT_CONTACTS");
		bookingReferenceWriter.writeRecipients(importedBookings, bankNameCorrectionHandler);
		updateWorkerState(PROGRESS_CATEGORIES_START, "UI_PROGRESS_IMPORT_CATEGORIES");
		bookingReferenceWriter.writeCategories(importedBookings);
		autoRebookingResult = ServiceRegistry.getService(AutoRebookingService.class).applyToNewBookings(importedBookings);
	}

	public AutoRebookingService.Result getAutoRebookingResult() {
		return autoRebookingResult;
	}

	protected int progress(int current, int total) {
		if (total <= 0) {
			return PROGRESS_RECORDS_START;
		}
		return ProgressCalculation.calculate(current, total, PROGRESS_RECORDS_START, PROGRESS_RECORDS_END);
	}

	protected void updateWorkerState(int progress, String messageKey, Object... param) {
		progressReporter.reportState(getText(messageKey, param));
		updateWorkerProgress(progress);
	}

	/**
	 * Resets the reported progress, the next report starts again at the beginning.
	 */
	protected void resetProgress() {
		currentProgress = -1;
	}

	/**
	 * Removes the collected import statistics of a previous import.
	 */
	protected void clearImportStatistics() {
		importStatistics.clear();
	}

	/**
	 * Returns the summary of the collected import statistics.
	 *
	 * @return the summary of the import statistics
	 */
	protected String importStatisticsSummary() {
		return importStatistics.summary();
	}

	/**
	 * Returns the statistics of the given account, the statistics are created if they do not exist yet.
	 *
	 * @param accountName      the name of the account
	 * @param existingBookings the number of bookings that were already stored for the account
	 * @return the statistics of the account
	 */
	protected FileImportBean.ImportAccountStatistics statisticsFor(String accountName, int existingBookings) {
		return importStatistics.forAccount(accountName, existingBookings);
	}

	/**
	 * Returns the persistence of the imported bookings.
	 *
	 * @return the booking persistence
	 */
	protected ImportedBookingPersistence getBookingPersistence() {
		return bookingPersistence;
	}

	protected void updateWorkerProgress(int progress) {
		int boundedProgress = Math.max(0, Math.min(progress, PROGRESS_FINISHED));
		if (boundedProgress != currentProgress) {
			currentProgress = boundedProgress;
			progressReporter.reportProgress(boundedProgress);
		}
	}

	protected String normalizeKey(String value) {
		return value == null || value.isBlank() ? null : value.trim().toLowerCase(Locale.ROOT);
	}

	private void processBookingsWithBookingCore(Collection<ImportBankAccount> importAccounts) {
		try {
			ServiceRegistry.getService(ImportPropertiesSynchronizationService.class).initializeAndSynchronize();
			ImportBookingProcessor bookingProcessor = new ImportBookingProcessor();
			bookingProcessor.generateCrossBookings(importAccounts, 6, null);
		} catch (Exception e) {
			throw new GBankingException("Booking import configuration could not be loaded.", e);
		}
	}

	private Integer resolveCrossAccountId(ImportBooking importBooking, int sourceAccountId) {
		BankAccount crossAccount = lookupByName(importBooking.getCrossAccountName());
		Counterpart counterpart = importBooking.getCounterpart();
		if (crossAccount == null) {
			crossAccount = lookupByIban(Counterpart.ibanOf(counterpart));
		}
		if (crossAccount == null) {
			crossAccount = lookupByIbanSuffix(Counterpart.ibanOf(counterpart));
		}
		if (crossAccount == null) {
			crossAccount = lookupByBlzAndNumber(counterpart != null ? counterpart.getBlz() : null,
					counterpart != null ? counterpart.getAccountNumber() : null);
		}
		if (crossAccount == null) {
			crossAccount = lookupByNumber(counterpart != null ? counterpart.getAccountNumber() : null);
		}
		return resolveAllowedCrossAccountId(crossAccount, sourceAccountId, importBooking);
	}

	private Integer resolveAllowedCrossAccountId(BankAccount crossAccount, int sourceAccountId, ImportBooking importBooking) {
		if (crossAccount == null || RebookingRules.isForbiddenSameAccountRebooking(sourceAccountId, crossAccount.getId(), isCancellation(importBooking))) {
			return null;
		}
		return crossAccount.getId();
	}

	private boolean isCancellation(ImportBooking importBooking) {
		return importBooking != null && (importBooking.getTyp() == Typ.CANCEL || Boolean.TRUE.equals(importBooking.getAddIsStorno()));
	}

	private void importBooking(Map<de.zft2.core.dto.Booking, Integer> crossBookingMap, ImportBooking importBooking,
			ImportedBookingPersistence.Result persistenceResult,
			List<Booking> importedBookings,
			FileImportBean.ImportAccountStatistics statistics) {
		boolean existing = persistenceResult.existing();
		boolean updated = false;
		Booking resolvedBooking = persistenceResult.booking();

		if (importBooking.getCrossBooking() != null && !crossBookingMap.containsKey(importBooking) && resolvedBooking != null) {
			crossBookingMap.put(importBooking.getCrossBooking(), resolvedBooking.getId());
		}

		Integer crossBookingId = crossBookingMap.get(importBooking);
		if (resolvedBooking != null && crossBookingId != null) {
			Booking crossBookingDao = dbController.getById(Booking.class, crossBookingId);
			if (crossBookingDao != null && canLinkCrossBooking(resolvedBooking, crossBookingDao)) {
				ImportDaoMapper.setCrossBooking(crossBookingDao, resolvedBooking.getId());
				dbController.insertOrUpdate(crossBookingDao);
				resolvedBooking.setCrossBookingId(crossBookingDao.getId());
				dbController.insertOrUpdate(resolvedBooking);
				updated = existing;
			}
		}

		if (updated) {
			statistics.incrementUpdated();
		} else if (existing || persistenceResult.skipped()) {
			statistics.incrementSkipped();
		} else if (resolvedBooking != null) {
			if (importedBookings != null) {
				importedBookings.add(resolvedBooking);
			}
			statistics.incrementAdded();
		}
	}

	protected boolean canLinkCrossBooking(Booking booking, Booking crossBooking) {
		return !RebookingRules.hasCancellationSignal(dbController.getById(Booking.class, booking.getId()))
				&& !RebookingRules.hasCancellationSignal(dbController.getById(Booking.class, crossBooking.getId()))
				&& booking.getAccountId() != crossBooking.getAccountId();
	}

	List<FileImportBean.ImportAccountStatistics> getImportStatistics() {
		return importStatistics.asList();
	}

	private void putAccount(Map<String, BankAccount> targetMap, String key, BankAccount account) {
		String normalizedKey = normalizeKey(key);
		if (normalizedKey != null) {
			targetMap.put(normalizedKey, account);
		}
	}

	private void loadAccountLookupMaps() {
		accountsByIban.clear();
		accountsByNumber.clear();
		accountsByName.clear();
		accountsByBlzAndNumber.clear();
		for (BankAccount account : dbController.getAll(BankAccount.class)) {
			registerAccount(account);
		}
		registerAccount(contextAccount);
	}

	private BankAccount lookup(Map<String, BankAccount> sourceMap, String key) {
		return sourceMap.get(normalizeKey(key));
	}

}
