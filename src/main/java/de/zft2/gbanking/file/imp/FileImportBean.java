package de.zft2.gbanking.file.imp;

import static de.zft2.gbanking.util.FileNames.fileName;
import static de.zft2.gbanking.util.TextValues.trimToNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.xml.parsers.ParserConfigurationException;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.xml.sax.SAXException;

import de.zft2.fp3xmlextract.convert.Converter;
import de.zft2.fp3xmlextract.convert.Fp3XmlBookingProcessor;
import de.zft2.gbanking.concurrent.ProgressCalculation;
import de.zft2.gbanking.concurrent.ProgressReporter;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.enu.Currency;
import de.zft2.gbanking.db.dao.enu.Source;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.mapper.ImportDaoMapper;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.service.importproperties.ImportPropertiesSynchronizationService;
import de.zft2.gbanking.util.AppPaths;

public class FileImportBean extends AbstractBookingImportBean {

	private static final Logger log = LogManager.getLogger(FileImportBean.class);

	private Collection<de.zft2.fp3xmlextract.data.Fp3XmlBankAccount> xml2CsvKontoList;
	private Collection<de.zft2.fp3xmlextract.data.Fp3XmlBooking> fp32CsvBookingList;

	private Map<String, Integer> accountIdMapByAccountname;
	private Map<String, Integer> crossAccountIdMapByIdentifier;
	private Map<Integer, Currency> baseCurrencyByAccountId = Map.of();

	private int totalAccounts = 0;
	private long totalBookings = 0L;

	private final boolean forceFp3Import;

	public FileImportBean(ProgressReporter progressReporter) {
		this(progressReporter, null, false);
	}

	public FileImportBean(ProgressReporter progressReporter, BankAccount contextAccount, boolean forceFp3Import) {
		this(progressReporter, contextAccount, forceFp3Import, null);
	}

	FileImportBean(ProgressReporter progressReporter, BankAccount contextAccount, boolean forceFp3Import,
			ImportedBankNameCorrectionHandler bankNameCorrectionHandler) {
		super(progressReporter, contextAccount, bankNameCorrectionHandler);
		this.forceFp3Import = forceFp3Import;
	}

	private void updateWorkerStateAccounts(long importedCount, String messageKey, Object... param) {
		updateWorkerState(importedCount, totalAccounts, PROGRESS_ACCOUNTS_START, PROGRESS_ACCOUNTS_END, messageKey, param);
	}

	private void updateWorkerStateBookings(long importedCount, String messageKey, Object... param) {
		updateWorkerState(importedCount, totalBookings, PROGRESS_BOOKINGS_START, PROGRESS_BOOKINGS_END, messageKey, param);
	}

	private void updateWorkerState(long importedCount, long totalCount, int percentageStart, int percentageStop, String messageKey, Object... param) {
		updateWorkerState(ProgressCalculation.calculate(importedCount, totalCount, percentageStart, percentageStop), messageKey, param);
	}

	private void updateAccountProgress(long importedCount) {
		updateWorkerProgress(ProgressCalculation.calculate(importedCount, totalAccounts, PROGRESS_ACCOUNTS_START, PROGRESS_ACCOUNTS_END));
	}

	private void updateBookingProgress(long importedCount) {
		updateWorkerProgress(ProgressCalculation.calculate(importedCount, totalBookings, PROGRESS_BOOKINGS_START, PROGRESS_BOOKINGS_END));
	}

	public boolean importFile(String importFile) {
		boolean result = true;
		try {
			importFileToDatatbase(importFile);
		} catch (ParserConfigurationException | SAXException | IOException e) {
			result = false;
			log.error("Error importing XML/FP3 file {}", fileName(importFile), new GBankingException(e.getMessage(), true));
		}
		return result;
	}

