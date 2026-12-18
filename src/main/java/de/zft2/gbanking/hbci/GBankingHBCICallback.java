package de.zft2.gbanking.hbci;

import static de.zft2.gbanking.util.TextValues.appendParagraph;
import static de.zft2.gbanking.util.TextValues.firstNonBlankOrEmpty;
import static de.zft2.gbanking.util.TextValues.trimToBlank;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.kapott.hbci.GV.HBCIJob;
import org.kapott.hbci.GV_Result.GVRVoP;
import org.kapott.hbci.GV_Result.GVRVoP.VoPResult;
import org.kapott.hbci.GV_Result.GVRVoP.VoPResultItem;
import org.kapott.hbci.GV_Result.GVRVoP.VoPStatus;
import org.kapott.hbci.callback.AbstractHBCICallback;
import org.kapott.hbci.exceptions.HBCI_Exception;
import org.kapott.hbci.manager.HBCIUtils;
import org.kapott.hbci.manager.MatrixCode;
import org.kapott.hbci.manager.QRCode;
import org.kapott.hbci.passport.AbstractHBCIPassport;
import org.kapott.hbci.passport.HBCIPassport;
import org.kapott.hbci.passport.HBCIPassportInternal;
import org.kapott.hbci.passport.HBCIPassportPinTanDB;

import de.zft2.gbanking.BaseMessages;
import de.zft2.gbanking.concurrent.CancellationSupport;
import de.zft2.gbanking.db.dao.BankAccess;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.MoneyTransfer;
import de.zft2.gbanking.db.dao.Recipient;
import de.zft2.gbanking.db.dao.enu.OrderType;
import de.zft2.gbanking.db.dao.enu.TanProcedure;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.gui.dialog.hbci.HbciCallbackMessageDialog;
import de.zft2.gbanking.gui.dialog.hbci.HbciCallbackMessageDialog.RecipientCheckDecision;
import de.zft2.gbanking.gui.dialog.hbci.HbciCallbackMessageDialog.RecipientCheckRequest;
import de.zft2.gbanking.gui.dialog.hbci.HbciCallbackMessageDialog.TanChallenge;
import de.zft2.gbanking.logging.HbciLogMessageSanitizer;
import de.zft2.gbanking.logging.LoggingSettings;
import de.zft2.gbanking.util.TextValues;

public class GBankingHBCICallback extends AbstractHBCICallback implements BaseMessages {

	private static final Logger log = LogManager.getLogger(GBankingHBCICallback.class);

	private static final String UI_BUTTON_OK = "UI_BUTTON_OK";
	private static final String UI_BUTTON_CANCEL = "UI_BUTTON_CANCEL";
	private static final String UI_BUTTON_CONTINUE = "UI_BUTTON_CONTINUE";

	private static final int ESTIMATED_STATUS_MESSAGE_COUNT = 20;
	private static final ThreadLocal<Map<Integer, String>> SECURITY_MECHANISM_SELECTIONS = new ThreadLocal<>();

	private final BankAccess bankAccess;
	private final HbciCallbackMessageDialog statusDialog;
	private final HbciCancellation cancellation = new HbciCancellation();
	private final HbciStatusDescriptionProvider statusDescriptionProvider = new HbciStatusDescriptionProvider();
	private final List<String> institutionMessages = new ArrayList<>();

	private int receivedMessageCount;
	private String lastMessageBlock;
	private String lastDetailsBlock;
	private String lastErrorDescription;
	private boolean successful = true;
	private String pendingRecipientCheckMessage;
	private String pendingRecipientCheckDetails;
	private String confirmedRecipientName;
	private boolean vopRequired;
	private boolean submissionAbortedByUser;
	private VoPStatus vopStatus;
	private volatile MoneyTransfer currentMoneyTransfer;
	private TanProcedure fallbackTanProcedure;

	public GBankingHBCICallback(BankAccess bankAccess) {
		this.bankAccess = bankAccess;
		this.statusDialog = new HbciCallbackMessageDialog(DialogWindowSupport.findBestOwnerWindow().orElse(null));
		statusDialog.setCancellationHandler(() -> cancellation.cancel(), () -> currentMoneyTransfer != null);
	}

	public HbciCancellation getCancellation() {
		return cancellation;
	}

	public boolean isCancellationRequested() {
		return cancellation.isRequested();
	}

	public void throwIfCancellationRequested() {
		CancellationSupport.throwIfCancellationRequested();
		cancellation.throwIfRequested();
	}

	public void finishCancellablePhase() {
		cancellation.complete();
		statusDialog.disableCancellation();
	}

