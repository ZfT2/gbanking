package de.zft2.gbanking.gui.panel.bankaccess;

import static de.zft2.gbanking.util.TextValues.hasText;
import static de.zft2.gbanking.util.TextValues.nullToEmpty;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import de.zft2.gbanking.db.dao.BankAccess;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.enu.BankAccessType;
import de.zft2.gbanking.gui.BackgroundActionCoordinator;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.gui.dialog.stock.StockPortfolioAssignmentCoordinator;
import de.zft2.gbanking.gui.enu.ButtonContext;
import de.zft2.gbanking.gui.GuiLayoutState;
import de.zft2.gbanking.gui.panel.BasePanel;
import de.zft2.gbanking.gui.panel.overview.BankAccessOverviewPanel;
import de.zft2.gbanking.gui.util.FxTableUtils;
import de.zft2.gbanking.gui.util.FxNodeSupport;
import de.zft2.gbanking.gui.util.FormValidation;
import de.zft2.gbanking.util.InputRules;
import de.zft2.gbanking.gui.util.TableColumnFactory;
import de.zft2.gbanking.paypal.PaypalSupport;
import de.zft2.gbanking.service.bankaccess.BankAccessService;
import de.zft2.gbanking.service.bankaccess.BankAccessSetupResult;
import de.zft2.gbanking.service.bankaccess.BankAccountClosureService;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.service.HbciSessionRunner;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Alert.AlertType;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

final class BankAccessDialogHolder extends BasePanel {

	private static final String UI_WARNING_BANK_ACCESS_DELETE = "UI_WARNING_BANK_ACCESS_DELETE";

	private static final double STEP1_WIDTH = 420;
	private static final double STEP1_HEIGHT = 340;
	private static final double STEP2_WIDTH = 900;
	private static final double STEP2_HEIGHT = 600;
	private static final double DIALOG_SPACING = 10;

	private final ButtonContext buttonContext;
	private final BankAccessOverviewPanel overviewPanel;
	private BankAccess currentBankAccess;

	BankAccessDialogHolder(ButtonContext buttonContext, BankAccessOverviewPanel overviewPanel) {
		this.buttonContext = buttonContext;
		this.overviewPanel = overviewPanel;
		this.currentBankAccess = overviewPanel.getCurrentBankAccess();
	}

	void showDialog() {
		switch (buttonContext) {
		case BUTTON_NEW, BUTTON_EDIT -> showWizardDialog();
		case BUTTON_DELETE -> showDeleteConfirmationDialog();
		default -> throw new IllegalStateException("Unsupported buttonContext: " + buttonContext);
		}
	}

	boolean showManualEditConfirmationDialog() {
		return DialogWindowSupport.showConfirmation(getOwnerWindow(), AlertType.WARNING, getText("UI_BUTTON_BANK_ACCESS_EDIT"),
				getText("UI_WARNING_BANK_ACCESS_EDIT_MANUAL"), new Label(getText("UI_QUESTION_BANK_ACCESS_EDIT_MANUAL")), ButtonType.OK,
				ButtonType.CANCEL);
	}

	void showRequiredFieldsWarningDialog() {
		showWarningMessageDialog("UI_WARNING_BANK_ACCESS_REQUIRED_FIELDS_TITLE", "UI_WARNING_BANK_ACCESS_REQUIRED_FIELDS_HEADER",
				"UI_WARNING_BANK_ACCESS_REQUIRED_FIELDS_TEXT");
	}

	void showInvalidPortWarningDialog() {
		showWarningMessageDialog("UI_WARNING_BANK_ACCESS_INVALID_PORT_TITLE", "UI_WARNING_BANK_ACCESS_INVALID_PORT_HEADER",
				"UI_WARNING_BANK_ACCESS_INVALID_PORT_TEXT");
	}

	private void showWizardDialog() {
		Stage dialog = createDialogStage(buttonContext.getHeadline());
		dialog.setScene(new Scene(createStep1(dialog), STEP1_WIDTH, STEP1_HEIGHT));
		dialog.showAndWait();
	}

	private Stage createDialogStage(String title) {
		return DialogWindowSupport.createModalStageWithTitle(null, title);
	}