	public void importFileToDatatbase(String importFile) throws ParserConfigurationException, SAXException, IOException {

		clearImportStatistics();
		resetProgress();
		updateWorkerState(PROGRESS_ACCOUNTS_START, "UI_PROGRESS_IMPORT_CONVERT_FILE", importFile);

		long timeStart = System.currentTimeMillis();
		Path importPath = AppPaths.resolveInApplicationDirectory(importFile);
		String importFilePath = importPath.toString();
		log.info("Starting XML/FP3 booking import. file={}", importPath.getFileName());
		log.debug("XML/FP3 booking import path: {}", importPath);

		if (!Files.exists(importPath)) {
			throw new GBankingException("File not found: " + importFile);
		}

		Converter converter = new Converter();

		xml2CsvKontoList = null;
		fp32CsvBookingList = null;

		if (isFp3Import(importFilePath)) {
			fp32CsvBookingList = converter.convertFp3ToCsvEntries(importFilePath);
			// The upstream converter only parses two digit years, the dates are restored here.
			Fp3BookingDateReader.applyDates(importPath, fp32CsvBookingList);
		} else {
			converter.getConfig().setWithEmptyAccounts(FileImportSettings.isEmptyXmlAccountImportEnabled());
			Path workingCopy = Files.createTempFile("gbanking-moneyplex-", ".xml");
			try {
				MoneyplexXmlInput.prepare(importPath, workingCopy);
				xml2CsvKontoList = converter.convertXmlToCsvEntries(workingCopy.toString());
			} finally {
				Files.deleteIfExists(workingCopy);
			}
			Fp3XmlBookingProcessor bookingProcessor = new Fp3XmlBookingProcessor();
			try {
				bookingProcessor.generateCrossBookings(xml2CsvKontoList, false, 6);
			} catch (Exception e) {
				log.error("Error transforming XML cross bookings: ", e);
			}
		}

		dbController.executeInTransaction(() -> loadIntoDatabase());
		log.info("Finished XML/FP3 booking import. file={}, durationSeconds={}, {}", importPath::getFileName,
				() -> (System.currentTimeMillis() - timeStart) / 1000, this::importStatisticsSummary);
	}

	private boolean isFp3Import(String importFilePath) {
		return forceFp3Import || importFilePath.toLowerCase(Locale.ROOT).endsWith(".fp3");
	}

	private void loadBaseCurrencies() {
		Map<Integer, Currency> currencies = new HashMap<>();
		for (BankAccount account : dbController.getAll(BankAccount.class)) {
			currencies.put(account.getId(), account.getBaseCurrency());
		}
		BankAccount contextAccount = getContextAccount();
		if (contextAccount != null && contextAccount.getId() > 0) {
			currencies.put(contextAccount.getId(), contextAccount.getBaseCurrency());
		}
		baseCurrencyByAccountId = Map.copyOf(currencies);
	}

	private void loadIntoDatabase() {

		if (xml2CsvKontoList != null) {
			long bookingCount = countBookings(xml2CsvKontoList);
			writeAccountsToDB(xml2CsvKontoList);
			loadBaseCurrencies();
			ServiceRegistry.getService(ImportPropertiesSynchronizationService.class).initializeAndSynchronize();
			writeBookingsToDB(xml2CsvKontoList, bookingCount);
		} else if (fp32CsvBookingList != null) {
			accountIdMapByAccountname = dbController.getAccountsIdsByAccountName();
			crossAccountIdMapByIdentifier = dbController.getCrossAccountsIdsByIbanOrNumber();
			addContextAccountToLookupMaps();
			loadBaseCurrencies();
			String fallbackAccountName = resolveFallbackAccountName(fp32CsvBookingList);
			if (fallbackAccountName == null && getContextAccount() != null) {
				fallbackAccountName = getContextAccount().getAccountName();
			}
			Collection<Booking> bookingDaoList = ImportDaoMapper.maptoBookingDaoList(fallbackAccountName, fp32CsvBookingList, accountIdMapByAccountname,
					crossAccountIdMapByIdentifier, baseCurrencyByAccountId, Source.IMPORT_INITIAL);
			postProcessImportedBookings(persistImportedBookings(bookingDaoList));
			updateWorkerState(PROGRESS_FINISHED, "UI_PROGRESS_FINISH");
		} else {
			log.error("xml2CsvKontoList and fp32CsvBookingList are both null!");
		}
	}