	public void handleCancellation() {
		successful = false;
		lastErrorDescription = getText("UI_DIALOG_HBCI_CANCELLED");
		statusDialog.appendMessages(lastErrorDescription);
	}

	public void acceptBankResult() {
		cancellation.acceptBankResult();
		statusDialog.disableCancellation();
	}

	public void awaitStatusDelay(int seconds) throws InterruptedException {
		cancellation.awaitDelay(seconds);
	}

	@Override
	public void log(String msg, int level, java.util.Date date, StackTraceElement trace) {
		LogManager.getLogger(LoggingSettings.HBCI4JAVA_LOGGER_NAME).log(toLog4jLevel(level),
				"[hbci4java] {}", () -> HbciLogMessageSanitizer.sanitize(msg));
	}

	@Override
	public void callback(HBCIPassport passport, int reason, String msg, int datatype, StringBuffer retData) {
		if (reason != CLOSE_CONNECTION) {
			throwIfCancellationRequested();
		}
		log.info("HBCI callback reason={}, datatype={}", reason, datatype);
		StringBuilder retDataBuilder = new StringBuilder(retData.toString());

		switch (reason) {
		case NEED_PASSPHRASE_LOAD, NEED_PASSPHRASE_SAVE, NEED_PT_PIN -> retDataBuilder.replace(0, retDataBuilder.length(), readPin());
		case NEED_BLZ -> retDataBuilder.replace(0, retDataBuilder.length(), bankAccess.getFints().getBlz());
		case NEED_USERID -> retDataBuilder.replace(0, retDataBuilder.length(), trimToBlank(bankAccess.getFints().getUserId()));
		case NEED_CUSTOMERID -> retDataBuilder.replace(0, retDataBuilder.length(),
				firstNonBlankOrEmpty(bankAccess.getFints().getCustomerId(), bankAccess.getFints().getUserId()));
		case HAVE_VOP_RESULT -> handleVoPResult(passport, msg, retDataBuilder);
		case NEED_PT_PHOTOTAN, NEED_PT_QRTAN, NEED_PT_TAN -> {
			confirmRecipientCheckIfNeeded(true);
			retDataBuilder.replace(0, retDataBuilder.length(), requestTan(reason, msg, retDataBuilder.toString()));
		}
		case NEED_PT_SECMECH -> {
			boolean readerFallback = passport instanceof HBCIPassportPinTanDB dbPassport && dbPassport.isUsingReaderFallback();
			String selectedSecurityMechanism = readerFallback
					? requestSelection(msg, retDataBuilder.toString(), "UI_DIALOG_HBCI_FEEDBACK_SELECT_SECMECH")
					: requestSecurityMechanism(msg, retDataBuilder.toString());
			if (selectedSecurityMechanism == null || selectedSecurityMechanism.isBlank()) {
				throw new HBCI_Exception("No TAN security mechanism selected");
			}
			retDataBuilder.replace(0, retDataBuilder.length(), selectedSecurityMechanism);
		}
		case NEED_PT_TANMEDIA -> {
			String selectedTanMedia = requestSelection(msg, retDataBuilder.toString(), "UI_DIALOG_HBCI_FEEDBACK_SELECT_TANMEDIA");
			if (selectedTanMedia != null) {
				retDataBuilder.replace(0, retDataBuilder.length(), selectedTanMedia);
			}
		}
		case NEED_PT_DECOUPLED, NEED_PT_DECOUPLED_RETRY -> {
			// The bank already holds the order here and the user may still release it in the banking app
			confirmRecipientCheckIfNeeded(false);
			boolean continueProcess = statusDialog.requestConfirmation(getText("UI_DIALOG_HBCI_FEEDBACK_DECOUPLED"), msg, getText(UI_BUTTON_OK),
					getText(UI_BUTTON_CANCEL));
			if (!continueProcess) {
				throw new HBCI_Exception("User aborted decoupled authorization");
			}
		}
		case HAVE_INST_MSG -> handleInstitutionMessage(msg);
		case HAVE_ERROR -> {
			if (log.isErrorEnabled()) {
				log.error(HbciLogMessageSanitizer.sanitize(msg));
			}
			updateErrorAction(statusDescriptionProvider.describeFailure(msg));
			appendFeedback(HbciStatusMessageExtractor.extractMessageLines(msg), msg);
			successful = false;
		}
		default -> {
			// not needed here
		}
		}
		if (reason != CLOSE_CONNECTION) {
			throwIfCancellationRequested();
		}
		retData.replace(0, retData.length(), retDataBuilder.toString());
	}

