package de.zft2.gbanking.gui.util;

import static de.zft2.gbanking.util.TextValues.nullToEmpty;

import java.time.LocalDate;
import java.time.chrono.IsoChronology;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.FormatStyle;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;

import de.zft2.gbanking.BaseMessages;
import de.zft2.gbanking.util.InputRules.Rule;
import javafx.css.PseudoClass;
import javafx.scene.control.ComboBoxBase;
import javafx.scene.control.Control;
import javafx.scene.control.DatePicker;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.Tooltip;
import javafx.util.converter.LocalDateStringConverter;

/** Binds shared rules without filtering input or changing programmatically loaded values. */
public final class FormValidation implements BaseMessages {
	private static final PseudoClass INVALID = PseudoClass.getPseudoClass("invalid-input");
	private final List<Field> fields = new ArrayList<>();

	private record Field(Control control, String label, BooleanSupplier valid, String key,
			Runnable normalize, boolean blocking) {
	}

	public FormValidation add(TextInputControl control, String label, Rule rule) {
		return addText(control, label, rule, true);
	}

	public FormValidation addAdvisory(TextInputControl control, String label, Rule rule) {
		return addText(control, label, rule, false);
	}

	private FormValidation addText(TextInputControl control, String label, Rule rule, boolean blocking) {
		Field field = new Field(control, label,
				() -> rule.valid().test(rule.normalize().apply(nullToEmpty(control.getText()))), rule.messageKey(),
				() -> control.setText(rule.normalize().apply(nullToEmpty(control.getText()))), blocking);
		fields.add(field);
		control.textProperty().addListener((observable, oldValue, newValue) -> refresh(control));
		control.editableProperty().addListener((observable, oldValue, newValue) -> refresh(control));
		control.disabledProperty().addListener((observable, oldValue, newValue) -> refresh(control));
		control.focusedProperty().addListener((observable, oldValue, focused) -> {
			if (!focused && editable(control)) {
				field.normalize().run();
				refresh(control);
			}
		});
		return this;
	}

	public FormValidation add(Control control, String label, BooleanSupplier valid, String errorKey) {
		fields.add(new Field(control, label, valid, errorKey, () -> { }, true));
		control.disabledProperty().addListener((observable, oldValue, newValue) -> refresh(control));
		if (control instanceof TextInputControl text) {
			text.textProperty().addListener((observable, oldValue, newValue) -> refresh(control));
			text.editableProperty().addListener((observable, oldValue, newValue) -> refresh(control));
		} else if (control instanceof ComboBoxBase<?> combo) {
			combo.valueProperty().addListener((observable, oldValue, newValue) -> refresh(control));
		}
		return this;
	}

	public FormValidation add(DatePicker picker, String label, boolean required) {
		if (picker.getConverter() instanceof LocalDateStringConverter) {
			Locale locale = Locale.getDefault(Locale.Category.FORMAT);
			var chronology = picker.getChronology() == null ? IsoChronology.INSTANCE : picker.getChronology();
			String pattern = DateTimeFormatterBuilder.getLocalizedDateTimePattern(FormatStyle.SHORT, null, chronology, locale)
					.replaceAll("y+", "uuuu");
			DateTimeFormatter formatter = DateTimeFormatter.ofPattern(pattern, locale)
					.withChronology(chronology).withResolverStyle(ResolverStyle.STRICT);
			picker.setConverter(new LocalDateStringConverter(formatter, formatter));
		}
		Field field = new Field(picker, label, () -> validDate(picker, required), "UI_VALIDATION_DATE",
				() -> { }, true);
		fields.add(field);
		picker.getEditor().textProperty().addListener((observable, oldValue, newValue) -> refresh(picker));
		picker.disabledProperty().addListener((observable, oldValue, newValue) -> refresh(picker));
		picker.editableProperty().addListener((observable, oldValue, newValue) -> refresh(picker));
		picker.valueProperty().addListener((observable, oldValue, newValue) ->
				picker.getEditor().setText(picker.getConverter().toString(newValue)));
		if (picker.getValue() != null && picker.getEditor().getText().isBlank()) {
			picker.getEditor().setText(picker.getConverter().toString(picker.getValue()));
		}
		return this;
	}

	private static boolean validDate(DatePicker picker, boolean required) {
		String text = picker.getEditor().getText();
		if (text == null || text.isBlank()) {
			return !required;
		}
		try {
			return readDate(picker) != null;
		} catch (DateTimeParseException exception) {
			return false;
		}
	}

	/** Normalizes and checks all editable values, including unchanged historical input. */
	public String error() {
		for (Field field : fields) {
			if (editable(field.control())) {
				field.normalize().run();
			}
		}
		Field first = null;
		for (Field field : fields) {
			refresh(field.control());
			if (first == null && editable(field.control()) && !field.valid().getAsBoolean() && field.blocking()) {
				first = field;
			}
		}
		if (first != null) {
			first.control().requestFocus();
			return message(first);
		}
		Map<DatePicker, LocalDate> dates = new LinkedHashMap<>();
		for (Field field : fields) {
			if (field.control() instanceof DatePicker picker && editable(picker)) {
				dates.put(picker, readDate(picker));
			}
		}
		dates.forEach((picker, date) -> picker.setValue(date));
		return null;
	}

	private static LocalDate readDate(DatePicker picker) {
		String text = picker.getEditor().getText();
		if (text == null || text.isBlank()) {
			return null;
		}
		return text.strip().matches("[0-9]{2}\\.[0-9]{2}\\.[0-9]{2}([0-9]{2})?")
				? DateFormatUtils.parseInput(text) : picker.getConverter().fromString(text);
	}

	public void refresh() {
		for (Field field : fields) {
			refresh(field.control());
		}
	}

	private void refresh(Control control) {
		Field invalid = fields.stream().filter(field -> field.control() == control && editable(control)
				&& !field.valid().getAsBoolean()).findFirst().orElse(null);
		control.pseudoClassStateChanged(INVALID, invalid != null);
		if (invalid != null) {
			Tooltip tooltip = control.getTooltip();
			if (!control.getProperties().containsKey(FormValidation.class)) {
				control.getProperties().put(FormValidation.class, tooltip == null ? "" : tooltip);
			}
			control.setTooltip(new Tooltip(message(invalid)));
		} else if (control.getProperties().containsKey(FormValidation.class)) {
			Object previous = control.getProperties().remove(FormValidation.class);
			control.setTooltip(previous instanceof Tooltip tooltip ? tooltip : null);
		}
	}

	private String message(Field field) {
		return getText(field.label()) + ": " + getText(field.key());
	}

	private static boolean editable(Control control) {
		return !control.isDisabled() && (!(control instanceof TextInputControl text) || text.isEditable())
				&& (!(control instanceof DatePicker picker) || picker.isEditable());
	}
}
