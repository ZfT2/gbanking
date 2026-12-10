package de.zft2.gbanking.gui.util;

import java.util.regex.Pattern;

import de.zft2.gbanking.db.dao.enu.DataType;
import de.zft2.gbanking.service.settings.SettingDefinition;
import de.zft2.gbanking.service.settings.SettingsStore;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.StringBinding;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ObservableValue;
import javafx.scene.control.TableCell;

public final class BookingPurposeDisplay {

	public static final String LINE_BREAKS = "booking.purpose.lineBreaks";
	private static final SettingDefinition SETTING = new SettingDefinition(LINE_BREAKS, "true", DataType.BOOLEAN,
			true, true, "Mehrfache Leerzeichen im Verwendungszweck als Zeilenumbruch anzeigen");
	private static final Pattern MULTIPLE_SPACES = Pattern.compile(" {2,}");
	private static final BooleanProperty ENABLED = new SimpleBooleanProperty(true);

	private BookingPurposeDisplay() {
	}

	public static void ensureSettingsExist() {
		SettingsStore.current().ensure(SETTING);
	}

	public static void reload() {
		ensureSettingsExist();
		ENABLED.set(SettingsStore.current().getBoolean(LINE_BREAKS, true));
	}

	public static String format(String purpose) {
		return purpose != null && ENABLED.get() ? MULTIPLE_SPACES.matcher(purpose).replaceAll("\n") : purpose;
	}

	public static StringBinding text(ObservableValue<String> purpose) {
		return Bindings.createStringBinding(() -> format(purpose.getValue()), purpose, ENABLED);
	}

	public static <S> TableCell<S, String> createCell() {
		TableCell<S, String> cell = new TableCell<>();
		cell.setWrapText(true);
		cell.textProperty().bind(text(cell.itemProperty()));
		return cell;
	}
}
