package de.zft2.gbanking.service.bankaccess;

import static de.zft2.gbanking.util.TextValues.firstNonBlank;
import static de.zft2.gbanking.util.TextValues.hasText;
import static de.zft2.gbanking.util.TextValues.trimToNull;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.kapott.hbci.GV.HBCIJob;
import org.kapott.hbci.GV_Result.GVRAccInfo;
import org.kapott.hbci.GV_Result.GVRAccInfo.AccInfo;
import org.kapott.hbci.GV_Result.HBCIJobResult;
import org.kapott.hbci.manager.BankDirectoryLookup;
import org.kapott.hbci.manager.BankInfo;
import org.kapott.hbci.manager.HBCIHandler;
import org.kapott.hbci.manager.HBCIUtils;
import org.kapott.hbci.passport.AbstractHBCIPassport;
import org.kapott.hbci.passport.HBCIPassport;
import org.kapott.hbci.passport.HBCIPassportPinTanDB;
import org.kapott.hbci.status.HBCIDialogStatus;
import org.kapott.hbci.status.HBCIExecStatus;
import org.kapott.hbci.structures.Konto;

import de.zft2.gbanking.BaseMessagesDb;
import de.zft2.gbanking.cache.InstituteLookupCache;
import de.zft2.gbanking.db.StatementsConfig;
import de.zft2.gbanking.db.dao.BankAccess;
import de.zft2.gbanking.db.dao.BankAccessFints;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.Bpd;
import de.zft2.gbanking.db.dao.ParameterDataBankAccess;
import de.zft2.gbanking.db.dao.Upd;
import de.zft2.gbanking.db.dao.enu.BankAccessType;
import de.zft2.gbanking.db.dao.enu.AccountState;
import de.zft2.gbanking.db.dao.enu.AccountType;
import de.zft2.gbanking.db.dao.enu.HbciEncodingFilterType;
import de.zft2.gbanking.db.dao.enu.Source;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.hbci.GBankingHBCICallback;
import de.zft2.gbanking.hbci.HbciProperties;
import de.zft2.gbanking.hbci.InstantPaymentStatusSyntaxExtension;
import de.zft2.gbanking.hbci.TanFallbackSettings;
import de.zft2.gbanking.logging.GBankingLoggingHandler;
import de.zft2.gbanking.logging.LoggingSettings;
import de.zft2.gbanking.logging.SensitiveDataMasker;
import de.zft2.gbanking.mapper.HbciMapper;
import de.zft2.gbanking.paypal.PaypalAccountService;
import de.zft2.gbanking.paypal.PaypalSupport;
import de.zft2.gbanking.service.AbstractDbService;
import de.zft2.gbanking.service.HbciSessionRunner;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.service.settings.SettingsStore;
import de.zft2.gbanking.util.BankAccountIdentity;

public class BankAccessService extends AbstractDbService {

	private static Logger log = LogManager.getLogger(BankAccessService.class);
	private static final String ACCOUNT_INFO_JOB = "AccInfo";
	private static final String ACCOUNT_INFO_BUSINESS_CASE = "HKKIF";

	private static GBankingLoggingHandler logHandler = new GBankingLoggingHandler();
	private final PaypalAccountService paypalAccountService = ServiceRegistry.getService(PaypalAccountService.class);

	public HBCIHandler createHBCIHandler(String versionId, HBCIPassport passport) {
		HBCIHandler handler = new HBCIHandler(versionId, passport);
		InstantPaymentStatusSyntaxExtension.apply(handler);
		return handler;
	}

	@SuppressWarnings("unchecked")
	public <T extends HBCIJobResult> HBCIJob<T> newHbciJob(HBCIHandler handle, String jobDescription) {
		return handle.newJob(jobDescription);
	}

	@SuppressWarnings("unchecked")
	public <T extends HBCIJobResult> HBCIJob<T> newLowlevelHbciJob(HBCIHandler handle, String jobDescription) {
		return handle.newLowlevelJob(jobDescription);
	}

