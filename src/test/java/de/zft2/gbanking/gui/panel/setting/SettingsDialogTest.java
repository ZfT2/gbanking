package de.zft2.gbanking.gui.panel.setting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.List;

import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.db.dao.Setting;
import de.zft2.gbanking.db.dao.enu.DataType;
import de.zft2.gbanking.gui.JavaFxTestSupport;
import de.zft2.gbanking.service.moneytransfer.MoneyTransferSettings;
import javafx.scene.control.RadioButton;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;

class SettingsDialogTest {

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();

	@Test
	void transferRefreshShouldBeVisibleEditableAndKeepItsSavedValue() {
		JavaFxTestSupport.callFx(() -> {
			SettingsDialog dialog = new SettingsDialog(null);
			Method loadSettings = SettingsDialog.class.getDeclaredMethod("loadVisibleSettings");
			loadSettings.setAccessible(true);
			List<?> settings = (List<?>) loadSettings.invoke(dialog);
			Setting refresh = settings.stream().map(value -> Setting.class.cast(value))
					.filter(setting -> MoneyTransferSettings.REFRESH_TRANSACTIONS.equals(setting.getAttribute())).findFirst().orElseThrow();
			assertEquals(DataType.BOOLEAN, refresh.getDataType());
			assertTrue(refresh.isEditable());
			assertTrue(MoneyTransferSettings.isTransactionRefreshEnabled());
			Method createEditor = SettingsDialog.class.getDeclaredMethod("createEditor", Setting.class);
			createEditor.setAccessible(true);
			HBox editor = HBox.class.cast(createEditor.invoke(dialog, refresh));
			assertTrue(RadioButton.class.cast(editor.getChildren().get(0)).isSelected());
			RadioButton.class.cast(editor.getChildren().get(1)).setSelected(true);
			Method save = SettingsDialog.class.getDeclaredMethod("saveProgramSettings");
			save.setAccessible(true);
			assertEquals(true, save.invoke(dialog));
			loadSettings.invoke(new SettingsDialog(null));
			assertFalse(MoneyTransferSettings.isTransactionRefreshEnabled());
			return null;
		});
	}

	@ParameterizedTest
	@CsvSource(value = {
			"INT;true;NULL;-12;1,2",
			"FLOAT;false;7;-12.5;1.2.3",
			"DOUBLE;true;7;-12,5;12a",
			"BIGDECIMAL;false;7;-,5;1-2"
	}, delimiter = ';', nullValues = "NULL")
	void numericEditorsShouldKeepTheirInputRulesAndConfiguration(DataType type, boolean editable,
			String initial, String accepted, String rejected) {
		JavaFxTestSupport.callFx(() -> {
			Setting setting = new Setting();
			setting.setAttribute("test.number");
			setting.setDataType(type);
			setting.setEditable(editable);
			setting.setValue(initial);
			SettingsDialog dialog = new SettingsDialog(null);
			Method createEditor = SettingsDialog.class.getDeclaredMethod("createEditor", Setting.class);
			createEditor.setAccessible(true);
			TextField field = TextField.class.cast(createEditor.invoke(dialog, setting));
			assertEquals(initial != null ? initial : "", field.getText());
			assertEquals(!editable, field.isDisable());
			assertEquals(180, field.getMaxWidth());

			field.setText(accepted);
			assertEquals(accepted, field.getText());
			field.setText(rejected);
			assertEquals(accepted, field.getText());
			for (String intermediate : type == DataType.INT ? List.of("-", "") : List.of("-", ".", ",", "-.", "-,", "")) {
				field.setText(intermediate);
				assertEquals(intermediate, field.getText());
			}
			return null;
		});
	}
}
