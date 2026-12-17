package de.zft2.gbanking.gui.panel.action;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;

import org.junit.jupiter.api.Test;

import de.zft2.gbanking.gui.JavaFxTestSupport;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import javafx.css.PseudoClass;
import javafx.scene.control.Button;
import javafx.scene.control.PasswordField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

class PinAskDialogTest {

	@Test
	void emptyPinShouldBeMarkedButCredentialsMustRemainUnmodified() {
		JavaFxTestSupport.runFx(() -> {
			PinAskDialog request = new PinAskDialog(null);
			Stage dialog = request.createNewPinAskDialog();
			try (var alerts = mockStatic(DialogWindowSupport.class)) {
				GridPane grid = (GridPane) ((VBox) dialog.getScene().getRoot()).getChildren().get(0);
				PasswordField password = grid.getChildren().stream().filter(PasswordField.class::isInstance)
						.map(PasswordField.class::cast).findFirst().orElseThrow();
				HBox buttons = grid.getChildren().stream().filter(HBox.class::isInstance)
						.map(HBox.class::cast).findFirst().orElseThrow();
				Button confirm = (Button) buttons.getChildren().get(0);
				confirm.fire();
				assertNull(request.getPin());
				assertTrue(password.getPseudoClassStates().contains(PseudoClass.getPseudoClass("invalid-input")));
				String credential = "  untrimmed credential !  ";
				password.setText(credential);
				confirm.fire();
				assertArrayEquals(credential.toCharArray(), request.getPin());
			} finally {
				dialog.close();
			}
		});
	}
}
