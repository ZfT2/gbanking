package de.zft2.gbanking.gui.dialog.tenant;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import de.zft2.gbanking.gui.JavaFxTestSupport;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.tenant.TenantProfile;
import de.zft2.gbanking.tenant.TenantStore;
import javafx.css.PseudoClass;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

class TenantEditDialogTest {

	@Test
	void createShouldMarkReservedNamesAndMismatchesWithoutChangingPasswords() {
		JavaFxTestSupport.runFx(() -> {
			TenantStore store = mock(TenantStore.class);
			when(store.getTenants()).thenReturn(List.of());
			TenantProfile tenant = new TenantProfile("id", "Alice", 1, "", "", "");
			AtomicReference<char[]> submittedPassword = new AtomicReference<>();
			when(store.createTenant(eq("Alice"), any(char[].class))).thenAnswer(invocation -> {
				char[] password = invocation.getArgument(1);
				assertArrayEquals("  secret !  ".toCharArray(), password);
				submittedPassword.set(password);
				return tenant;
			});
			Stage stage = mock(Stage.class);
			AtomicReference<Scene> scene = new AtomicReference<>();
			doAnswer(invocation -> {
				scene.set(invocation.getArgument(0));
				return null;
			}).when(stage).setScene(any(Scene.class));
			doAnswer(invocation -> {
				VBox root = (VBox) scene.get().getRoot();
				GridPane grid = (GridPane) root.getChildren().get(0);
				List<TextField> fields = grid.getChildren().stream().filter(TextField.class::isInstance)
						.map(TextField.class::cast).toList();
				TextField username = fields.get(0);
				PasswordField password = (PasswordField) fields.get(1);
				PasswordField confirmation = (PasswordField) fields.get(2);
				Button save = (Button) ((HBox) root.getChildren().get(1)).getChildren().get(0);
				username.setText(" demo ");
				password.setText("  secret !  ");
				confirmation.setText(password.getText());
				save.fire();
				assertTrue(username.getPseudoClassStates().contains(PseudoClass.getPseudoClass("invalid-input")));
				verify(store, never()).createTenant(anyString(), any(char[].class));
				username.setText(" Alice ");
				confirmation.setText("different");
				save.fire();
				assertTrue(confirmation.getPseudoClassStates().contains(PseudoClass.getPseudoClass("invalid-input")));
				verify(store, never()).createTenant(anyString(), any(char[].class));
				confirmation.setText(password.getText());
				save.fire();
				return null;
			}).when(stage).showAndWait();
			try (var dialogs = mockStatic(DialogWindowSupport.class, CALLS_REAL_METHODS)) {
				dialogs.when(() -> DialogWindowSupport.createModalStage(null, "UI_DIALOG_TENANT_CREATE_TITLE")).thenReturn(stage);
				assertEquals(tenant, new TenantEditDialog(null, store).showCreateDialog());
			}
			assertArrayEquals(new char["  secret !  ".length()], submittedPassword.get());
		});
	}
}
