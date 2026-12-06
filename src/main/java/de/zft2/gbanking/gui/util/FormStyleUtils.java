// src/main/java/de/gbanking/gui/fx/util/FormStyleUtils.java
package de.zft2.gbanking.gui.util;

import de.zft2.gbanking.db.dao.enu.Source;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Control;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextInputControl;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;

public final class FormStyleUtils {

	private static final String GBANKING_READONLY_CONTROL = "gbanking-readonly-control";

	public enum FieldWidth {
		XS(90), S(140), M(220), L(320);

		private final double prefWidth;

		FieldWidth(double prefWidth) {
			this.prefWidth = prefWidth;
		}

		public double getPrefWidth() {
			return prefWidth;
		}
	}

	private static final double PANEL_BUTTON_WIDTH = 120.0;

	private FormStyleUtils() {
	}

	public static <T extends Control> T applyWidth(T control, FieldWidth width) {
		control.setPrefWidth(width.getPrefWidth());
		control.setMinWidth(width.getPrefWidth());
		return control;
	}

	public static TextArea prepareLargeTextArea(TextArea area, int rowCount) {
		area.setWrapText(true);
		area.setPrefRowCount(rowCount);
		area.setPrefWidth(FieldWidth.L.getPrefWidth());
		area.setMaxWidth(Double.MAX_VALUE);
		return area;
	}

	public static void styleButtons(Button... buttons) {
		for (Button button : buttons) {
			button.getStyleClass().add("gbanking-form-button");
			button.setPrefWidth(PANEL_BUTTON_WIDTH);
			button.setMinWidth(PANEL_BUTTON_WIDTH);
			button.setMaxWidth(PANEL_BUTTON_WIDTH);
		}
	}

	public static HBox createButtonBar(Button... buttons) {
		styleButtons(buttons);
		HBox buttonBar = createButtonBar(Pos.CENTER_LEFT, buttons);
		buttonBar.getStyleClass().add("gbanking-button-bar");
		return buttonBar;
	}

	/**
	 * Creates a button bar with the given alignment of the buttons.
	 *
	 * @param alignment the alignment of the buttons
	 * @param buttons   the buttons of the button bar
	 * @return the created button bar
	 */
	public static HBox createButtonBar(Pos alignment, Button... buttons) {
		HBox buttonBar = new HBox(10, buttons);
		buttonBar.setAlignment(alignment);
		return buttonBar;
	}

	public static void styleFormPanel(Region region) {
		region.getStyleClass().add("gbanking-form-panel");
	}

	public static void styleTitledPane(Region region) {
		region.getStyleClass().add("gbanking-form-titled-pane");
	}

	public static void setReadOnlyStyle(boolean readOnly, Control... controls) {
		for (Control control : controls) {
			if (readOnly) {
				if (!control.getStyleClass().contains(GBANKING_READONLY_CONTROL)) {
					control.getStyleClass().add(GBANKING_READONLY_CONTROL);
				}
			} else {
				control.getStyleClass().remove(GBANKING_READONLY_CONTROL);
			}
		}
	}

	public static void setEditable(boolean editable, Control... controls) {
		for (Control control : controls) {
			if (control instanceof TextInputControl textInput) {
				textInput.setEditable(editable);
				textInput.setDisable(false);
			} else {
				control.setDisable(!editable);
			}
			setReadOnlyStyle(!editable, control);
		}
	}

	public static boolean isUserEditable(Source source) {
		if (source == null) {
			return true;
		}

		Source baseSource = source.isNew() ? source.getCorresponding() : source;
		return switch (baseSource) {
		case MANUELL, REBOOKING, SPLIT_RULE, MONEYTRANSFER, IMPORT, IMPORT_INITIAL -> true;
		case ONLINE, ONLINE_PRENO, AUTO_ADJUSTING, AUTO_PRENO -> false;
		default -> false;
		};
	}
}