	VBox createStep1(Stage dialog) {
		ComboBox<String> bankCombo = new ComboBox<>(FXCollections.observableArrayList(PaypalSupport.DISPLAY_NAME));
		bankCombo.setEditable(true);
		TextField userNameText = new TextField("");
		PasswordField pinText = new PasswordField();
		TextField apiUsernameText = new TextField();
		TextField apiSignatureText = new PasswordField();
		FormValidation validation = new FormValidation().add(bankCombo.getEditor(), "UI_LABEL_BLZ", InputRules.REQUIRED)
				.add(userNameText, "UI_LABEL_USER", InputRules.REQUIRED).add(pinText, "UI_LABEL_PIN", InputRules.REQUIRED)
				.add(apiUsernameText, "UI_LABEL_PAYPAL_API_USERNAME",
						() -> !apiUsernameText.isVisible() || !apiUsernameText.getText().isBlank(), "UI_VALIDATION_REQUIRED")
				.add(apiSignatureText, "UI_LABEL_PAYPAL_API_SIGNATURE",
						() -> !apiSignatureText.isVisible() || !apiSignatureText.getText().isBlank(), "UI_VALIDATION_REQUIRED");

		if (buttonContext == ButtonContext.BUTTON_EDIT && currentBankAccess != null) {
			boolean paypal = PaypalSupport.isPaypal(currentBankAccess);
			bankCombo.getEditor().setText(paypal ? PaypalSupport.DISPLAY_NAME : currentBankAccess.getFints().getBlz());
			userNameText.setText(paypal ? currentBankAccess.getPaypal().getUserId() : currentBankAccess.getFints().getUserId());
			apiUsernameText.setText(currentBankAccess.getPaypal().getApiUsername());
			apiSignatureText.setText(currentBankAccess.getPaypal().getApiSignature());
		}

		Label userLabel = new Label();
		Label pinLabel = new Label();
		Label apiUsernameLabel = new Label(getText("UI_LABEL_PAYPAL_API_USERNAME"));
		Label apiSignatureLabel = new Label(getText("UI_LABEL_PAYPAL_API_SIGNATURE"));
		GridPane grid = createDefaultGrid();
		grid.add(new Label(getText("UI_LABEL_BLZ")), 0, 0);
		grid.add(bankCombo, 1, 0);
		grid.add(userLabel, 0, 1);
		grid.add(userNameText, 1, 1);
		grid.add(pinLabel, 0, 2);
		grid.add(pinText, 1, 2);
		grid.add(apiUsernameLabel, 0, 3);
		grid.add(apiUsernameText, 1, 3);
		grid.add(apiSignatureLabel, 0, 4);
		grid.add(apiSignatureText, 1, 4);

		Runnable updateFields = () -> {
			updateCredentialFields(bankCombo.getEditor().getText(), userLabel, pinLabel, apiUsernameLabel,
					apiUsernameText, apiSignatureLabel, apiSignatureText);
			validation.refresh();
		};
		bankCombo.valueProperty().addListener((observable, oldValue, newValue) -> updateFields.run());
		bankCombo.getEditor().textProperty().addListener((observable, oldValue, newValue) -> updateFields.run());
		updateFields.run();

		Button okButton = new Button(getText("UI_BUTTON_OK"));
		Button cancelButton = new Button(getText("UI_BUTTON_CANCEL"));
		Hyperlink manualLink = new Hyperlink(getText("UI_LINK_BANK_ACCESS_MANUAL_NEW"));
		manualLink.setId("manual-bank-access");
		manualLink.visibleProperty().bind(apiUsernameText.visibleProperty().not());
		manualLink.managedProperty().bind(manualLink.visibleProperty());
		CredentialFields credentialFields = new CredentialFields(bankCombo, userNameText, pinText, apiUsernameText, apiSignatureText);
		okButton.setOnAction(e -> {
			String error = validation.error();
			if (error == null) {
				submitBankAccess(dialog, credentialFields, okButton, cancelButton, manualLink);
			} else {
				DialogWindowSupport.showAlert(dialog, AlertType.WARNING, error);
			}
		});
		manualLink.setOnAction(e -> {
			BankAccess access = createBankAccess(credentialFields, bankCombo.getEditor().getText(), false);
			HbciSessionRunner.clearSecret(access.getPin());
			access.setPin(null);
			pinText.clear();
			showManualSetup(dialog, access);
		});

		cancelButton.setOnAction(e -> dialog.close());

		Region spacer = new Region();
		HBox.setHgrow(spacer, Priority.ALWAYS);
		HBox header = new HBox(DIALOG_SPACING, new Label(getText("UI_BANK_ACCESS_DIALOG_DATA")), spacer, manualLink);
		header.setAlignment(Pos.CENTER_LEFT);
		return createDialogRoot(header, grid, createButtonBar(okButton, cancelButton));
	}

