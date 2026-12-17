package de.zft2.gbanking.gui.panel.stock;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import de.zft2.gbanking.db.dao.enu.Currency;
import de.zft2.gbanking.db.dao.enu.StockPriceBasis;
import de.zft2.gbanking.db.dao.enu.StockQuantityType;
import de.zft2.gbanking.db.dao.enu.StockQuotationType;
import de.zft2.gbanking.db.dao.enu.StockSecurityCategory;
import de.zft2.gbanking.db.dao.enu.StockSecurityState;
import de.zft2.gbanking.db.dao.enu.StockSecurityType;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.gui.KeyboardShortcutDispatcher;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.gui.panel.AbstractReadonlyDetailPanel;
import de.zft2.gbanking.gui.util.DateFormatUtils;
import de.zft2.gbanking.gui.util.DetailFormEditMode;
import de.zft2.gbanking.gui.util.FormFields;
import de.zft2.gbanking.gui.util.FormGridHelper;
import de.zft2.gbanking.gui.util.FormStyleUtils;
import de.zft2.gbanking.gui.util.FormValidation;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.service.stock.StockSecurityAdministrationService;
import de.zft2.gbanking.service.stock.StockSecurityAdministrationService.SecurityDetails;
import de.zft2.gbanking.service.stock.StockSecurityAdministrationService.SecuritySaveRequest;
import de.zft2.gbanking.util.InputRules;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Alert.AlertType;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Control;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.TextField;
import javafx.scene.control.skin.ComboBoxListViewSkin;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

public class StockSecurityDetailPanel extends AbstractReadonlyDetailPanel {

	private final StockSecurityAdministrationService service;
	private final Consumer<Integer> afterSave;
	private final Runnable afterCancel;

	private final TextField nameText = FormFields.textL();
	private final ComboBox<StockSecurityType> typeCombo = FormFields.comboM(
			FXCollections.observableArrayList(StockSecurityType.values()));
	private final ComboBox<StockSecurityState> stateCombo = FormFields.comboM(
			FXCollections.observableArrayList(StockSecurityState.values()));
	private final TextField isinText = FormFields.textM();
	private final TextField wknText = FormFields.textS();
	private final TextField tickerText = FormFields.textS();
	private final TextField marketIdentifierCodeText = FormFields.textXs();
	private final TextField issuerText = FormFields.textL();
	private final TextField domicileCountryText = FormFields.textXs();
	private final ComboBox<StockQuantityType> quantityTypeCombo = FormFields.comboM(
			FXCollections.observableArrayList(StockQuantityType.values()));
	private final ComboBox<Currency> quoteCurrencyCombo = FormFields.comboXs(
			FXCollections.observableArrayList(Currency.values()));
	private final ComboBox<StockQuotationType> quotationTypeCombo = FormFields.comboM(
			FXCollections.observableArrayList(StockQuotationType.values()));
	private final ComboBox<Currency> nominalCurrencyCombo = FormFields.comboXs(
			FXCollections.observableArrayList(Currency.values()));
	private final ComboBox<StockPriceBasis> priceBasisCombo = FormFields.comboM(
			FXCollections.observableArrayList(StockPriceBasis.values()));
	private final DatePicker maturityDatePicker = new DatePicker();
	private final TextField createdAtText = FormFields.textS();
	private final TextField updatedAtText = FormFields.textS();

	private final Button editButton = new Button(getText("UI_BUTTON_EDIT"));
	private final Button newButton = new Button(getText("UI_BUTTON_STOCK_SECURITY_NEW"));
	private final Button saveButton = new Button(getText("UI_BUTTON_SAVE"));
	private final Button cancelButton = new Button(getText("UI_BUTTON_CANCEL"));
	private final Button holdingsButton = new Button(getText("UI_STOCK_SECURITY_HOLDINGS"));
	private Consumer<SecurityDetails> holdingsHandler;

	private SecurityDetails currentSecurity;
	private boolean creatingNewSecurity;
	private final DetailFormEditMode editModeController;
	private final FormValidation validation = new FormValidation();

	public StockSecurityDetailPanel(Consumer<Integer> afterSave) {
		this(afterSave, null);
	}

