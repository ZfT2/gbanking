package de.zft2.gbanking.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import de.zft2.gbanking.util.FileMoves;

class RestoreHandlerEnvironmentTest {

	@TempDir
	private Path tempDirectory;

	@Test
	void failedAtomicReplacementShouldLeavePreviousEnvironmentFileIntact() throws IOException {
		Path guiFile = tempDirectory.resolve("gui.properties");
		Path envFile = tempDirectory.resolve("env.properties");
		String previous = "# Keep active source\ndataDirectory=old-data\n";
		Files.writeString(envFile, previous);
		try (var moves = mockStatic(FileMoves.class, CALLS_REAL_METHODS)) {
			moves.when(() -> FileMoves.replaceAtomically(any(Path.class), eq(envFile.toAbsolutePath().normalize())))
					.thenThrow(new IOException("Simulated atomic replacement failure"));
			assertThrows(IOException.class, () -> RestoreHandler.storeOptions(
					Map.of(EnvironmentOptions.DATA_DIRECTORY, "new-data"), guiFile, envFile));
		}
		assertEquals(previous, Files.readString(envFile));
		try (var files = Files.list(tempDirectory)) {
			assertEquals(2, files.count());
		}
	}

	@Test
	void shouldStoreGuiAndEnvironmentOptionsSeparately() throws Exception {
		Path guiFile = tempDirectory.resolve("gui.properties");
		Path environmentFile = tempDirectory.resolve("env.properties");
		Files.writeString(guiFile, "# Keep GUI comment\nonlyOnlineAccounts=false\n", StandardCharsets.UTF_8);
		Files.writeString(environmentFile, "! Keep environment comment\nlanguage=de\n", StandardCharsets.UTF_8);
		Map<String, String> options = new HashMap<>();
		options.put(EnvironmentOptions.DATA_DIRECTORY, "X:/shared-data");
		options.put(EnvironmentOptions.PENDING_DATA_DIRECTORY, "Y:\\future-data");
		options.put(EnvironmentOptions.DEFAULT_DIR_IMPORT, "X:/imports");
		options.put(EnvironmentOptions.DEFAULT_DIR_EXPORT, "X:/exports");
		options.put(EnvironmentOptions.IMPORT_PROPERTIES_DIRECTORY, "X:/import-properties");
		for (String key : EnvironmentOptions.FILE_TRANSFER_DIRECTORIES) {
			options.put(key, "X:/" + key);
		}
		options.put("lastTenantId", "tenant-id");
		options.put("language", "en");
		options.put(RestoreHandler.ONLY_ONLINE_ACCOUNTS, "true");
		options.put(RestoreHandler.ONLY_SECURITIES_WITH_HOLDINGS, "true");
		options.put(GuiLayoutState.OPTION_PREFIX + "window.width", "1200");

		RestoreHandler.storeOptions(options, guiFile, environmentFile);

		Properties guiProperties = load(guiFile);
		Properties environmentProperties = load(environmentFile);
		assertEquals("true", guiProperties.getProperty(RestoreHandler.ONLY_ONLINE_ACCOUNTS));
		assertEquals("true", guiProperties.getProperty(RestoreHandler.ONLY_SECURITIES_WITH_HOLDINGS));
		assertEquals("1200", guiProperties.getProperty(GuiLayoutState.OPTION_PREFIX + "window.width"));
		assertFalse(guiProperties.containsKey(EnvironmentOptions.DATA_DIRECTORY));
		assertEquals("X:/shared-data", environmentProperties.getProperty(EnvironmentOptions.DATA_DIRECTORY));
		assertEquals("X:/imports", environmentProperties.getProperty(EnvironmentOptions.DEFAULT_DIR_IMPORT));
		assertEquals("X:/exports", environmentProperties.getProperty(EnvironmentOptions.DEFAULT_DIR_EXPORT));
		assertEquals("X:/import-properties", environmentProperties.getProperty(EnvironmentOptions.IMPORT_PROPERTIES_DIRECTORY));
		assertEquals("tenant-id", environmentProperties.getProperty("lastTenantId"));
		assertEquals("en", environmentProperties.getProperty("language"));
		Map<String, String> restored = new HashMap<>();
		RestoreHandler.restoreOptions(restored, guiFile, environmentFile);
		assertEquals("Y:\\future-data", restored.get(EnvironmentOptions.PENDING_DATA_DIRECTORY));
		assertEquals("X:/shared-data", restored.get(EnvironmentOptions.DATA_DIRECTORY));
		for (String key : EnvironmentOptions.FILE_TRANSFER_DIRECTORIES) {
			assertFalse(guiProperties.containsKey(key));
			assertEquals(options.get(key), restored.get(key));
		}
		assertTrue(Files.readString(guiFile, StandardCharsets.UTF_8).contains("# Keep GUI comment"));
		assertTrue(Files.readString(environmentFile, StandardCharsets.UTF_8).contains("! Keep environment comment"));
	}