	HBCIPassport initBankConnection(BankAccess bankAccess) {
		return initBankConnection(bankAccess, new GBankingHBCICallback(bankAccess));
	}

	public BankAccess prepareBankAccessSetup(String blz) {
		BankAccess access = hasText(blz) ? dbController.getBankAccessByBlz(blz.trim()) : null;
		if (access == null) {
			access = new BankAccess();
			access.setActive(true);
			access.getFints().setBlz(trimToNull(blz));
		} else {
			TanFallbackSettings.load(access);
			access.getFints().setBpd(parameterProperties(dbController.getAllByParent(Bpd.class, access.getId())));
			access.getFints().setUpd(parameterProperties(dbController.getAllByParent(Upd.class, access.getId())));
			access.setId(0);
		}
		applyConnectionDefaults(access);
		return access;
	}

	private Properties parameterProperties(List<? extends ParameterDataBankAccess> parameters) {
		Properties properties = new Properties();
		for (var parameter : parameters) {
			if (hasText(parameter.getPdKey()) && hasText(parameter.getPdValue())) {
				properties.setProperty(parameter.getPdKey(), parameter.getPdValue());
			}
		}
		return properties;
	}

	private void applyConnectionDefaults(BankAccess access) {
		BankAccessFints fints = access.getFints();
		BankInfo info = hasText(fints.getBlz()) ? BankDirectoryLookup.find(fints.getBlz()) : null;
		if (info != null) {
			access.setBankName(firstNonBlank(access.getBankName(), info.getName()));
			fints.setHbciURL(firstNonBlank(fints.getHbciURL(), info.getPinTanAddress()));
		}
		fints.setCountry(firstNonBlank(fints.getCountry(), "DE"));
		fints.setPort(fints.getPort() != null ? fints.getPort() : 443);
		fints.setSysId(firstNonBlank(fints.getSysId(), "0"));
		fints.setBpdVersion(firstNonBlank(fints.getBpdVersion(), "0"));
		fints.setUpdVersion(firstNonBlank(fints.getUpdVersion(), "0"));
		fints.setHbciVersion(firstNonBlank(fints.getHbciVersion(), BaseMessagesDb.getVersion().getId()));
		if (fints.getFilterType() == null) {
			fints.setFilterType(HbciEncodingFilterType.BASE64);
		}
	}

	public HBCIPassport initBankConnection(BankAccess bankAccess, GBankingHBCICallback hbciCallback) {
		LoggingSettings.applyHbciLogLevel();
		Properties props = HbciProperties.createBaseProperties();
		String productKey = new SettingsStore().getString("productKey", null);
		if (productKey != null) {
			props.setProperty(HbciProperties.PRODUCT_KEY_PARAM, productKey);
		} else {
			log.warn("Product key not found.");
		}
		HBCIUtils.init(props, hbciCallback);

		applyConnectionDefaults(bankAccess);
		if (!hasText(bankAccess.getFints().getHbciURL())) {
			throw new GBankingException("No FinTS address available for bank code: " + bankAccess.getFints().getBlz());
		}
		HBCIPassportPinTanDB passport = (HBCIPassportPinTanDB) AbstractHBCIPassport.getInstance("PinTanDB", bankAccess);
		passport.setGuiCallback(hbciCallback);
		log.info("Initialized HBCI bank connection for bank code {}", () -> SensitiveDataMasker.maskIdentifier(bankAccess.getFints().getBlz()));
		return passport;
	}

	public BankAccess initBankAccess(BankAccount bankAccount, char[] pin) {
		if (!hasConfiguredBankAccess(bankAccount)) {
			return null;
		}

		BankAccess bankAccess = dbController.getBankAccessById(bankAccount.getBankAccessId());
		if (bankAccess == null) {
			log.warn("Configured BankAccess {} not found for account id {}, IBAN: {} / Nr.: {}", bankAccount::getBankAccessId,
					bankAccount::getId, () -> SensitiveDataMasker.maskIban(bankAccount.getIban()),
					() -> SensitiveDataMasker.maskAccountNumber(bankAccount.getNumber()));
			return null;
		}

		bankAccess.setPin(pin);
		return bankAccess;
	}

