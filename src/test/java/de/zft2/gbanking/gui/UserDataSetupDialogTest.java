package de.zft2.gbanking.gui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.tenant.FirstRunSetup;
import de.zft2.gbanking.util.AppPaths;
import javafx.scene.control.ButtonType;

class UserDataSetupDialogTest {

	@Test
	void developmentStartShouldNotCreateSetupOrShowDialog() {
		try (var paths = mockStatic(AppPaths.class);
				var setups = mockConstruction(FirstRunSetup.class);
				var dialogs = mockStatic(DialogWindowSupport.class)) {
			paths.when(() -> AppPaths.isReleaseDistribution()).thenReturn(false);

			assertTrue(new UserDataSetupDialog(null).run());
			assertTrue(setups.constructed().isEmpty());
			dialogs.verifyNoInteractions();
		}
	}

	@Test
	void releaseStartShouldStillOfferFirstRunSetup(@TempDir Path root) {
		try (var paths = mockStatic(AppPaths.class);
				var setups = mockConstruction(FirstRunSetup.class);
				var dialogs = mockStatic(DialogWindowSupport.class)) {
			paths.when(() -> AppPaths.isReleaseDistribution()).thenReturn(true);
			paths.when(() -> AppPaths.getApplicationBaseDirectory()).thenReturn(root);
			paths.when(() -> AppPaths.getUserBaseDirectory()).thenReturn(root.resolve("user"));

			assertFalse(new UserDataSetupDialog(null).run());
			assertFalse(setups.constructed().isEmpty());
			dialogs.verify(() -> DialogWindowSupport.showChoice(isNull(), any(), any(), isNull(), any(),
					any(ButtonType.class), any(ButtonType.class), eq(ButtonType.CANCEL)));
		}
	}
}
