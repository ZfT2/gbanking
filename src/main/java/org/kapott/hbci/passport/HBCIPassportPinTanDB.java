package org.kapott.hbci.passport;

import static de.zft2.gbanking.util.TextValues.firstNonBlank;
import static de.zft2.gbanking.util.TextValues.trimToNull;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;

import org.kapott.hbci.callback.HBCICallback;
import org.kapott.hbci.comm.Comm;
import org.kapott.hbci.dialog.DialogContext;
import org.kapott.hbci.dialog.DialogEvent;
import org.kapott.hbci.dialog.KnownDialogTemplate;
import org.kapott.hbci.exceptions.HBCI_Exception;
import org.kapott.hbci.manager.HBCIUtils;
import org.kapott.hbci.manager.HBCIUtilsInternal;
import org.kapott.hbci.status.HBCIMsgStatus;
import org.kapott.hbci.tools.ParameterFinder;

import de.zft2.gbanking.BaseMessagesDb;
import de.zft2.gbanking.db.DBController;
import de.zft2.gbanking.db.dao.BankAccess;
import de.zft2.gbanking.db.dao.BankAccessFints;
import de.zft2.gbanking.db.dao.Bpd;
import de.zft2.gbanking.db.dao.ParameterDataBankAccess;
import de.zft2.gbanking.db.dao.Upd;
import de.zft2.gbanking.db.dao.enu.HbciEncodingFilterType;
import de.zft2.gbanking.db.dao.enu.TanProcedure;
import de.zft2.gbanking.hbci.ChipTanUsbSupport;
import de.zft2.gbanking.hbci.CancellablePinTanComm;
import de.zft2.gbanking.hbci.GBankingHBCICallback;
import de.zft2.gbanking.hbci.TanFallbackSettings;
import de.zft2.gbanking.hbci.TanProcedureSupport;
import de.zft2.gbanking.hbci.TanProcedureSupport.SupportedTanProcedure;

/**
 * Implementation of PIN/TAN-Passport, which is persisting the data in database.
 */
public class HBCIPassportPinTanDB extends HBCIPassportPinTan implements BaseMessagesDb {

	private static final String DEFER_PERSISTENCE = "gbanking.deferPersistence";
	private static final String SYNC_RESPONSE = "gbanking.syncResponse.";
	private boolean readerFallback;
	private boolean readerChecked;
	private BankAccess sessionAccess;
	private TanProcedure fallbackPreference;
	private SupportedTanProcedure effectiveProcedure;
	private transient GBankingHBCICallback guiCallback;
	/**
	 * 
	 */
	private static final long serialVersionUID = 2055223807813566709L;

	/**
	 * ct.
	 * 
	 * @param init Generische Init-Daten.
	 */
	public HBCIPassportPinTanDB(Object init) {
		super(init);

		if (init instanceof String initString)
			setBLZ(initString);
	}

	public void setGuiCallback(GBankingHBCICallback guiCallback) {
		this.guiCallback = guiCallback;
	}

	@Override
	public Comm getCommInstance() {
		return guiCallback != null ? new CancellablePinTanComm(this, guiCallback.getCancellation()) : super.getCommInstance();
	}

	/**
	 * Creates Database entry if needed.
	 */
	@Override
	protected void create() {

		String blz = (String) this.getClientData("init");
		this.setBLZ(blz);
		if (blz == null) {
			throw new NullPointerException("client.passport.PinTan.db entry BLZ must not be null");
		}
		BankAccess bankAccess = getDBController().getBankAccessByBlz(blz);
		if (bankAccess != null) {
			return;
		}

		HBCIUtils.log("have to create new passport db entry", HBCIUtils.LOG_WARN);
		askForMissingData(true, true, true, true, true, true, true);
		saveChanges();
	}