	public boolean hasConfiguredBankAccess(BankAccount bankAccount) {
		if (bankAccount == null) {
			log.warn("No BankAccount provided for BankAccess check");
			return false;
		}

		if (bankAccount.getBankAccessId() != null && bankAccount.getBankAccessId() > 0) {
			return true;
		}

		log.warn("No BankAccess configured for account id {}, IBAN: {} / Nr.: {}", bankAccount::getId,
				() -> SensitiveDataMasker.maskIban(bankAccount.getIban()),
				() -> SensitiveDataMasker.maskAccountNumber(bankAccount.getNumber()));
		return false;
	}

	public boolean addNewBankAccess(BankAccess bankAccess) {
		return initializeBankAccess(bankAccess).successful();
	}

	public BankAccessSetupResult addNewBankAccessWithResult(BankAccess bankAccess) {
		try {
			return initializeBankAccess(bankAccess);
		} catch (RuntimeException exception) {
			log.error("Bank access setup failed", exception);
			BankAccessSetupResult result = BankAccessSetupResult.failure(exception);
			return PaypalSupport.isPaypal(bankAccess)
					? new BankAccessSetupResult(false, result.error(), false) : result;
		}
	}

	private BankAccessSetupResult initializeBankAccess(BankAccess bankAccess) {
		if (PaypalSupport.isPaypal(bankAccess)) {
			try {
				return new BankAccessSetupResult(paypalAccountService.initialize(bankAccess), null, false);
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				throw new GBankingException(getText("EXCEPTION_ADD_BANKACCESS"), exception);
			} finally {
				HbciSessionRunner.clearSecret(bankAccess != null ? bankAccess.getPin() : null);
			}
		}

		log.info("Starting bank access setup for bank code {}",
				bankAccess != null ? SensitiveDataMasker.maskIdentifier(bankAccess.getFints().getBlz()) : null);

		return new HbciSessionRunner().runOrFail(bankAccess, bankAccess != null ? bankAccess.getPin() : null,
				session -> addNewBankAccess(bankAccess, session), getText("EXCEPTION_ADD_BANKACCESS"));
	}

	private BankAccessSetupResult addNewBankAccess(BankAccess bankAccess, HbciSessionRunner.HbciSession session) {
		HBCIPassport passport = session.passport();
		logHandler.logRetrivedBankAccessInfo(passport, false);
		BankAccess bankAccessDb = dbController.getBankAccessByBlz(
				firstNonBlank(passport.getBLZ(), bankAccess.getFints().getBlz()));
		RetrievedAccounts retrieved = mapPassportAccounts(passport, bankAccessDb);
		List<BankAccount> bankAccountList = retrieved.accounts();
		applyPassportData(bankAccess, passport, bankAccountList);
		List<PortfolioReferenceRequest> portfolioReferences = queuePortfolioReferenceRequests(
				session.handler(), retrieved.providerAccounts().toArray(Konto[]::new), bankAccountList);

		if (bankAccessDb != null) {
			bankAccess.setId(bankAccessDb.getId());
		}

		HBCIExecStatus status = session.handler().execute();
		session.callback().throwIfCancellationRequested();

		if (!status.isOK()) {
			log.log(Level.ERROR, () -> getText("ERROR_HBCI_STATE", status.getErrorString()));
			session.callback().handleFailure(status.getErrorString());
		}

		boolean success = status.isOK();
		if (success) {
			applyPortfolioReferences(portfolioReferences);
			classifyReferencedSettlementAccounts(bankAccountList, portfolioReferences);
			syncBankAccessIdByBlz(bankAccess);
		}
		log.info("Finished bank access setup for bank code {}, accounts={}, success={}",
				() -> SensitiveDataMasker.maskIdentifier(bankAccess.getFints().getBlz()), bankAccountList::size, () -> success);
		return success ? new BankAccessSetupResult(true, null, false) : BankAccessSetupResult.failure(status.getErrorString());
	}

