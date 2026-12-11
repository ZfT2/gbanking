package de.zft2.gbanking.gui.dialog.tenant;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import de.zft2.gbanking.gui.EnvironmentOptions;
import de.zft2.gbanking.gui.GBankingGui;
import de.zft2.gbanking.gui.JavaFxTestSupport;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.messages.Messages;
import de.zft2.gbanking.tenant.TenantLock;
import de.zft2.gbanking.tenant.TenantStore;
import javafx.application.Platform;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.Stage;
import javafx.stage.Window;

class ExistingDataDirectoryTest {

	@TempDir
	Path temporary;

	@Test
	void secondInstallationShouldReuseTenantsAndTransferLockWithoutChangingRegistry() throws Exception {
		Path directory = temporary.toRealPath();
		TenantStore store = new TenantStore(directory);
		var profile = store.createTenant("Shared", "secret".toCharArray());
		byte[] registry = Files.readAllBytes(directory.resolve("tenants.properties"));
		Map<String, String> options = new HashMap<>();
		GBankingGui gui = gui(options);
		doAnswer(invocation -> {
			options.put(EnvironmentOptions.DATA_DIRECTORY, invocation.getArgument(0, Path.class).toString());
			return null;
		}).when(gui).storeDataDirectory(any());
		TenantLoginDialog login = new TenantLoginDialog(gui);
		try {
			login.useExistingDataDirectory(directory);
			login.useExistingDataDirectory(directory);
			assertEquals(directory.toString(), options.get(EnvironmentOptions.DATA_DIRECTORY));
			assertTrue(TenantLock.tryAcquire(directory).isEmpty());
			TenantStore second = new TenantStore(directory, temporary.resolve("local-work"));
			try (var session = second.authenticateSession(profile.id(), "secret".toCharArray()).orElseThrow()) {
				assertTrue(session.paths().usesSeparateDatabaseDirectory());
				assertEquals(store.getTenantDirectory(profile.id()), session.paths().tenantDirectory());
			}
			assertArrayEquals(registry, Files.readAllBytes(directory.resolve("tenants.properties")));
			Path other = directory.resolve("other");
			new TenantStore(other).createTenant("Other", "secret".toCharArray());
			doThrow(new IOException("read-only")).when(gui).storeDataDirectory(other);
			assertThrows(IOException.class, () -> login.useExistingDataDirectory(other));
			assertTrue(TenantLock.tryAcquire(directory).isEmpty());
			doAnswer(invocation -> null).when(gui).storeDataDirectory(other);
			login.useExistingDataDirectory(other);
			assertTrue(TenantLock.tryAcquire(other).isEmpty());
		} finally {
			login.releaseTenantLock();
		}
		try (var lock = TenantLock.tryAcquire(directory).orElseThrow()) {
			assertTrue(lock.isFor(directory));
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "empty", "malformed", "occupied", "save-failure" })
	void rejectedSelectionShouldPreservePreviousPathAndReleaseCandidate(String scenario) throws Exception {
		Path directory = temporary.toRealPath();
		Map<String, String> options = new HashMap<>(Map.of(EnvironmentOptions.DATA_DIRECTORY, "previous"));
		GBankingGui gui = gui(options);
		if (!scenario.equals("empty")) {
			new TenantStore(directory).createTenant("Shared", "secret".toCharArray());
		}
		if (scenario.equals("malformed")) {
			Files.writeString(directory.resolve("tenants.properties"), "tenant.ids=00000000-0000-0000-0000-000000000001");
		}
		if (scenario.equals("save-failure")) {
			doThrow(new IOException("read-only")).when(gui).storeDataDirectory(any());
		}
		TenantLock occupied = scenario.equals("occupied") ? TenantLock.tryAcquire(directory).orElseThrow() : null;
		TenantLoginDialog login = new TenantLoginDialog(gui);
		try {
			assertThrows(IOException.class, () -> login.useExistingDataDirectory(directory));
			assertEquals(Map.of(EnvironmentOptions.DATA_DIRECTORY, "previous"), options);
			if (!scenario.equals("save-failure")) {
				verify(gui, never()).storeDataDirectory(any());
			}
		} finally {
			login.releaseTenantLock();
			if (occupied != null) {
				occupied.close();
			}
		}
		try (var lock = TenantLock.tryAcquire(directory).orElseThrow()) {
			assertTrue(lock.isFor(directory));
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void unavailableConfiguredStorageShouldOfferRecoveryWithoutCreatingIt(boolean malformed) {
		Path missing = temporary.resolve("disconnected");
		String configured = malformed ? "bad\0path" : missing.toString();
		GBankingGui gui = gui(new HashMap<>(Map.of(EnvironmentOptions.DATA_DIRECTORY, configured)));
		try (var dialogs = mockStatic(DialogWindowSupport.class)) {
			dialogs.when(() -> DialogWindowSupport.showChoice(any(), any(), any(), any(), any(), any(), any()))
					.thenReturn(Optional.empty());
			assertFalse(new TenantLoginDialog(gui).loginTenant());
			assertFalse(Files.exists(missing));
			dialogs.verify(() -> DialogWindowSupport.showChoice(any(), any(Alert.AlertType.class), any(),
					any(), any(), any(ButtonType.class), any(ButtonType.class)));
		}
	}

	@ParameterizedTest
	@CsvSource({ "false,false", "true,false", "true,true" })
	void occupiedMarkerShouldRequireBothConfirmationsBeforeSelection(boolean release, boolean confirm) throws Exception {
		Path directory = temporary.toRealPath();
		new TenantStore(directory).createTenant("Shared", "secret".toCharArray());
		Path marker = directory.resolve("gbanking.active.properties");
		String original = "computer=other-pc\nip=192.0.2.1\nstartedAt=yesterday";
		Files.writeString(marker, original);
		GBankingGui gui = gui(new HashMap<>());
		TenantLoginDialog login = new TenantLoginDialog(gui);
		try (var dialogs = mockStatic(DialogWindowSupport.class)) {
			dialogs.when(() -> DialogWindowSupport.showChoice(any(), any(), any(), any(), any(), any(), any()))
					.thenAnswer(invocation -> {
						assertTrue(invocation.getArgument(4, String.class).contains("other-pc"));
						return Optional.of(release ? invocation.getArgument(5, ButtonType.class) : ButtonType.CANCEL);
					});
			dialogs.when(() -> DialogWindowSupport.showConfirmation(any(), any(), any(), any(), any(String.class), any(), any()))
					.thenReturn(confirm);
			if (release && confirm) {
				login.useExistingDataDirectory(directory);
				assertNotEquals(original, Files.readString(marker));
				verify(gui).storeDataDirectory(directory);
			} else {
				assertThrows(IOException.class, () -> login.useExistingDataDirectory(directory));
				assertEquals(original, Files.readString(marker));
				verify(gui, never()).storeDataDirectory(any());
			}
		} finally {
			login.releaseTenantLock();
		}
		assertEquals(!(release && confirm), Files.exists(marker));
	}

	@ParameterizedTest
	@ValueSource(strings = { "default", "external", "long" })
	void directoryLinkShouldShowEffectivePathBesideDemoAndRequestSelection(String setting) {
		JavaFxTestSupport.runFx(() -> {
			boolean standard = setting.equals("default");
			String external = setting.equals("long") ? "shared-data-directory-".repeat(5) : "shared";
			Path directory = standard ? EnvironmentOptions.resolveDataDirectory(Map.of())
					: temporary.resolve(external);
			TenantSelectionDialog dialog = new TenantSelectionDialog(null, new TenantStore(temporary), directory);
			AtomicReference<Throwable> failure = new AtomicReference<>();
			Platform.runLater(() -> {
				Stage stage = (Stage) Window.getWindows().stream().filter(window -> window.isShowing()
						&& window.getScene().getRoot().lookup(".hyperlink") != null).findFirst().orElseThrow();
				try {
					Hyperlink link = (Hyperlink) stage.getScene().getRoot().lookup(".hyperlink");
					HBox row = (HBox) link.getParent();
					var demo = row.getChildren().get(1);
					assertEquals(standard ? "Vorhandenes Datenverzeichnis verwenden ..." : directory.toString(), link.getText());
					assertEquals(link, row.getChildren().get(0));
					assertEquals(row.getWidth(), demo.getBoundsInParent().getMaxX(), 1);
					assertEquals(0, link.getBoundsInParent().getMinX(), 1);
					assertTrue(link.getBoundsInParent().getMaxX() < demo.getBoundsInParent().getMinX());
					assertTrue(stage.getScene().getRoot().lookupAll(".label").stream()
							.noneMatch(node -> node instanceof Label label && directory.toString().equals(label.getText())));
					ComboBox<?> languages = (ComboBox<?>) stage.getScene().getRoot().lookup(".combo-box");
					languages.getSelectionModel().select(1);
					assertEquals(standard ? "Use existing data directory ..." : directory.toString(), link.getText());
					link.fire();
				} catch (RuntimeException | AssertionError exception) {
					failure.set(exception);
				} finally {
					stage.close();
					Messages.setLocale(Messages.localeFromCode("de"));
				}
			});
			assertTrue(dialog.showAndWait(null, "de").isEmpty());
			if (failure.get() != null) {
				throw new AssertionError("Could not select directory action", failure.get());
			}
			assertTrue(dialog.isDataDirectoryChangeRequested());
			assertFalse(Files.exists(temporary.resolve("tenants.properties")));
		});
	}

	@Test
	void cancellingChooserShouldKeepConfiguredEmptyRegistryAndReturnToSignIn() throws Exception {
		Path directory = temporary.toRealPath();
		Files.writeString(directory.resolve("tenants.properties"), "tenant.ids=");
		Map<String, String> original = Map.of(EnvironmentOptions.DATA_DIRECTORY, directory.toString(), "language", "en");
		GBankingGui gui = gui(new HashMap<>(original));
		TenantLoginDialog login = new TenantLoginDialog(gui);
		try (var dialogs = mockConstruction(TenantSelectionDialog.class, (dialog, context) -> {
			when(dialog.showAndWait(any(), any())).thenReturn(Optional.empty());
			when(dialog.getSelectedLanguageCode()).thenReturn("en");
			when(dialog.isDataDirectoryChangeRequested()).thenReturn(context.getCount() == 1);
		}); var choosers = mockConstruction(DirectoryChooser.class)) {
			assertFalse(login.loginTenant());
			assertEquals(2, dialogs.constructed().size());
			assertEquals(1, choosers.constructed().size());
			assertEquals(original, gui.getOptionsMap());
			verify(gui, never()).storeDataDirectory(any());
		} finally {
			login.releaseTenantLock();
		}
	}

	private GBankingGui gui(Map<String, String> options) {
		GBankingGui gui = mock(GBankingGui.class);
		when(gui.getOptionsMap()).thenReturn(options);
		return gui;
	}
}
