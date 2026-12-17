package de.zft2.gbanking.gui.panel.setting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.db.dao.Setting;
import de.zft2.gbanking.db.dao.enu.DataType;
import de.zft2.gbanking.gui.EnvironmentOptions;
import de.zft2.gbanking.gui.JavaFxTestSupport;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.gui.util.BookingPurposeDisplay;
import de.zft2.gbanking.service.moneytransfer.MoneyTransferSettings;
import de.zft2.gbanking.service.settings.SettingsStore;
import javafx.beans.property.SimpleStringProperty;
import javafx.css.PseudoClass;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.scene.Scene;
import javafx.stage.DirectoryChooser;

class SettingsDialogTest {

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();

	@TempDir
	Path temporary;

	@Test
	void baseDirectoryChooserShouldOnlyScheduleOnSaveAndAllowCancellingPendingChange() {
		JavaFxTestSupport.callFx(() -> {
			try (var alerts = mockStatic(DialogWindowSupport.class)) {
				alerts.when(() -> DialogWindowSupport.showAlert(any(), any(), any())).thenAnswer(invocation -> {
					throw new AssertionError("Unexpected directory warning: " + invocation.getArgument(2));
				});
				Path source = Files.createDirectory(temporary.resolve("source")).toRealPath();
				Path target = Files.createDirectory(temporary.resolve("target")).toRealPath();
				Map<String, String> options = new HashMap<>(Map.of(EnvironmentOptions.DATA_DIRECTORY, source.toString()));
				SettingsDialog dialog = new SettingsDialog(null, options, () -> {});
				HBox editor = dataDirectoryEditor(dialog);
				TextField field = TextField.class.cast(editor.getChildren().get(0));
				Hyperlink change = Hyperlink.class.cast(editor.getChildren().get(1));
				assertFalse(field.isEditable());
				try (var chooser = mockConstruction(DirectoryChooser.class)) {
					change.fire();
					assertEquals(source.toString(), field.getText());
				}
				try (var chooser = mockConstruction(DirectoryChooser.class,
						(mock, context) -> when(mock.showDialog(any())).thenReturn(target.toFile()))) {
					change.fire();
				}
				assertEquals(source.toString(), options.get(EnvironmentOptions.DATA_DIRECTORY));
				assertFalse(options.containsKey(EnvironmentOptions.PENDING_DATA_DIRECTORY));
				assertTrue(saveEnvironment(dialog));
				assertEquals(source.toString(), options.get(EnvironmentOptions.DATA_DIRECTORY));
				assertEquals(target.toString(), options.get(EnvironmentOptions.PENDING_DATA_DIRECTORY));
				SettingsDialog reopened = new SettingsDialog(null, options, () -> {});
				HBox reopenedEditor = dataDirectoryEditor(reopened);
				assertEquals(target.toString(), TextField.class.cast(reopenedEditor.getChildren().get(0)).getText());
				try (var chooser = mockConstruction(DirectoryChooser.class,
						(mock, context) -> when(mock.showDialog(any())).thenReturn(source.toFile()))) {
					Hyperlink.class.cast(reopenedEditor.getChildren().get(1)).fire();
				}
				assertTrue(saveEnvironment(reopened));
				assertFalse(options.containsKey(EnvironmentOptions.PENDING_DATA_DIRECTORY));
				return null;
			}
		});
	}

	@Test
	void savingFailureShouldReportWarningAndRestorePreviousEnvironment() {
		JavaFxTestSupport.callFx(() -> {
			Path source = Files.createDirectory(temporary.resolve("source")).toRealPath();
			Path target = Files.createDirectory(temporary.resolve("target")).toRealPath();
			Map<String, String> previous = Map.of(EnvironmentOptions.DATA_DIRECTORY, source.toString());
			Map<String, String> options = new HashMap<>(previous);
			AtomicInteger saves = new AtomicInteger();
			SettingsDialog dialog = new SettingsDialog(null, options, () -> {
				saves.incrementAndGet();
				throw new IOException("read-only");
			});
			TextField.class.cast(dataDirectoryEditor(dialog).getChildren().get(0)).setText(target.toString());
			try (var alerts = mockStatic(DialogWindowSupport.class)) {
				assertFalse(saveEnvironment(dialog));
				alerts.verify(() -> DialogWindowSupport.showAlert(any(), any(), any()));
			}
			assertEquals(1, saves.get());
			assertEquals(previous, options);
			return null;
		});
	}

