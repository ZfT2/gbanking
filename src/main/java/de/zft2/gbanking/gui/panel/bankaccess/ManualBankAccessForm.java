package de.zft2.gbanking.gui.panel.bankaccess;

import static de.zft2.gbanking.util.TextValues.nullToEmpty;
import static de.zft2.gbanking.util.TextValues.trimToNull;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import org.kapott.hbci.manager.HBCIVersion;

import de.zft2.gbanking.BaseMessages;
import de.zft2.gbanking.db.dao.BankAccess;
import de.zft2.gbanking.db.dao.BankAccessFints;
import de.zft2.gbanking.db.dao.enu.HbciEncodingFilterType;
import de.zft2.gbanking.db.dao.enu.TanProcedure;
import de.zft2.gbanking.hbci.TanFallbackSettings;
import javafx.beans.binding.Bindings;
import javafx.collections.FXCollections;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Control;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

final class ManualBankAccessForm extends VBox implements BaseMessages {

	private final TextField blz = new TextField();
	private final TextField bank = new TextField();
	private final TextField user = new TextField();
	private final PasswordField pin = new PasswordField();
	private final TextField customer = new TextField();
	private final TextField url = new TextField();
	private final TextField port = new TextField();
	private final TextField country = new TextField();
	private final TextField system = new TextField();
	private final ComboBox<String> version = new ComboBox<>(FXCollections.observableArrayList(
			Arrays.stream(HBCIVersion.values()).map(value -> value.getId()).toList()));
	private final ComboBox<HbciEncodingFilterType> filter = new ComboBox<>(FXCollections.observableArrayList(HbciEncodingFilterType.values()));
	private final ComboBox<TanProcedure> tan = new ComboBox<>(FXCollections.observableArrayList(TanProcedure.values()));
	private final ComboBox<TanProcedure> fallbackTan = new ComboBox<>();
	private final TextField bpd = new TextField();
	private final TextField upd = new TextField();
	private final CheckBox active = new CheckBox();

	ManualBankAccessForm(BankAccess access) {
		setSpacing(12);
		addRow(createField("UI_LABEL_BANK", bank, true),
				createField("UI_LABEL_BLZ", blz, true), 140);
		addRow(createField("UI_LABEL_USER", user, true),
				createField("UI_LABEL_PIN", pin, true), 180);
		addRow(createField("UI_LABEL_CUSTOMER_ID", customer, false),
				createField("UI_LABEL_SYSTEM_ID", system, false), 240);
		addRow(createField("UI_LABEL_FINTS_URL", url, true),
				createField("UI_LABEL_FINTS_PORT", port, false), 100);
		addRow(createField("UI_LABEL_TAN_PROCEDURE_SELECTED", tan, false),
				createField("UI_LABEL_HBCI_VERSION", version, false), 140);
		addRow(createField("UI_LABEL_TAN_PROCEDURE_FALLBACK", fallbackTan, false),
				createField("UI_LABEL_ACTIVE", active, false), 90);
		addRow(createField("UI_LABEL_HBCI_ENCRYPTION", filter, false),
				createField("UI_LABEL_COUNTRY", country, false), 90);
		addRow(createField("UI_LABEL_BPD_VERSION", bpd, false),
				createField("UI_LABEL_UPD_VERSION", upd, false), 0);
		fallbackTan.getItems().add(null);
		fallbackTan.getItems().addAll(Arrays.stream(TanProcedure.values())
				.filter(procedure -> TanFallbackSettings.isReaderless(procedure)).toList());
		fallbackTan.setPromptText(getText("UI_LABEL_TAN_PROCEDURE_FALLBACK_NONE"));
		fallbackTan.setCellFactory(comboBox -> new ListCell<>() {
			@Override
			protected void updateItem(TanProcedure item, boolean empty) {
				super.updateItem(item, empty);
				String label = item == null ? ManualBankAccessForm.this.getText("UI_LABEL_TAN_PROCEDURE_FALLBACK_NONE") : item.toString();
				setText(empty ? "" : label);
			}
		});
		fallbackTan.disableProperty().bind(Bindings.createBooleanBinding(
				() -> tan.getValue() == null || !tan.getValue().requiresConfiguredCardReader(), tan.valueProperty()));
		BankAccessFints fints = access.getFints();
		blz.setText(nullToEmpty(fints.getBlz()));
		bank.setText(nullToEmpty(access.getBankName()));
		user.setText(nullToEmpty(fints.getUserId()));
		customer.setText(nullToEmpty(fints.getCustomerId()));
		String address = nullToEmpty(fints.getHbciURL());
		url.setText(!address.isBlank() && !address.contains("://") ? "https://" + address : address);
		port.setText(fints.getPort() != null ? fints.getPort().toString() : "443");
		country.setText(nullToEmpty(fints.getCountry()));
		system.setText(nullToEmpty(fints.getSysId()));
		version.setValue(fints.getHbciVersion());
		filter.setValue(fints.getFilterType());
		tan.setValue(fints.getTanProcedure());
		fallbackTan.setValue(fints.getFallbackTanProcedure());
		bpd.setText(nullToEmpty(fints.getBpdVersion()));
		upd.setText(nullToEmpty(fints.getUpdVersion()));
		active.setSelected(access.isActive());
	}