	public boolean refreshBankAccessParameterData(BankAccess bankAccess, char[] pin) {
		if (bankAccess == null || bankAccess.getId() <= 0) {
			HbciSessionRunner.clearSecret(pin);
			return false;
		}

		BankAccess refreshAccess = dbController.getBankAccessById(bankAccess.getId());
		if (refreshAccess == null) {
			HbciSessionRunner.clearSecret(pin);
			return false;
		}

		refreshAccess.setPin(pin);
		log.info("Starting BPD/UPD refresh for bank access id {}, bank code {}", refreshAccess::getId,
				() -> SensitiveDataMasker.maskIdentifier(refreshAccess.getFints().getBlz()));

		return new HbciSessionRunner().runOrFail(refreshAccess, pin, session -> refreshBankAccessParameterData(bankAccess, refreshAccess, session),
				getText("ERROR_BANK_ACCESS_REFRESH"));
	}

	private boolean refreshBankAccessParameterData(BankAccess targetBankAccess, BankAccess refreshAccess, HbciSessionRunner.HbciSession session) {
		HBCIDialogStatus status = session.handler().refreshXPD(HBCIHandler.REFRESH_BPD + HBCIHandler.REFRESH_UPD);
		session.callback().throwIfCancellationRequested();
		if (status != null && !status.isOK()) {
			log.error("BPD/UPD refresh dialog failed: {}", status);
			session.callback().handleFailure(status.getErrorString());
			return false;
		}
		session.passport().saveChanges();

		RetrievedAccounts retrieved = mapPassportAccounts(session.passport(), refreshAccess);
		List<BankAccount> bankAccountList = retrieved.accounts();
		List<PortfolioReferenceRequest> portfolioReferences = queuePortfolioReferenceRequests(
				session.handler(), retrieved.providerAccounts().toArray(Konto[]::new), bankAccountList);
		if (!portfolioReferences.isEmpty()) {
			HBCIExecStatus accountInfoStatus = session.handler().execute();
			session.callback().throwIfCancellationRequested();
			if (accountInfoStatus != null && accountInfoStatus.isOK()) {
				applyPortfolioReferences(portfolioReferences);
				classifyReferencedSettlementAccounts(bankAccountList, portfolioReferences);
			} else {
				log.warn("Could not retrieve FinTS reference accounts for newly reported portfolios.");
			}
		}
		applyPassportData(refreshAccess, session.passport(), bankAccountList);
		syncBankAccessIdByBlz(refreshAccess);

		session.callback().finishCancellablePhase();
		BankAccess savedBankAccess = dbController.insertOrUpdate(refreshAccess);
		if (savedBankAccess != null) {
			refreshAccess.setId(savedBankAccess.getId());
		}
		dbController.insertOrUpdatePD(refreshAccess);
		boolean accountsSaved = saveBankAccessAccountsToDB(refreshAccess);
		copyBankAccessData(refreshAccess, targetBankAccess);

		log.info("Finished BPD/UPD refresh for bank access id {}, accounts={}, success={}", refreshAccess.getId(), bankAccountList.size(), accountsSaved);
		return accountsSaved;
	}

	private void completeMissingBics(RetrievedAccounts retrieved, List<BankAccount> existingAccounts) {
		// Exclude values restored from storage or filled in below from the bank-supplied candidates.
		List<BankAccount> bankBicAccounts = retrieved.accounts().stream()
				.filter(account -> hasText(account.getBic())).toList();
		for (int index = 0; index < retrieved.accounts().size(); index++) {
			BankAccount account = retrieved.accounts().get(index);
			if (!hasText(account.getBic())) {
				String bic = account.getId() > 0
						? existingAccounts.stream().filter(existing -> existing.getId() == account.getId())
								.map(existing -> existing.getBic()).filter(value -> hasText(value)).findFirst().orElse(null)
						: findNewAccountBic(bicLookupBlz(account), bankBicAccounts);
				account.setBic(bic);
				if (bic == null) {
					log.warn("No BIC available for account id {}, IBAN {}, number {}; the account can still be saved.",
							account::getId, () -> SensitiveDataMasker.maskIban(account.getIban()),
							() -> SensitiveDataMasker.maskAccountNumber(account.getNumber()));
				}
			}
			retrieved.providerAccounts().get(index).bic = account.getBic();
			account.setSEPAAccount(hasText(account.getBic()) && hasText(account.getIban()));
		}
	}

