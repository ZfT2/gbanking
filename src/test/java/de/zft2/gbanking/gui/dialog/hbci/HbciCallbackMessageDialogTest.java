package de.zft2.gbanking.gui.dialog.hbci;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import de.zft2.gbanking.gui.JavaFxTestSupport;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.hbci.HbciCancellation;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

class HbciCallbackMessageDialogTest {

	@Test
	void cancelBesideDurationShouldReleasePendingTanInputAndEnableCloseAfterCleanup() throws Exception {
		HbciCancellation cancellation = new HbciCancellation();
		CountDownLatch inputShown = new CountDownLatch(1);
		HbciCallbackMessageDialog dialog = JavaFxTestSupport.callFx(() -> {
			HbciCallbackMessageDialog created = new HbciCallbackMessageDialog(null);
			created.setCancellationHandler(() -> cancellation.cancel(), () -> false);
			created.showDialog();
			field(created, "interactionBox", VBox.class).visibleProperty().addListener((observable, oldValue, visible) -> {
				if (visible) {
					inputShown.countDown();
				}
			});
			return created;
		});
		var worker = Executors.newSingleThreadExecutor();
		try {
			var input = worker.submit(() -> dialog.requestSecretInput("TAN", "", "OK", "Cancel"));
			assertTrue(inputShown.await(5, TimeUnit.SECONDS));
			JavaFxTestSupport.callFx(() -> {
				Button cancel = field(dialog, "cancelButton", Button.class);
				Node duration = field(dialog, "durationLabel", Node.class);
				HBox footer = (HBox) duration.getParent();
				assertEquals(footer.getChildren().indexOf(duration) + 1, footer.getChildren().indexOf(cancel));
				cancel.fire();
				assertTrue(cancellation.isRequested());
				assertTrue(cancel.isDisabled());
				assertTrue(field(dialog, "closeButton", Button.class).isDisabled());
				return null;
			});
			assertNull(input.get(3, TimeUnit.SECONDS));
			JavaFxTestSupport.callFx(() -> {
				dialog.markFinished(false);
				assertFalse(field(dialog, "closeButton", Button.class).isDisabled());
				return null;
			});
		} finally {
			worker.shutdownNow();
			JavaFxTestSupport.callFx(() -> {
				dialog.markFinished(false);
				field(dialog, "dialog", Stage.class).close();
				return null;
			});
		}
	}

	@Test
	void cancellingOrderShouldRequireExplicitConfirmation() {
		JavaFxTestSupport.callFx(() -> {
			HbciCancellation cancellation = new HbciCancellation();
			HbciCallbackMessageDialog dialog = new HbciCallbackMessageDialog(null);
			dialog.setCancellationHandler(() -> cancellation.cancel(), () -> true);
			dialog.showDialog();
			try (var windows = mockStatic(DialogWindowSupport.class, CALLS_REAL_METHODS)) {
				windows.when(() -> DialogWindowSupport.showConfirmation(any(), anyString(), any(), any())).thenReturn(false, true);
				Button cancel = field(dialog, "cancelButton", Button.class);
				cancel.fire();
				assertFalse(cancellation.isRequested());
				assertFalse(cancel.isDisabled());
				cancel.fire();
				assertTrue(cancellation.isRequested());
				assertTrue(cancel.isDisabled());
			} finally {
				dialog.markFinished(false);
				field(dialog, "dialog", Stage.class).close();
			}
			return null;
		});
	}

	private static <T> T field(HbciCallbackMessageDialog dialog, String name, Class<T> type) throws ReflectiveOperationException {
		var field = HbciCallbackMessageDialog.class.getDeclaredField(name);
		field.setAccessible(true);
		return type.cast(field.get(dialog));
	}
}