	private HBox dataDirectoryEditor(SettingsDialog dialog) throws ReflectiveOperationException {
		Method create = SettingsDialog.class.getDeclaredMethod("createEnvironmentSettingsTab");
		create.setAccessible(true);
		GridPane grid = GridPane.class.cast(ScrollPane.class.cast(Tab.class.cast(create.invoke(dialog)).getContent()).getContent());
		new Scene(grid);
		VBox editor = grid.getChildren().stream().filter(node -> node instanceof VBox)
				.map(node -> VBox.class.cast(node)).findFirst().orElseThrow();
		return HBox.class.cast(editor.getChildren().get(0));
	}

	private boolean saveEnvironment(SettingsDialog dialog) throws ReflectiveOperationException {
		Method save = SettingsDialog.class.getDeclaredMethod("saveEnvironmentSettings");
		save.setAccessible(true);
		return Boolean.TRUE.equals(save.invoke(dialog));
	}

	@Test
	void environmentTabShouldEditAndSaveSeparateTransferDirectories() {
		JavaFxTestSupport.callFx(() -> {
			Map<String, String> options = new HashMap<>();
			EnvironmentOptions.FILE_TRANSFER_DIRECTORIES.forEach(key -> options.put(key, key + "-old"));
			AtomicInteger saves = new AtomicInteger();
			SettingsDialog dialog = new SettingsDialog(null, options, () -> saves.incrementAndGet());
			Method createTab = SettingsDialog.class.getDeclaredMethod("createEnvironmentSettingsTab");
			createTab.setAccessible(true);
			Tab tab = Tab.class.cast(createTab.invoke(dialog));
			GridPane grid = GridPane.class.cast(ScrollPane.class.cast(tab.getContent()).getContent());
			for (String key : EnvironmentOptions.FILE_TRANSFER_DIRECTORIES) {
				Label attribute = grid.getChildren().stream().filter(node -> node instanceof Label)
						.map(node -> Label.class.cast(node)).filter(label -> key.equals(label.getText())).findFirst().orElseThrow();
				TextField field = grid.getChildren().stream().filter(node -> node instanceof TextField)
						.filter(node -> GridPane.getRowIndex(node).equals(GridPane.getRowIndex(attribute)))
						.map(node -> TextField.class.cast(node)).findFirst().orElseThrow();
				assertEquals(key + "-old", field.getText());
				field.setText(EnvironmentOptions.DEFAULT_DIR_EXPORT_STOCKS.equals(key) ? " " : " " + key + "-new ");
			}
			Method save = SettingsDialog.class.getDeclaredMethod("saveEnvironmentSettings");
			save.setAccessible(true);
			assertEquals(true, save.invoke(dialog));
			EnvironmentOptions.FILE_TRANSFER_DIRECTORIES.forEach(key ->
					assertEquals(EnvironmentOptions.DEFAULT_DIR_EXPORT_STOCKS.equals(key) ? null : key + "-new", options.get(key)));
			assertEquals(1, saves.get());
			return null;
		});
	}

