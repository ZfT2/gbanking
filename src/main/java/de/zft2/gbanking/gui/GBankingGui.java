package de.zft2.gbanking.gui;

import static de.zft2.gbanking.gui.PinRequestCoordinator.clearPins;
import static de.zft2.gbanking.gui.PinRequestCoordinator.copyPin;
import static de.zft2.gbanking.gui.util.DateFormatUtils.formatDateTimeWithSeconds;
import static de.zft2.gbanking.util.FileNames.fileName;

import java.awt.Desktop;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import de.zft2.gbanking.cache.InstituteLookupCache;
import de.zft2.gbanking.concurrent.CancellationSupport;
import de.zft2.gbanking.db.BuildInfo;
import de.zft2.gbanking.db.DBController;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.MoneyTransfer;
import de.zft2.gbanking.db.dao.enu.AccountType;
import de.zft2.gbanking.db.dao.enu.OrderType;
import de.zft2.gbanking.hbci.GBankingHBCICallback;
import de.zft2.gbanking.hbci.HbciOperationCancelledException;
import de.zft2.gbanking.gui.BackgroundActionCoordinator.QuiesceMode;
import de.zft2.gbanking.gui.BackgroundActionCoordinator.QuiesceResult;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.gui.dialog.tenant.TenantLoginDialog;
import de.zft2.gbanking.gui.dialog.tenant.TenantLoginDialog.BackupOperationResult;
import de.zft2.gbanking.gui.enu.ExportType;
import de.zft2.gbanking.gui.enu.PageContext;
import de.zft2.gbanking.gui.panel.about.AboutPanel;
import de.zft2.gbanking.gui.panel.action.PinAskDialog;
import de.zft2.gbanking.gui.panel.overview.AccountsTransactionsOverviewPanel;
import de.zft2.gbanking.gui.panel.overview.AllTransactionsOverviewPanel;
import de.zft2.gbanking.gui.panel.overview.AutoRebookingOverviewPanel;
import de.zft2.gbanking.gui.panel.overview.AutoSplitOverviewPanel;
import de.zft2.gbanking.gui.panel.overview.CategoryOverviewPanel;
import de.zft2.gbanking.gui.panel.overview.MoneyTransferOverviewPanel;
import de.zft2.gbanking.gui.panel.overview.OpenActionsOverviewPanel;
import de.zft2.gbanking.gui.panel.overview.OverviewBasePanel;
import de.zft2.gbanking.gui.panel.overview.StockPortfolioOverviewPanel;
import de.zft2.gbanking.gui.panel.setting.SettingsDialog;
import de.zft2.gbanking.gui.progress.DataDirectoryMigrationProgressBarPanel;
import de.zft2.gbanking.gui.util.BookingPurposeDisplay;
import de.zft2.gbanking.gui.util.FileChooserDirectorySupport;
import de.zft2.gbanking.gui.util.FileChooserSupport;
import de.zft2.gbanking.gui.util.FxThreadSupport;
import de.zft2.gbanking.logging.DiagnosticPackageCreator;
import de.zft2.gbanking.logging.LoggingSettings;
import de.zft2.gbanking.messages.Messages;
import de.zft2.gbanking.service.BankingCapabilityService;
import de.zft2.gbanking.service.GBankingService;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.service.account.AccountTransactionRetrievalResult;
import de.zft2.gbanking.service.account.AccountTransactionService;
import de.zft2.gbanking.service.action.OpenActionsExecutionUtil;
import de.zft2.gbanking.service.action.OpenActionsExecutionUtil.ActionExecution;
import de.zft2.gbanking.service.action.OpenActionsExecutionUtil.ActionStatus;
import de.zft2.gbanking.service.action.OpenActionsExecutionUtil.ActionType;
import de.zft2.gbanking.service.action.OpenActionsExecutionUtil.ExecutionSummary;
import de.zft2.gbanking.service.action.OpenActionsSelection;
import de.zft2.gbanking.service.action.OpenTransferAction;
import de.zft2.gbanking.service.bankaccess.BankAccessService;
import de.zft2.gbanking.service.moneytransfer.MoneyTransferService;
import de.zft2.gbanking.service.stock.StockPortfolioFinTsRetrievalResult;
import de.zft2.gbanking.service.stock.StockPortfolioFinTsService;
import de.zft2.gbanking.service.stock.StockPortfolioService;
import de.zft2.gbanking.service.stock.StockPortfolioService.PortfolioSummary;
import de.zft2.gbanking.service.stock.StockSettlementLinkService;
import de.zft2.gbanking.util.AccountDisplay;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.concurrent.Worker.State;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TextArea;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

public class GBankingGui extends Application implements BaseGui {

	private static final Logger log = LogManager.getLogger(GBankingGui.class);

	static final List<String> HELP_DOCUMENTS = List.of("manual_de.html", "manual_en.html", "csv-booking-format.html",
			"csv-booking-format_en.html", "developer_de.html", "developer_en.html", "gbanking-doc.css");
	private static final int UPDATE_PROGRESS_BAR_HEIGHT = 10;
	private static final int UPDATE_PROGRESS_BAR_WIDTH = 160;
	private static final int OPEN_ACTION_RESULT_COLUMNS = 90;
	private static final int OPEN_ACTION_RESULT_MIN_ROWS = 4;
	private static final int OPEN_ACTION_RESULT_MAX_ROWS = 18;
	private static final Duration BACKGROUND_ACTION_TIMEOUT = Duration.ofSeconds(30);
	static final PageContext START_PAGE = PageContext.ACCOUNTS_TRANSACTIONS;

	private final DiagnosticPackageCreator diagnosticPackageCreator = new DiagnosticPackageCreator();

	private final Map<String, String> optionsMap = new HashMap<>();

	private GBankingService bean;
	private BankAccessService bankAccessService;
	private AccountTransactionService accountTransactionService;
	private BankingCapabilityService bankingCapabilityService;
	private MoneyTransferService moneyTransferService;
	private StockPortfolioFinTsService stockPortfolioFinTsService;

	private BorderPane root;
	private Label statusLabel;
	private Label dataTimestampLabel;
	private LocalDateTime initialCommittedAt;
	private boolean dataTimestampInitialized;
	private ProgressBar updateProgressBar;
	private Label updateProgressLabel;
	private Label versionLabel;

	private TenantLoginDialog tenantLoginDialog;

	private Stage primaryStage;
	private FileTransferCoordinator fileTransferCoordinator;
	private ApplicationUpdateCoordinator applicationUpdateCoordinator;
	private volatile boolean lifecycleTransitionInProgress;
	private String statusBeforeLifecycleTransition;

	@Override
	public void start(Stage stage) {
		this.primaryStage = stage;
		fileTransferCoordinator = new FileTransferCoordinator(stage);
		GuiContext.setMoneyTransferTemplateHandler((booking, orderType) -> openMoneyTransferTemplate(booking, orderType));
		GuiContext.setCategoryRuleTemplateHandler(booking -> openCategoryRuleTemplate(booking));
		GuiContext.setStockTransactionNavigationHandler(booking -> openLinkedStockTransaction(booking));
		GuiContext.setAccountBookingNavigationHandler(booking -> openAccountBooking(booking));
		GuiContext.setStockPortfolioNavigationHandler(portfolioId -> openStockPortfolio(portfolioId));
		log.info("Starting GBanking application.");

		if (!new UserDataSetupDialog(stage).run()) {
			Platform.exit();
			return;
		}

		if (!restoreOptions() || !migrateDataDirectory()) {
			Platform.exit();
			return;
		}

		tenantLoginDialog = new TenantLoginDialog(this);

		if (!tenantLoginDialog.loginTenant()) {
			Platform.exit();
			return;
		}

		initializeMainWindow(stage);
		log.info("GBanking started.");
	}

	@Override
	public void stop() {
		if (tenantLoginDialog != null) {
			tenantLoginDialog.releaseTenantLock();
		}
	}

