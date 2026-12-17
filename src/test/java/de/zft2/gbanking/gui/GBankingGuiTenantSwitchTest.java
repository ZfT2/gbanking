package de.zft2.gbanking.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import de.zft2.gbanking.db.DBController;
import de.zft2.gbanking.gui.BackgroundActionCoordinator.QuiesceMode;
import de.zft2.gbanking.gui.BackgroundActionCoordinator.QuiesceResult;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.gui.dialog.tenant.TenantLoginDialog;
import de.zft2.gbanking.gui.progress.DataDirectoryMigrationProgressBarPanel;
import de.zft2.gbanking.gui.progress.UserDataSetupProgressBarPanel;
import de.zft2.gbanking.service.account.AccountTransactionService;
import de.zft2.gbanking.tenant.DataDirectoryMigration;
import de.zft2.gbanking.tenant.FirstRunSetup;
import javafx.application.Platform;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.stage.Stage;

class GBankingGuiTenantSwitchTest {

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void dataTimestampShouldUseStoredRetrievalUntilAfterInitialization(boolean hasRetrieval) {
		JavaFxTestSupport.callFx(() -> {
			LocalDateTime retrievedAt = LocalDateTime.parse("2026-12-16T17:02:58");
			LocalDateTime startupCommit = retrievedAt.plusDays(1);
			GBankingGui gui = new GBankingGui();
			Label label = new Label();
			setField(gui, "dataTimestampLabel", label);
			DBController db = mock(DBController.class);
			try (var controller = mockStatic(DBController.class);
					var retrieval = mockStatic(AccountTransactionService.class)) {
				controller.when(() -> DBController.getInstance(".")).thenReturn(db);
				when(db.getLastCommittedAt()).thenReturn(startupCommit);
				retrieval.when(() -> AccountTransactionService.getLastSuccessfulRetrievalAt())
						.thenReturn(hasRetrieval ? retrievedAt : null);
				gui.updateDataTimestamp();
				String initialText = gui.getText("UI_STATUS_DATA_AS_OF", hasRetrieval ? "16.12.2026 17:02:58" : "–");
				assertEquals(initialText, label.getText());
				gui.initializeDataTimestamp();
				assertEquals(initialText, label.getText());

				when(db.getLastCommittedAt()).thenReturn(startupCommit.plusMinutes(1));
				gui.updateDataTimestamp();
				assertEquals(gui.getText("UI_STATUS_DATA_AS_OF", "17.12.2026 17:03:58"), label.getText());

				Method reset = GBankingGui.class.getDeclaredMethod("resetMainWindowState");
				reset.setAccessible(true);
				reset.invoke(gui);
				setField(gui, "dataTimestampLabel", label);
				retrieval.when(() -> AccountTransactionService.getLastSuccessfulRetrievalAt()).thenReturn(null);
				gui.updateDataTimestamp();
				assertEquals(gui.getText("UI_STATUS_DATA_AS_OF", "–"), label.getText());
				gui.initializeDataTimestamp();
				assertEquals(gui.getText("UI_STATUS_DATA_AS_OF", "–"), label.getText());
			}
			return null;
		});
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void existingDirectoryShouldOnlyReplaceLocalOptionsAfterSuccessfulSave(boolean fail, @TempDir Path temporary) throws Exception {
		GBankingGui gui = new GBankingGui();
		Map<String, String> original = Map.of(EnvironmentOptions.DATA_DIRECTORY, "./data",
				"lastTenantId", "old-tenant", "language", "en");
		gui.getOptionsMap().putAll(original);
		Map<String, String> expected = Map.of(EnvironmentOptions.DATA_DIRECTORY, temporary.toString(), "language", "en");
		try (var restore = mockStatic(RestoreHandler.class)) {
			restore.when(() -> RestoreHandler.storeOptions(expected)).thenAnswer(invocation -> {
				assertEquals(original, gui.getOptionsMap());
				if (fail) {
					throw new IOException("Cannot save environment settings");
				}
				return null;
			});
			if (fail) {
				assertThrows(IOException.class, () -> gui.storeDataDirectory(temporary));
			} else {
				gui.storeDataDirectory(temporary);
			}
			restore.verify(() -> RestoreHandler.storeOptions(expected));
			assertEquals(fail ? original : expected, gui.getOptionsMap());
		}
	}

	@Test
	void migrationProgressShouldCloseOnSuccessAndFailure(@TempDir Path temporary) {
		JavaFxTestSupport.callFx(() -> {
			Path source = Files.createDirectory(temporary.resolve("source")).toRealPath();
			Path target = Files.createDirectory(temporary.resolve("target")).toRealPath();
			Files.writeString(source.resolve("tenants.properties"), "test registry");
			Map<String, String> options = Map.of(EnvironmentOptions.DATA_DIRECTORY, source.toString(),
					EnvironmentOptions.PENDING_DATA_DIRECTORY, target.toString());
			AtomicReference<Path> activated = new AtomicReference<>();
			var progress = new DataDirectoryMigrationProgressBarPanel(null, options, path -> activated.set(path));
			progress.runAndWait();
			assertNull(progress.getFailure());
			assertTrue(progress.isCleanupComplete());
			assertEquals(target, activated.get());
			var rejected = new DataDirectoryMigrationProgressBarPanel(null, options,
					path -> { throw new AssertionError("Occupied destination must not be activated"); });
			rejected.runAndWait();
			assertNotNull(rejected.getFailure());
			assertFalse(rejected.isCleanupComplete());
			assertEquals("test registry", Files.readString(target.resolve("tenants.properties")));
			return null;
		});
	}

	@Test
	void setupProgressShouldCloseOnSuccessAndFailure(@TempDir Path temporary) {
		JavaFxTestSupport.callFx(() -> {
			Path source = Files.createDirectory(temporary.resolve("old"));
			Files.createDirectory(source.resolve("bin"));
			Path data = Files.createDirectory(source.resolve("data"));
			Files.writeString(data.resolve("tenants.properties"), "test registry");
			FirstRunSetup setup = new FirstRunSetup(temporary.resolve("new"));
			var progress = new UserDataSetupProgressBarPanel(null, setup, source);
			progress.runAndWait();
			assertNull(progress.getFailure());
			assertTrue(setup.isComplete());
			assertEquals("test registry", Files.readString(data.resolve("tenants.properties")));

			FirstRunSetup rejectedSetup = new FirstRunSetup(temporary.resolve("other"));
			var rejected = new UserDataSetupProgressBarPanel(null, rejectedSetup, temporary.resolve("missing"));
			rejected.runAndWait();
			assertNotNull(rejected.getFailure());
			assertFalse(rejectedSetup.isComplete());
			return null;
		});
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void migrationFailureShouldStopBeforeLoginAndAllowCancellingPendingChange(boolean cancel) {
		GBankingGui gui = new GBankingGui();
		gui.getOptionsMap().put(EnvironmentOptions.PENDING_DATA_DIRECTORY, "future-data");
		try (var platform = mockStatic(Platform.class);
				var restore = mockStatic(RestoreHandler.class);
				var layout = mockStatic(GuiLayoutState.class);
				var environment = mockStatic(EnvironmentOptions.class);
				var dialogs = mockStatic(DialogWindowSupport.class);
				var setup = mockConstruction(UserDataSetupDialog.class, (dialog, context) -> when(dialog.run()).thenReturn(true));
				var progress = mockConstruction(DataDirectoryMigrationProgressBarPanel.class,
						(panel, context) -> when(panel.getFailure()).thenReturn(new IOException("Migration failed")));
				var logins = mockConstruction(TenantLoginDialog.class)) {
			dialogs.when(() -> DialogWindowSupport.showChoice(any(), any(), any(), isNull(), any(),
					eq(ButtonType.CLOSE), any(ButtonType.class)))
					.thenAnswer(invocation -> cancel ? Optional.of(invocation.getArgument(6, ButtonType.class)) : Optional.empty());
			gui.start(mock(Stage.class));
			assertEquals(1, progress.constructed().size());
			assertTrue(logins.constructed().isEmpty());
			assertEquals(!cancel, gui.getOptionsMap().containsKey(EnvironmentOptions.PENDING_DATA_DIRECTORY));
			if (cancel) {
				restore.verify(() -> RestoreHandler.storeOptions(Map.of()));
			}
			platform.verify(() -> Platform.exit());
			gui.stop();
		}
	}

	@Test
	void migrationActivationShouldPersistBeforeChangingRuntimePath() throws Exception {
		GBankingGui gui = new GBankingGui();
		Path target = Path.of("future-data").toAbsolutePath();
		gui.getOptionsMap().put(EnvironmentOptions.DATA_DIRECTORY, "./data");
		gui.getOptionsMap().put(EnvironmentOptions.PENDING_DATA_DIRECTORY, target.toString());
		try (var restore = mockStatic(RestoreHandler.class);
				var progress = mockConstruction(DataDirectoryMigrationProgressBarPanel.class, (panel, context) -> {
					when(panel.isCleanupComplete()).thenReturn(true);
					doAnswer(invocation -> {
						DataDirectoryMigration.Activation activation =
								DataDirectoryMigration.Activation.class.cast(context.arguments().get(2));
						assertEquals("./data", gui.getOptionsMap().get(EnvironmentOptions.DATA_DIRECTORY));
						activation.activate(target);
						return null;
					}).when(panel).runAndWait();
				})) {
			Method migrate = GBankingGui.class.getDeclaredMethod("migrateDataDirectory");
			migrate.setAccessible(true);
			assertEquals(true, migrate.invoke(gui));
			restore.verify(() -> RestoreHandler.storeOptions(Map.of(EnvironmentOptions.DATA_DIRECTORY, target.toString())));
			assertEquals(target.toString(), gui.getOptionsMap().get(EnvironmentOptions.DATA_DIRECTORY));
			assertFalse(gui.getOptionsMap().containsKey(EnvironmentOptions.PENDING_DATA_DIRECTORY));
		}
	}

	@Test
	void cancellingTenantSelectionShouldExitWithoutRestoringPreviousTenant() throws Exception {
		GBankingGui gui = mock(GBankingGui.class, CALLS_REAL_METHODS);
		TenantLoginDialog loginDialog = mock(TenantLoginDialog.class);
		Stage mainWindow = mock(Stage.class);
		BackgroundActionCoordinator coordinator = mock(BackgroundActionCoordinator.class);
		setField(gui, "tenantLoginDialog", loginDialog);
		setField(gui, "primaryStage", mainWindow);
		when(loginDialog.closeTenantDatabase()).thenReturn(true);
		when(loginDialog.loginTenant()).thenReturn(false);
		// Even an available previous session must never bypass the cancelled login.
		when(loginDialog.reopenActiveTenant()).thenReturn(true);
		when(coordinator.quiesce(QuiesceMode.WAIT, Duration.ZERO))
				.thenReturn(CompletableFuture.completedFuture(new QuiesceResult(true, List.of())));

		try (var platform = mockStatic(Platform.class);
				var coordinators = mockStatic(BackgroundActionCoordinator.class);
				var layout = mockStatic(GuiLayoutState.class)) {
			platform.when(() -> Platform.isFxApplicationThread()).thenReturn(true);
			coordinators.when(() -> BackgroundActionCoordinator.getInstance()).thenReturn(coordinator);

			gui.switchTenant();

			verify(loginDialog).loginTenant();
			verify(loginDialog, never()).reopenActiveTenant();
			verify(loginDialog).releaseTenantLock();
			verify(mainWindow).hide();
			verify(mainWindow, never()).show();
			verify(coordinator).stopAcceptingActions();
			platform.verify(() -> Platform.exit());
		}
	}

	private void setField(GBankingGui gui, String name, Object value) throws Exception {
		Field field = GBankingGui.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(gui, value);
	}
}