	private void submitBankAccess(Stage dialog, CredentialFields fields, ButtonBase... buttons) {
		String bankChoice = fields.bank().getEditor().getText();
		boolean paypal = PaypalSupport.isPaypalChoice(bankChoice);
		if (!hasRequiredCredentials(paypal, bankChoice, fields.userName().getText(), fields.pin().getText(),
				fields.apiUsername().getText(), fields.apiSignature().getText())) {
			showRequiredFieldsWarningDialog();
			return;
		}
		BankAccess bankAccess = createBankAccess(fields, bankChoice, paypal);
		fields.pin().clear();
		startBankAccessTask(dialog, bankAccess, buttons);
	}

	private BankAccess createBankAccess(CredentialFields fields, String bankChoice, boolean paypal) {
		BankAccess bankAccess = paypal ? new BankAccess()
				: ServiceRegistry.getService(BankAccessService.class).prepareBankAccessSetup(bankChoice);
		bankAccess.setAccessType(paypal ? BankAccessType.PAYPAL : BankAccessType.HBCI);
		bankAccess.setPin(fields.pin().getText().toCharArray());
		if (paypal) {
			bankAccess.getPaypal().setUserId(fields.userName().getText());
			bankAccess.getPaypal().setApiUsername(fields.apiUsername().getText().trim());
			bankAccess.getPaypal().setApiSignature(fields.apiSignature().getText().trim());
		} else {
			if (!Objects.equals(bankAccess.getFints().getUserId(), fields.userName().getText())) {
				bankAccess.getFints().setUpd(null);
				bankAccess.getFints().setUpdVersion("0");
				bankAccess.getFints().setSysId("0");
				bankAccess.getFints().setAllowedTwostepMechanisms(List.of());
			}
			bankAccess.getFints().setBlz(bankChoice.trim());
			bankAccess.getFints().setUserId(fields.userName().getText());
		}
		return bankAccess;
	}

	private void showManualSetup(Stage dialog, BankAccess bankAccess) {
		ManualBankAccessForm form = new ManualBankAccessForm(bankAccess);
		Button connect = new Button(getText("UI_BUTTON_OK"));
		Button cancel = new Button(getText("UI_BUTTON_CANCEL"));
		connect.setOnAction(event -> {
			String error = form.validationError();
			if (error != null) {
				DialogWindowSupport.showAlert(dialog, AlertType.WARNING, getText(error));
				return;
			}
			form.applyTo(bankAccess);
			form.clearPin();
			startBankAccessTask(dialog, bankAccess, connect, cancel);
		});
		cancel.setOnAction(event -> dialog.close());
		ScrollPane scroll = new ScrollPane(form);
		scroll.setFitToWidth(true);
		Label hint = new Label(getText("UI_BANK_ACCESS_MANUAL_HINT"));
		hint.setWrapText(true);
		VBox root = createDialogRoot(getText("UI_BUTTON_BANK_ACCESS_MANUAL_NEW"),
				hint, scroll, createButtonBar(connect, cancel));
		VBox.setVgrow(scroll, Priority.ALWAYS);
		dialog.setScene(new Scene(root, 760, 640));
	}