	private void addRow(VBox left, VBox right, double rightWidth) {
		left.setPrefWidth(0);
		HBox.setHgrow(left, Priority.ALWAYS);
		right.setPrefWidth(rightWidth);
		right.setMaxWidth(rightWidth > 0 ? USE_PREF_SIZE : Double.MAX_VALUE);
		HBox.setHgrow(right, rightWidth > 0 ? Priority.NEVER : Priority.ALWAYS);
		getChildren().add(new HBox(12, left, right));
	}

	private VBox createField(String key, Control control, boolean required) {
		Label label = new Label(getText(key) + (required ? " *" : ""));
		label.setLabelFor(control);
		control.setId(key);
		control.setMinWidth(0);
		control.setMaxWidth(Double.MAX_VALUE);
		VBox field = new VBox(4, label, control);
		field.setMinWidth(0);
		return field;
	}

	String validationError() {
		if (blz.getText().isBlank() || bank.getText().isBlank() || user.getText().isBlank()
				|| pin.getText().isBlank() || url.getText().isBlank()) {
			return "UI_BANK_ACCESS_MANUAL_REQUIRED_FIELDS";
		}
		if (!blz.getText().trim().matches("\\d{8}") || !optionalCountry()
				|| !optionalVersion(bpd.getText()) || !optionalVersion(upd.getText())) {
			return "UI_BANK_ACCESS_MANUAL_INVALID_DATA";
		}
		if (!validPort(port.getText())) {
			return "UI_WARNING_BANK_ACCESS_INVALID_PORT_TEXT";
		}
		if (!validUrl(url.getText())) {
			return "UI_BANK_ACCESS_MANUAL_INVALID_URL";
		}
		return null;
	}

	private boolean optionalCountry() {
		return country.getText().isBlank() || country.getText().trim().matches("[A-Z]{2}");
	}

	private boolean optionalVersion(String value) {
		return value.isBlank() || value.trim().matches("\\d{1,3}");
	}

	static boolean validPort(String value) {
		if (value.isBlank()) {
			return true;
		}
		try {
			int number = Integer.parseInt(value.trim());
			return number > 0 && number <= 65535;
		} catch (NumberFormatException exception) {
			return false;
		}
	}

	static boolean validUrl(String value) {
		try {
			URI uri = new URI(value.trim());
			return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
					&& uri.getUserInfo() == null && uri.getFragment() == null
					&& uri.getPort() == -1;
		} catch (URISyntaxException exception) {
			return false;
		}
	}

	void applyTo(BankAccess access) {
		BankAccessFints fints = access.getFints();
		if (!Objects.equals(fints.getBlz(), blz.getText().trim())
				|| !Objects.equals(fints.getUserId(), user.getText().trim())) {
			access.setId(0);
			fints.setBpd(null);
			fints.setUpd(null);
			fints.setAllowedTwostepMechanisms(List.of());
			if (Objects.equals(fints.getSysId(), trimToNull(system.getText()))) {
				system.setText("0");
			}
			bpd.setText("0");
			upd.setText("0");
		}
		fints.setBlz(blz.getText().trim());
		access.setBankName(bank.getText().trim());
		fints.setUserId(user.getText().trim());
		access.setPin(pin.getText().toCharArray());
		fints.setCustomerId(trimToNull(customer.getText()));
		fints.setHbciURL(url.getText().trim());
		fints.setPort(port.getText().isBlank() ? 443 : Integer.valueOf(port.getText().trim()));
		fints.setCountry(country.getText().isBlank() ? "DE" : country.getText().trim());
		fints.setSysId(trimToNull(system.getText()));
		fints.setHbciVersion(version.getValue());
		fints.setFilterType(filter.getValue());
		fints.setTanProcedure(tan.getValue());
		fints.setFallbackTanProcedure(fallbackTan.isDisabled() ? null : fallbackTan.getValue());
		fints.setBpdVersion(trimToNull(bpd.getText()));
		fints.setUpdVersion(trimToNull(upd.getText()));
		if (fints.getBpd() != null) {
			fints.getBpd().setProperty("BPA.version", bpd.getText().isBlank() ? "0" : bpd.getText().trim());
		}
		if (fints.getUpd() != null) {
			fints.getUpd().setProperty("UPA.version", upd.getText().isBlank() ? "0" : upd.getText().trim());
		}
		access.setActive(active.isSelected());
	}

	void clearPin() {
		pin.clear();
	}
}
