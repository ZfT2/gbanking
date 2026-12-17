package de.zft2.gbanking.gui.dialog.tenant;

import java.util.Arrays;
import java.util.List;

import de.zft2.gbanking.BaseMessages;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.gui.util.FormValidation;
import de.zft2.gbanking.tenant.TenantProfile;
import de.zft2.gbanking.tenant.TenantStore;
import de.zft2.gbanking.util.InputRules;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.stage.Stage;
import javafx.stage.Window;

final class TenantEditDialog implements BaseMessages {

	private final Window parentWindow;
	private final TenantStore tenantStore;

	private static final class SaveRequest {
		private boolean editMode;
		private TenantProfile tenant;
		private TextField usernameField;
		private PasswordField oldPasswordField;
		private PasswordField passwordField;
		private PasswordField confirmPasswordField;
		private Label errorLabel;
		private TenantProfile[] result;
		private Stage dialog;
		private FormValidation validation;
	}

	TenantEditDialog(Window parentWindow, TenantStore tenantStore) {
		this.parentWindow = parentWindow;
		this.tenantStore = tenantStore;
	}

	TenantProfile showCreateDialog() {
		return showDialog(null);
	}

	TenantProfile showEditDialog(TenantProfile tenant) {
		return showDialog(tenant);
	}

	private TenantProfile showDialog(TenantProfile tenant) {
		boolean editMode = tenant != null;
		Stage dialog = DialogWindowSupport.createModalStage(parentWindow, editMode ? "UI_DIALOG_TENANT_EDIT_TITLE" : "UI_DIALOG_TENANT_CREATE_TITLE");

		GridPane grid = new GridPane(10, 8);

		TextField usernameField = new TextField(editMode ? tenant.username() : "");
		PasswordField oldPasswordField = new PasswordField();
		PasswordField passwordField = new PasswordField();
		PasswordField confirmPasswordField = new PasswordField();
		Label errorLabel = new Label();
		errorLabel.setStyle("-fx-text-fill: #b00020;");
		errorLabel.setWrapText(true);

		grid.add(new Label(getText("UI_LABEL_TENANT_USERNAME")), 0, 0);
		grid.add(usernameField, 1, 0);

		int row = 1;
		if (editMode) {
			grid.add(new Label(getText("UI_LABEL_TENANT_OLD_PASSWORD")), 0, row);
			grid.add(oldPasswordField, 1, row++);
		}

		grid.add(new Label(getText(editMode ? "UI_LABEL_TENANT_NEW_PASSWORD" : "UI_LABEL_TENANT_PASSWORD")), 0, row);
		grid.add(passwordField, 1, row++);
		grid.add(new Label(getText(editMode ? "UI_LABEL_TENANT_NEW_PASSWORD_REPEAT" : "UI_LABEL_TENANT_PASSWORD_REPEAT")), 0, row);
		grid.add(confirmPasswordField, 1, row++);
		grid.add(errorLabel, 0, row, 2, 1);

		Button saveButton = new Button(getText("UI_BUTTON_SAVE"));
		Button cancelButton = new Button(getText("UI_BUTTON_CANCEL"));
		saveButton.setDefaultButton(true);
		cancelButton.setCancelButton(true);

		final TenantProfile[] result = new TenantProfile[1];
		SaveRequest saveRequest = new SaveRequest();
		saveRequest.editMode = editMode;
		saveRequest.tenant = tenant;
		saveRequest.usernameField = usernameField;
		saveRequest.oldPasswordField = oldPasswordField;
		saveRequest.passwordField = passwordField;
		saveRequest.confirmPasswordField = confirmPasswordField;
		saveRequest.errorLabel = errorLabel;
		saveRequest.result = result;
		saveRequest.dialog = dialog;
		List<TenantProfile> tenants = tenantStore.getTenants();
		saveRequest.validation = new FormValidation()
				.add(usernameField, "UI_LABEL_TENANT_USERNAME",
						new InputRules.Rule(String::trim, value -> !value.isBlank(), "UI_VALIDATION_REQUIRED"))
				.add(usernameField, "UI_LABEL_TENANT_USERNAME",
						new InputRules.Rule(String::trim, value -> !TenantStore.DEMO_USERNAME.equalsIgnoreCase(value)
								|| editMode && TenantStore.DEMO_USERNAME.equalsIgnoreCase(tenant.username()),
								"UI_ERROR_TENANT_USERNAME_RESERVED_DEMO"))
				.add(usernameField, "UI_LABEL_TENANT_USERNAME",
						new InputRules.Rule(String::trim, value -> tenants.stream().noneMatch(existing ->
								existing.username().equalsIgnoreCase(value) && (!editMode || !existing.id().equals(tenant.id()))),
								"UI_ERROR_TENANT_USERNAME_DUPLICATE"))
				.add(passwordField, "UI_LABEL_TENANT_PASSWORD",
						new InputRules.Rule(value -> value, value -> editMode || !value.isEmpty(), "UI_VALIDATION_REQUIRED"))
				.add(confirmPasswordField, "UI_LABEL_TENANT_PASSWORD_REPEAT",
						new InputRules.Rule(value -> value, value -> value.equals(passwordField.getText()), "UI_ERROR_TENANT_PASSWORD_MISMATCH"));
		if (editMode) {
			saveRequest.validation.add(oldPasswordField, "UI_LABEL_TENANT_OLD_PASSWORD",
					new InputRules.Rule(value -> value, value -> !value.isEmpty(), "UI_VALIDATION_REQUIRED"));
		}
		saveButton.setOnAction(event -> handleSave(saveRequest));

		cancelButton.setOnAction(event -> dialog.close());

		var buttonBar = DialogWindowSupport.createButtonBar(saveButton, cancelButton);
		buttonBar.setAlignment(Pos.CENTER_RIGHT);

		dialog.setScene(DialogWindowSupport.createScene(DialogWindowSupport.createDialogRoot(grid, buttonBar), 460, editMode ? 280 : 240));
		dialog.showAndWait();
		return result[0];
	}

	private void handleSave(SaveRequest request) {
		String error = request.validation.error();
		if (error != null) {
			request.errorLabel.setText(error);
			return;
		}
		char[] oldPassword = request.oldPasswordField.getText() != null ? request.oldPasswordField.getText().toCharArray() : new char[0];
		char[] password = request.passwordField.getText() != null ? request.passwordField.getText().toCharArray() : new char[0];
		char[] confirmPassword = request.confirmPasswordField.getText() != null ? request.confirmPasswordField.getText().toCharArray() : new char[0];

		try {
			validateMatchingPasswords(password, confirmPassword);
			request.result[0] = request.editMode ? tenantStore.updateTenant(request.tenant.id(), request.usernameField.getText(), oldPassword, password)
					: tenantStore.createTenant(request.usernameField.getText(), password);
			request.dialog.close();
		} catch (IllegalArgumentException | IllegalStateException ex) {
			request.errorLabel.setText(ex.getMessage());
		} finally {
			clearPasswords(oldPassword, password, confirmPassword);
		}
	}

	private void validateMatchingPasswords(char[] password, char[] confirmPassword) {
		if (!Arrays.equals(password, confirmPassword)) {
			throw new IllegalArgumentException(getText("UI_ERROR_TENANT_PASSWORD_MISMATCH"));
		}
	}

	private void clearPasswords(char[]... passwords) {
		for (char[] password : passwords) {
			Arrays.fill(password, '\0');
		}
	}
}
