package de.zft2.gbanking.gui.panel.action;

import de.zft2.gbanking.BaseMessages;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.gui.util.FormValidation;
import de.zft2.gbanking.paypal.PaypalSupport;
import de.zft2.gbanking.util.InputRules;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.stage.Stage;
import javafx.stage.Window;

public class PinAskDialog implements BaseMessages {

	private final Window parentWindow;
	private String bankCode;
	private String bankName;
	private char[] pin;

	public PinAskDialog(Window parentWindow) {
		this.parentWindow = parentWindow;
	}

	public char[] requestPin(String bankCode, String bankName) {
		setBankInfo(bankCode, bankName);
		createNewPinAskDialog().showAndWait();
		return getPin();
	}

	public Stage createNewPinAskDialog() {
		pin = null;
		boolean paypal = PaypalSupport.isPaypalChoice(bankCode);
		Stage dialog = DialogWindowSupport.createModalStage(parentWindow, paypal ? "UI_DIALOG_PAYPAL_PASSWORD_TITLE" : "UI_DIALOG_PIN_TITLE");

		GridPane grid = new GridPane(10, 8);

		Label bankLabel = new Label(getText("UI_DIALOG_PIN_BANK", getBankCodeForDisplay(), getBankNameForDisplay()));
		Label pinLabel = new Label(getText(paypal ? "UI_LABEL_PAYPAL_API_PASSWORD" : "UI_LABEL_PIN"));
		PasswordField pinField = new PasswordField();
		FormValidation validation = new FormValidation().add(pinField, paypal ? "UI_LABEL_PAYPAL_API_PASSWORD" : "UI_LABEL_PIN",
				new InputRules.Rule(value -> value, value -> !value.isEmpty(), "UI_VALIDATION_REQUIRED"));

		Button okButton = new Button(getText("UI_BUTTON_OK"));
		Button cancelButton = new Button(getText("UI_BUTTON_CANCEL"));

		okButton.setDefaultButton(true);
		okButton.setOnAction(e -> {
			String error = validation.error();
			if (error != null) {
				DialogWindowSupport.showAlert(dialog, javafx.scene.control.Alert.AlertType.WARNING, error);
				return;
			}
			pin = pinField.getText() != null ? pinField.getText().toCharArray() : null;
			dialog.close();
		});

		cancelButton.setCancelButton(true);
		cancelButton.setOnAction(e -> {
			pin = null;
			dialog.close();
		});

		grid.add(bankLabel, 0, 0, 2, 1);
		grid.add(pinLabel, 0, 1);
		grid.add(pinField, 1, 1);
		grid.add(new HBox(10, okButton, cancelButton), 1, 2);

		dialog.setScene(DialogWindowSupport.createScene(DialogWindowSupport.createDialogRoot(grid), 360, 160));
		return dialog;
	}

	public void setBankInfo(String bankCode, String bankName) {
		this.bankCode = bankCode;
		this.bankName = bankName;
	}

	public char[] getPin() {
		return pin;
	}

	private String getBankCodeForDisplay() {
		return bankCode != null ? bankCode : "";
	}

	private String getBankNameForDisplay() {
		return bankName != null ? bankName : "";
	}
}