	private static String findNewAccountBic(String blz, List<BankAccount> bankBicAccounts) {
		if (blz == null) {
			return null;
		}
		List<String> bics = bankBicAccounts.stream()
				.filter(account -> blz.equals(bicLookupBlz(account)))
				.map(account -> InstituteLookupCache.normalizeBicCandidate(account.getBic()))
				.filter(bic -> bic != null)
				.map(bic -> bic.length() == 8 ? bic + "XXX" : bic)
				.distinct().limit(2).toList();
		return bics.size() == 1 ? bics.get(0) : InstituteLookupCache.findBicForBlz(blz)
				.map(value -> InstituteLookupCache.normalizeBicCandidate(value)).orElse(null);
	}

	private static String bicLookupBlz(BankAccount account) {
		String country = trimToNull(account.getCountry());
		String ibanBlz = InstituteLookupCache.extractGermanBlzFromIban(account.getIban());
		String blz = InstituteLookupCache.normalizeBlzCandidate(account.getBlz());
		boolean germanCountry = "DE".equalsIgnoreCase(country);
		if (country != null && !germanCountry) {
			return null;
		}
		if (ibanBlz == null && (hasText(account.getIban()) || !germanCountry)) {
			return null;
		}
		if (hasText(account.getBlz()) && blz == null) {
			return null;
		}
		if (blz != null && ibanBlz != null && !blz.equals(ibanBlz)) {
			return null;
		}
		return firstNonBlank(blz, ibanBlz);
	}

	private RetrievedAccounts mapPassportAccounts(HBCIPassport passport, BankAccess existingAccess) {
		List<BankAccount> bankAccountList = new ArrayList<>();
		List<Konto> providerAccounts = new ArrayList<>();
		Konto[] konten = passport.getAccounts();
		if (konten == null || konten.length == 0) {
			log.error("Keine Konten ermittelbar");
			return new RetrievedAccounts(new Konto[0], bankAccountList);
		}

		log.info("Retrieved {} accounts for bank access.", konten.length);
		for (Konto konto : konten) {
			logHandler.logRetrievedAccountInfo(konto);
			if (konto.allowedGVs == null) {
				konto.allowedGVs = List.of();
			}

			log.debug("Allowed HBCI business cases for retrieved account:");
			for (Object gv : konto.allowedGVs) {
				log.debug("GV: {}", gv);
			}
			BankAccount account = HbciMapper.mapKontoToBankAccount(passport.getInstName(), konto);
			if (HbciMapper.isCombinedCurrentAccountAndPortfolio(konto)) {
				account.setAccountName(AccountType.DEPOT + " - " + konto.number);
				account.setProviderReferenceAccountKey(HbciMapper.accountReferenceKey(konto));
				BankAccount cashAccount = HbciMapper.mapKontoToBankAccount(passport.getInstName(), konto);
				cashAccount.setAccountType(AccountType.CURRENT_ACCOUNT);
				cashAccount.setAccountName(AccountType.CURRENT_ACCOUNT + " - " + konto.number);
				addRetrievedAccount(providerAccounts, bankAccountList, konto, cashAccount);
			}
			addRetrievedAccount(providerAccounts, bankAccountList, konto, account);
		}
		List<BankAccount> existingAccounts = existingAccess != null
				? dbController.getAllByParent(BankAccount.class, existingAccess.getId()) : List.of();
		attachExistingAccountIds(existingAccounts, bankAccountList);
		RetrievedAccounts retrieved = new RetrievedAccounts(providerAccounts, bankAccountList);
		completeMissingBics(retrieved, existingAccounts);
		return retrieved;
	}