	@ParameterizedTest
	@ValueSource(strings = { MoneyTransferSettings.REFRESH_TRANSACTIONS, BookingPurposeDisplay.LINE_BREAKS })
	void booleanProgramSettingShouldBeVisibleEditableAndKeepItsSavedValue(String attribute) {
		JavaFxTestSupport.callFx(() -> {
			SettingsDialog dialog = new SettingsDialog(null);
			Method loadSettings = SettingsDialog.class.getDeclaredMethod("loadVisibleSettings");
			loadSettings.setAccessible(true);
			List<?> settings = (List<?>) loadSettings.invoke(dialog);
			Setting refresh = settings.stream().map(value -> Setting.class.cast(value))
					.filter(setting -> attribute.equals(setting.getAttribute())).findFirst().orElseThrow();
			assertEquals(DataType.BOOLEAN, refresh.getDataType());
			assertTrue(refresh.isEditable());
			assertTrue(SettingsStore.current().getBoolean(attribute, false));
			var display = BookingPurposeDisplay.text(new SimpleStringProperty("one  two"));
			Method createEditor = SettingsDialog.class.getDeclaredMethod("createEditor", Setting.class);
			createEditor.setAccessible(true);
			HBox editor = HBox.class.cast(createEditor.invoke(dialog, refresh));
			assertTrue(RadioButton.class.cast(editor.getChildren().get(0)).isSelected());
			RadioButton.class.cast(editor.getChildren().get(1)).setSelected(true);
			Method save = SettingsDialog.class.getDeclaredMethod("saveProgramSettings");
			save.setAccessible(true);
			assertEquals(true, save.invoke(dialog));
			loadSettings.invoke(new SettingsDialog(null));
			assertFalse(SettingsStore.current().getBoolean(attribute, true));
			if (BookingPurposeDisplay.LINE_BREAKS.equals(attribute)) {
				assertEquals("one  two", display.get());
			}
			refresh.setValue("true");
			database.controller().insertOrUpdate(refresh);
			BookingPurposeDisplay.reload();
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
	void numericEditorsShouldPreserveInvalidAndIntermediateInput(DataType type, boolean editable,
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
			assertEquals(rejected, field.getText());
			for (String intermediate : type == DataType.INT ? List.of("-", "") : List.of("-", ".", ",", "-.", "-,", "")) {
				field.setText(intermediate);
				assertEquals(intermediate, field.getText());
			}
			return null;
		});
	}

	@ParameterizedTest
	@CsvSource({
			"INT,2147483648", "FLOAT,1e100", "DOUBLE,NaN", "DOUBLE,Infinity", "CHAR,ab",
			"STRING,missing-group", "STRING,(valid);["
	})
	void unchangedInvalidEditableSettingsShouldBlockSaving(DataType type, String value) {
		JavaFxTestSupport.callFx(() -> {
			Setting setting = new Setting();
			setting.setAttribute(type == DataType.STRING ? "pattern.accountCancel.test" : "test.invalid");
			setting.setDataType(type);
			setting.setEditable(true);
			setting.setValue(value);
			SettingsDialog dialog = new SettingsDialog(null);
			Method create = SettingsDialog.class.getDeclaredMethod("createEditor", Setting.class);
			create.setAccessible(true);
			TextField field = TextField.class.cast(create.invoke(dialog, setting));
			Method save = SettingsDialog.class.getDeclaredMethod("saveProgramSettings");
			save.setAccessible(true);
			try (var alerts = mockStatic(DialogWindowSupport.class)) {
				assertFalse(Boolean.TRUE.equals(save.invoke(dialog)));
				assertEquals(value, field.getText());
				assertTrue(field.getPseudoClassStates().contains(PseudoClass.getPseudoClass("invalid-input")));
				alerts.verify(() -> DialogWindowSupport.showAlert(any(), any(), any()));
			}
			return null;
		});
	}

	@Test
	void dateEditorShouldNotSaveTheOldValueWhenItsTextIsInvalid() {
		JavaFxTestSupport.callFx(() -> {
			Setting setting = new Setting();
			setting.setAttribute("test.date");
			setting.setDataType(DataType.CALENDAR);
			setting.setEditable(true);
			setting.setValue("2026-01-15");
			SettingsDialog dialog = new SettingsDialog(null);
			Method create = SettingsDialog.class.getDeclaredMethod("createEditor", Setting.class);
			create.setAccessible(true);
			DatePicker picker = DatePicker.class.cast(create.invoke(dialog, setting));
			picker.getEditor().setText("not a date");
			Method save = SettingsDialog.class.getDeclaredMethod("saveProgramSettings");
			save.setAccessible(true);
			try (var alerts = mockStatic(DialogWindowSupport.class)) {
				assertFalse(Boolean.TRUE.equals(save.invoke(dialog)));
				assertEquals("2026-01-15", setting.getValue());
				assertEquals("not a date", picker.getEditor().getText());
				assertTrue(picker.getPseudoClassStates().contains(PseudoClass.getPseudoClass("invalid-input")));
			}
			return null;
		});
	}
}