	private void addContextAccountToLookupMaps() {
		BankAccount contextAccount = getContextAccount();
		if (contextAccount == null) {
			return;
		}
		putIfPresent(accountIdMapByAccountname, contextAccount.getAccountName(), contextAccount.getId());
		putIfPresent(crossAccountIdMapByIdentifier, contextAccount.getIban(), contextAccount.getId());
		putIfPresent(crossAccountIdMapByIdentifier,
				ImportedAccountResolver.bankAccountIdentifier(contextAccount.getBlz(), contextAccount.getNumber()), contextAccount.getId());
		putIfPresent(crossAccountIdMapByIdentifier, ImportedAccountResolver.normalizeAccountNumber(contextAccount.getNumber()),
				contextAccount.getId());
	}

	private String resolveFallbackAccountName(Collection<de.zft2.fp3xmlextract.data.Fp3XmlBooking> bookingList) {
		if (bookingList == null) {
			return null;
		}

		for (de.zft2.fp3xmlextract.data.Fp3XmlBooking booking : bookingList) {
			if (booking != null && booking.getAccountName() != null && !booking.getAccountName().isBlank()) {
				return booking.getAccountName();
			}
		}

		return null;
	}

	boolean writeAccountsToDB(Collection<de.zft2.fp3xmlextract.data.Fp3XmlBankAccount> bankAccountList) {

		boolean result = false;
		Map<String, Integer> accountIdsByName = dbController.getAccountsIdsByAccountName();
		Map<String, Integer> accountIdsByIdentifier = dbController.getCrossAccountsIdsByIbanOrNumber();
		Map<String, Integer> importedAccountIdsByName = new HashMap<>();

		totalAccounts = bankAccountList.size();
		int importedAccountsCount = 0;
		updateWorkerStateAccounts(importedAccountsCount, "UI_PROGRESS_IMPORT_ACCOUNTS", totalAccounts);

		for (de.zft2.fp3xmlextract.data.Fp3XmlBankAccount bankAccountXml : bankAccountList) {
			BankAccount bankAccount = ImportDaoMapper.maptoBankAccountDao(bankAccountXml, Source.IMPORT_INITIAL);
			normalizeBankAccount(bankAccount);
			if (bankAccountXml.getNamePP() == null) {
				bankAccountXml.setNamePP(bankAccount.getAccountName());
			}
			Integer existingAccountId = resolveExistingAccountId(bankAccount, accountIdsByIdentifier, accountIdsByName);
			updateWorkerStateAccounts(importedAccountsCount, "UI_PROGRESS_IMPORT_ACCOUNT", bankAccount.getAccountName());
			BankAccount persistedAccount = resolveAccountForImport(bankAccount, existingAccountId);
			result = persistedAccount != null;
			updateAccountLookupMaps(accountIdsByName, accountIdsByIdentifier, persistedAccount);
			putIfPresent(importedAccountIdsByName, bankAccountXml.getNamePP(), persistedAccount != null ? persistedAccount.getId() : null);
			updateAccountProgress(++importedAccountsCount);
		}

		accountIdMapByAccountname = dbController.getAccountsIdsByAccountName();
		accountIdMapByAccountname.putAll(importedAccountIdsByName);
		crossAccountIdMapByIdentifier = dbController.getCrossAccountsIdsByIbanOrNumber();

		log.info("{} accounts written to DB during import.", totalAccounts);
		dbController.printAccountsInDB();

		return result;
	}

	private BankAccount resolveAccountForImport(BankAccount importedAccount, Integer existingAccountId) {
		if (existingAccountId != null) {
			BankAccount existingAccount = dbController.getById(BankAccount.class, existingAccountId);
			if (existingAccount != null && existingAccount.getBankAccessId() != null && existingAccount.getBankAccessId() > 0) {
				return existingAccount;
			}
			importedAccount.setId(existingAccountId);
		}
		return dbController.insertOrUpdate(importedAccount);
	}

	private long countBookings(Collection<de.zft2.fp3xmlextract.data.Fp3XmlBankAccount> bankAccountList) {
		long bookingCount = 0L;
		for (de.zft2.fp3xmlextract.data.Fp3XmlBankAccount bankAccount : bankAccountList) {
			List<de.zft2.fp3xmlextract.data.Fp3XmlBooking> bookings = bankAccount.getBookings();
			if (bookings != null) {
				bookingCount += bookings.size();
			}
		}
		return bookingCount;
	}