	private void startBankAccessTask(Stage dialog, BankAccess bankAccess, ButtonBase... buttons) {
		if (bankAccess.getAccessType() == BankAccessType.HBCI) {
			bankAccess.setId(0);
		}
		boolean active = bankAccess.isActive();
		for (ButtonBase button : buttons) {
			button.setDisable(true);
		}
		dialog.setOnCloseRequest(event -> event.consume());
		Runnable finished = () -> {
			if (bankAccess.getAccessType() == BankAccessType.HBCI) {
				bankAccess.setActive(active);
			}
			HbciSessionRunner.clearSecret(bankAccess.getPin());
			for (ButtonBase button : buttons) {
				button.setDisable(false);
			}
			dialog.setOnCloseRequest(null);
		};
		Task<BankAccessSetupResult> task = BackgroundActionCoordinator
				.newTask(() -> ServiceRegistry.getService(BankAccessService.class).addNewBankAccessWithResult(bankAccess));
		task.setOnSucceeded(event -> {
			finished.run();
			if (task.getValue().successful()) {
				promptForPaypalAccountLink(dialog, bankAccess);
				dialog.setScene(new Scene(createStep2(dialog, bankAccess), STEP2_WIDTH, STEP2_HEIGHT));
			} else {
				showSetupFailure(dialog, bankAccess, task.getValue());
			}
		});
		task.setOnFailed(event -> {
			finished.run();
			Throwable failure = task.getException();
			showSetupFailure(dialog, bankAccess, failure != null ? BankAccessSetupResult.failure(failure)
					: new BankAccessSetupResult(false, null, false));
		});
		task.setOnCancelled(event -> {
			if (bankAccess.getPin() != null) {
				Arrays.fill(bankAccess.getPin(), '\0');
			}
			finished.run();
		});
		if (!BackgroundActionCoordinator.getInstance().start(task, "gbanking-add-bank-access")) {
			HbciSessionRunner.clearSecret(bankAccess.getPin());
			finished.run();
		}
	}

	private void showSetupFailure(Stage dialog, BankAccess access, BankAccessSetupResult result) {
		String message = hasText(result.error()) ? result.error() : getText("ERROR_BANK_ACCESS_SAVE");
		if (result.manualSetupAvailable() && !PaypalSupport.isPaypal(access)) {
			ButtonType manual = new ButtonType(getText("UI_BUTTON_BANK_ACCESS_MANUAL_NEW"));
			if (DialogWindowSupport.showChoice(dialog, AlertType.WARNING, getText("ERROR_BANK_ACCESS_SAVE"), null,
					message, manual, ButtonType.CLOSE).filter(choice -> choice.equals(manual)).isPresent()) {
				showManualSetup(dialog, access);
			}
		} else {
			DialogWindowSupport.showAlert(dialog, AlertType.WARNING, message);
		}
	}

	private void promptForPaypalAccountLink(Stage owner, BankAccess bankAccess) {
		if (!PaypalSupport.isPaypal(bankAccess) || bankAccess.getAccounts() == null || bankAccess.getAccounts().isEmpty()
				|| bankAccess.getAccounts().get(0).getId() > 0) {
			return;
		}

		BankAccessService bankAccessService = ServiceRegistry.getService(BankAccessService.class);
		List<BankAccount> candidates = bankAccessService.getLinkablePaypalAccounts();
		if (candidates.isEmpty()) {
			return;
		}

		BankAccount newAccountChoice = new BankAccount();
		newAccountChoice.setAccountName(getText("UI_PAYPAL_ACCOUNT_LINK_NEW"));
		List<BankAccount> choices = new ArrayList<>();
		choices.add(newAccountChoice);
		choices.addAll(candidates);
		DialogWindowSupport.showSelection(owner, getText("UI_PAYPAL_ACCOUNT_LINK_TITLE"), getText("UI_PAYPAL_ACCOUNT_LINK_HEADER"),
				getText("UI_PAYPAL_ACCOUNT_LINK_PROMPT"), newAccountChoice, choices)
				.filter(account -> account.getId() > 0)
				.ifPresent(account -> bankAccessService.linkPaypalAccount(bankAccess, account));
	}

	private record CredentialFields(ComboBox<String> bank, TextField userName, PasswordField pin, TextField apiUsername,
			TextField apiSignature) {
	}

	private void updateCredentialFields(String bankValue, Label userLabel, Label pinLabel, Label apiUsernameLabel, TextField apiUsernameText,
			Label apiSignatureLabel, TextField apiSignatureText) {
		boolean paypal = PaypalSupport.isPaypalChoice(bankValue);
		userLabel.setText(getText(paypal ? "UI_LABEL_PAYPAL_EMAIL" : "UI_LABEL_USER"));
		pinLabel.setText(getText(paypal ? "UI_LABEL_PAYPAL_API_PASSWORD" : "UI_LABEL_PIN"));
		FxNodeSupport.setVisibleManaged(apiUsernameLabel, paypal);
		FxNodeSupport.setVisibleManaged(apiUsernameText, paypal);
		FxNodeSupport.setVisibleManaged(apiSignatureLabel, paypal);
		FxNodeSupport.setVisibleManaged(apiSignatureText, paypal);
	}

