package de.zft2.gbanking.gui.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import de.zft2.gbanking.gui.JavaFxTestSupport;
import de.zft2.gbanking.util.InputRules;
import javafx.css.PseudoClass;
import javafx.scene.control.DatePicker;
import javafx.scene.control.TextField;

class FormValidationTest {
	@Test
	void treatsNullTextAsEmptyWhenEditingAndConfirming() {
		JavaFxTestSupport.runFx(() -> {
			Thread thread = Thread.currentThread();
			Thread.UncaughtExceptionHandler previous = thread.getUncaughtExceptionHandler();
			List<Throwable> errors = new ArrayList<>();
			thread.setUncaughtExceptionHandler((source, error) -> errors.add(error));
			try {
				for (InputRules.Rule rule : List.of(InputRules.BIC, InputRules.BLZ, InputRules.REQUIRED)) {
					TextField field = new TextField();
					field.setEditable(false);
					FormValidation form = new FormValidation().add(field, "UI_LABEL_BIC", rule);
					field.setText(null);
					field.setEditable(true);
					assertNull(field.getText());
					form.refresh();
					boolean required = rule == InputRules.REQUIRED;
					assertEquals(required, field.getPseudoClassStates().contains(PseudoClass.getPseudoClass("invalid-input")));
					assertEquals(required, form.error() != null);
					assertEquals("", field.getText());
					field.setText(null);
					assertEquals(required, form.error() != null);
				}
				assertTrue(errors.isEmpty(), errors.toString());
			} finally {
				thread.setUncaughtExceptionHandler(previous);
			}
		});
	}

	@Test
	void retainsInvalidPastesAndChecksUnchangedValues() {
		JavaFxTestSupport.runFx(() -> {
			TextField field = new TextField("not an IBAN");
			FormValidation form = new FormValidation().add(field, "UI_LABEL_IBAN", InputRules.IBAN);
			assertEquals("not an IBAN", field.getText());
			assertNotNull(form.error());
			assertTrue(field.getPseudoClassStates().contains(PseudoClass.getPseudoClass("invalid-input")));
			assertEquals("NOTANIBAN", field.getText());
			field.setText("DE89 3704 0044 0532 0130 00");
			assertNull(form.error());
			assertEquals("DE89370400440532013000", field.getText());
			field.setText("bad");
			field.setEditable(false);
			assertNull(form.error());
			assertEquals("bad", field.getText());
		});
	}

	@Test
	void keepsIbanExceptionAdvisoryAndSecretsUnchanged() {
		JavaFxTestSupport.runFx(() -> {
			TextField iban = new TextField("invalid");
			TextField secret = new TextField("  Secret  ");
			FormValidation form = new FormValidation().addAdvisory(iban, "UI_LABEL_IBAN", InputRules.IBAN)
					.add(secret, "UI_LABEL_PIN", InputRules.REQUIRED);
			assertNull(form.error());
			assertEquals("  Secret  ", secret.getText());
			secret.clear();
			assertNotNull(form.error());
		});
	}

	@Test
	void validatesActualDateEditorBeforeCommittingValue() {
		JavaFxTestSupport.runFx(() -> {
			DatePicker picker = new DatePicker(LocalDate.of(2024, 1, 1));
			FormControlUtils.applyLongDateConverter(picker);
			FormValidation form = new FormValidation().add(picker, "UI_LABEL_DATE", true);
			picker.getEditor().setText("31.02.2024");
			assertNotNull(form.error());
			assertEquals(LocalDate.of(2024, 1, 1), picker.getValue());
			picker.getEditor().setText("29.02.2024");
			assertNull(form.error());
			assertEquals(LocalDate.of(2024, 2, 29), picker.getValue());
			picker.getEditor().clear();
			assertNotNull(form.error());
			DatePicker localized = new DatePicker(LocalDate.of(2024, 2, 29));
			FormValidation localizedForm = new FormValidation().add(localized, "UI_LABEL_DATE", true);
			assertNull(localizedForm.error());
			localized.getEditor().setText(localized.getEditor().getText().replace("2024", "2023"));
			assertNotNull(localizedForm.error());
			assertEquals(LocalDate.of(2024, 2, 29), localized.getValue());
		});
	}

	@Test
	void snapshotsDependentDateEditorsBeforeCommitting() {
		JavaFxTestSupport.runFx(() -> {
			DatePicker trade = new DatePicker(LocalDate.of(2024, 1, 1));
			DatePicker settlement = new DatePicker(LocalDate.of(2024, 1, 1));
			FormControlUtils.applyLongDateConverter(trade);
			FormControlUtils.applyLongDateConverter(settlement);
			trade.valueProperty().addListener((observable, oldValue, newValue) -> settlement.setValue(newValue));
			FormValidation form = new FormValidation().add(trade, "UI_LABEL_DATE", true).add(settlement, "UI_LABEL_DATE", true);
			trade.getEditor().setText("02.01.2024");
			settlement.getEditor().setText("05.01.2024");
			assertNull(form.error());
			assertEquals(LocalDate.of(2024, 1, 5), settlement.getValue());
		});
	}
}