	private void normalizeBankAccount(BankAccount bankAccount) {
		if (bankAccount == null) {
			return;
		}

		bankAccount.setAccountName(trimToNull(bankAccount.getAccountName()));
		bankAccount.setIban(trimToNull(bankAccount.getIban()));
		bankAccount.setNumber(trimToNull(bankAccount.getNumber()));
	}

	private Integer resolveExistingAccountId(BankAccount bankAccount, Map<String, Integer> accountIdsByIdentifier, Map<String, Integer> accountIdsByName) {
		if (bankAccount == null) {
			return null;
		}

		Integer existingAccountId = lookupAccountId(accountIdsByIdentifier, bankAccount.getIban());
		if (existingAccountId != null) {
			return existingAccountId;
		}

		String bankAccountIdentifier = ImportedAccountResolver.bankAccountIdentifier(bankAccount.getBlz(), bankAccount.getNumber());
		existingAccountId = lookupAccountId(accountIdsByIdentifier, bankAccountIdentifier);
		if (existingAccountId != null) {
			return existingAccountId;
		}
		if (bankAccountIdentifier == null) {
			existingAccountId = lookupAccountId(accountIdsByIdentifier,
					ImportedAccountResolver.normalizeAccountNumber(bankAccount.getNumber()));
			if (existingAccountId != null) {
				return existingAccountId;
			}
		}

		return lookupAccountId(accountIdsByName, bankAccount.getAccountName());
	}

	private Integer lookupAccountId(Map<String, Integer> accountIds, String key) {
		String normalizedKey = trimToNull(key);
		if (accountIds == null || normalizedKey == null) {
			return null;
		}
		return accountIds.get(normalizedKey);
	}

	private void updateAccountLookupMaps(Map<String, Integer> accountIdsByName, Map<String, Integer> accountIdsByIdentifier, BankAccount bankAccount) {
		if (bankAccount == null || bankAccount.getId() <= 0) {
			return;
		}

		putIfPresent(accountIdsByName, bankAccount.getAccountName(), bankAccount.getId());
		putIfPresent(accountIdsByIdentifier, bankAccount.getIban(), bankAccount.getId());
		putIfPresent(accountIdsByIdentifier, ImportedAccountResolver.bankAccountIdentifier(bankAccount.getBlz(), bankAccount.getNumber()),
				bankAccount.getId());
		putIfPresent(accountIdsByIdentifier, ImportedAccountResolver.normalizeAccountNumber(bankAccount.getNumber()), bankAccount.getId());
	}

	private void putIfPresent(Map<String, Integer> accountIds, String key, Integer id) {
		String normalizedKey = trimToNull(key);
		if (accountIds != null && normalizedKey != null && id != null) {
			accountIds.put(normalizedKey, id);
		}
	}

	boolean writeBookingsToDB(Collection<de.zft2.fp3xmlextract.data.Fp3XmlBankAccount> bankAccountList) {
		return writeBookingsToDB(bankAccountList, countBookings(bankAccountList));
	}