	/**
	 * Read passport data from database.
	 */
	@Override
	protected void read() {
		DBController dbController = getDBController();
		BankAccess bankAccess;
		if (getClientData("init") instanceof BankAccess suppliedAccess) {
			bankAccess = suppliedAccess;
			setClientData(DEFER_PERSISTENCE, bankAccess.getId() == 0);
		} else {
			create();
			bankAccess = dbController.getBankAccessByBlz(getBLZ());
		}
		BankAccessFints fints = bankAccess.getFints();
		sessionAccess = bankAccess;

		this.setCountry(fints.getCountry());
		this.setBLZ(fints.getBlz());
		String url = fints.getHbciURL();
		this.setHost(url != null && url.regionMatches(true, 0, "https://", 0, 8) ? url : "https://" + url);
		this.setPort(fints.getPort());
		
		String userId = trimToNull(fints.getUserId());
		this.setUserId(userId);
		this.setCustomerId(firstNonBlank(fints.getCustomerId(), userId));
		this.setSysId(firstNonBlank(fints.getSysId(), "0"));
		this.setHBCIVersion(trimToNull(fints.getHbciVersion()));

		Properties bpd = fints.getBpd() != null ? fints.getBpd()
				: toProperties(dbController.getAllByParent(Bpd.class, bankAccess.getId()));
		Properties upd = fints.getUpd() != null ? fints.getUpd()
				: toProperties(dbController.getAllByParent(Upd.class, bankAccess.getId()));
		if (bpd.isEmpty() && trimToNull(fints.getBpdVersion()) != null) {
			bpd.setProperty("BPA.version", fints.getBpdVersion());
		}
		if (upd.isEmpty() && trimToNull(fints.getUpdVersion()) != null) {
			upd.setProperty("UPA.version", fints.getUpdVersion());
		}
		fints.setBpd(bpd);
		fints.setUpd(upd);
		this.setBPD(bpd);
		this.setUPD(upd);

		HbciEncodingFilterType filterType = fints.getFilterType();
		this.setFilterType(filterType != null ? filterType.getDescription() : HbciEncodingFilterType.BASE64.getDescription());
		this.setAllowedTwostepMechanisms(nonBlankList(fints.getAllowedTwostepMechanisms()));
		TanFallbackSettings.load(bankAccess);
		fallbackPreference = fints.getFallbackTanProcedure();
		checkReaderAvailability(fints.getTanProcedure());
		this.setCurrentTANMethod(readerFallback ? null : toTanMethod(bankAccess));
	}

	private void checkReaderAvailability(TanProcedure procedure) {
		if (!readerChecked && procedure != null && procedure.requiresConfiguredCardReader()) {
			readerChecked = true;
			readerFallback = !ChipTanUsbSupport.isConfiguredReaderAvailable();
		}
	}

	public boolean isUsingReaderFallback() {
		return readerFallback;
	}

	@Override
	public String getCurrentTANMethod(boolean recheck) {
		if (!readerFallback) {
			String code = super.getCurrentTANMethod(recheck);
			// hbci4j can return a bootstrap method without updating its cached selection.
			setCurrentTANMethod(code);
			checkSelectedReader(code);
			if (!readerFallback) {
				return code;
			}
		}
		// Keep hbci4j's neutral bootstrap until the bank supplies its mechanisms and user authorization.
		if (getTwostepMechanisms().isEmpty() || (getAllowedTwostepMechanisms().isEmpty()
				&& ParameterFinder.findAll(getBPD(), ParameterFinder.Query.BPD_PINTAN_CAN1STEP).containsValue("J"))) {
			return "999";
		}
		List<SupportedTanProcedure> choices = readerlessProcedures();
		SupportedTanProcedure selected = choices.stream().filter(choice -> choice.equals(effectiveProcedure)).findFirst()
				.orElseGet(() -> choices.stream().filter(choice -> choice.procedure() == fallbackPreference).findFirst().orElse(null));
		if (selected == null) {
			selected = selectReaderlessProcedure(choices);
		}
		setCurrentTANMethod(selected.code());
		if (!selected.equals(effectiveProcedure) && guiCallback != null) {
			guiCallback.reportTanFallback(selected.procedure());
		}
		effectiveProcedure = selected;
		return selected.code();
	}

	private void checkSelectedReader(String code) {
		if (!readerChecked && sessionAccess != null && getTwostepMechanisms().containsKey(code)) {
			TanProcedure procedure = TanProcedureSupport.resolveProcedureForCode(code,
					getTwostepMechanisms().get(code).getProperty("name"), sessionAccess).orElse(null);
			checkReaderAvailability(procedure);
			if (readerFallback) {
				sessionAccess.getFints().setTanProcedure(procedure);
			}
		}
	}