	private boolean restoreOptions() {
		try {
			RestoreHandler.restoreOptions(getOptionsMap());
			EnvironmentOptions.applyRuntimeOptions(getOptionsMap());
			FileChooserDirectorySupport.initialize(key -> getOptionsMap().get(key),
					(key, value) -> getOptionsMap().put(key, value), () -> storeOptionsQuietly());
			GuiContext.setOnlyOnlineAccountsVisible(Boolean.parseBoolean(getOptionsMap().get(RestoreHandler.ONLY_ONLINE_ACCOUNTS)));
			GuiContext.setOnlySecuritiesWithHoldingsVisible(
					Boolean.parseBoolean(getOptionsMap().get(RestoreHandler.ONLY_SECURITIES_WITH_HOLDINGS)));
			log.debug("GUI options restored. language={}, dataDirectory={}", () -> getOptionsMap().get(LANGUAGE),
					() -> getOptionsMap().get(EnvironmentOptions.DATA_DIRECTORY));
		} catch (IOException ioe) {
			log.error("Could not restore application options", ioe);
			DialogWindowSupport.showAlert(primaryStage, Alert.AlertType.ERROR,
					getText("UI_ENVIRONMENT_LOAD_FAILED", ioe.getMessage()));
			return false;
		}
		GuiLayoutState.initialize(getOptionsMap());
		return true;
	}

	private boolean migrateDataDirectory() {
		if (!getOptionsMap().containsKey(EnvironmentOptions.PENDING_DATA_DIRECTORY)) {
			return true;
		}
		var panel = new DataDirectoryMigrationProgressBarPanel(primaryStage, getOptionsMap(), target -> {
					Map<String, String> activated = new LinkedHashMap<>(getOptionsMap());
					activated.put(EnvironmentOptions.DATA_DIRECTORY, EnvironmentOptions.dataDirectorySetting(target));
					activated.remove(EnvironmentOptions.PENDING_DATA_DIRECTORY);
					RestoreHandler.storeOptions(activated);
					getOptionsMap().clear();
					getOptionsMap().putAll(activated);
				});
		panel.runAndWait();
		if (panel.getFailure() != null) {
			showMigrationFailure(panel.getFailure());
			return false;
		}
		if (!panel.isCleanupComplete()) {
			DialogWindowSupport.showAlert(primaryStage, Alert.AlertType.WARNING, getText("UI_DATA_DIRECTORY_CLEANUP"));
		}
		return true;
	}

	private void showMigrationFailure(Throwable failure) {
		String text = getText("UI_DATA_DIRECTORY_FAILED", failure.getMessage());
		if (!getOptionsMap().containsKey(EnvironmentOptions.PENDING_DATA_DIRECTORY)) {
			DialogWindowSupport.showAlert(primaryStage, Alert.AlertType.ERROR, text);
			return;
		}
		ButtonType cancel = new ButtonType(getText("UI_DATA_DIRECTORY_CANCEL"), ButtonBar.ButtonData.OTHER);
		var choice = DialogWindowSupport.showChoice(primaryStage, Alert.AlertType.ERROR,
				getText("UI_DATA_DIRECTORY_MIGRATION"), null, text + "\n\n" + getText("UI_DATA_DIRECTORY_CANCEL_HELP"),
				ButtonType.CLOSE, cancel);
		if (choice.filter(button -> button == cancel).isPresent()) {
			Map<String, String> previous = new LinkedHashMap<>(getOptionsMap());
			previous.remove(EnvironmentOptions.PENDING_DATA_DIRECTORY);
			try {
				RestoreHandler.storeOptions(previous);
				getOptionsMap().remove(EnvironmentOptions.PENDING_DATA_DIRECTORY);
			} catch (IOException e) {
				log.error("Could not cancel pending data directory migration", e);
				DialogWindowSupport.showAlert(primaryStage, Alert.AlertType.ERROR,
						getText("UI_ENVIRONMENT_SAVE_FAILED", e.getMessage()));
			}
		}
	}

	private void initializeMainWindow(Stage stage) {
		root = new BorderPane();
		root.setPadding(new Insets(4));

		root.setTop(new GBankingNavigationBar(this));

		statusLabel = new Label("Info");
		updateProgressBar = new ProgressBar(0d);
		updateProgressBar.setPrefWidth(UPDATE_PROGRESS_BAR_WIDTH);
		updateProgressBar.setMaxWidth(UPDATE_PROGRESS_BAR_WIDTH);
		updateProgressBar.setMaxHeight(UPDATE_PROGRESS_BAR_HEIGHT);
		updateProgressLabel = new Label();
		applicationUpdateCoordinator = new ApplicationUpdateCoordinator(this, statusLabel, updateProgressBar, updateProgressLabel);
		applicationUpdateCoordinator.hideDownloadProgress();

		HBox statusBox = new HBox(10, statusLabel, updateProgressBar, updateProgressLabel);
		statusBox.setAlignment(Pos.CENTER_LEFT);

		BorderPane bottom = new BorderPane();
		bottom.setPadding(new Insets(4));
		bottom.setLeft(statusBox);
		dataTimestampLabel = new Label();
		updateDataTimestamp();
		bottom.setCenter(dataTimestampLabel);

		versionLabel = new Label(getText("UI_DIALOG_ABOUT_VERSION", BuildInfo.getProgramVersion()) + " (JavaFX " + BuildInfo.getJavaFxVersion()
				+ "), running on Java " + BuildInfo.getJavaVersion() + ".");
		bottom.setRight(versionLabel);
		root.setBottom(bottom);

		Scene scene = new Scene(root, 1440, 900);
		scene.getAccelerators().put(KeyboardShortcuts.FIND, () -> handleShortcut(KeyboardShortcutDispatcher.Action.FIND));
		scene.getAccelerators().put(KeyboardShortcuts.SAVE, () -> handleShortcut(KeyboardShortcutDispatcher.Action.SAVE));
		scene.getAccelerators().put(KeyboardShortcuts.CANCEL, () -> handleShortcut(KeyboardShortcutDispatcher.Action.CANCEL));
		stage.setTitle("GBanking");
		stage.setScene(scene);
		GuiLayoutState.restoreWindow(stage);
		stage.setOnCloseRequest(event -> {
			event.consume();
			shutdownApplication();
		});

		scene.getStylesheets().add(getClass().getResource("/css/gbanking-table.css").toExternalForm());
		DialogWindowSupport.applyApplicationIcons(stage);
		stage.show();

		initializeApplicationData();
	}

	private void initializeApplicationData() {
		finishMainWindowInitialization();
	}

	private void finishMainWindowInitialization() {
		LoggingSettings.ensureSettingsExist();
		LoggingSettings.applyLogLevels();
		BookingPurposeDisplay.reload();
		activateOverview(START_PAGE);
		bean = ServiceRegistry.getService(GBankingService.class);
		bean.setup();
		bankAccessService = ServiceRegistry.getService(BankAccessService.class);
		accountTransactionService = ServiceRegistry.getService(AccountTransactionService.class);
		bankingCapabilityService = ServiceRegistry.getService(BankingCapabilityService.class);
		moneyTransferService = ServiceRegistry.getService(MoneyTransferService.class);
		stockPortfolioFinTsService = ServiceRegistry.getService(StockPortfolioFinTsService.class);
		log.info("Main window initialization completed.");
		applicationUpdateCoordinator.cleanupStaleUpdateFiles();
		initializeDataTimestamp();
	}

	OverviewBasePanel activateOverview(PageContext pageContext) {
		statusLabel.setText(pageContext.toString());
		log.info("Activating overview {}", pageContext.name());

		OverviewBasePanel panelToActivate = OverviewPanelFactory.retrievePanel(pageContext.name());

		panelToActivate.setDisable(false);
		root.setCenter(panelToActivate);
		panelToActivate.refreshOnShow();
		updateDataTimestamp();
		return panelToActivate;
	}

	void initializeDataTimestamp() {
		initialCommittedAt = DBController.getInstance(".").getLastCommittedAt();
		dataTimestampInitialized = true;
		updateDataTimestamp();
	}

	void updateDataTimestamp() {
		LocalDateTime timestamp = AccountTransactionService.getLastSuccessfulRetrievalAt();
		LocalDateTime committedAt = DBController.getInstance(".").getLastCommittedAt();
		if (dataTimestampInitialized && committedAt != null
				&& (initialCommittedAt == null || committedAt.isAfter(initialCommittedAt))) {
			timestamp = committedAt;
		}
		dataTimestampLabel.setText(getText("UI_STATUS_DATA_AS_OF",
				timestamp != null ? formatDateTimeWithSeconds(timestamp) : "–"));
	}