	@Override
	public void status(HBCIPassport passport, int statusTag, Object[] statusPayload) {
		if (cancellation.isRequested()) {
			return;
		}
		log.info("HBCI status: {}", statusTag);
		statusDialog.updateCurrentAction(statusDescriptionProvider.describeStatus(statusTag, statusPayload));
		appendFeedback(HbciStatusMessageExtractor.extractMessageLines(statusPayload), HbciStatusMessageExtractor.sanitizeForDetails(statusPayload));
	}

	private Level toLog4jLevel(int hbciLevel) {
		return switch (hbciLevel) {
		case HBCIUtils.LOG_ERR -> Level.ERROR;
		case HBCIUtils.LOG_WARN -> Level.WARN;
		case HBCIUtils.LOG_INFO -> Level.INFO;
		case HBCIUtils.LOG_DEBUG -> Level.DEBUG;
		case HBCIUtils.LOG_DEBUG2, HBCIUtils.LOG_INTERN -> Level.TRACE;
		default -> Level.DEBUG;
		};
	}

	public void startStatusDialog() {
		statusDialog.showDialog();
		statusDialog.updateCurrentAction(getText("UI_DIALOG_HBCI_STATUS_CONNECTING"));
		statusDialog.updateProgress(0d);
	}

	public void finishStatusDialog() {
		cancellation.finish();
		if (!successful && lastErrorDescription != null) {
			statusDialog.updateCurrentAction(lastErrorDescription);
		}
		statusDialog.markFinished(successful);
	}

	public void handleException(Exception exception) {
		if (exception == null) {
			return;
		}
		successful = false;
		updateErrorAction(statusDescriptionProvider.describeException(exception));
		appendFeedback(HbciStatusMessageExtractor.extractMessageLines(exception.getMessage()), buildExceptionDetails(exception));
	}

	public void handleFailure(String failureMessage) {
		if (failureMessage == null || failureMessage.isBlank()) {
			return;
		}
		successful = false;
		updateErrorAction(statusDescriptionProvider.describeFailure(failureMessage));
		appendFeedback(HbciStatusMessageExtractor.extractMessageLines(failureMessage), failureMessage);
	}

	public void handleRecoveredOperation(String message) {
		handleOperationOutcome(message, true);
	}

	public void handleUncertainOperation(String message) {
		handleOperationOutcome(message, false);
	}

	private void handleOperationOutcome(String message, boolean recovered) {
		if (message == null || message.isBlank()) {
			return;
		}
		successful = recovered;
		lastErrorDescription = recovered ? null : message;
		statusDialog.updateCurrentAction(message);
		appendFeedback(List.of(message), message);
	}
	public void registerJobDescription(HBCIJob<?> job, String description) {
		throwIfCancellationRequested();
		statusDescriptionProvider.registerJobDescription(job, description);
	}

	public List<String> drainInstitutionMessages() {
		List<String> messages = List.copyOf(institutionMessages);
		institutionMessages.clear();
		return messages;
	}

	public String getAccountDescription(BankAccount bankAccount) {
		return statusDescriptionProvider.getAccountDescription(bankAccount);
	}

	private void updateErrorAction(String errorDescription) {
		if (errorDescription == null || errorDescription.isBlank()) {
			return;
		}
		lastErrorDescription = errorDescription;
		statusDialog.updateCurrentAction(errorDescription);
	}

	private void handleInstitutionMessage(String message) {
		if (message != null && !message.isBlank() && !institutionMessages.contains(message.trim())) {
			institutionMessages.add(message.trim());
		}
		appendFeedback(HbciStatusMessageExtractor.extractMessageLines(message), message);
	}

	public String getConfirmedRecipientName() {
		return confirmedRecipientName;
	}

	public boolean isVopRequired() {
		return vopRequired;
	}

	/**
	 * Returns whether the user withheld the authorization of the order, so that the bank cannot have executed it.
	 */
	public boolean isSubmissionAbortedByUser() {
		return submissionAbortedByUser;
	}

	public VoPStatus getVopStatus() {
		return vopStatus;
	}

	public void setCurrentMoneyTransfer(MoneyTransfer currentMoneyTransfer) {
		this.currentMoneyTransfer = currentMoneyTransfer;
		confirmedRecipientName = null;
		vopRequired = false;
		vopStatus = null;
	}