	private boolean writeBookingsToDB(Collection<de.zft2.fp3xmlextract.data.Fp3XmlBankAccount> bankAccountList, long bookingCount) {

		clearImportStatistics();
		getBookingPersistence().reset();

		Map<de.zft2.core.dto.Booking, Integer> crossBookingMap = new HashMap<>();

		totalBookings = bookingCount;
		long importedBookingsCount = 0;
		updateWorkerStateBookings(importedBookingsCount, "UI_PROGRESS_IMPORT_BOOKINGS");

		Collection<Booking> allBookings = new ArrayList<>();
		Map<de.zft2.fp3xmlextract.data.Fp3XmlBooking, Booking> mappedBookings = new IdentityHashMap<>();
		List<Booking> reviewBookings = new ArrayList<>();
		for (de.zft2.fp3xmlextract.data.Fp3XmlBankAccount account : bankAccountList) {
			for (de.zft2.fp3xmlextract.data.Fp3XmlBooking incoming : account.getBookings()) {
				Booking booking = mapBooking(account.getNamePP(), incoming);
				mappedBookings.put(incoming, booking);
				reviewBookings.add(booking);
			}
		}
		reviewBookings(reviewBookings);
		Map<Booking, ImportedBookingPersistence.Result> persistedBookings = persistReviewedBookings(reviewBookings);

		for (de.zft2.fp3xmlextract.data.Fp3XmlBankAccount bankAccountXml : bankAccountList) {
			String accountName = bankAccountXml.getNamePP();
			List<de.zft2.fp3xmlextract.data.Fp3XmlBooking> bookingsList = bankAccountXml.getBookings();
			List<Booking> bookingDaoList = new ArrayList<>();
			Integer accountId = accountIdMapByAccountname.get(accountName);
			int existingBookingCount = accountId == null ? 0 : getBookingPersistence().existingBookingCount(accountId);
			ImportAccountStatistics accountStatistics = statisticsFor(accountName, existingBookingCount);

			updateWorkerStateBookings(importedBookingsCount, "UI_PROGRESS_IMPORT_BOOKINGS_ACCOUNT_COUNT", accountName, bookingsList.size());

			importedBookingsCount = writeBookingsForAccount(crossBookingMap, bookingsList, bookingDaoList,
					accountStatistics, importedBookingsCount, mappedBookings, persistedBookings);

			log.info("Imported bookings for accountId={}: written={}, skippedDuplicates={}", accountId, bookingDaoList.size(),
					accountStatistics.getSkippedBookings());
			allBookings.addAll(bookingDaoList);
		}

		postProcessImportedBookings(allBookings);

		updateWorkerState(PROGRESS_FINISHED, "UI_PROGRESS_FINISH");

		return true;
	}

	private long writeBookingsForAccount(Map<de.zft2.core.dto.Booking, Integer> crossBookingMap,
			List<de.zft2.fp3xmlextract.data.Fp3XmlBooking> bookingsList, List<Booking> bookingDaoList, ImportAccountStatistics accountStatistics,
			long importedBookingsCount, Map<de.zft2.fp3xmlextract.data.Fp3XmlBooking, Booking> mappedBookings,
			Map<Booking, ImportedBookingPersistence.Result> persistedBookings) {

		for (de.zft2.fp3xmlextract.data.Fp3XmlBooking xmlBooking : bookingsList) {
			ImportedBookingResult importResult = writeBookingForAccount(crossBookingMap, xmlBooking,
					persistedBookings.get(mappedBookings.get(xmlBooking)));
			applyImportResult(bookingDaoList, accountStatistics, importResult);
			updateBookingProgress(++importedBookingsCount);
		}
		return importedBookingsCount;
	}

	private Booking mapBooking(String accountName, de.zft2.fp3xmlextract.data.Fp3XmlBooking xmlBooking) {
		int accountId = ImportedAccountResolver.resolveAccountId(accountName, xmlBooking, accountIdMapByAccountname);
		Integer crossAccountId = ImportedAccountResolver.resolveCrossAccountId(xmlBooking, accountId, accountIdMapByAccountname,
				crossAccountIdMapByIdentifier);
		return ImportDaoMapper.maptoBookingDao(xmlBooking, accountId, crossAccountId, Source.IMPORT_INITIAL,
				baseCurrencyByAccountId.getOrDefault(accountId, Currency.EUR));
	}

	private ImportedBookingResult writeBookingForAccount(Map<de.zft2.core.dto.Booking, Integer> crossBookingMap,
			de.zft2.fp3xmlextract.data.Fp3XmlBooking xmlBooking, ImportedBookingPersistence.Result persistenceResult) {
		boolean existing = persistenceResult.existing();
		Booking resolvedBooking = persistenceResult.booking();

		registerPendingCrossBooking(crossBookingMap, xmlBooking, resolvedBooking);
		boolean updated = linkCrossBookingIfPossible(crossBookingMap, xmlBooking, resolvedBooking) && existing;
		return new ImportedBookingResult(existing, updated, persistenceResult.skipped(), resolvedBooking);
	}

	private void registerPendingCrossBooking(Map<de.zft2.core.dto.Booking, Integer> crossBookingMap,
			de.zft2.fp3xmlextract.data.Fp3XmlBooking xmlBooking, Booking resolvedBooking) {

		if (xmlBooking.getCrossBooking() != null && crossBookingMap.get(xmlBooking) == null && resolvedBooking != null) {
			crossBookingMap.put(xmlBooking.getCrossBooking(), resolvedBooking.getId());
		}
	}