	private static void addRetrievedAccount(List<Konto> providers, List<BankAccount> accounts,
			Konto provider, BankAccount account) {
		BankAccount duplicate = accounts.stream()
				.filter(existing -> (existing.getAccountType() == AccountType.DEPOT)
						== (account.getAccountType() == AccountType.DEPOT))
				.filter(existing -> representsSameProviderAccount(existing, account)).findFirst().orElse(null);
		if (duplicate == null) {
			providers.add(provider);
			accounts.add(account);
		} else {
			if (duplicate.getAccountType() == AccountType.UNKNOWN_ACCOUNT) {
				duplicate.setAccountType(account.getAccountType());
			}
			account.getAllowedBusinessCases().stream()
					.filter(businessCase -> !duplicate.getAllowedBusinessCases().contains(businessCase))
					.forEach(businessCase -> duplicate.getAllowedBusinessCases().add(businessCase));
			if (!hasText(duplicate.getBic()) && hasText(account.getBic())) {
				duplicate.setBic(account.getBic());
			}
			if (account.getProviderReferenceAccountKey() != null) {
				duplicate.setProviderReferenceAccountKey(account.getProviderReferenceAccountKey());
			}
		}
	}

	private void attachExistingAccountIds(List<BankAccount> existingAccounts, List<BankAccount> mappedAccounts) {
		Set<Integer> assignedIds = new HashSet<>();
		for (BankAccount mappedAccount : mappedAccounts) {
			List<BankAccount> matches = existingAccounts.stream()
					.filter(existingAccount -> !assignedIds.contains(existingAccount.getId()))
					.filter(existingAccount -> representsSameProviderAccount(mappedAccount, existingAccount))
					.toList();
			if (matches.size() > 1 || matches.size() == 1 && mappedAccounts.stream()
					.filter(candidate -> representsSameProviderAccount(candidate, matches.get(0))).count() > 1) {
				throw new GBankingException("Ambiguous existing account roles for FinTS account.");
			}
			if (!matches.isEmpty()) {
				BankAccount existing = matches.get(0);
				int existingId = existing.getId();
				mappedAccount.setId(existingId);
				mappedAccount.setAccountName(existing.getAccountName());
				mappedAccount.setBalance(existing.getBalance());
				mappedAccount.setParentAccountId(existing.getParentAccountId());
				mappedAccount.setClosedAt(existing.getClosedAt());
				mappedAccount.setAccountState(existing.getAccountState());
				if (existing.getAccountType() != null && existing.getAccountType() != AccountType.UNKNOWN_ACCOUNT) {
					mappedAccount.setAccountType(existing.getAccountType());
				}
				assignedIds.add(existingId);
			}
		}
	}

	public static boolean representsSameProviderAccount(BankAccount first, BankAccount second) {
		return BankAccountIdentity.matches(first, second);
	}

	private List<PortfolioReferenceRequest> queuePortfolioReferenceRequests(HBCIHandler handler,
			Konto[] providerAccounts, List<BankAccount> mappedAccounts) {
		List<PortfolioReferenceRequest> requests = new ArrayList<>();
		if (providerAccounts == null) {
			return requests;
		}
		int accountCount = Math.min(providerAccounts.length, mappedAccounts.size());
		for (int index = 0; index < accountCount; index++) {
			Konto providerAccount = providerAccounts[index];
			BankAccount mappedAccount = mappedAccounts.get(index);
			if (mappedAccount.getAccountType() != AccountType.DEPOT
					|| mappedAccount.getAllowedBusinessCases().stream()
							.noneMatch(businessCase -> ACCOUNT_INFO_BUSINESS_CASE.equalsIgnoreCase(businessCase.getCaseValue()))) {
				continue;
			}
			try {
				HBCIJob<GVRAccInfo> job = newHbciJob(handler, ACCOUNT_INFO_JOB);
				job.setParam("my", providerAccount);
				job.addToQueue();
				requests.add(new PortfolioReferenceRequest(mappedAccount, job));
			} catch (RuntimeException exception) {
				log.warn("Could not queue FinTS account information for a portfolio.", exception);
			}
		}
		return requests;
	}

