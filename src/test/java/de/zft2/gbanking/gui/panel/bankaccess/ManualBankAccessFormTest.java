package de.zft2.gbanking.gui.panel.bankaccess;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.db.dao.BankAccess;
import de.zft2.gbanking.gui.JavaFxTestSupport;
import de.zft2.gbanking.gui.enu.ButtonContext;
import de.zft2.gbanking.gui.panel.overview.BankAccessOverviewPanel;
import de.zft2.gbanking.service.bankaccess.BankAccessService;
import javafx.scene.Scene;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Control;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

class ManualBankAccessFormTest {

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();

	@Test
	void manualEntryShouldBeAvailableWithoutCredentialsAndHiddenForPaypal() {
		JavaFxTestSupport.runFx(() -> {
			Stage stage = new Stage();
			var holder = new BankAccessDialogHolder(ButtonContext.BUTTON_NEW, mock(BankAccessOverviewPanel.class));
			var root = holder.createStep1(stage);
			stage.setScene(new Scene(root, 420, 340));
			root.applyCss();
			root.resize(420, 340);
			root.layout();
			Hyperlink manual = (Hyperlink) root.lookup("#manual-bank-access");
			assertTrue(manual.isVisible());
			assertFalse(manual.isDisabled());
			assertSame(root.getChildren().get(0), manual.getParent());
			assertEquals(root.getWidth() - root.getPadding().getRight(),
					manual.localToScene(manual.getBoundsInLocal()).getMaxX(), 1);
			manual.fire();
			var manualRoot = stage.getScene().getRoot();
			manualRoot.applyCss();
			manualRoot.resize(stage.getScene().getWidth(), stage.getScene().getHeight());
			manualRoot.layout();
			ScrollPane scroll = (ScrollPane) stage.getScene().getRoot().lookup(".scroll-pane");
			ManualBankAccessForm form = assertInstanceOf(ManualBankAccessForm.class, scroll.getContent());
			for (double width : new double[] { form.getWidth(), form.getWidth() + 200 }) {
				form.resize(width, form.getHeight());
				form.layout();
				for (int row = 0; row < 7; row++) {
					var fields = ((HBox) form.getChildren().get(row)).getChildren();
					Control left = (Control) ((VBox) fields.get(0)).getChildren().get(1);
					Control right = (Control) ((VBox) fields.get(1)).getChildren().get(1);
					var leftBounds = form.sceneToLocal(left.localToScene(left.getBoundsInLocal()));
					var rightBounds = form.sceneToLocal(right.localToScene(right.getBoundsInLocal()));
					assertEquals(0, leftBounds.getMinX(), 1);
					assertEquals(width, rightBounds.getMaxX(), 1);
					assertEquals(12, rightBounds.getMinX() - leftBounds.getMaxX(), 1);
					assertEquals(leftBounds.getMinY(), rightBounds.getMinY(), 1);
				}
				assertTrue(field(form, "UI_LABEL_FINTS_URL").getWidth()
						> 3 * field(form, "UI_LABEL_FINTS_PORT").getWidth());
				assertTrue(field(form, "UI_LABEL_FINTS_PORT").getWidth() >= 60);
				assertEquals(field(form, "UI_LABEL_BPD_VERSION").getWidth(),
						field(form, "UI_LABEL_UPD_VERSION").getWidth(), 1);
			}
			ComboBox<?> bankChoice = (ComboBox<?>) root.lookup(".combo-box");
			bankChoice.getEditor().setText("PayPal");
			assertFalse(manual.isVisible());
			stage.close();
		});
	}

	@Test
	void formShouldValidatePrefillAndApplyValuesWithoutSaving() {
		JavaFxTestSupport.runFx(() -> {
			BankAccess draft = new BankAccessService().prepareBankAccessSetup("12030000");
			draft.getFints().setHbciURL("fints.example.test/path");
			draft.getFints().setUserId("old-user");
			draft.getFints().setSysId("12345");
			Properties cached = new Properties();
			cached.setProperty("BPA.version", "1");
			draft.getFints().setBpd(cached);
			ManualBankAccessForm form = new ManualBankAccessForm(draft);
			assertEquals("https://fints.example.test/path", field(form, "UI_LABEL_FINTS_URL").getText());
			assertEquals("UI_BANK_ACCESS_MANUAL_REQUIRED_FIELDS", form.validationError());
			field(form, "UI_LABEL_USER").setText("user");
			field(form, "UI_LABEL_PIN").setText("1234");
			field(form, "UI_LABEL_FINTS_URL").setText("https://fints.example.test/path");
			assertNull(form.validationError());
			field(form, "UI_LABEL_FINTS_PORT").setText("65536");
			assertEquals("UI_WARNING_BANK_ACCESS_INVALID_PORT_TEXT", form.validationError());
			field(form, "UI_LABEL_FINTS_PORT").setText("8443");
			field(form, "UI_LABEL_FINTS_URL").setText("http://fints.example.test/path");
			assertEquals("UI_BANK_ACCESS_MANUAL_INVALID_URL", form.validationError());
			field(form, "UI_LABEL_FINTS_URL").setText("https://fints.example.test:8443/path");
			assertEquals("UI_BANK_ACCESS_MANUAL_INVALID_URL", form.validationError());
			field(form, "UI_LABEL_FINTS_URL").setText("https://fints.example.test/path");
			form.applyTo(draft);
			form.clearPin();
			assertEquals(8443, draft.getFints().getPort());
			assertEquals("https://fints.example.test/path", draft.getFints().getHbciURL());
			assertNull(draft.getFints().getBpd());
			assertEquals("0", draft.getFints().getSysId());
			assertEquals("", field(form, "UI_LABEL_PIN").getText());
			assertNull(database.controller().getBankAccessByBlz("12030000"));
		});
	}

	private TextField field(ManualBankAccessForm form, String id) {
		return (TextField) form.lookup("#" + id);
	}
}