	private void appendFeedback(List<String> messageLines, String details) {
		String messageBlock = String.join(System.lineSeparator(), messageLines);
		if (!messageBlock.isBlank() && !messageBlock.equals(lastMessageBlock)) {
			lastMessageBlock = messageBlock;
			receivedMessageCount += messageLines.size();
			statusDialog.appendMessages(messageBlock);
			statusDialog.updateProgress(calculateProgress());
			storeRecipientCheckIfNeeded(messageBlock, details);
		}
		if (details != null && !details.isBlank() && !details.equals(lastDetailsBlock)) {
			lastDetailsBlock = details;
			statusDialog.appendDetails(details);
			storeRecipientCheckIfNeeded(messageBlock, details);
		}
	}

	private double calculateProgress() {
		if (receivedMessageCount <= 0) {
			return 0d;
		}
		return Math.min(0.95d, (double) receivedMessageCount / ESTIMATED_STATUS_MESSAGE_COUNT);
	}

	private String buildExceptionDetails(Exception exception) {
		StringWriter stringWriter = new StringWriter();
		exception.printStackTrace(new PrintWriter(stringWriter));
		return stringWriter.toString().trim();
	}

	private String requestTan(int reason, String message, String details) {
		String chipTan = tryChipTanReader(details);
		if (chipTan != null && !chipTan.isBlank()) {
			return chipTan.trim();
		}

		TanChallenge challenge = createTanChallenge(reason, message, details);
		String prompt = challenge != null && challenge.message() != null && !challenge.message().isBlank() ? challenge.message() : message;
		String tan = challenge != null
				? statusDialog.requestSecretInput(prompt, details, challenge, getText(UI_BUTTON_OK), getText(UI_BUTTON_CANCEL))
				: statusDialog.requestSecretInput(prompt, details, getText(UI_BUTTON_OK), getText(UI_BUTTON_CANCEL));
		if (tan == null || tan.isBlank()) {
			throw abortSubmission("No TAN entered");
		}
		return tan.trim();
	}

	/**
	 * Marks the order as withheld by the user before its authorization reached the bank.
	 */
	private HBCI_Exception abortSubmission(String message) {
		submissionAbortedByUser = true;
		return new HBCI_Exception(message);
	}

	private TanChallenge createTanChallenge(int reason, String message, String payload) {
		if (payload == null || payload.isBlank()) {
			return null;
		}
		return switch (reason) {
		case NEED_PT_PHOTOTAN -> createPhotoTanChallenge(payload);
		case NEED_PT_QRTAN -> createQrTanChallenge(payload, message);
		case NEED_PT_TAN -> createFlickerTanChallenge(payload);
		default -> null;
		};
	}

	private TanChallenge createPhotoTanChallenge(String payload) {
		MatrixCode matrixCode = MatrixCode.tryParse(payload);
		if (matrixCode == null || matrixCode.getImage() == null || matrixCode.getImage().length == 0) {
			return null;
		}
		return TanChallenge.image(getText("UI_DIALOG_HBCI_TAN_PHOTO"), matrixCode.getImage(), null);
	}

	private TanChallenge createQrTanChallenge(String payload, String message) {
		QRCode qrCode = QRCode.tryParse(payload, message);
		if (qrCode == null || qrCode.getImage() == null || qrCode.getImage().length == 0) {
			return null;
		}
		return TanChallenge.image(getText("UI_DIALOG_HBCI_TAN_QR"), qrCode.getImage(), qrCode.getMessage());
	}

	private TanChallenge createFlickerTanChallenge(String payload) {
		if (!isFlickerTanProcedure() || !ChipTanUsbSupport.isChipTanPayload(payload)) {
			return null;
		}
		return TanChallenge.flicker(getText("UI_DIALOG_HBCI_TAN_FLICKER"), payload);
	}

	private boolean isFlickerTanProcedure() {
		TanProcedure procedure = fallbackTanProcedure;
		if (procedure == null && bankAccess != null) {
			procedure = bankAccess.getFints().getTanProcedure();
		}
		return procedure == TanProcedure.CHIP_TAN || procedure == TanProcedure.CHIP_TAN_OPTICAL;
	}

	private String readPin() {
		String pin = bankAccess.getPin() != null ? new String(bankAccess.getPin()).replace("\0", "") : null;
		if (pin == null || pin.isBlank()) {
			throw new HBCI_Exception("No PIN available");
		}
		return pin;
	}