	private SupportedTanProcedure selectReaderlessProcedure(List<SupportedTanProcedure> choices) {
		if (choices.isEmpty()) {
			throw new HBCI_Exception(getText("ERROR_HBCI_TAN_FALLBACK_UNAVAILABLE"));
		}
		if (choices.stream().map(choice -> choice.code()).distinct().count() == 1) {
			return choices.get(0);
		}
		String options = choices.stream().map(choice -> choice.code() + ":" + choice.description()).distinct()
				.collect(Collectors.joining("|"));
		StringBuffer selection = new StringBuffer(options);
		HBCIUtilsInternal.getCallback().callback(this, HBCICallback.NEED_PT_SECMECH,
				getText("UI_DIALOG_HBCI_TAN_FALLBACK_SELECT"), HBCICallback.TYPE_TEXT, selection);
		return choices.stream().filter(choice -> choice.code().contentEquals(selection)).findFirst()
				.orElseThrow(() -> new HBCI_Exception("No readerless TAN procedure selected"));
	}

	private List<SupportedTanProcedure> readerlessProcedures() {
		List<SupportedTanProcedure> choices = new ArrayList<>();
		getTwostepMechanisms().forEach((code, properties) -> {
			if (getAllowedTwostepMechanisms().isEmpty() || getAllowedTwostepMechanisms().contains(code)) {
				String description = properties.getProperty("name", code);
				for (TanProcedure procedure : TanProcedure.forCodeAndDescription(Integer.parseInt(code), description)) {
					if (TanFallbackSettings.isReaderless(procedure)) {
						choices.add(new SupportedTanProcedure(procedure, code, description));
					}
				}
			}
		});
		choices.sort(Comparator.comparing(choice -> choice.code()));
		return choices;
	}

	@Override
	public void onDialogEvent(DialogEvent event, DialogContext context) {
		HBCIMsgStatus status = context.getMsgStatus();
		if (event == DialogEvent.MSG_SENT && !context.isAnonymous() && context.getDialogInit() != null
				&& status != null && status.isOK() && !status.segStatus.hasErrors()) {
			prepareSynchronizationResponse(context, status.getData());
		}
		super.onDialogEvent(event, context);
	}

	private void prepareSynchronizationResponse(DialogContext context, Properties data) {
		KnownDialogTemplate template = context.getDialogInit().getTemplate();
		if (template != KnownDialogTemplate.SYNC && template != KnownDialogTemplate.INIT_SCA) {
			return;
		}
		for (String prefix : List.of("BPD", "UPD", "SyncRes")) {
			Properties parameters = ParameterFinder.find(data, prefix);
			String key = SYNC_RESPONSE + prefix;
			if (template == KnownDialogTemplate.SYNC) {
				// hbci4j installs BPD after synchronization, but an SCA repeat already needs them for signing.
				if ("BPD".equals(prefix) && !parameters.isEmpty()) {
					setBPD(parameters);
				}
				context.getMeta().put(key, parameters);
			} else if (parameters.isEmpty() && context.getMeta().get(key) instanceof Properties previous) {
				// Keep synchronization results across SCA without restoring old return codes or challenges.
				for (String name : previous.stringPropertyNames()) {
					data.setProperty(prefix + "." + name, previous.getProperty(name));
				}
			}
		}
	}

	private Properties toProperties(List<? extends ParameterDataBankAccess> parameterDataList) {
		Properties properties = new Properties();
		if (parameterDataList == null || parameterDataList.isEmpty()) {
			return properties;
		}

		for (ParameterDataBankAccess parameterData : parameterDataList) {
			if (parameterData.getPdKey() != null && parameterData.getPdValue() != null && !parameterData.getPdValue().isBlank()) {
				properties.setProperty(parameterData.getPdKey(), parameterData.getPdValue());
			}
		}
		return properties;
	}

	private List<String> nonBlankList(List<String> values) {
		List<String> result = new ArrayList<>();
		if (values == null) {
			return result;
		}

		for (String value : values) {
			if (value != null && !value.isBlank()) {
				result.add(value.trim());
			}
		}
		return result;
	}

	private String toTanMethod(BankAccess bankAccess) {
		return TanProcedureSupport.resolveTanMethodCode(bankAccess).orElse(null);
	}