	void activateCategories(boolean showRules) {
		CategoryOverviewPanel panel = (CategoryOverviewPanel) activateOverview(PageContext.CATEGORIES);
		panel.selectCategoryTab(showRules);
	}

	boolean handleShortcut(KeyboardShortcutDispatcher.Action action) {
		OverviewBasePanel panel = getActiveOverview();
		boolean handled = panel != null && KeyboardShortcutDispatcher.dispatch(panel, action);
		if (!handled && action == KeyboardShortcutDispatcher.Action.REFRESH && statusLabel != null) {
			statusLabel.setText(getText("UI_STATUS_REFRESH_DURING_EDIT"));
		}
		return handled;
	}

	private OverviewBasePanel getActiveOverview() {
		return root != null && root.getCenter() instanceof OverviewBasePanel panel ? panel : null;
	}

	private void openMoneyTransferTemplate(Booking booking, OrderType orderType) {
		if (booking == null || orderType == null) {
			return;
		}

		BankAccount account = DBController.getInstance(".").getById(BankAccount.class, booking.getAccountId());
		if (account == null) {
			showWarning(primaryStage, getText("ALERT_MONEYTRANSFER_TEMPLATE_ACCOUNT_MISSING"));
			return;
		}

		activateOverview(PageContext.ACCOUNTS_MONEYTRANSFERS);
		MoneyTransferOverviewPanel moneyTransferPanel = (MoneyTransferOverviewPanel) OverviewPanelFactory
				.retrievePanel(PageContext.ACCOUNTS_MONEYTRANSFERS.name());
		moneyTransferPanel.useBookingAsTemplate(account, booking, orderType);
	}

	private void openCategoryRuleTemplate(Booking booking) {
		if (booking == null) {
			return;
		}
		BankAccount account = DBController.getInstance(".").getById(BankAccount.class, booking.getAccountId());
		if (account == null) {
			showWarning(primaryStage, getText("ALERT_CATEGORY_RULE_TEMPLATE_ACCOUNT_MISSING"));
			return;
		}

		CategoryOverviewPanel categoryPanel = (CategoryOverviewPanel) activateOverview(PageContext.CATEGORIES);
		categoryPanel.useBookingAsRuleTemplate(account, booking);
	}

	private void openLinkedStockTransaction(Booking booking) {
		var transaction = ServiceRegistry.getService(StockSettlementLinkService.class)
				.getLinkedTransaction(booking);
		if (transaction == null) {
			showWarning(primaryStage, getText("ALERT_STOCK_LINKED_TRANSACTION_MISSING"));
			return;
		}
		BankAccount depot = DBController.getInstance(".").getById(BankAccount.class, booking.getCrossAccountId());
		if (GuiContext.isOnlyOnlineAccountsVisible() && !bankingCapabilityService.supportsStockPortfolio(depot)) {
			setOnlyOnlineAccountsVisible(false);
		}
		StockPortfolioOverviewPanel panel = (StockPortfolioOverviewPanel) activateOverview(PageContext.STOCK_PORTFOLIOS);
		if (!panel.selectTransaction(transaction.getPortfolioId(), transaction.getId())) {
			showWarning(primaryStage, getText("ALERT_STOCK_LINKED_TRANSACTION_MISSING"));
		}
	}

	private void openStockPortfolio(int portfolioId) {
		var service = ServiceRegistry.getService(StockPortfolioService.class);
		var portfolio = service.getPortfolios().stream().filter(item -> item.portfolioId() == portfolioId).findFirst().orElse(null);
		if (portfolio == null) {
			showWarning(primaryStage, getText("ALERT_STOCK_PORTFOLIO_MISSING"));
			return;
		}
		if (GuiContext.isOnlyOnlineAccountsVisible()
				&& !bankingCapabilityService.supportsStockPortfolio(service.getPortfolioAccount(portfolio))) {
			setOnlyOnlineAccountsVisible(false);
		}
		StockPortfolioOverviewPanel panel = (StockPortfolioOverviewPanel) activateOverview(PageContext.STOCK_PORTFOLIOS);
		if (!panel.selectPortfolioById(portfolioId)) {
			showWarning(primaryStage, getText("ALERT_STOCK_PORTFOLIO_MISSING"));
		}
	}

	private void openAccountBooking(Booking booking) {
		BankAccount account = DBController.getInstance(".").getById(BankAccount.class, booking.getAccountId());
		if (account == null) {
			showWarning(primaryStage, getText("ALERT_LINKED_ACCOUNT_BOOKING_MISSING"));
			return;
		}
		AccountsTransactionsOverviewPanel panel = (AccountsTransactionsOverviewPanel) OverviewPanelFactory
				.retrievePanel(PageContext.ACCOUNTS_TRANSACTIONS.name());
		if (!panel.canChangeAccountSelection()) {
			return;
		}
		panel.getTransactionDetailPanel().clearDisplayedBooking();
		if (GuiContext.isOnlyOnlineAccountsVisible()
				&& (account.getBankAccessId() == null || account.getBankAccessId() <= 0)) {
			setOnlyOnlineAccountsVisible(false);
		}
		activateOverview(PageContext.ACCOUNTS_TRANSACTIONS);
		if (!panel.selectBooking(account, booking.getId())) {
			showWarning(primaryStage, getText("ALERT_LINKED_ACCOUNT_BOOKING_MISSING"));
		}
	}

	List<BankAccount> getSelectedAccountsForAccountUpdate() {
		Map<Integer, BankAccount> accounts = new LinkedHashMap<>();
		getSelectedTransactionAccounts().forEach(account -> accounts.put(account.getId(), account));
		StockPortfolioOverviewPanel portfolioPanel = (StockPortfolioOverviewPanel) OverviewPanelFactory
				.findPanel(PageContext.STOCK_PORTFOLIOS.name());
		if (portfolioPanel != null) {
			portfolioPanel.getCheckedAccounts().forEach(account -> accounts.put(account.getId(), account));
		}
		return List.copyOf(accounts.values());
	}

	List<BankAccount> getSelectedAccountsForRebooking() {
		return getSelectedTransactionAccounts();
	}

	List<BankAccount> getSelectedAccountsForAutoRebooking() {
		if (getActiveOverview() instanceof AutoSplitOverviewPanel panel) {
			return panel.getAccountListPanel().getModelAccount().getCheckedAccounts();
		}
		if (getActiveOverview() instanceof AutoRebookingOverviewPanel panel) {
			return panel.getAccountListPanel().getModelAccount().getCheckedAccounts();
		}
		return getSelectedTransactionAccounts();
	}

	private List<BankAccount> getSelectedTransactionAccounts() {
		AccountsTransactionsOverviewPanel overviewPanel = (AccountsTransactionsOverviewPanel) OverviewPanelFactory
				.retrievePanel(PageContext.ACCOUNTS_TRANSACTIONS.name());
		if (overviewPanel == null || overviewPanel.getAccountListPanel() == null) {
			return List.of();
		}
		return overviewPanel.getAccountListPanel().getModelAccount().getCheckedAccounts();
	}

	void refreshTransactionOverviews() {
		AccountsTransactionsOverviewPanel overviewPanel = (AccountsTransactionsOverviewPanel) OverviewPanelFactory
				.retrievePanel(PageContext.ACCOUNTS_TRANSACTIONS.name());
		if (overviewPanel != null) {
			overviewPanel.refreshOnShow();
		}
		AllTransactionsOverviewPanel allTransactionsOverviewPanel = (AllTransactionsOverviewPanel) OverviewPanelFactory
				.retrievePanel(PageContext.ALL_TRANSACTIONS.name());
		if (allTransactionsOverviewPanel != null) {
			allTransactionsOverviewPanel.refreshOnShow();
		}
		refreshExistingOverview(PageContext.ANALYSIS);
		refreshExistingOverview(PageContext.CATEGORY_ANALYSIS);
	}