	private String tryChipTanReader(String payload) {
		if (fallbackTanProcedure != null || !ChipTanUsbSupport.isEnabled() || !ChipTanUsbSupport.isChipTanPayload(payload)) {
			return null;
		}

		String readerName = ChipTanUsbSupport.getConfiguredReaderName();
		String resolvedReader = readerName.isBlank() ? getText("UI_DIALOG_HBCI_FEEDBACK_CHIPTAN_DEFAULT_READER") : readerName;
		appendFeedback(List.of(getText("UI_DIALOG_HBCI_FEEDBACK_CHIPTAN_WAIT", resolvedReader)), payload);
		try {
			String tan = ChipTanUsbSupport.requestTan(payload);
			if (tan == null || tan.isBlank()) {
				appendFeedback(List.of(getText("UI_DIALOG_HBCI_FEEDBACK_CHIPTAN_CANCELLED")), payload);
				return null;
			}
			appendFeedback(List.of(getText("UI_DIALOG_HBCI_FEEDBACK_CHIPTAN_SUCCESS")), null);
			return tan;
		} catch (Exception ex) {
			log.warn("chipTAN reader TAN acquisition failed, falling back to manual entry", ex);
			appendFeedback(List.of(getText("UI_DIALOG_HBCI_FEEDBACK_CHIPTAN_FALLBACK", ex.getMessage())), payload);
			return null;
		}
	}

	public void reportTanFallback(TanProcedure procedure) {
		fallbackTanProcedure = procedure;
		appendFeedback(List.of(getText("UI_DIALOG_HBCI_TAN_FALLBACK_ACTIVE", procedure)), null);
	}

	private String requestSelection(String message, String rawOptions, String emptyOptionsMessageKey) {
		List<HbciCallbackMessageDialog.DialogOption> options = parseOptions(rawOptions);
		if (options.isEmpty()) {
			if (rawOptions != null && !rawOptions.isBlank()) {
				return rawOptions;
			}
			appendFeedback(List.of(getText(emptyOptionsMessageKey)), rawOptions);
			return "Alle Geräte"; /** https://homebanking-hilfe.de/forum/topic.php?t=27003 **/
		}
		if (options.size() == 1) {
			return options.get(0).value();
		}
		return statusDialog.requestSelection(message, rawOptions, options, getText(UI_BUTTON_OK), getText(UI_BUTTON_CANCEL));
	}

	private String requestSecurityMechanism(String message, String rawOptions) {
		List<HbciCallbackMessageDialog.DialogOption> options = parseOptions(rawOptions);
		String cachedSelection = cachedSecurityMechanism(options);
		if (cachedSelection != null) {
			return cachedSelection;
		}
		options.forEach(option -> TanProcedureSupport.warnIfUnsupportedProcedure(option.value(), option.label()));

		String selection = requestSelection(message, rawOptions, "UI_DIALOG_HBCI_FEEDBACK_SELECT_SECMECH");
		options.stream().filter(option -> option.value().equals(selection)).findFirst().ifPresent(option -> {
			rememberSecurityMechanism(selection);
			TanProcedureSupport.resolveProcedureForCode(selection, option.label(), bankAccess).ifPresent(procedure -> {
				bankAccess.getFints().setTanProcedure(procedure);
				offerChipTanReaderActivation(procedure);
			});
		});
		return selection;
	}

	private void offerChipTanReaderActivation(TanProcedure procedure) {
		if (bankAccess.getId() > 0 || (procedure != TanProcedure.CHIP_TAN && procedure != TanProcedure.CHIP_TAN_OPTICAL
				&& procedure != TanProcedure.CHIP_TAN_USB) || ChipTanUsbSupport.isEnabled()) {
			return;
		}
		if (statusDialog.requestConfirmation(getText("UI_DIALOG_HBCI_CHIPTAN_DISABLED"),
				getText("UI_DIALOG_HBCI_CHIPTAN_ENABLE_PROMPT"), getText("UI_DIALOG_HBCI_CHIPTAN_ENABLE"),
				getText(UI_BUTTON_CONTINUE))) {
			ChipTanUsbSupport.enable();
		}
	}

	private String cachedSecurityMechanism(List<HbciCallbackMessageDialog.DialogOption> options) {
		Map<Integer, String> selections = SECURITY_MECHANISM_SELECTIONS.get();
		if (selections == null || bankAccess.getId() <= 0) {
			return null;
		}
		String selection = selections.get(bankAccess.getId());
		return selection != null && options.stream().anyMatch(option -> selection.equals(option.value()))
				? selection : null;
	}

	private void rememberSecurityMechanism(String selection) {
		Map<Integer, String> selections = SECURITY_MECHANISM_SELECTIONS.get();
		if (selections != null && bankAccess.getId() > 0) {
			selections.put(bankAccess.getId(), selection);
		}
	}

	public static SecurityMechanismSelectionScope openSecurityMechanismSelectionScope() {
		Map<Integer, String> previousSelections = SECURITY_MECHANISM_SELECTIONS.get();
		SECURITY_MECHANISM_SELECTIONS.set(previousSelections != null ? previousSelections : new HashMap<>());
		return new SecurityMechanismSelectionScope(previousSelections);
	}