	private static void applyPortfolioReferences(List<PortfolioReferenceRequest> requests) {
		for (PortfolioReferenceRequest request : requests) {
			GVRAccInfo result = request.job().getJobResult();
			if (result == null || !result.isOK()) {
				continue;
			}
			for (AccInfo accountInfo : result.getEntries()) {
				String referenceKey = HbciMapper.accountReferenceKey(accountInfo.refAccount);
				if (referenceKey != null) {
					request.portfolioAccount().setProviderReferenceAccountKey(referenceKey);
					break;
				}
			}
		}
	}

	private static void classifyReferencedSettlementAccounts(List<BankAccount> mappedAccounts,
			List<PortfolioReferenceRequest> requests) {
		Set<String> referenceKeys = requests.stream()
				.map(request -> request.portfolioAccount().getProviderReferenceAccountKey())
				.filter(key -> key != null)
				.collect(Collectors.toSet());
		for (BankAccount mappedAccount : mappedAccounts) {
			if (mappedAccount.getAccountType() == AccountType.UNKNOWN_ACCOUNT
					&& referenceKeys.contains(HbciMapper.accountReferenceKey(mappedAccount))) {
				mappedAccount.setAccountType(AccountType.DEPOT_ACCOUNT);
			}
		}
	}

	private void applyPassportData(BankAccess bankAccess, HBCIPassport passport, List<BankAccount> bankAccountList) {
		BankAccessFints fints = bankAccess.getFints();
		fints.setCountry(firstNonBlank(passport.getCountry(), fints.getCountry()));
		fints.setBlz(firstNonBlank(passport.getBLZ(), fints.getBlz()));
		bankAccess.setBankName(firstNonBlank(passport.getInstName(), bankAccess.getBankName()));
		fints.setHbciURL(firstNonBlank(passport.getHost(), fints.getHbciURL()));
		if (passport.getPort() != null) {
			fints.setPort(passport.getPort());
		}
		fints.setUserId(firstNonBlank(passport.getUserId(), fints.getUserId()));
		fints.setCustomerId(firstNonBlank(passport.getCustomerId(), firstNonBlank(fints.getCustomerId(), fints.getUserId())));
		fints.setHbciVersion(firstNonBlank(passport.getHBCIVersion(), fints.getHbciVersion()));
		fints.setBpdVersion(firstNonBlank(passport.getBPDVersion(), fints.getBpdVersion()));
		fints.setUpdVersion(firstNonBlank(passport.getUPDVersion(), fints.getUpdVersion()));
		HbciEncodingFilterType filterType = HbciEncodingFilterType.forString(passport.getFilterType());
		if (filterType != null) {
			fints.setFilterType(filterType);
		}
		fints.setBpd(passport.getBPD());
		fints.setUpd(passport.getUPD());
		bankAccess.setAccounts(bankAccountList);
		bankAccess.setActive(true);
		bankAccess.setUpdatedAt(LocalDate.now(ZoneId.systemDefault()));
	}

	private void syncBankAccessIdByBlz(BankAccess bankAccess) {
		if (bankAccess == null || bankAccess.getId() > 0 || bankAccess.getFints().getBlz() == null) {
			return;
		}
		BankAccess bankAccessDb = dbController.getBankAccessByBlz(bankAccess.getFints().getBlz());
		if (bankAccessDb != null) {
			bankAccess.setId(bankAccessDb.getId());
		}
	}