	void updateAccounts(PinAskDialog pinWindow) {
		log.info("Starting account update from bank.");

		List<BankAccount> checkedAccounts = stockPortfolioFinTsService.resolveAccountsForUpdate(
				getSelectedAccountsForAccountUpdate());
		AccountsTransactionsOverviewPanel overviewPanel = getAccountsTransactionsOverviewPanel();
		if (!validateAccountUpdateSelection(checkedAccounts)) {
			return;
		}

		Map<Integer, char[]> pinMap = new PinRequestCoordinator(pinWindow).requestPinsByBankAccess(checkedAccounts);
		if (pinMap.isEmpty()) {
			return;
		}

		List<String> ruleSummaries = new CopyOnWriteArrayList<>();
		Task<List<String>> updateTask = BackgroundActionCoordinator.newTask(() -> updateSelectedAccounts(checkedAccounts, pinMap, ruleSummaries));
		updateTask.stateProperty().addListener((observable, previous, state) -> {
			if ((state == State.SUCCEEDED || state == State.FAILED || state == State.CANCELLED)
					&& !lifecycleTransitionInProgress && !ruleSummaries.isEmpty()) {
				showInfo(primaryStage, String.join("\n\n", ruleSummaries));
			}
		});
		updateTask.setOnSucceeded(event -> handleAccountUpdateSuccess(updateTask, checkedAccounts, overviewPanel));
		updateTask.setOnFailed(event -> log.error("Error updating accounts", updateTask.getException()));
		updateTask.setOnCancelled(event -> clearPins(pinMap));
		startBackgroundTask(updateTask, "gbanking-hbci-update-accounts");
	}

	private AccountsTransactionsOverviewPanel getAccountsTransactionsOverviewPanel() {
		return (AccountsTransactionsOverviewPanel) OverviewPanelFactory.retrievePanel(PageContext.ACCOUNTS_TRANSACTIONS.name());
	}

	private boolean validateAccountUpdateSelection(List<BankAccount> checkedAccounts) {
		if (checkedAccounts.isEmpty()) {
			log.info("No accounts selected for account update.");
			showWarning(primaryStage, getText(ALERT_ACCOUNT_NO_SELECTION));
			return false;
		}

		log.info("Selected {} accounts for account update.", checkedAccounts.size());
		return validateConfiguredBankAccess(checkedAccounts) && validateSupportedAccountUpdates(checkedAccounts);
	}

	private boolean validateSupportedAccountUpdates(List<BankAccount> checkedAccounts) {
		return validateAccounts(checkedAccounts, account -> !bankingCapabilityService.supportsAccountUpdate(account),
				"ALERT_ACCOUNT_UPDATE_UNSUPPORTED");
	}

	private boolean validateConfiguredBankAccess(List<BankAccount> checkedAccounts) {
		return validateAccounts(checkedAccounts, account -> !bankAccessService.hasConfiguredBankAccess(account),
				"ALERT_ACCOUNT_BANK_ACCESS_MISSING");
	}

	private boolean validateSupportedAccountTransactions(List<BankAccount> checkedAccounts) {
		return validateAccounts(checkedAccounts, account -> !bankingCapabilityService.supportsAccountTransactions(account),
				"ALERT_ACCOUNT_TRANSACTIONS_UNSUPPORTED");
	}

	/**
	 * Shows a warning if some of the given accounts are not supported. The names of the unsupported
	 * accounts are appended to the parameters of the warning message.
	 *
	 * @param accounts          the accounts to check
	 * @param unsupported       selects the accounts that are not supported
	 * @param messageKey        the key of the warning message
	 * @param messageParameters the additional parameters of the warning message
	 * @return true if all accounts are supported
	 */
	private boolean validateAccounts(List<BankAccount> accounts, Predicate<BankAccount> unsupported, String messageKey,
			Object... messageParameters) {
		List<BankAccount> unsupportedAccounts = accounts.stream().filter(unsupported).toList();
		if (unsupportedAccounts.isEmpty()) {
			return true;
		}

		Object[] parameters = Arrays.copyOf(messageParameters, messageParameters.length + 1);
		parameters[messageParameters.length] = formatAccountNames(unsupportedAccounts);
		showWarning(primaryStage, getText(messageKey, parameters));
		return false;
	}

	private List<String> updateSelectedAccounts(List<BankAccount> checkedAccounts, Map<Integer, char[]> pinMap, List<String> ruleSummaries) {
		List<String> skippedBanks = new ArrayList<>();
		Set<Integer> blockedBankKeys = new HashSet<>();
		try (var ignored = GBankingHBCICallback.openSecurityMechanismSelectionScope()) {
			for (BankAccount bankAccount : checkedAccounts) {
				CancellationSupport.throwIfCancellationRequested();
				if (bankAccount.getAccountType() == AccountType.DEPOT) {
					updateSelectedPortfolio(bankAccount, pinMap, skippedBanks, blockedBankKeys);
				} else {
					updateSelectedAccount(bankAccount, pinMap, skippedBanks, blockedBankKeys, ruleSummaries);
				}
			}
			CancellationSupport.throwIfCancellationRequested();
			List<BankAccount> transactionAccounts = checkedAccounts.stream()
					.filter(account -> account.getAccountType() != AccountType.DEPOT).toList();
			if (!transactionAccounts.isEmpty()) {
				bean.postRetriveActions(transactionAccounts);
			}
			return skippedBanks;
		} finally {
			clearPins(pinMap);
		}
	}

	private void updateSelectedPortfolio(BankAccount portfolioAccount, Map<Integer, char[]> pinMap,
			List<String> skippedBanks, Set<Integer> blockedBankKeys) {
		Integer bankKey = portfolioAccount.getBankAccessId();
		if (blockedBankKeys.contains(bankKey)) {
			log.info("Skipping portfolio update for account id {} because bank {} reported invalid PIN credentials.",
					portfolioAccount.getId(), bankKey);
			return;
		}
		PortfolioSummary portfolio = stockPortfolioFinTsService.findPortfolioForAccount(portfolioAccount.getId());
		if (portfolio == null) {
			log.warn("Skipping portfolio update because no portfolio exists for account id {}.", portfolioAccount.getId());
			return;
		}

		log.info("Updating portfolio from bank. portfolioId={}", portfolio.portfolioId());
		StockPortfolioFinTsRetrievalResult result = stockPortfolioFinTsService.retrievePortfolio(
				portfolio, copyPin(pinMap.get(bankKey)));
		if (result.wrongPin()) {
			blockedBankKeys.add(bankKey);
			skippedBanks.add(formatBankLabel(portfolioAccount));
		} else if (!result.successful()) {
			log.warn("FinTS portfolio update failed for portfolio id {}: {}",
					portfolio.portfolioId(), result.errorMessage());
		} else {
			portfolioAccount.setSessionRetrievalAt(LocalDateTime.now(ZoneId.systemDefault()));
		}
	}

	private void updateSelectedAccount(BankAccount bankAccount, Map<Integer, char[]> pinMap, List<String> skippedBanks,
			Set<Integer> blockedBankKeys, List<String> ruleSummaries) {
		Integer bankKey = bankAccount.getBankAccessId();
		if (blockedBankKeys.contains(bankKey)) {
			log.info("Skipping account update for account id {} because a previous account of bank {} reported invalid PIN credentials.",
					bankAccount.getId(), bankKey);
			return;
		}

		log.info("Updating account from bank. accountId={}", bankAccount.getId());
		AccountTransactionRetrievalResult result = accountTransactionService.retrieveAccountTransactionsWithResult(bankAccount, copyPin(pinMap.get(bankKey)));
		if (result.wrongPin()) {
			blockedBankKeys.add(bankKey);
			skippedBanks.add(formatBankLabel(bankAccount));
		}
		if (result.successful()) {
			bankAccount.setSessionRetrievalAt(LocalDateTime.now(ZoneId.systemDefault()));
			if (result.autoRebookingResult().hasActivity()) {
				ruleSummaries.add(formatAccountName(bankAccount) + "\n" + result.autoRebookingResult().summary());
			}
			if (!result.cancellationProtection().isEmpty()) {
				ruleSummaries.add(formatAccountName(bankAccount) + "\n" + result.cancellationProtection());
			}
		}
	}

	private void handleAccountUpdateSuccess(Task<List<String>> updateTask, List<BankAccount> checkedAccounts,
			AccountsTransactionsOverviewPanel overviewPanel) {

		log.info("Finished account update from bank for {} accounts.", checkedAccounts.size());
		if (overviewPanel != null) {
			overviewPanel.refreshOnShow();
		}
		refreshExistingOverview(PageContext.STOCK_PORTFOLIOS);
		refreshExistingOverview(PageContext.ALL_STOCK_PORTFOLIOS);
		List<String> skippedBanks = updateTask.getValue();
		if (skippedBanks != null && !skippedBanks.isEmpty()) {
			showWarning(primaryStage, getText("ALERT_ACCOUNT_UPDATE_WRONG_PIN_SKIPPED", String.join(", ", skippedBanks)));
		}
	}