	public static final class SecurityMechanismSelectionScope implements AutoCloseable {

		private final Map<Integer, String> previousSelections;
		private boolean closed;

		private SecurityMechanismSelectionScope(Map<Integer, String> previousSelections) {
			this.previousSelections = previousSelections;
		}

		@Override
		public void close() {
			if (closed) {
				return;
			}
			closed = true;
			if (previousSelections == null) {
				SECURITY_MECHANISM_SELECTIONS.remove();
			} else {
				SECURITY_MECHANISM_SELECTIONS.set(previousSelections);
			}
		}
	}

	private List<HbciCallbackMessageDialog.DialogOption> parseOptions(String rawOptions) {
		if (rawOptions == null || rawOptions.isBlank()) {
			return List.of();
		}

		return Arrays.stream(rawOptions.split("\\|")).map(String::trim).filter(option -> !option.isBlank()).map(option -> {
			int separator = option.indexOf(':');
			if (separator > 0) {
				String value = option.substring(0, separator).trim();
				String label = option.substring(separator + 1).trim();
				return new HbciCallbackMessageDialog.DialogOption(value, value + " - " + label);
			}
			return new HbciCallbackMessageDialog.DialogOption(option, option);
		}).toList();
	}

	private void storeRecipientCheckIfNeeded(String message, String details) {
		String combined = (message == null ? "" : message) + System.lineSeparator() + (details == null ? "" : details);
		String normalized = combined.toLowerCase(Locale.ROOT);
		if (normalized.contains("confirmation of payee") || normalized.contains("zahlungsempf") || normalized.contains("empfängerprüfung")
				|| normalized.contains("empfaengerpruefung") || normalized.contains("namensprüfung") || normalized.contains("namenspruefung")
				|| normalized.contains("iban-name")) {
			vopRequired = true;
			pendingRecipientCheckMessage = message;
			pendingRecipientCheckDetails = details;
		}
	}

	private void confirmRecipientCheckIfNeeded(boolean beforeTanEntry) {
		if (pendingRecipientCheckMessage == null && pendingRecipientCheckDetails == null) {
			return;
		}

		String feedbackDetails = String.join(System.lineSeparator(), pendingRecipientCheckMessage == null ? "" : pendingRecipientCheckMessage,
				pendingRecipientCheckDetails == null ? "" : pendingRecipientCheckDetails).trim();
		pendingRecipientCheckMessage = null;
		pendingRecipientCheckDetails = null;

		boolean continueTransfer = statusDialog.requestConfirmation(getText("UI_DIALOG_HBCI_FEEDBACK_RECIPIENT_CHECK"), feedbackDetails,
				getText(UI_BUTTON_CONTINUE), getText(UI_BUTTON_CANCEL));
		if (!continueTransfer) {
			String message = "User aborted after recipient check feedback";
			throw beforeTanEntry ? abortSubmission(message) : new HBCI_Exception(message);
		}
	}

	private void handleVoPResult(HBCIPassport passport, String message, StringBuilder retData) {
		confirmedRecipientName = null;
		vopRequired = true;
		VoPResult voPResult = extractVoPResult(passport);
		String details = formatVoPDetails(message, voPResult);
		if (voPResult == null) {
			answerRecipientCheck(retData, statusDialog.requestConfirmation(getText("UI_DIALOG_HBCI_FEEDBACK_RECIPIENT_CHECK"), details,
					getText(UI_BUTTON_CONTINUE), getText(UI_BUTTON_CANCEL)));
			return;
		}

		VoPStatus status = resolvePrimaryVoPStatus(voPResult);
		vopStatus = status;
		if (status == VoPStatus.MATCH) {
			pendingRecipientCheckMessage = null;
			pendingRecipientCheckDetails = null;
			answerRecipientCheck(retData, true);
			return;
		}

		RecipientCheckDecision decision = statusDialog.requestRecipientCheckDecision(createRecipientCheckRequest(voPResult, status, details),
				getText(requiresExplicitConfirmation(voPResult) ? "UI_BUTTON_VOP_APPROVE_PAYMENT" : UI_BUTTON_CONTINUE), getText(UI_BUTTON_CANCEL));
		boolean continueTransfer = decision != null && decision.continueTransfer();
		if (continueTransfer) {
			confirmedRecipientName = TextValues.trimToNull(decision.recipientName());
		}
		pendingRecipientCheckMessage = null;
		pendingRecipientCheckDetails = null;
		answerRecipientCheck(retData, continueTransfer);
	}