	public StockSecurityDetailPanel(Consumer<Integer> afterSave, Runnable afterCancel) {
		super("UI_PANEL_STOCK_SECURITY_DETAILS");
		this.service = ServiceRegistry.getService(StockSecurityAdministrationService.class);
		this.afterSave = afterSave;
		this.afterCancel = afterCancel;
		FormGridHelper.setEqualGrowColumns(formGrid, 3);
		createFields();
		validation.add(nameText, "UI_STOCK_SECURITY_NAME", InputRules.REQUIRED)
				.add(typeCombo, "UI_STOCK_SECURITY_TYPE", () -> typeCombo.getValue() != null, "UI_VALIDATION_REQUIRED")
				.add(stateCombo, "UI_STOCK_SECURITY_STATE", () -> stateCombo.getValue() != null, "UI_VALIDATION_REQUIRED")
				.add(isinText, "UI_STOCK_COLUMN_ISIN", InputRules.ISIN)
				.add(wknText, "UI_STOCK_COLUMN_WKN", InputRules.WKN)
				.add(marketIdentifierCodeText, "UI_STOCK_SECURITY_MIC", InputRules.MIC)
				.add(domicileCountryText, "UI_STOCK_SECURITY_DOMICILE", InputRules.COUNTRY)
				.add(quantityTypeCombo, "UI_STOCK_SECURITY_QUANTITY_TYPE", () -> quantityTypeCombo.getValue() != null, "UI_VALIDATION_REQUIRED")
				.add(quoteCurrencyCombo, "UI_STOCK_SECURITY_QUOTE_CURRENCY", () -> quoteCurrencyCombo.getValue() != null, "UI_VALIDATION_REQUIRED")
				.add(quotationTypeCombo, "UI_STOCK_SECURITY_QUOTATION_TYPE", () -> quotationTypeCombo.getValue() != null, "UI_VALIDATION_REQUIRED")
				.add(nominalCurrencyCombo, "UI_STOCK_SECURITY_NOMINAL_CURRENCY",
						() -> quotationTypeCombo.getValue() != StockQuotationType.PERCENT_OF_NOMINAL
								|| nominalCurrencyCombo.getValue() != null, "UI_VALIDATION_REQUIRED")
				.add(priceBasisCombo, "UI_STOCK_SECURITY_PRICE_BASIS", () -> priceBasisCombo.getValue() != null, "UI_VALIDATION_REQUIRED")
				.add(maturityDatePicker, "UI_STOCK_SECURITY_MATURITY_DATE", false);
		configureTypeChoices();
		configureButtons();
		makeReadOnly(nameText, isinText, wknText, tickerText, marketIdentifierCodeText, issuerText,
				domicileCountryText, createdAtText, updatedAtText);
		HBox buttons = FormStyleUtils.createButtonBar(editButton, newButton, saveButton, cancelButton);
		Region spacer = new Region();
		HBox.setHgrow(spacer, Priority.ALWAYS);
		FormStyleUtils.styleButtons(holdingsButton);
		buttons.getChildren().addAll(spacer, holdingsButton);
		holdingsButton.setVisible(false);
		holdingsButton.setManaged(false);
		holdingsButton.setOnAction(event -> holdingsHandler.accept(currentSecurity));
		addContentNode(buttons);
		editModeController = new DetailFormEditMode(editableControls(), List.of(createdAtText, updatedAtText),
				List.of(newButton), List.of(editButton), List.of(saveButton, cancelButton));
		quotationTypeCombo.valueProperty().addListener((observable, previous, selected) -> updateQuotationControls());
		KeyboardShortcutDispatcher.registerForm(this, saveButton, cancelButton);
		KeyboardShortcutDispatcher.blockRefreshWhile(this, saveButton::isVisible);
		setEditMode(false);
	}