	void executeTransfers(PinAskDialog pinWindow) {
		log.info("Starting execution of open money transfer orders.");

		List<MoneyTransfer> moneytransferList = moneyTransferService.retrieveOpenTransfers();
		log.info("Found {} executable transfer orders.", moneytransferList.size());
		if (moneytransferList.isEmpty()) {
			showWarning(primaryStage, getText("ALERT_MONEYTRANSFER_NO_EXECUTABLE_TRANSFERS"));
			return;
		}

		Map<Integer, BankAccount> accountMap = new LinkedHashMap<>();
		for (MoneyTransfer moneytransfer : moneytransferList) {
			int accountId = moneytransfer.getAccountId();
			accountMap.computeIfAbsent(accountId, ignored -> moneyTransferService.getAccountForOpenMoneytransfers(accountId));
		}
		Map<Integer, char[]> pinMap = new PinRequestCoordinator(pinWindow).requestPinsByAccountId(accountMap);
		if (pinMap.isEmpty()) {
			return;
		}

		OpenActionsSelection selection = new OpenActionsSelection(List.of(),
				moneytransferList.stream().map(transfer -> new OpenTransferAction(accountMap.get(transfer.getAccountId()), transfer)).toList(),
				List.of(), List.of(), List.of(), List.of());
		AtomicReference<ExecutionSummary> latestSummary = new AtomicReference<>();
		Task<ExecutionSummary> transferTask = BackgroundActionCoordinator.newTask(() -> {
			try {
				return OpenActionsExecutionUtil.execute(selection, account -> pinMap.get(account.getId()), summary -> latestSummary.set(summary));
			} finally {
				clearPins(pinMap);
			}
		});
		transferTask.setOnSucceeded(event -> {
			log.info("Finished execution of {} money transfer orders.", moneytransferList.size());
			handleTransferExecutionResult(selection, transferTask.getValue());
		});
		transferTask.setOnFailed(event -> {
			log.error("Error executing transfers", transferTask.getException());
			handleTransferExecutionResult(selection, latestSummary.get());
		});
		transferTask.setOnCancelled(event -> {
			clearPins(pinMap);
			handleTransferExecutionResult(selection, latestSummary.get());
		});
		startBackgroundTask(transferTask, "gbanking-hbci-execute-transfers");
	}

	private void handleTransferExecutionResult(OpenActionsSelection selection, ExecutionSummary summary) {
		if (lifecycleTransitionInProgress) {
			return;
		}
		refreshAfterTransferExecution();
		if (summary != null && !summary.transferRefreshResults().isEmpty()) {
			DialogWindowSupport.showAlert(primaryStage, summary.hasProblems() ? Alert.AlertType.WARNING : Alert.AlertType.INFORMATION,
					formatOpenActionsExecutionDetails(selection, summary));
		}
	}

	private void refreshAfterTransferExecution() {
		refreshExistingOverview(PageContext.ACCOUNTS_MONEYTRANSFERS);
		refreshExistingOverview(PageContext.ACCOUNTS_TRANSACTIONS);
		refreshExistingOverview(PageContext.ALL_TRANSACTIONS);
		refreshExistingOverview(PageContext.ANALYSIS);
		refreshExistingOverview(PageContext.CATEGORY_ANALYSIS);
	}

	void retrieveOrderInventory(PinAskDialog pinWindow, OrderType orderType) {
		log.info("Starting order inventory retrieval for {}.", orderType);

		List<BankAccount> selectedAccounts = getSelectedAccountsForOrderInventory();
		if (selectedAccounts.isEmpty()) {
			showWarning(primaryStage, getText(ALERT_ACCOUNT_NO_SELECTION));
			return;
		}

		if (!validateAccounts(selectedAccounts, account -> !bankAccessService.hasConfiguredBankAccess(account),
				"ALERT_ACCOUNT_BANK_ACCESS_MISSING_ORDERS")) {
			return;
		}

		if (!validateAccounts(selectedAccounts,
				account -> !bankingCapabilityService.supportsOrderInventory(account, orderType),
				"ALERT_ACCOUNT_ORDER_INVENTORY_UNSUPPORTED", orderType.getPlural())) {
			return;
		}

		Map<BankAccount, char[]> pinMap = new PinRequestCoordinator(pinWindow).requestPinsByAccount(selectedAccounts);
		if (pinMap.isEmpty()) {
			return;
		}

		Task<Void> inventoryTask = BackgroundActionCoordinator.newTask(() -> {
			try {
				for (Entry<BankAccount, char[]> entry : pinMap.entrySet()) {
					CancellationSupport.throwIfCancellationRequested();
					log.info("Retrieving order inventory. accountId={}, type={}", entry.getKey().getId(), orderType);
					try {
						moneyTransferService.retrieveMoneyTransferInventory(entry.getKey(), orderType, copyPin(entry.getValue()));
					} catch (HbciOperationCancelledException exception) {
						log.info("Order inventory retrieval cancelled for account id {}.", entry.getKey().getId());
					}
				}
				return null;
			} finally {
				clearPins(pinMap);
			}
		});
		inventoryTask.setOnSucceeded(event -> {
			log.info("Finished order inventory retrieval for {} accounts, type={}.", selectedAccounts.size(), orderType);
			MoneyTransferOverviewPanel moneyTransferPanel = (MoneyTransferOverviewPanel) OverviewPanelFactory
					.retrievePanel(PageContext.ACCOUNTS_MONEYTRANSFERS.name());
			if (moneyTransferPanel != null) {
				moneyTransferPanel.showOrderType(orderType);
			}
		});
		inventoryTask.setOnFailed(event -> log.error("Error retrieving money transfer inventory", inventoryTask.getException()));
		inventoryTask.setOnCancelled(event -> clearPins(pinMap));
		startBackgroundTask(inventoryTask, "gbanking-hbci-retrieve-order-inventory");
	}

	List<BankAccount> getSelectedAccountsForOrderInventory() {
		AccountsTransactionsOverviewPanel overviewPanel = (AccountsTransactionsOverviewPanel) OverviewPanelFactory
				.retrievePanel(PageContext.ACCOUNTS_TRANSACTIONS.name());
		if (overviewPanel != null && overviewPanel.getAccountListPanel() != null) {
			List<BankAccount> checkedAccounts = overviewPanel.getAccountListPanel().getModelAccount().getCheckedAccounts();
			if (!checkedAccounts.isEmpty()) {
				return checkedAccounts;
			}
		}
		MoneyTransferOverviewPanel moneyTransferPanel = (MoneyTransferOverviewPanel) OverviewPanelFactory
				.retrievePanel(PageContext.ACCOUNTS_MONEYTRANSFERS.name());
		if (moneyTransferPanel != null && moneyTransferPanel.getAccountListPanel() != null) {
			List<BankAccount> checkedAccounts = moneyTransferPanel.getAccountListPanel().getModelAccount().getCheckedAccounts();
			if (!checkedAccounts.isEmpty()) {
				return checkedAccounts;
			}
			if (moneyTransferPanel.getSelectedAccount() != null) {
				return List.of(moneyTransferPanel.getSelectedAccount());
			}
		}
		return List.of();
	}

	boolean isOpenActionsOverviewActive() {
		OverviewBasePanel activeOverview = getActiveOverview();
		return activeOverview != null && activeOverview.getPageContext() == PageContext.OPEN_ACTIONS;
	}

	boolean hasSelectedOpenActions() {
		OpenActionsOverviewPanel panel = getActiveOpenActionsOverview();
		return panel != null && !panel.getSelectedActions().isEmpty();
	}