	/**
	 * Answers the verification of payee. hbci4j cancels the order itself if the user does not continue the transfer.
	 */
	private void answerRecipientCheck(StringBuilder retData, boolean continueTransfer) {
		submissionAbortedByUser |= !continueTransfer;
		retData.replace(0, retData.length(), Boolean.toString(continueTransfer));
	}

	private VoPResult extractVoPResult(HBCIPassport passport) {
		if (passport instanceof HBCIPassportInternal internalPassport) {
			Object data = internalPassport.getPersistentData(AbstractHBCIPassport.KEY_VOP_RESULT);
			if (data instanceof GVRVoP.VoPResult voPResult) {
				return voPResult;
			}
		}
		return null;
	}

	private String formatVoPDetails(String message, VoPResult voPResult) {
		StringBuilder builder = new StringBuilder();
		if (message != null && !message.isBlank()) {
			builder.append(message.trim());
		}
		if (voPResult == null) {
			return builder.toString();
		}

		appendParagraph(builder, voPResult.getText());
		for (VoPResultItem item : voPResult.getItems()) {
			if (item == null) {
				continue;
			}

			appendParagraph(builder, getVoPStatusText(item.getStatus()));
			appendParagraph(builder, formatVoPLabelValue(getText("UI_DIALOG_HBCI_VOP_ORIGINAL_NAME"), item.getOriginal()));
			appendParagraph(builder, formatVoPLabelValue(getText("UI_DIALOG_HBCI_VOP_BANK_NAME"), item.getName()));
			appendParagraph(builder, formatVoPLabelValue(getText("UI_TABLE_IBAN"), item.getIban()));
			appendParagraph(builder, formatVoPLabelValue(getText("UI_TABLE_AMOUNT"), formatAmount(item.getAmount(), getCurrentCurrency())));
			appendParagraph(builder, formatVoPLabelValue(getText("UI_TABLE_PURPOSE"), item.getUsage()));
			appendParagraph(builder, item.getText());
		}

		return builder.toString().trim();
	}

	private RecipientCheckRequest createRecipientCheckRequest(VoPResult voPResult, VoPStatus status, String details) {
		VoPResultItem item = resolvePrimaryVoPItem(voPResult);
		String originalName = firstNonBlankOrEmpty(item != null ? item.getOriginal() : null, getCurrentRecipientName());
		String bankName = trimToBlank(item != null ? item.getName() : null);
		boolean closeMatch = status == VoPStatus.CLOSE_MATCH;
		boolean noMatch = status == VoPStatus.NO_MATCH;
		List<HbciCallbackMessageDialog.DialogOption> nameOptions = closeMatch ? createRecipientNameOptions(originalName, bankName) : List.of();
		String initialRecipientName = firstNonBlankOrEmpty(originalName, bankName);

		return new RecipientCheckRequest(getVoPPrompt(status), details, getOrderTypeText(), getCurrentAmount(item),
				firstNonBlankOrEmpty(getCurrentRecipientName(), originalName),
				firstNonBlankOrEmpty(item != null ? item.getIban() : null, getCurrentRecipientIban()), getCurrentRecipientBic(), getCurrentRecipientBank(),
				firstNonBlankOrEmpty(getCurrentPurpose(), item != null ? item.getUsage() : null), getVoPStatusText(status), originalName, bankName,
				initialRecipientName, noMatch, nameOptions);
	}

	private boolean requiresExplicitConfirmation(VoPResult voPResult) {
		return voPResult.getItems().stream()
				.map(VoPResultItem::getStatus)
				.anyMatch(status -> status == VoPStatus.CLOSE_MATCH || status == VoPStatus.NO_MATCH);
	}

	private VoPStatus resolvePrimaryVoPStatus(VoPResult voPResult) {
		return voPResult.getItems().stream()
				.map(VoPResultItem::getStatus)
				.filter(status -> status == VoPStatus.NO_MATCH || status == VoPStatus.CLOSE_MATCH)
				.findFirst()
				.orElseGet(() -> voPResult.getItems().stream().map(VoPResultItem::getStatus).filter(Objects::nonNull).findFirst().orElse(null));
	}

	private VoPResultItem resolvePrimaryVoPItem(VoPResult voPResult) {
		return voPResult.getItems().stream()
				.filter(item -> item != null && (item.getStatus() == VoPStatus.NO_MATCH || item.getStatus() == VoPStatus.CLOSE_MATCH))
				.findFirst()
				.orElseGet(() -> voPResult.getItems().stream().filter(Objects::nonNull).findFirst().orElse(null));
	}