	private boolean hasRequiredCredentials(boolean paypal, String bank, String user, String password, String apiUsername, String apiSignature) {
		return hasText(bank) && hasText(user) && hasText(password) && (!paypal || hasText(apiUsername) && hasText(apiSignature));
	}

	private VBox createStep2(Stage dialog, BankAccess bankAccess) {
		Label accountsLabel = new Label(getText("UI_BANK_ACCESS_DIALOG_ACCOUNTS_LABEL"));

		ObservableList<BankAccount> accountItems = FXCollections.observableArrayList(getAccounts(bankAccess));
		accountItems.forEach(account -> account.setSelected(true));

		TableView<BankAccount> accountTable = new TableView<>(accountItems);
		accountTable.setEditable(true);
		accountTable.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
		accountTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

		TableColumn<BankAccount, Boolean> selectedCol = FxTableUtils.createSelectAllSelectionColumn(getText("UI_TABLE_SELECT_ALL"), accountItems,
				account -> account.isSelected(), (account, selected) -> account.setSelected(selected));
		TableColumn<BankAccount, String> nameCol = TableColumnFactory.createTextColumn(getText("UI_TABLE_ACCOUNT_NAME"), BankAccount::getAccountName, 180, 220);
		TableColumn<BankAccount, String> ibanCol = TableColumnFactory.createTextColumn(getText("UI_TABLE_IBAN"), BankAccount::getIban, 220, 260);
		TableColumn<BankAccount, String> bankCol = TableColumnFactory.createTextColumn(getText("UI_TABLE_BANK"), BankAccount::getBankName, 140, 180);
		TableColumn<BankAccount, String> currencyCol = TableColumnFactory.createFixedTextColumn(getText("UI_LABEL_CURRENCY"),
				account -> account.getCurrency() != null ? account.getCurrency() : "", 80);

		accountTable.getColumns().setAll(List.of(selectedCol, nameCol, ibanCol, bankCol, currencyCol));
		GuiLayoutState.configureTable(accountTable, "dialog.bankAccessAccounts");
		bankAccess.setReturnedAccounts(accountItems);
		MissingBankAccountsPane missingAccounts = new MissingBankAccountsPane(bankAccess);

		Button okButton = new Button(getText("UI_BUTTON_OK"));
		Button cancelButton = new Button(getText("UI_BUTTON_CANCEL"));

		okButton.setOnAction(e -> {
			try {
				saveReviewedAccounts(dialog, bankAccess, accountItems, missingAccounts);
			} catch (RuntimeException exception) {
				DialogWindowSupport.showAlert(dialog, AlertType.WARNING, exception.getMessage());
			}
		});

		cancelButton.setOnAction(e -> dialog.close());

		VBox root = createDialogRoot(getText("UI_BANK_ACCESS_DIALOG_ACCOUNTS_TITLE"), accountsLabel, accountTable, missingAccounts,
				createButtonBar(okButton, cancelButton));
		VBox.setVgrow(accountTable, Priority.ALWAYS);
		return root;
	}

	private void saveReviewedAccounts(Stage dialog, BankAccess bankAccess, List<BankAccount> accountItems, MissingBankAccountsPane missingAccounts) {
		Map<Integer, LocalDate> dates = missingAccounts.getClosureDates();
		List<BankAccount> selectedAccounts = accountItems.stream().filter(BankAccount::isSelected).toList();
		StockPortfolioAssignmentCoordinator assignmentCoordinator = new StockPortfolioAssignmentCoordinator(selectedAccounts);
		if (!assignmentCoordinator.chooseAssignments(dialog)) {
			return;
		}
		bankAccess.setAccounts(new ArrayList<>(selectedAccounts));

		BankAccessService bankAccessService = ServiceRegistry.getService(BankAccessService.class);
		dbController.executeInTransaction(() -> {
			if (!bankAccessService.saveBankAccessAccountsToDB(bankAccess)) {
				throw new GBankingException(getText("ERROR_BANK_ACCESS_SAVE"));
			}
			ServiceRegistry.getService(BankAccountClosureService.class).saveClosureDates(dates);
			assignmentCoordinator.persistAssignments();
		});
		overviewPanel.getBankAccessListPanel().refreshModelBankAccess();
		dialog.close();
	}