	private void copyBankAccessData(BankAccess source, BankAccess target) {
		if (source == target || source == null || target == null) {
			return;
		}
		target.setId(source.getId());
		if (source.getAccounts() != null) {
			target.setReturnedAccounts(source.getAccounts());
		}
		target.setAccessType(source.getAccessType());
		target.setBankName(source.getBankName());
		target.setActive(source.isActive());
		target.setFints(source.getFints());
		target.setPaypal(source.getPaypal());
		target.setEnablebanking(source.getEnablebanking());
		target.setAccounts(source.getAccounts());
		target.setUpdatedAt(source.getUpdatedAt());
	}

	public boolean deleteBankAccessFromDB(BankAccess bankAccess) {
		boolean result = true;

		if (bankAccess == null) {
			log.warn("Abort deleteBankAccessFromDB execution. bankAccess is null!");
			return false;
		}

		log.info("Deleting bank access id {} and converting linked accounts to manual accounts.", bankAccess.getId());

		for (BankAccount account : getAccounts(bankAccess)) {
			account.setSource(Source.MANUELL);
		}

		List<BankAccount> accounts = getAccounts(bankAccess);
		if (!accounts.isEmpty()) {
			result &= dbController.executeSimpleUpdate(accounts, StatementsConfig.StatementType.UPDATE_ACCOUNT_SOURCE, BankAccount.class) >= 0;
		}
		result &= dbController.executeInTransaction(() -> {
			if (!dbController.delete(bankAccess, StatementsConfig.StatementType.DELETE_BANKACCESS_BY_ID)) {
				return false;
			}
			TanFallbackSettings.remove(bankAccess);
			return true;
		});
		log.info("Deleted bank access id {}, success={}", bankAccess.getId(), result);

		return result;
	}

	public boolean saveBankAccessAccountsToDB(BankAccess bankAccess) {

		boolean result = true;
		if (bankAccess.getId() <= 0 || bankAccess.getAccessType() == BankAccessType.HBCI) {
			BankAccess savedBankAccess = dbController.insertOrUpdate(bankAccess);
			if (savedBankAccess == null || savedBankAccess.getId() <= 0) {
				return false;
			}
			bankAccess.setId(savedBankAccess.getId());
			if (bankAccess.getAccessType() == BankAccessType.HBCI) {
				dbController.insertOrUpdatePD(bankAccess);
			}
		}
		log.info("Saving {} accounts for bank access id {}.", bankAccess.getAccounts() != null ? bankAccess.getAccounts().size() : 0, bankAccess.getId());

		for (BankAccount bankAccount : bankAccess.getAccounts()) {
			bankAccount.setBankAccessId(bankAccess.getId());
			bankAccount.setOfflineAccount(false);
			if (bankAccount.getAccountState() == null) {
				bankAccount.setAccountState(AccountState.ACTIVE);
			}
			result &= dbController.insertOrUpdate(bankAccount) != null;
			result &= dbController.insertBusinessCases(bankAccount);
			if (bankAccount.getLimit() != null && bankAccount.getId() > 0) {
				dbController.recordBankAccountLimit(bankAccount.getId(), bankAccount.getLimit());
			}
		}

		if (result && bankAccess.getAccessType() == BankAccessType.HBCI) {
			TanFallbackSettings.save(bankAccess);
		}
		log.info("Saved accounts for bank access id {}, success={}", bankAccess.getId(), result);
		return result;
	}

	private record PortfolioReferenceRequest(BankAccount portfolioAccount, HBCIJob<GVRAccInfo> job) {
	}

	private record RetrievedAccounts(List<Konto> providerAccounts, List<BankAccount> accounts) {
		private RetrievedAccounts(Konto[] providerAccounts, List<BankAccount> accounts) {
			this(Arrays.asList(providerAccounts), accounts);
		}
	}

	public List<BankAccount> getLinkablePaypalAccounts() {
		return paypalAccountService.getLinkableAccounts();
	}

	public void linkPaypalAccount(BankAccess bankAccess, BankAccount bankAccount) {
		paypalAccountService.linkAccount(bankAccess, bankAccount);
	}

	private List<BankAccount> getAccounts(BankAccess bankAccess) {
		return bankAccess.getAccounts() != null ? bankAccess.getAccounts() : List.of();
	}

}