	private List<HbciCallbackMessageDialog.DialogOption> createRecipientNameOptions(String originalName, String bankName) {
		return java.util.stream.Stream.of(originalName, bankName)
				.map(TextValues::trimToNull)
				.filter(Objects::nonNull)
				.distinct()
				.map(name -> new HbciCallbackMessageDialog.DialogOption(name, name))
				.toList();
	}

	private String getVoPPrompt(VoPStatus status) {
		if (status == null) {
			return getText("UI_DIALOG_HBCI_VOP_REVIEW_OTHER");
		}
		return switch (status) {
		case CLOSE_MATCH -> getText("UI_DIALOG_HBCI_VOP_REVIEW_CLOSE_MATCH");
		case NO_MATCH -> getText("UI_DIALOG_HBCI_VOP_REVIEW_NO_MATCH");
		default -> getText("UI_DIALOG_HBCI_VOP_REVIEW_OTHER");
		};
	}

	private String getOrderTypeText() {
		OrderType orderType = currentMoneyTransfer != null ? currentMoneyTransfer.getOrderType() : null;
		if (orderType == null) {
			return "";
		}
		return switch (orderType) {
		case TRANSFER -> getText("UI_DIALOG_HBCI_VOP_ORDER_TRANSFER");
		case REALTIME_TRANSFER -> getText("UI_DIALOG_HBCI_VOP_ORDER_REALTIME_TRANSFER");
		case URGENT_TRANSFER -> getText("UI_DIALOG_HBCI_VOP_ORDER_URGENT_TRANSFER");
		case SCHEDULED_TRANSFER -> getText("UI_DIALOG_HBCI_VOP_ORDER_SCHEDULED_TRANSFER");
		case STANDING_ORDER -> getText("UI_DIALOG_HBCI_VOP_ORDER_STANDING_ORDER");
		case FOREIGN_TRANSFER -> getText("UI_DIALOG_HBCI_VOP_ORDER_FOREIGN_TRANSFER");
		};
	}

	private String getCurrentRecipientName() {
		Recipient recipient = currentMoneyTransfer != null ? currentMoneyTransfer.getRecipient() : null;
		return recipient != null ? recipient.getName() : null;
	}

	private String getCurrentRecipientIban() {
		Recipient recipient = currentMoneyTransfer != null ? currentMoneyTransfer.getRecipient() : null;
		return recipient != null ? recipient.getIban() : null;
	}

	private String getCurrentRecipientBic() {
		Recipient recipient = currentMoneyTransfer != null ? currentMoneyTransfer.getRecipient() : null;
		return recipient != null ? recipient.getBic() : null;
	}

	private String getCurrentRecipientBank() {
		Recipient recipient = currentMoneyTransfer != null ? currentMoneyTransfer.getRecipient() : null;
		return recipient != null ? recipient.getBank() : null;
	}

	private String getCurrentPurpose() {
		return currentMoneyTransfer != null ? currentMoneyTransfer.getPurpose() : null;
	}

	private String getCurrentAmount(VoPResultItem item) {
		if (currentMoneyTransfer != null && currentMoneyTransfer.getAmount() != null) {
			return formatAmount(currentMoneyTransfer.getAmount(), getCurrentCurrency());
		}
		return item != null ? formatAmount(item.getAmount(), getCurrentCurrency()) : "";
	}

	private String getCurrentCurrency() {
		return currentMoneyTransfer != null ? firstNonBlankOrEmpty(currentMoneyTransfer.getCurrency(), "EUR") : "EUR";
	}

	private String formatAmount(BigDecimal amount, String currency) {
		if (amount == null) {
			return null;
		}
		String formattedAmount = String.format(Locale.GERMANY, "%,.2f", amount);
		String resolvedCurrency = TextValues.trimToNull(currency);
		return resolvedCurrency != null ? formattedAmount + " " + resolvedCurrency : formattedAmount;
	}

	private String getVoPStatusText(VoPStatus status) {
		if (status == null) {
			return getText("UI_DIALOG_HBCI_VOP_UNKNOWN");
		}
		return switch (status) {
		case MATCH -> getText("UI_DIALOG_HBCI_VOP_MATCH");
		case CLOSE_MATCH -> getText("UI_DIALOG_HBCI_VOP_CLOSE_MATCH");
		case NO_MATCH -> getText("UI_DIALOG_HBCI_VOP_NO_MATCH");
		case NOT_APPLICABLE -> getText("UI_DIALOG_HBCI_VOP_NOT_APPLICABLE");
		case PENDING -> getText("UI_DIALOG_HBCI_VOP_PENDING");
		};
	}

	private String formatVoPLabelValue(String label, String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		return label + ": " + value.trim();
	}

}