	private void createFields() {
		addFieldInline("UI_STOCK_SECURITY_NAME", nameText, 0, 0);
		addFieldInline("UI_STOCK_SECURITY_TYPE", typeCombo, 1, 0);
		addFieldInline("UI_STOCK_SECURITY_STATE", stateCombo, 2, 0);

		addFieldInline("UI_STOCK_COLUMN_ISIN", isinText, 0, 1);
		addFieldInline("UI_STOCK_COLUMN_WKN", wknText, 1, 1);
		addFieldInline("UI_STOCK_SECURITY_TICKER", tickerText, 2, 1);

		addFieldInline("UI_STOCK_SECURITY_MIC", marketIdentifierCodeText, 0, 2);
		addFieldInline("UI_STOCK_SECURITY_ISSUER", issuerText, 1, 2);
		addFieldInline("UI_STOCK_SECURITY_DOMICILE", domicileCountryText, 2, 2);

		addFieldInline("UI_STOCK_SECURITY_QUANTITY_TYPE", quantityTypeCombo, 0, 3);
		addFieldInline("UI_STOCK_SECURITY_QUOTE_CURRENCY", quoteCurrencyCombo, 1, 3);
		addFieldInline("UI_STOCK_SECURITY_QUOTATION_TYPE", quotationTypeCombo, 2, 3);

		addFieldInline("UI_STOCK_SECURITY_NOMINAL_CURRENCY", nominalCurrencyCombo, 0, 4);
		addFieldInline("UI_STOCK_SECURITY_PRICE_BASIS", priceBasisCombo, 1, 4);
		addFieldInline("UI_STOCK_SECURITY_MATURITY_DATE", maturityDatePicker, 2, 4);

		addFieldInline("UI_LABEL_CREATED_AT", createdAtText, 0, 5);
		addFieldInline("UI_LABEL_UPDATED_AT", updatedAtText, 1, 5);
	}

	private void configureButtons() {
		editButton.setOnAction(event -> setEditMode(true));
		newButton.setOnAction(event -> startNewSecurity());
		saveButton.setOnAction(event -> saveChanges());
		cancelButton.setOnAction(event -> cancelChanges());
	}

	private void configureTypeChoices() {
		typeCombo.setId("security-type");
		// Heading clicks must not trigger the skin's mouse-release popup dismissal.
		typeCombo.skinProperty().addListener((observable, previous, skin) -> {
			if (skin instanceof ComboBoxListViewSkin<?> listSkin) {
				listSkin.setHideOnClick(false);
			}
		});
		typeCombo.setCellFactory(list -> createTypeCell());
	}

	private ListCell<StockSecurityType> createTypeCell() {
		ListCell<StockSecurityType> cell = new ListCell<>() {
			@Override
			protected void updateItem(StockSecurityType type, boolean empty) {
				super.updateItem(type, empty);
				setText(null);
				setGraphic(null);
				if (empty || type == null) {
					return;
				}
				int index = typeCombo.getItems().indexOf(type);
				List<StockSecurityCategory> previous = index > 0
						? categoryPath(typeCombo.getItems().get(index - 1)) : List.of();
				List<StockSecurityCategory> path = categoryPath(type);
				VBox content = new VBox(4);
				for (int depth = 0; depth < path.size(); depth++) {
					StockSecurityCategory category = path.get(depth);
					if (!previous.contains(category)) {
						Label heading = new Label(category.getDisplayName());
						heading.getStyleClass().add("security-type-heading");
						heading.setPadding(new Insets(0, 0, 0, depth * 12.0));
						heading.setMaxWidth(Double.MAX_VALUE);
						heading.addEventHandler(MouseEvent.ANY, event -> event.consume());
						content.getChildren().add(heading);
					}
				}
				Label product = new Label(type.getDisplayName());
				product.setPadding(new Insets(0, 0, 0, path.size() * 12.0));
				content.getChildren().add(product);
				setGraphic(content);
			}
		};
		cell.setOnMouseClicked(event -> typeCombo.hide());
		return cell;
	}

	private static List<StockSecurityCategory> categoryPath(StockSecurityType type) {
		List<StockSecurityCategory> path = new ArrayList<>();
		for (StockSecurityCategory category = type.getCategory(); category != null; category = category.getParent()) {
			path.add(0, category);
		}
		return path;
	}

	public void updatePanel(SecurityDetails security) {
		creatingNewSecurity = false;
		currentSecurity = security;
		fillForm(security);
		setEditMode(false);
	}

	public void setHoldingsHandler(Consumer<SecurityDetails> handler) {
		holdingsHandler = handler;
		holdingsButton.setVisible(handler != null);
		holdingsButton.setManaged(handler != null);
	}

	public void editSecurity(SecurityDetails security) {
		updatePanel(security);
		if (security == null) {
			startNewSecurity();
		} else {
			setEditMode(true);
		}
	}

	private void startNewSecurity() {
		creatingNewSecurity = true;
		clearForm();
		typeCombo.setValue(StockSecurityType.UNKNOWN);
		stateCombo.setValue(StockSecurityState.ACTIVE);
		quantityTypeCombo.setValue(StockQuantityType.UNITS);
		quoteCurrencyCombo.setValue(Currency.EUR);
		quotationTypeCombo.setValue(StockQuotationType.ABSOLUTE);
		setEditMode(true);
		nameText.requestFocus();
	}