	void executeSelectedOpenActions(PinAskDialog pinWindow) {
		OpenActionsOverviewPanel panel = getActiveOpenActionsOverview();
		if (panel == null) {
			return;
		}

		OpenActionsSelection selection = panel.getSelectedActions();
		if (selection.isEmpty()) {
			showWarning(primaryStage, getText("ALERT_OPEN_ACTIONS_NO_SELECTION"));
			return;
		}
		if (!validateSupportedAccountTransactions(selection.accountUpdates())) {
			return;
		}

		List<BankAccount> accounts = selection.accountsRequiringAuthentication();
		if (!validateConfiguredBankAccess(accounts)) {
			return;
		}

		Map<Integer, char[]> pinMap = new PinRequestCoordinator(pinWindow).requestPinsByBankAccess(accounts);
		if (pinMap.isEmpty()) {
			return;
		}

		AtomicReference<ExecutionSummary> latestSummary = new AtomicReference<>();
		Task<ExecutionSummary> executionTask = BackgroundActionCoordinator.newTask(() -> {
			try {
				return OpenActionsExecutionUtil.execute(selection, account -> pinMap.get(account.getBankAccessId()),
						summary -> latestSummary.set(summary));
			} finally {
				clearPins(pinMap);
			}
		});
		executionTask.setOnSucceeded(event -> handleOpenActionsExecutionResult(panel, selection, executionTask.getValue()));
		executionTask.setOnFailed(event -> {
			log.error("Error executing selected open actions", executionTask.getException());
			handleOpenActionsExecutionResult(panel, selection, latestSummary.get());
		});
		executionTask.setOnCancelled(event -> {
			clearPins(pinMap);
			if (!lifecycleTransitionInProgress) {
				handleOpenActionsExecutionResult(panel, selection, latestSummary.get());
			}
		});
		startBackgroundTask(executionTask, "gbanking-hbci-execute-selected-actions");
	}

	private OpenActionsOverviewPanel getActiveOpenActionsOverview() {
		OverviewBasePanel activeOverview = getActiveOverview();
		return activeOverview instanceof OpenActionsOverviewPanel panel ? panel : null;
	}

	private void refreshAfterOpenActionsExecution(OpenActionsOverviewPanel panel) {
		panel.refreshOnShow();
		refreshAfterTransferExecution();
	}

	private void handleOpenActionsExecutionResult(OpenActionsOverviewPanel panel, OpenActionsSelection selection, ExecutionSummary summary) {
		if (lifecycleTransitionInProgress) {
			return;
		}
		refreshAfterOpenActionsExecution(panel);
		if (summary == null) {
			return;
		}

		TextArea details = new TextArea(formatOpenActionsExecutionDetails(selection, summary));
		details.setEditable(false);
		details.setPrefColumnCount(OPEN_ACTION_RESULT_COLUMNS);
		details.setPrefRowCount(Math.min(Math.max(summary.actionResults().size() + 1, OPEN_ACTION_RESULT_MIN_ROWS),
				OPEN_ACTION_RESULT_MAX_ROWS));
		Alert.AlertType alertType = summary.hasProblems() ? Alert.AlertType.WARNING : Alert.AlertType.INFORMATION;
		DialogWindowSupport.showAlert(primaryStage, alertType, getText("UI_DIALOG_OPEN_ACTIONS_RESULT_TITLE"),
				getText("UI_DIALOG_OPEN_ACTIONS_RESULT_SUMMARY", summary.successfulActions(), summary.failedActions(),
						summary.skippedActions(), summary.cancelledActions()), details);
	}

	private String formatOpenActionsExecutionDetails(OpenActionsSelection selection, ExecutionSummary summary) {
		Map<Integer, BankAccount> accountsById = new LinkedHashMap<>();
		for (BankAccount account : selection.accountsRequiringAuthentication()) {
			accountsById.put(account.getId(), account);
		}
		List<String> rows = new ArrayList<>();
		rows.add(getText("UI_DIALOG_OPEN_ACTIONS_RESULT_COLUMNS"));
		for (ActionExecution result : summary.actionResults()) {
			BankAccount account = accountsById.get(result.accountId());
			rows.add(getText("UI_DIALOG_OPEN_ACTIONS_RESULT_ROW", account != null ? formatBankLabel(account) : "?",
					account != null ? formatAccountName(account) : String.valueOf(result.accountId()), openActionTypeText(result.actionType()),
					openActionStatusText(result.status())));
		}
		rows.addAll(summary.autoRuleReports());
		rows.addAll(postTransferResultDescriptions(summary));
		return String.join(System.lineSeparator(), rows);
	}

	private List<String> postTransferResultDescriptions(ExecutionSummary summary) {
		return summary.transferRefreshResults().stream().map(result -> result.description()).toList();
	}

	private String openActionTypeText(ActionType actionType) {
		String key = switch (actionType) {
			case ACCOUNT_UPDATE -> "ENUM_OPENACTIONTYPE_ACCOUNT_UPDATE";
			case TRANSFER -> "ENUM_OPENACTIONTYPE_TRANSFER";
			case SCHEDULED_TRANSFER -> "ENUM_OPENACTIONTYPE_SCHEDULED_TRANSFER";
			case STANDING_ORDER -> "ENUM_OPENACTIONTYPE_STANDING_ORDER";
			case SCHEDULED_TRANSFER_INVENTORY -> "ENUM_OPENACTIONTYPE_SCHEDULED_TRANSFER_INVENTORY";
			case STANDING_ORDER_INVENTORY -> "ENUM_OPENACTIONTYPE_STANDING_ORDER_INVENTORY";
			case ACCOUNT_STATEMENT -> "ENUM_OPENACTIONTYPE_ACCOUNT_STATEMENT";
			case ACCOUNT_STATEMENT_RECEIPT -> "ENUM_OPENACTIONTYPE_ACCOUNT_STATEMENT_RECEIPT";
		};
		return getText(key);
	}

	private String openActionStatusText(ActionStatus status) {
		String key = switch (status) {
			case SUCCESSFUL -> "ENUM_OPENACTIONSTATUS_SUCCESSFUL";
			case FAILED -> "ENUM_OPENACTIONSTATUS_FAILED";
			case SKIPPED_WRONG_PIN -> "ENUM_OPENACTIONSTATUS_SKIPPED_WRONG_PIN";
			case CANCELLED -> "ENUM_OPENACTIONSTATUS_CANCELLED";
		};
		return getText(key);
	}

	void showSettingsWindow() {
		log.info("Opening settings dialog.");
		SettingsDialog settingsDialog = new SettingsDialog(primaryStage, getOptionsMap(),
				() -> RestoreHandler.storeOptions(getOptionsMap()));
		Stage settingsWindow = settingsDialog.createWindow();
		settingsWindow.showAndWait();
		log.info("Settings dialog closed.");
	}

	boolean isOnlyOnlineAccountsVisible() {
		return GuiContext.isOnlyOnlineAccountsVisible();
	}

	void setOnlyOnlineAccountsVisible(boolean onlyOnlineAccountsVisible) {
		GuiContext.setOnlyOnlineAccountsVisible(onlyOnlineAccountsVisible);
		getOptionsMap().put(RestoreHandler.ONLY_ONLINE_ACCOUNTS, Boolean.toString(onlyOnlineAccountsVisible));
		storeOptionsQuietly();
		refreshAccountListOverviews();
	}

	boolean isOnlySecuritiesWithHoldingsVisible() {
		return GuiContext.isOnlySecuritiesWithHoldingsVisible();
	}

	void setOnlySecuritiesWithHoldingsVisible(boolean visible) {
		GuiContext.setOnlySecuritiesWithHoldingsVisible(visible);
		getOptionsMap().put(RestoreHandler.ONLY_SECURITIES_WITH_HOLDINGS, Boolean.toString(visible));
		storeOptionsQuietly();
		refreshExistingOverview(PageContext.ALL_SECURITIES);
	}

	private void refreshAccountListOverviews() {
		refreshExistingOverview(PageContext.ACCOUNTS_TRANSACTIONS);
		refreshExistingOverview(PageContext.ACCOUNTS_MONEYTRANSFERS);
		refreshExistingOverview(PageContext.CATEGORIES);
		refreshExistingOverview(PageContext.AUTO_REBOOKINGS);
		refreshExistingOverview(PageContext.AUTO_SPLITS);
		refreshExistingOverview(PageContext.STOCK_PORTFOLIOS);
	}

	private void refreshExistingOverview(PageContext pageContext) {
		OverviewBasePanel panel = OverviewPanelFactory.findPanel(pageContext.name());
		if (panel != null) {
			panel.refreshOnShow();
		}
	}

	void checkForApplicationUpdates() {
		applicationUpdateCoordinator.checkForUpdates();
	}