	private boolean linkCrossBookingIfPossible(Map<de.zft2.core.dto.Booking, Integer> crossBookingMap,
			de.zft2.fp3xmlextract.data.Fp3XmlBooking xmlBooking, Booking resolvedBooking) {

		Integer crossBookingId = crossBookingMap.get(xmlBooking);
		if (resolvedBooking == null || crossBookingId == null) {
			return false;
		}

		Booking crossBookingDao = dbController.getById(Booking.class, crossBookingId);
		if (crossBookingDao == null || !canLinkCrossBooking(resolvedBooking, crossBookingDao)) {
			return false;
		}

		ImportDaoMapper.setCrossBooking(crossBookingDao, resolvedBooking.getId());
		dbController.insertOrUpdate(crossBookingDao);
		resolvedBooking.setCrossBookingId(crossBookingDao.getId());
		dbController.insertOrUpdate(resolvedBooking);
		return true;
	}

	private void applyImportResult(List<Booking> bookingDaoList, ImportAccountStatistics accountStatistics, ImportedBookingResult importResult) {
		if (importResult.updated()) {
			accountStatistics.incrementUpdated();
		} else if (importResult.existing() || importResult.skipped()) {
			accountStatistics.incrementSkipped();
		} else if (importResult.resolvedBooking() != null) {
			bookingDaoList.add(importResult.resolvedBooking());
			accountStatistics.incrementAdded();
		}
	}

	private record ImportedBookingResult(boolean existing, boolean updated, boolean skipped, Booking resolvedBooking) {
	}

	private Collection<Booking> persistImportedBookings(Collection<Booking> bookingDaoList) {
		Collection<Booking> persistedBookings = new ArrayList<>();
		getBookingPersistence().reset();
		reviewBookings(bookingDaoList);
		totalBookings = bookingDaoList.size();
		long importedBookingsCount = 0L;
		updateWorkerStateBookings(importedBookingsCount, "UI_PROGRESS_IMPORT_BOOKINGS");

		for (Booking booking : bookingDaoList) {
			ImportedBookingPersistence.Result persistenceResult = getBookingPersistence().persist(booking);
			if (persistenceResult.existing() || persistenceResult.skipped()) {
				updateBookingProgress(++importedBookingsCount);
				continue;
			}
			Booking persistedBooking = persistenceResult.booking();
			if (persistedBooking != null) {
				persistedBookings.add(persistedBooking);
			}
			updateBookingProgress(++importedBookingsCount);
		}

		detectCancellations(persistedBookings);
		return persistedBookings;
	}

	String getImportSummaryText() {
		List<ImportAccountStatistics> importStatistics = getImportStatistics();
		if (importStatistics.isEmpty()) {
			return "";
		}

		StringBuilder summary = new StringBuilder(getText("UI_IMPORT_SUMMARY_HEADER"));
		for (ImportAccountStatistics statistics : importStatistics) {
			summary.append(System.lineSeparator())
					.append(getText("UI_IMPORT_SUMMARY_ACCOUNT", statistics.getAccountName(), Integer.toString(statistics.getExistingBookings()),
							Integer.toString(statistics.getAddedBookings()), Integer.toString(statistics.getUpdatedBookings()),
							Integer.toString(statistics.getSkippedBookings()), Integer.toString(statistics.getTotalBookings())));
		}
		return summary.toString();
	}

	public static final class ImportAccountStatistics {

		private final String accountName;
		private final int existingBookings;
		private int addedBookings;
		private int skippedBookings;
		private int updatedBookings;

		ImportAccountStatistics(String accountName, int existingBookings) {
			this.accountName = accountName;
			this.existingBookings = existingBookings;
		}

		public void incrementUpdated() {
			updatedBookings++;
		}

		void incrementAdded() {
			addedBookings++;
		}

		void incrementSkipped() {
			skippedBookings++;
		}

		public String getAccountName() {
			return accountName;
		}

		public int getExistingBookings() {
			return existingBookings;
		}

		public int getAddedBookings() {
			return addedBookings;
		}

		public int getSkippedBookings() {
			return skippedBookings;
		}

		public int getUpdatedBookings() {
			return updatedBookings;
		}

		public int getTotalBookings() {
			return existingBookings + addedBookings;
		}
	}
}