	private void saveChanges() {
		try {
			String error = validation.error();
			if (error != null) {
				throw new GBankingException(error);
			}
			SecurityDetails saved = service.save(new SecuritySaveRequest(
					creatingNewSecurity ? null : currentSecurity.securityId(), nameText.getText(), issuerText.getText(),
					domicileCountryText.getText(), maturityDatePicker.getValue(), typeCombo.getValue(),
					quantityTypeCombo.getValue(), nominalCurrencyCombo.getValue(), quoteCurrencyCombo.getValue(),
					quotationTypeCombo.getValue(), priceBasisCombo.getValue(), stateCombo.getValue(),
					isinText.getText(), wknText.getText(), tickerText.getText(), marketIdentifierCodeText.getText()));
			currentSecurity = saved;
			creatingNewSecurity = false;
			fillForm(saved);
			setEditMode(false);
			if (afterSave != null) {
				afterSave.accept(saved.securityId());
			}
		} catch (GBankingException exception) {
			DialogWindowSupport.showAlert(getOwnerWindow(), AlertType.WARNING, exception.getMessage());
		}
	}

	private void cancelChanges() {
		creatingNewSecurity = false;
		fillForm(currentSecurity);
		setEditMode(false);
		if (afterCancel != null) {
			afterCancel.run();
		}
	}

	private void fillForm(SecurityDetails security) {
		if (security == null) {
			clearForm();
			return;
		}
		updateTitle(security.name());
		nameText.setText(security.name());
		typeCombo.setValue(security.securityType());
		stateCombo.setValue(security.securityState());
		isinText.setText(security.isin());
		wknText.setText(security.wkn());
		tickerText.setText(security.ticker());
		marketIdentifierCodeText.setText(security.marketIdentifierCode());
		issuerText.setText(security.issuer());
		domicileCountryText.setText(security.domicileCountry());
		quantityTypeCombo.setValue(security.quantityType());
		quoteCurrencyCombo.setValue(security.quoteCurrency());
		quotationTypeCombo.setValue(security.quotationType());
		nominalCurrencyCombo.setValue(security.nominalCurrency());
		priceBasisCombo.setValue(security.priceBasis());
		maturityDatePicker.setValue(security.maturityDate());
		createdAtText.setText(DateFormatUtils.formatDateTime(security.createdAt()));
		updatedAtText.setText(DateFormatUtils.formatDateTime(security.updatedAt()));
	}

	private void clearForm() {
		resetTitle();
		nameText.clear();
		isinText.clear();
		wknText.clear();
		tickerText.clear();
		marketIdentifierCodeText.clear();
		issuerText.clear();
		domicileCountryText.clear();
		createdAtText.clear();
		updatedAtText.clear();
		typeCombo.setValue(null);
		stateCombo.setValue(null);
		quantityTypeCombo.setValue(null);
		quoteCurrencyCombo.setValue(null);
		quotationTypeCombo.setValue(null);
		nominalCurrencyCombo.setValue(null);
		priceBasisCombo.setValue(null);
		maturityDatePicker.setValue(null);
	}

	private void setEditMode(boolean editMode) {
		editModeController.apply(editMode, currentSecurity != null);
		holdingsButton.setDisable(currentSecurity == null || creatingNewSecurity);
		updateQuotationControls();
	}

	private void updateQuotationControls() {
		boolean editMode = saveButton.isVisible();
		boolean percentage = quotationTypeCombo.getValue() == StockQuotationType.PERCENT_OF_NOMINAL;
		if (editMode && percentage) {
			quantityTypeCombo.setValue(StockQuantityType.NOMINAL);
		}
		quantityTypeCombo.setDisable(!editMode || percentage);
		priceBasisCombo.setDisable(!editMode || !percentage);
		FormStyleUtils.setReadOnlyStyle(!editMode || percentage, quantityTypeCombo);
		FormStyleUtils.setReadOnlyStyle(!editMode || !percentage, priceBasisCombo);
		if (!percentage) {
			priceBasisCombo.setValue(null);
		}
	}

	private List<Control> editableControls() {
		return List.of(nameText, typeCombo, stateCombo, isinText, wknText, tickerText,
				marketIdentifierCodeText, issuerText, domicileCountryText, quantityTypeCombo,
				quoteCurrencyCombo, quotationTypeCombo, nominalCurrencyCombo, priceBasisCombo, maturityDatePicker);
	}
}