	void showAboutWindow() {
		AboutPanel aboutPanel = new AboutPanel(primaryStage);
		Stage aboutWindow = aboutPanel.createNewAboutWindow();
		aboutWindow.showAndWait();
	}

	void showManual() {
		try {
			getHostServices().showDocument(prepareManualDocument().toUri().toString());
		} catch (IOException e) {
			log.error("Could not open manual", e);
			showWarning(primaryStage, getText("ERROR_MANUAL_OPEN"));
		}
	}

	void openLogDirectory() {
		Path logDirectory = diagnosticPackageCreator.getLogDirectory();
		try {
			Files.createDirectories(logDirectory);
			if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
				showWarning(primaryStage, getText("UI_DIAGNOSTIC_LOG_DIRECTORY_OPEN_UNSUPPORTED"));
				return;
			}
			Desktop.getDesktop().open(logDirectory.toFile());
		} catch (IOException | SecurityException exception) {
			log.warn("Could not open log directory", exception);
			showWarning(primaryStage, getText("UI_DIAGNOSTIC_LOG_DIRECTORY_OPEN_FAILED"));
		}
	}

	void createDiagnosticPackage() {
		FileChooser diagnosticFileChooser = new FileChooser();
		diagnosticFileChooser.setTitle(getText("UI_DIAGNOSTIC_PACKAGE_SAVE_TITLE"));
		diagnosticFileChooser.setInitialFileName(diagnosticPackageCreator.defaultFileName());
		diagnosticFileChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(getText("UI_DIAGNOSTIC_PACKAGE_FILE_TYPE"), "*.zip"));
		FileChooserDirectorySupport.configure(diagnosticFileChooser, EnvironmentOptions.DEFAULT_DIR_EXPORT);
		Path selectedFile = FileChooserSupport.chooseSaveFile(primaryStage, diagnosticFileChooser, EnvironmentOptions.DEFAULT_DIR_EXPORT);
		if (selectedFile == null) {
			return;
		}
		try {
			Path diagnosticPackage = diagnosticPackageCreator.createDiagnosticPackage(selectedFile);
			log.info("Created diagnostic package. file={}", () -> fileName(diagnosticPackage));
			showInfo(primaryStage, getText("UI_DIAGNOSTIC_PACKAGE_CREATED", fileName(diagnosticPackage)));
		} catch (IOException exception) {
			log.error("Could not create diagnostic package", exception);
			showWarning(primaryStage, getText("UI_DIAGNOSTIC_PACKAGE_FAILED"));
		}
	}

	private Path prepareManualDocument() throws IOException {
		Path docDirectory = Path.of(System.getProperty("java.io.tmpdir"), "gbanking-doc");
		Files.createDirectories(docDirectory);
		for (String document : HELP_DOCUMENTS) {
			copyHelpDocument(document, docDirectory.resolve(document));
		}
		String manualFile = "de".equals(Messages.getLocale().getLanguage()) ? "manual_de.html" : "manual_en.html";
		return docDirectory.resolve(manualFile);
	}

	private void copyHelpDocument(String document, Path target) throws IOException {
		try (InputStream inputStream = GBankingGui.class.getResourceAsStream("/doc/" + document)) {
			if (inputStream == null) {
				throw new IOException("Missing help document: " + document);
			}
			Files.copy(inputStream, target, StandardCopyOption.REPLACE_EXISTING);
		}
	}

	void processBookingImport(ExportType importType) {
		fileTransferCoordinator.processBookingImport(importType);
	}

	void processMoneyTransferImport(ExportType importType) {
		fileTransferCoordinator.processMoneyTransferImport(importType);
	}

	void processStockImport(ExportType importType) {
		fileTransferCoordinator.processStockImport(importType);
	}

	void processStockCsvImport() {
		fileTransferCoordinator.processStockCsvImport();
	}

	void processExport(ExportType exportType) {
		fileTransferCoordinator.processExport(exportType);
	}

	void processStockExport(ExportType exportType) {
		fileTransferCoordinator.processStockExport(exportType);
	}

	void shutdownApplication() {
		log.info("Shutting down GBanking application.");
		beginLifecycleTransition(this::completeShutdown, true);
	}

	void completeShutdown() {
		storeOptionsQuietly();
		if (!tenantLoginDialog.closeTenantDatabase()) {
			log.error("Tenant database could not be encrypted during shutdown");
			showWarning(primaryStage, getText("UI_ERROR_TENANT_DB_CLOSE"));
		}
		tenantLoginDialog.releaseTenantLock();
		BackgroundActionCoordinator.getInstance().stopAcceptingActions();
		Platform.exit();
	}

	void switchTenant() {
		log.info("Switching tenant.");
		beginLifecycleTransition(this::completeTenantSwitch, true);
	}

	void createTenantBackup() {
		log.info("Creating manual tenant backup.");
		beginLifecycleTransition(() -> completeTenantBackup(), true);
	}

	private void completeTenantBackup() {
		BackupOperationResult result = tenantLoginDialog.runBackupOperation(null);
		BackgroundActionCoordinator.getInstance().resume();
		finishLifecycleTransition();
		if (result.succeeded()) {
			showInfo(primaryStage, getText("UI_INFO_TENANT_BACKUP_CREATED", fileName(result.backupFile())));
		} else {
			String messageKey = result.integrityCheckFailed() ? "UI_ERROR_TENANT_BACKUP_INTEGRITY" : "UI_ERROR_TENANT_MANUAL_BACKUP";
			showWarning(primaryStage, getText(messageKey));
		}
	}

	void restoreTenantBackup() {
		Path backupFile = chooseTenantBackupFile();
		if (backupFile == null || !confirmTenantRestore(backupFile)) {
			return;
		}
		if (log.isInfoEnabled()) {
			log.info("Restoring tenant backup {}.", fileName(backupFile));
		}
		beginLifecycleTransition(() -> completeTenantRestore(backupFile), true);
	}

	void beginUpdateLifecycleTransition(Runnable transition) {
		beginLifecycleTransition(transition, false);
	}

	BackupOperationResult runTenantBackupForUpdate() {
		return tenantLoginDialog.runBackupOperation(null);
	}

	private Path chooseTenantBackupFile() {
		Optional<Path> backupDirectory = tenantLoginDialog.getActiveBackupDirectory();
		if (backupDirectory.isEmpty()) {
			showWarning(primaryStage, getText("UI_ERROR_TENANT_RESTORE_NO_SESSION"));
			return null;
		}
		FileChooser backupFileChooser = new FileChooser();
		backupFileChooser.setTitle(getText("UI_TENANT_RESTORE_SELECT_TITLE"));
		if (Files.isDirectory(backupDirectory.get())) {
			backupFileChooser.setInitialDirectory(backupDirectory.get().toFile());
		}
		backupFileChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(getText("UI_TENANT_BACKUP_FILE_TYPE"), "*.gbbackup"));
		var selectedFile = backupFileChooser.showOpenDialog(primaryStage);
		return selectedFile != null ? selectedFile.toPath() : null;
	}

	private boolean confirmTenantRestore(Path backupFile) {
		ButtonType restoreButton = new ButtonType(getText("UI_BUTTON_RESTORE"), ButtonBar.ButtonData.OK_DONE);
		ButtonType cancelButton = new ButtonType(getText("UI_BUTTON_CANCEL"), ButtonBar.ButtonData.CANCEL_CLOSE);
		return DialogWindowSupport.showConfirmation(primaryStage, Alert.AlertType.WARNING, getText("UI_TENANT_RESTORE_CONFIRM_TITLE"),
				getText("UI_TENANT_RESTORE_CONFIRM_HEADER"), getText("UI_TENANT_RESTORE_CONFIRM_TEXT", fileName(backupFile)),
				restoreButton, cancelButton);
	}

	private void completeTenantRestore(Path backupFile) {
		BackupOperationResult result = tenantLoginDialog.runBackupOperation(backupFile);
		BackgroundActionCoordinator.getInstance().resume();
		finishLifecycleTransition();
		if (!result.succeeded()) {
			String messageKey = result.integrityCheckFailed() ? "UI_ERROR_TENANT_RESTORE_INTEGRITY" : "UI_ERROR_TENANT_RESTORE";
			showWarning(primaryStage, getText(messageKey));
			return;
		}

		InstituteLookupCache.clear();
		ServiceRegistry.resetServices();
		GuiContext.resetTenantState();
		resetMainWindowState();
		initializeMainWindow(primaryStage);
		showInfo(primaryStage, getText("UI_INFO_TENANT_RESTORE_FINISHED", fileName(result.backupFile())));
		if (!result.cleanupComplete()) {
			showWarning(primaryStage, getText("UI_WARNING_TENANT_RESTORE_CLEANUP"));
		}
	}

	private void completeTenantSwitch() {
		GuiLayoutState.captureWindow(primaryStage);
		if (!tenantLoginDialog.closeTenantDatabase()) {
			log.error("Tenant database could not be encrypted before tenant switch");
			if (!tenantLoginDialog.reopenActiveTenant()) {
				throw new IllegalStateException(getText("UI_ERROR_TENANT_DB_REOPEN"));
			}
			throw new IllegalStateException(getText("UI_ERROR_TENANT_DB_CLOSE"));
		}
		InstituteLookupCache.clear();
		ServiceRegistry.resetServices();
		GuiContext.resetTenantState();
		primaryStage.hide();
		BackgroundActionCoordinator.getInstance().resume();

		if (!tenantLoginDialog.loginTenant()) {
			tenantLoginDialog.releaseTenantLock();
			BackgroundActionCoordinator.getInstance().stopAcceptingActions();
			Platform.exit();
			return;
		}

		resetMainWindowState();
		ServiceRegistry.resetServices();
		GuiContext.resetTenantState();
		initializeMainWindow(primaryStage);
		finishLifecycleTransition();
		log.info("Tenant switch completed.");
	}

	private void beginLifecycleTransition(Runnable transition, boolean promptForRunningActions) {
		if (lifecycleTransitionInProgress) {
			return;
		}
		lifecycleTransitionInProgress = true;
		statusBeforeLifecycleTransition = statusLabel != null ? statusLabel.getText() : null;
		setLifecycleControlsDisabled(true);
		setLifecycleStatus();

		BackgroundActionCoordinator coordinator = BackgroundActionCoordinator.getInstance();
		coordinator.quiesce(QuiesceMode.WAIT, Duration.ZERO).whenComplete((result, failure) -> FxThreadSupport.run(() -> {
			if (failure != null) {
				handleLifecycleFailure(failure);
				return;
			}
			if (result.completed()) {
				runLifecycleTransition(transition);
				return;
			}
			if (!promptForRunningActions) {
				awaitBackgroundActions(transition, QuiesceMode.WAIT);
				return;
			}
			chooseQuiesceMode(result).ifPresentOrElse(mode -> awaitBackgroundActions(transition, mode), this::abortLifecycleTransition);
		}));
	}

	private void awaitBackgroundActions(Runnable transition, QuiesceMode mode) {
		BackgroundActionCoordinator.getInstance().quiesce(mode, BACKGROUND_ACTION_TIMEOUT)
				.whenComplete((result, failure) -> FxThreadSupport.run(() -> handleQuiesceResult(transition, result, failure)));
	}

	private void handleQuiesceResult(Runnable transition, QuiesceResult result, Throwable failure) {
		if (failure != null) {
			handleLifecycleFailure(failure);
			return;
		}
		if (result.completed()) {
			runLifecycleTransition(transition);
			return;
		}
		chooseTimeoutMode(result).ifPresentOrElse(mode -> awaitBackgroundActions(transition, mode), this::abortLifecycleTransition);
	}

	private Optional<QuiesceMode> chooseQuiesceMode(QuiesceResult result) {
		return chooseQuiesceMode("UI_BACKGROUND_ACTIONS_HEADER", "UI_BACKGROUND_ACTIONS_QUESTION", result);
	}

	private Optional<QuiesceMode> chooseTimeoutMode(QuiesceResult result) {
		return chooseQuiesceMode("UI_BACKGROUND_ACTIONS_TIMEOUT_HEADER", "UI_BACKGROUND_ACTIONS_TIMEOUT_QUESTION", result);
	}

	private Optional<QuiesceMode> chooseQuiesceMode(String headerKey, String questionKey, QuiesceResult result) {
		ButtonType waitButton = new ButtonType(getText("UI_BUTTON_WAIT"), ButtonBar.ButtonData.OK_DONE);
		ButtonType cancelActionsButton = new ButtonType(getText("UI_BUTTON_CANCEL_ACTIONS"), ButtonBar.ButtonData.OTHER);
		ButtonType abortButton = new ButtonType(getText("UI_BUTTON_ABORT_TRANSITION"), ButtonBar.ButtonData.CANCEL_CLOSE);
		Optional<ButtonType> choice = DialogWindowSupport.showChoice(primaryStage, javafx.scene.control.Alert.AlertType.CONFIRMATION,
				getText("UI_BACKGROUND_ACTIONS_TITLE"), getText(headerKey),
				getText(questionKey, String.join(", ", result.activeActionNames())), waitButton, cancelActionsButton, abortButton);
		if (choice.filter(waitButton::equals).isPresent()) {
			return Optional.of(QuiesceMode.WAIT);
		}
		if (choice.filter(cancelActionsButton::equals).isPresent()) {
			return Optional.of(QuiesceMode.CANCEL);
		}
		return Optional.empty();
	}

	private void runLifecycleTransition(Runnable transition) {
		try {
			transition.run();
		} catch (RuntimeException failure) {
			handleLifecycleFailure(failure);
		}
	}

	private void handleLifecycleFailure(Throwable failure) {
		log.error("Could not finish application lifecycle transition", failure);
		showWarning(primaryStage, getText("UI_BACKGROUND_ACTIONS_TRANSITION_FAILED"));
		abortLifecycleTransition();
	}

	void abortLifecycleTransition() {
		BackgroundActionCoordinator.getInstance().resume();
		finishLifecycleTransition();
	}

	private void finishLifecycleTransition() {
		lifecycleTransitionInProgress = false;
		setLifecycleControlsDisabled(false);
		if (statusLabel != null && statusBeforeLifecycleTransition != null) {
			statusLabel.setText(statusBeforeLifecycleTransition);
		}
		statusBeforeLifecycleTransition = null;
	}

	private void setLifecycleControlsDisabled(boolean disabled) {
		if (root != null) {
			root.setDisable(disabled);
		}
	}

	private void setLifecycleStatus() {
		if (statusLabel != null) {
			statusLabel.setText(getText("UI_BACKGROUND_ACTIONS_WAITING"));
		}
	}

	private void resetMainWindowState() {
		OverviewPanelFactory.clear();
		bean = null;
		root = null;
		statusLabel = null;
		dataTimestampLabel = null;
		initialCommittedAt = null;
		dataTimestampInitialized = false;
		updateProgressBar = null;
		updateProgressLabel = null;
		applicationUpdateCoordinator = null;
		versionLabel = null;
	}

	private String formatAccountNames(List<BankAccount> bankAccounts) {
		return String.join(", ", bankAccounts.stream().map(bankAccount -> formatAccountName(bankAccount)).toList());
	}

	private String formatAccountName(BankAccount bankAccount) {
		return AccountDisplay.displayName(bankAccount, "?");
	}

	private String formatBankLabel(BankAccount bankAccount) {
		String bankName = bankAccount.getBankName();
		String blz = bankAccount.getBlz();
		if (bankName != null && !bankName.isBlank() && blz != null && !blz.isBlank()) {
			return bankName + " (" + blz + ")";
		}
		if (bankName != null && !bankName.isBlank()) {
			return bankName;
		}
		return blz != null && !blz.isBlank() ? blz : formatAccountName(bankAccount);
	}

	public void storeOptionsQuietly() {
		try {
			GuiLayoutState.captureWindow(primaryStage);
			RestoreHandler.storeOptions(getOptionsMap());
		} catch (Exception e) {
			log.error("IOException: {}", e.getMessage());
		}
	}

	public void storeDataDirectory(Path directory) throws IOException {
		Map<String, String> updated = new LinkedHashMap<>(getOptionsMap());
		updated.put(EnvironmentOptions.DATA_DIRECTORY, EnvironmentOptions.dataDirectorySetting(directory));
		updated.remove("lastTenantId");
		RestoreHandler.storeOptions(updated);
		getOptionsMap().clear();
		getOptionsMap().putAll(updated);
	}

	public Map<String, String> getOptionsMap() {
		return optionsMap;
	}

	public Stage getStage() {
		return primaryStage;
	}
}
