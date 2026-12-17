package de.zft2.gbanking.gui.panel.bankaccess;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.when;

import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import de.zft2.gbanking.BaseMessages;
import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.db.dao.BankAccess;
import de.zft2.gbanking.db.dao.enu.TanProcedure;
import de.zft2.gbanking.gui.JavaFxTestSupport;
import de.zft2.gbanking.gui.enu.ButtonContext;
import de.zft2.gbanking.gui.panel.overview.BankAccessOverviewPanel;
import de.zft2.gbanking.hbci.TanFallbackSettings;
import de.zft2.gbanking.service.bankaccess.BankAccessService;
import de.zft2.gbanking.testdata.TestDataFactory;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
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
				for (int row = 0; row < 8; row++) {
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
			assertEquals("fints.example.test/path", field(form, "UI_LABEL_FINTS_URL").getText());
			assertEquals("UI_BANK_ACCESS_MANUAL_REQUIRED_FIELDS", form.validationError());
			field(form, "UI_LABEL_USER").setText("user");
			field(form, "UI_LABEL_PIN").setText("1234");
			assertNull(form.validationError());
			field(form, "UI_LABEL_FINTS_URL").setText("https://fints.example.test/path");
			assertNull(form.validationError());
			field(form, "UI_LABEL_FINTS_PORT").setText("65536");
			assertEquals("UI_WARNING_BANK_ACCESS_INVALID_PORT_TEXT", form.validationError());
			field(form, "UI_LABEL_FINTS_PORT").setText("8443");
			field(form, "UI_LABEL_FINTS_URL").setText("http://fints.example.test/path");
			assertEquals("UI_BANK_ACCESS_MANUAL_INVALID_URL", form.validationError());
			field(form, "UI_LABEL_FINTS_URL").setText("https://fints.example.test:8443/path");
			assertEquals("UI_BANK_ACCESS_MANUAL_INVALID_URL", form.validationError());
			field(form, "UI_LABEL_FINTS_URL").setText("fints.example.test/path");
			assertNull(form.validationError());
			ComboBox<?> primary = (ComboBox<?>) form.lookup("#UI_LABEL_TAN_PROCEDURE_SELECTED");
			ComboBox<?> alternative = (ComboBox<?>) form.lookup("#UI_LABEL_TAN_PROCEDURE_FALLBACK");
			assertTrue(alternative.isDisabled());
			primary.getSelectionModel().select(primary.getItems().indexOf(TanProcedure.CHIP_TAN_USB));
			assertFalse(alternative.isDisabled());
			assertFalse(alternative.getItems().contains(TanProcedure.CHIP_TAN_USB));
			assertFalse(alternative.getItems().contains(TanProcedure.UNKNOWN));
			alternative.getSelectionModel().select(alternative.getItems().indexOf(TanProcedure.APP_SECUREGO));
			form.applyTo(draft);
			form.clearPin();
			assertEquals(8443, draft.getFints().getPort());
			assertEquals("fints.example.test/path", draft.getFints().getHbciURL());
			assertNull(draft.getFints().getBpd());
			assertEquals("0", draft.getFints().getSysId());
			assertSame(TanProcedure.APP_SECUREGO, draft.getFints().getFallbackTanProcedure());
			alternative.getSelectionModel().select(0);
			form.applyTo(draft);
			assertNull(draft.getFints().getFallbackTanProcedure());
			assertEquals("", field(form, "UI_LABEL_PIN").getText());
			assertNull(database.controller().getBankAccessByBlz("12030000"));
		});
	}

	@ParameterizedTest
	@ValueSource(strings = {"fints.example.test/path", "https://fints.example.test/path"})
	void detailFormShouldKeepCancelledAlternativeAndPersistExplicitRemoval(String url) {
		BankAccess access = TestDataFactory.createSampleBankAccess("12345671");
		access.getFints().setHbciURL(url);
		access.getFints().setTanProcedure(TanProcedure.CHIP_TAN_USB);
		database.controller().insertOrUpdate(access);
		access.getFints().setFallbackTanProcedure(TanProcedure.APP_SECUREGO_PLUS);
		TanFallbackSettings.save(access);
		JavaFxTestSupport.runFx(() -> {
			BankAccessOverviewPanel overview = mock(BankAccessOverviewPanel.class);
			when(overview.getBankAccessListPanel()).thenReturn(mock(BankAccessListPanel.class));
			BankAccessDetailPanel panel = new BankAccessDetailPanel(overview);
			new Scene(panel);
			panel.applyCss();
			panel.updatePanelFieldValues(access);
			ComboBox<?> alternative = panel.lookupAll(".combo-box").stream().map(node -> (ComboBox<?>) node)
					.filter(box -> box.getItems().contains(null)).findFirst().orElseThrow();
			assertTrue(alternative.isDisabled());
			assertSame(TanProcedure.APP_SECUREGO_PLUS, alternative.getValue());
			try (var dialogs = mockConstruction(BankAccessDialogHolder.class,
					(dialog, context) -> when(dialog.showManualEditConfirmationDialog()).thenReturn(true))) {
				click(panel, "UI_BUTTON_BANK_ACCESS_EDIT");
				assertFalse(alternative.isDisabled());
				alternative.getSelectionModel().select(0);
				click(panel, "UI_BUTTON_CANCEL");
				assertSame(TanProcedure.APP_SECUREGO_PLUS, alternative.getValue());
				click(panel, "UI_BUTTON_BANK_ACCESS_EDIT");
				alternative.getSelectionModel().select(0);
				click(panel, "UI_BUTTON_SAVE");
			}
			assertTrue(alternative.isDisabled());
			TanFallbackSettings.load(access);
			assertNull(access.getFints().getFallbackTanProcedure());
			assertSame(TanProcedure.CHIP_TAN_USB,
					database.controller().getBankAccessById(access.getId()).getFints().getTanProcedure());
			assertEquals(url, database.controller().getBankAccessById(access.getId()).getFints().getHbciURL());
		});
	}

	private void click(Parent panel, String key) {
		panel.lookupAll(".button").stream().map(node -> (Button) node)
				.filter(button -> button.getText().equals(BaseMessages.getTextStatic(key))).findFirst().orElseThrow().fire();
	}

	private TextField field(ManualBankAccessForm form, String id) {
		return (TextField) form.lookup("#" + id);
	}
}