	/**
	 * @see org.kapott.hbci.passport.HBCIPassport#saveChanges()
	 */
	@Override
	public void saveChanges() {
		try {

			DBController dbController = getDBController();
			BankAccess bankAccess = getClientData("init") instanceof BankAccess suppliedAccess ? suppliedAccess
					: dbController.getBankAccessByBlz(this.getBLZ());
			if (bankAccess == null) {
				bankAccess = new BankAccess();
			}
			BankAccessFints fints = bankAccess.getFints();

			fints.setCountry(this.getCountry());
			fints.setBlz(this.getBLZ());
			bankAccess.setBankName(firstNonBlank(this.getInstName(), firstNonBlank(bankAccess.getBankName(), "unbekannt")));
			
			fints.setHbciURL(this.getHost());
			fints.setPort(this.getPort());
			
			String userId = firstNonBlank(this.getUserId(), fints.getUserId());
			fints.setUserId(userId);
			fints.setCustomerId(firstNonBlank(this.getCustomerId(), userId));
			fints.setSysId(firstNonBlank(this.getSysId(), "0"));
			
			fints.setBpdVersion(this.getBPDVersion());
			fints.setUpdVersion(this.getUPDVersion());
			fints.setBpd(sanitizeProperties(this.getBPD()));
			fints.setUpd(sanitizeProperties(this.getUPD()));

			fints.setHbciVersion(trimToNull(this.getHBCIVersion()));
			fints.setFilterType(HbciEncodingFilterType.forString(this.getFilterType()));

			bankAccess.setActive(true);
			bankAccess.setUpdatedAt(LocalDate.now(ZoneId.systemDefault()));

			setTANProcedure(bankAccess);

			// Setup passports stay in memory until the account review is confirmed.
			if (!Boolean.TRUE.equals(getClientData(DEFER_PERSISTENCE))) {
				dbController.insertOrUpdate(bankAccess);
				dbController.insertOrUpdatePD(bankAccess);
			}

		} catch (HBCI_Exception he) {
			throw he;
		} catch (Exception e) {
			throw new HBCI_Exception(HBCIUtilsInternal.getLocMsg("EXCMSG_PASSPORT_WRITEERR"), e);
		}
	}

	private void setTANProcedure(BankAccess bankAccess) {
		
		final List<String> l = nonBlankList(getAllowedTwostepMechanisms());
		HBCIUtils.log("saving two step mechs: " + l, HBCIUtils.LOG_DEBUG);
		bankAccess.getFints().setAllowedTwostepMechanisms(l);
		if (readerFallback) {
			return;
		}

		try {
			final String s = this.getCurrentTANMethod(false);
			HBCIUtils.log("saving current tan method: " + s, HBCIUtils.LOG_DEBUG);
			TanProcedure tanProcedure = TanProcedureSupport.resolveProcedureForCode(s, bankAccess).orElse(null);
			if (tanProcedure != null) {
				bankAccess.getFints().setTanProcedure(tanProcedure);
			}
		} catch (Exception e) {
			// Nur zur Sicherheit. In der obigen Funktion werden u.U. eine Menge Sachen
			// losgetreten.
			// Wenn da irgendwas schief laeuft, soll deswegen nicht gleich das Speichern der
			// Config
			// scheitern. Im Zweifel speichern wir dann halt das ausgewaehlte Verfahren
			// erstmal nicht
			// und der User muss es beim naechsten Mal neu waehlen
			HBCIUtils.log("could not determine current tan methode, skipping: " + e.getMessage(), HBCIUtils.LOG_DEBUG);
			HBCIUtils.log(e, HBCIUtils.LOG_DEBUG2);
		}
	}

	private Properties sanitizeProperties(Properties properties) {
		Properties sanitizedProperties = new Properties();
		if (properties == null || properties.isEmpty()) {
			return sanitizedProperties;
		}

		for (String propertyName : properties.stringPropertyNames()) {
			String value = properties.getProperty(propertyName);
			if (value != null && !value.isBlank()) {
				sanitizedProperties.setProperty(propertyName, value);
			}
		}
		return sanitizedProperties.isEmpty() ? null : sanitizedProperties;
	}

	/**
	 * @see java.lang.Object#toString()
	 */
	@Override
	public String toString() {
		return this.getFileName();
	}

}