	private VBox createDialogRoot(String titleKey, Node... content) {
		return createDialogRoot(new Label(titleKey), content);
	}

	private VBox createDialogRoot(Node title, Node... content) {
		VBox root = new VBox(DIALOG_SPACING);
		root.setPadding(new Insets(10));
		root.getChildren().add(title);
		root.getChildren().addAll(content);
		return root;
	}

	private HBox createButtonBar(Button... buttons) {
		return new HBox(DIALOG_SPACING, buttons);
	}

	private void showDeleteConfirmationDialog() {
		if (DialogWindowSupport.showConfirmation(getOwnerWindow(), AlertType.WARNING, buttonContext.getHeadline(), getText(UI_WARNING_BANK_ACCESS_DELETE),
				createDeleteDialogContent(), ButtonType.OK, ButtonType.CANCEL)) {
			deleteCurrentBankAccess();
		}
	}

	private Node createDeleteDialogContent() {
		VBox content = new VBox(DIALOG_SPACING, createBankAccessInfoGrid(), new Label(getText("UI_QUESTION_BANK_ACCESS_DELETE")));
		content.setPadding(new Insets(5, 0, 0, 0));
		return content;
	}

	private GridPane createBankAccessInfoGrid() {
		String identifier = null;
		String userId = null;
		if (currentBankAccess != null) {
			identifier = switch (currentBankAccess.getAccessType()) {
			case HBCI -> currentBankAccess.getFints().getBlz();
			case PAYPAL -> PaypalSupport.DISPLAY_NAME;
			case ENABLEBANKING -> currentBankAccess.getEnablebanking().getAspspName();
			};
			userId = switch (currentBankAccess.getAccessType()) {
			case HBCI -> currentBankAccess.getFints().getUserId();
			case PAYPAL -> currentBankAccess.getPaypal().getUserId();
			case ENABLEBANKING -> null;
			};
		}
		Label blzValue = new Label(nullToEmpty(identifier));
		Label userValue = new Label(nullToEmpty(userId));

		GridPane grid = createDefaultGrid();
		grid.setPadding(Insets.EMPTY);
		grid.add(new Label(getText("UI_LABEL_BANK")), 0, 0);
		grid.add(blzValue, 1, 0);
		grid.add(new Label(getText("UI_LABEL_USER")), 0, 1);
		grid.add(userValue, 1, 1);
		return grid;
	}

	private GridPane createDefaultGrid() {
		GridPane grid = new GridPane(10, 6);
		grid.setPadding(new Insets(10));
		return grid;
	}

	private void showWarningMessageDialog(String titleKey, String headerKey, String contentKey) {
		DialogWindowSupport.showAlert(getOwnerWindow(), AlertType.WARNING, getText(titleKey), getText(headerKey), getText(contentKey));
	}

	private void deleteCurrentBankAccess() {
		if (currentBankAccess == null) {
			return;
		}

		BankAccessService bankAccessService = ServiceRegistry.getService(BankAccessService.class);
		if (bankAccessService.deleteBankAccessFromDB(currentBankAccess)) {
			currentBankAccess = null;
			overviewPanel.setCurrentBankAccess(null);
			overviewPanel.getBankAccessListPanel().refreshModelBankAccess();
			showWarningMessageDialog("UI_BUTTON_BANK_ACCESS_DELETE", UI_WARNING_BANK_ACCESS_DELETE, "UI_INFO_BANK_ACCESS_DELETE_SUCCESS");
		} else {
			showWarningMessageDialog("UI_BUTTON_BANK_ACCESS_DELETE", UI_WARNING_BANK_ACCESS_DELETE, "ERROR_BANK_ACCESS_DELETE");
		}
	}

	private List<BankAccount> getAccounts(BankAccess bankAccess) {
		if (bankAccess.getAccounts() == null) {
			return List.of();
		}
		return bankAccess.getAccounts();
	}
}