	@Test
	void activationShouldPersistNewDirectoryAndRemovePendingChangeAtomically() throws Exception {
		Path guiFile = tempDirectory.resolve("gui.properties");
		Path envFile = tempDirectory.resolve("env.properties");
		Map<String, String> options = new HashMap<>();
		options.put(EnvironmentOptions.DATA_DIRECTORY, "./data");
		options.put(EnvironmentOptions.PENDING_DATA_DIRECTORY, "Y:\\future-data");
		RestoreHandler.storeOptions(options, guiFile, envFile);
		options.put(EnvironmentOptions.DATA_DIRECTORY, options.remove(EnvironmentOptions.PENDING_DATA_DIRECTORY));
		RestoreHandler.storeOptions(options, guiFile, envFile);
		Map<String, String> restored = new HashMap<>();
		RestoreHandler.restoreOptions(restored, guiFile, envFile);
		assertEquals("Y:\\future-data", restored.get(EnvironmentOptions.DATA_DIRECTORY));
		assertFalse(restored.containsKey(EnvironmentOptions.PENDING_DATA_DIRECTORY));
		try (var files = Files.list(tempDirectory)) {
			assertEquals(2, files.count());
		}
	}

	@Test
	void shouldPreferEnvironmentFileAndKeepOptionalDirectoriesEmpty() throws Exception {
		Path environmentFile = tempDirectory.resolve("env.properties");
		Properties environmentProperties = new Properties();
		environmentProperties.setProperty(EnvironmentOptions.DATA_DIRECTORY, "X:/environment-data");
		environmentProperties.setProperty("language", "en");
		store(environmentFile, environmentProperties);
		Map<String, String> restored = new HashMap<>();

		RestoreHandler.restoreOptions(restored, tempDirectory.resolve("missing-gui.properties"), environmentFile);

		assertEquals("X:/environment-data", restored.get(EnvironmentOptions.DATA_DIRECTORY));
		assertEquals(EnvironmentOptions.DEFAULT_IMPORT_PROPERTIES_DIRECTORY,
				restored.get(EnvironmentOptions.IMPORT_PROPERTIES_DIRECTORY));
		assertEquals("en", restored.get("language"));
		assertNull(restored.get(EnvironmentOptions.DEFAULT_DIR_IMPORT));
		assertNull(restored.get(EnvironmentOptions.DEFAULT_DIR_EXPORT));
	}

	@Test
	void shouldAdoptLegacyDirectoriesOnceWithoutOverridingScopedOrClearedValues() throws Exception {
		Path guiFile = tempDirectory.resolve("gui.properties");
		Path environmentFile = tempDirectory.resolve("env.properties");
		Files.writeString(environmentFile, "defaultDirImport=imports\ndefaultDirExport=exports\n"
				+ "defaultDirImportStocks=portfolio-imports\n");
		Map<String, String> options = new HashMap<>();
		RestoreHandler.restoreOptions(options, guiFile, environmentFile);
		assertEquals("portfolio-imports", options.get(EnvironmentOptions.DEFAULT_DIR_IMPORT_STOCKS));
		assertEquals("imports", options.get(EnvironmentOptions.DEFAULT_DIR_IMPORT_BOOKINGS));
		assertEquals("imports", options.get(EnvironmentOptions.DEFAULT_DIR_IMPORT_MONEY_TRANSFERS));
		for (String key : EnvironmentOptions.FILE_TRANSFER_DIRECTORIES) {
			if (key.startsWith(EnvironmentOptions.DEFAULT_DIR_EXPORT)) {
				assertEquals("exports", options.get(key));
			}
		}
		options.remove(EnvironmentOptions.DEFAULT_DIR_IMPORT_MONEY_TRANSFERS);
		options.remove(EnvironmentOptions.DEFAULT_DIR_EXPORT_STOCKS);
		RestoreHandler.storeOptions(options, guiFile, environmentFile);
		Map<String, String> restored = new HashMap<>();
		RestoreHandler.restoreOptions(restored, guiFile, environmentFile);
		assertNull(restored.get(EnvironmentOptions.DEFAULT_DIR_IMPORT_MONEY_TRANSFERS));
		assertNull(restored.get(EnvironmentOptions.DEFAULT_DIR_EXPORT_STOCKS));
		assertEquals("portfolio-imports", restored.get(EnvironmentOptions.DEFAULT_DIR_IMPORT_STOCKS));
		assertEquals("imports", restored.get(EnvironmentOptions.DEFAULT_DIR_IMPORT_BOOKINGS));
	}

	private Properties load(Path file) throws IOException {
		Properties properties = new Properties();
		try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
			properties.load(reader);
		}
		return properties;
	}

	private void store(Path file, Properties properties) throws IOException {
		try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
			properties.store(writer, "test");
		}
	}
}
