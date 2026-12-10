package de.zft2.gbanking.tenant;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import de.zft2.gbanking.db.DBController;
import de.zft2.gbanking.db.DBControllerTestUtil;
import de.zft2.gbanking.db.DatabaseIntegrityException;
import de.zft2.gbanking.db.dao.Category;
import de.zft2.gbanking.db.repository.SqlTemplateRepository;

class TenantDatabaseLifecycleManagerTest {

	@TempDir
	private Path tempDirectory;

	@AfterEach
	void resetDatabase() {
		DBControllerTestUtil.closeAndNullifyConnection();
	}

	@Test
	void shouldEncryptVerifyDeleteAndOpenDatabaseAgain() throws Exception {
		try (TenantSession session = createSession("secret")) {
			byte[] originalContent = "SQLite database content".getBytes();
			Files.write(session.paths().databaseFile(), originalContent);
			List<String> closeProgress = new ArrayList<>();
			TenantDatabaseLifecycleManager service = new TenantDatabaseLifecycleManager();

			service.closeAndEncryptDatabase(session, progressCollector(closeProgress));

			assertFalse(Files.exists(session.paths().databaseFile()));
			assertFalse(Files.exists(session.paths().databaseEncryptionTempFile()));
			assertTrue(Files.isRegularFile(session.paths().encryptedDatabaseFile()));
			assertTrue(closeProgress.contains("0/5:UI_TENANT_DB_CLOSE_PROGRESS_CLOSE"));
			assertTrue(closeProgress.contains("1/5:UI_TENANT_DB_CLOSE_PROGRESS_SIDECARS"));
			assertTrue(closeProgress.contains("2/5:UI_TENANT_DB_CLOSE_PROGRESS_ENCRYPT"));
			assertTrue(closeProgress.contains("3/5:UI_TENANT_DB_CLOSE_PROGRESS_VERIFY"));
			assertTrue(closeProgress.contains("4/5:UI_TENANT_DB_CLOSE_PROGRESS_DELETE"));
			assertTrue(closeProgress.contains("5/5:UI_TENANT_DB_CLOSE_PROGRESS_FINISHED"));

			List<String> openProgress = new ArrayList<>();
			TenantDatabaseLifecycleManager.OpenResult result = service.prepareDatabaseForOpen(session, progressCollector(openProgress));

			assertFalse(result.recoveredPlaintext());
			assertFalse(result.sqliteRecoveryRequired());
			assertArrayEquals(originalContent, Files.readAllBytes(session.paths().databaseFile()));
			assertFalse(Files.exists(session.paths().databaseDecryptionTempFile()));
			assertTrue(openProgress.contains("0/4:UI_TENANT_DB_OPEN_PROGRESS_DECRYPT"));
			assertTrue(openProgress.contains("1/4:UI_TENANT_DB_OPEN_PROGRESS_AUTHENTICATED"));
			assertTrue(openProgress.contains("2/4:UI_TENANT_DB_OPEN_PROGRESS_MOVE"));
			assertTrue(openProgress.contains("3/4:UI_TENANT_DB_OPEN_PROGRESS_MOVED"));
		}
	}

	@Test
	void shouldUseLocalPlaintextAndSharedEncryptedDatabaseForExternalDataDirectory() throws Exception {
		Path sharedDataDirectory = tempDirectory.resolve("shared-data");
		Path localWorkDirectory = tempDirectory.resolve("application-work");
		TenantStore tenantStore = new TenantStore(sharedDataDirectory, localWorkDirectory);
		TenantProfile profile = tenantStore.createTenant("external-tenant", "secret".toCharArray());
		try (TenantSession session = tenantStore.authenticateSession(profile.id(), "secret".toCharArray()).orElseThrow()) {
			byte[] originalContent = "local SQLite content".getBytes();
			Files.write(session.paths().databaseFile(), originalContent);
			TenantDatabaseLifecycleManager service = new TenantDatabaseLifecycleManager();

			service.closeAndEncryptDatabase(session, null);

			assertTrue(session.paths().databaseFile().startsWith(localWorkDirectory));
			assertFalse(Files.exists(session.paths().databaseFile()));
			assertTrue(session.paths().encryptedDatabaseFile().startsWith(sharedDataDirectory));
			assertTrue(Files.isRegularFile(session.paths().encryptedDatabaseFile()));

			service.prepareDatabaseForOpen(session, null);

			assertArrayEquals(originalContent, Files.readAllBytes(session.paths().databaseFile()));
		}
	}

	@Test
	void shouldRejectTamperedEncryptedDatabaseWithoutLeavingPlaintext() throws Exception {
		try (TenantSession session = createSession("secret")) {
			Files.writeString(session.paths().databaseFile(), "database-content");
			TenantDatabaseLifecycleManager service = new TenantDatabaseLifecycleManager();
			service.closeAndEncryptDatabase(session, null);
			Files.write(session.paths().encryptedDatabaseFile(), new byte[] { 1 }, StandardOpenOption.APPEND);

			assertThrows(IOException.class, () -> service.prepareDatabaseForOpen(session, null));

			assertFalse(Files.exists(session.paths().databaseFile()));
			assertFalse(Files.exists(session.paths().databaseDecryptionTempFile()));
		}
	}

	@Test
	void shouldPreferPlaintextFromInterruptedSessionOverOlderEncryptedState() throws Exception {
		try (TenantSession session = createSession("secret")) {
			createDatabase(session);
			TenantDatabaseLifecycleManager service = new TenantDatabaseLifecycleManager();
			service.closeAndEncryptDatabase(session, null);
			Path databaseFile = session.paths().databaseFile();
			try (var writer = DriverManager.getConnection("jdbc:sqlite:" + databaseFile);
					var statement = writer.createStatement()) {
				statement.execute("PRAGMA journal_mode=WAL");
				statement.execute("PRAGMA wal_autocheckpoint=0");
				for (String sql : SqlTemplateRepository.getMainBaselineStatements()) {
					statement.addBatch(sql);
				}
				statement.executeBatch();
				statement.execute("CREATE TABLE newer_crash_state (id INTEGER)");
				statement.execute("INSERT INTO newer_crash_state VALUES (42)");

				TenantDatabaseLifecycleManager.OpenResult result = service.prepareDatabaseForOpen(session, null);

				assertTrue(result.recoveredPlaintext());
				assertTrue(result.sqliteRecoveryRequired());
				try (var rows = statement.executeQuery("SELECT id FROM newer_crash_state")) {
					assertEquals(42, rows.getInt(1));
				}
			}
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void shouldRecoverOnlyEmptyRemnantsAndKeepEncryptedSafetyBackup(boolean metadataOnly) throws Exception {
		try (TenantSession session = createSession("secret", metadataOnly)) {
			TenantDatabaseLifecycleManager service = prepareEncryptedDatabase(session);
			createRemnant(session, metadataOnly);
			byte[] remnant = Files.readAllBytes(session.paths().databaseFile());
			byte[] encrypted = Files.readAllBytes(session.paths().encryptedDatabaseFile());
			Path backup;

			try (var prepared = service.prepareDatabaseForOpen(session, null)) {
				backup = prepared.recoveryBackup();
				assertTrue(Files.isRegularFile(backup));
				DBController database = DBController.getInstance(session.paths().databaseDirectory().toString(), null, true);
				assertTrue(database.getAll(Category.class).stream().anyMatch(category -> "Saved category".equals(category.getName())));
				prepared.complete();
			}

			assertArrayEquals(encrypted, Files.readAllBytes(session.paths().encryptedDatabaseFile()));
			Path archive = tempDirectory.resolve("safety.zip");
			new TenantEncryptionManager().decryptContainer(backup, archive, "secret".toCharArray());
			try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(archive))) {
				assertEquals("db/gbanking.db", zip.getNextEntry().getName());
				assertArrayEquals(remnant, zip.readAllBytes());
			}
			try (var files = Files.list(session.paths().databaseDirectory())) {
				assertFalse(files.anyMatch(path -> path.toString().endsWith(".recovery")));
			}
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void shouldRestoreRemnantWhenReplacementOpenDoesNotComplete(boolean initializationFails) throws Exception {
		try (TenantSession session = createSession("secret")) {
			TenantDatabaseLifecycleManager service = prepareEncryptedDatabase(session);
			createRemnant(session, true);
			byte[] remnant = Files.readAllBytes(session.paths().databaseFile());
			byte[] encrypted = Files.readAllBytes(session.paths().encryptedDatabaseFile());
			Path backup;
			try (var prepared = service.prepareDatabaseForOpen(session, null)) {
				backup = prepared.recoveryBackup();
				if (initializationFails) {
					try (var connection = DriverManager.getConnection("jdbc:sqlite:" + session.paths().databaseFile());
							var statement = connection.createStatement()) {
						statement.execute("""
								INSERT INTO ruleBooking_bankAccount (ruleBooking_id, account_id, updatedAt)
								VALUES (2147483647, 2147483647, '2026-12-10T00:00:00.000')
								""");
					}
					assertThrows(DatabaseIntegrityException.class,
							() -> DBController.getInstance(session.paths().databaseDirectory().toString(), null, true));
				} else {
					DBController.getInstance(session.paths().databaseDirectory().toString(), null, true);
				}
				// No completion: roll back both failed initialization and a later open failure.
			}
			assertFalse(DBController.hasOpenConnection());
			assertArrayEquals(remnant, Files.readAllBytes(session.paths().databaseFile()));
			assertArrayEquals(encrypted, Files.readAllBytes(session.paths().encryptedDatabaseFile()));
			assertTrue(Files.isRegularFile(backup));
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "tampered", "invalid-schema", "backup-failure" })
	void shouldKeepOriginalWhenRecoveryPreparationFails(String failure) throws Exception {
		try (TenantSession session = createSession("secret")) {
			TenantDatabaseLifecycleManager service = prepareEncryptedDatabase(session);
			if ("invalid-schema".equals(failure)) {
				createRemnant(session, true);
				service.closeAndEncryptDatabase(session, null);
			} else if ("tampered".equals(failure)) {
				Files.write(session.paths().encryptedDatabaseFile(), new byte[] { 1 }, StandardOpenOption.APPEND);
			}
			createRemnant(session, true);
			if ("backup-failure".equals(failure)) {
				Files.delete(session.paths().backupDirectory());
				Files.writeString(session.paths().backupDirectory(), "blocked");
			}
			byte[] remnant = Files.readAllBytes(session.paths().databaseFile());
			byte[] encrypted = Files.readAllBytes(session.paths().encryptedDatabaseFile());

			Class<? extends Exception> expectedFailure = "invalid-schema".equals(failure) ? DatabaseIntegrityException.class : IOException.class;
			assertThrows(expectedFailure, () -> service.prepareDatabaseForOpen(session, null));

			assertArrayEquals(remnant, Files.readAllBytes(session.paths().databaseFile()));
			assertArrayEquals(encrypted, Files.readAllBytes(session.paths().encryptedDatabaseFile()));
			assertFalse(Files.exists(session.paths().databaseDecryptionTempFile()));
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "partial", "setting", "sidecar", "corrupt" })
	void shouldNotReplaceAmbiguousOrPopulatedDatabase(String content) throws Exception {
		try (TenantSession session = createSession("secret")) {
			TenantDatabaseLifecycleManager service = prepareEncryptedDatabase(session);
			createRemnant(session, "setting".equals(content));
			if ("corrupt".equals(content)) {
				Files.writeString(session.paths().databaseFile(), "not a database");
			} else if ("sidecar".equals(content)) {
				Files.writeString(session.paths().databaseFile().resolveSibling("gbanking.db-journal"), "unresolved");
			} else {
				try (var connection = DriverManager.getConnection("jdbc:sqlite:" + session.paths().databaseFile());
						var statement = connection.createStatement()) {
					statement.execute("setting".equals(content)
							? "UPDATE setting SET attribute = 'user.preference'"
							: "CREATE TABLE booking (id INTEGER PRIMARY KEY)");
				}
			}
			byte[] original = Files.readAllBytes(session.paths().databaseFile());
			byte[] encrypted = Files.readAllBytes(session.paths().encryptedDatabaseFile());

			assertThrows(DatabaseIntegrityException.class, () -> service.prepareDatabaseForOpen(session, null));

			assertArrayEquals(original, Files.readAllBytes(session.paths().databaseFile()));
			assertArrayEquals(encrypted, Files.readAllBytes(session.paths().encryptedDatabaseFile()));
			try (var backups = Files.list(session.paths().backupDirectory())) {
				assertEquals(0, backups.count());
			}
		}
	}

	private void createDatabase(TenantSession session) {
		DBController.getInstance(session.paths().databaseDirectory().toString(), null, true)
				.insertOrUpdate(new Category("Saved category"));
		DBController.resetConnection();
	}

	private TenantDatabaseLifecycleManager prepareEncryptedDatabase(TenantSession session) throws Exception {
		createDatabase(session);
		TenantDatabaseLifecycleManager service = new TenantDatabaseLifecycleManager();
		service.closeAndEncryptDatabase(session, null);
		return service;
	}

	private void createRemnant(TenantSession session, boolean metadataOnly) throws Exception {
		try (var connection = DriverManager.getConnection("jdbc:sqlite:" + session.paths().databaseFile());
				var statement = connection.createStatement()) {
			if (metadataOnly) {
				statement.execute("PRAGMA journal_mode=WAL");
				statement.execute(SqlTemplateRepository.getDdl("SQL_SETUP_CREATE_SETTING"));
				statement.execute("""
						INSERT INTO setting (attribute, value, dataType, editable, visible, updatedAt)
						VALUES ('db.schema.version', '0.1.0', 8, 0, 0, '2026-12-10T00:00:00.000')
						""");
			}
		}
	}

	@Test
	void shouldRemoveSqliteSidecarsOnlyAfterConnectionWasClosed() throws Exception {
		try (TenantSession session = createSession("secret")) {
			Path databaseFile = session.paths().databaseFile();
			Files.writeString(databaseFile, "database-content");
			Files.writeString(databaseFile.resolveSibling(databaseFile.getFileName() + "-journal"), "journal");
			Files.writeString(databaseFile.resolveSibling(databaseFile.getFileName() + "-wal"), "wal");
			Files.writeString(databaseFile.resolveSibling(databaseFile.getFileName() + "-shm"), "shm");

			new TenantDatabaseLifecycleManager().closeAndEncryptDatabase(session, null);

			assertFalse(Files.exists(databaseFile.resolveSibling(databaseFile.getFileName() + "-journal")));
			assertFalse(Files.exists(databaseFile.resolveSibling(databaseFile.getFileName() + "-wal")));
			assertFalse(Files.exists(databaseFile.resolveSibling(databaseFile.getFileName() + "-shm")));
		}
	}

	private TenantSession createSession(String password) {
		return createSession(password, false);
	}

	private TenantSession createSession(String password, boolean separateWorkDirectory) {
		TenantStore tenantStore = separateWorkDirectory
				? new TenantStore(tempDirectory.resolve("data"), tempDirectory.resolve("work"))
				: new TenantStore(tempDirectory.resolve("data"));
		TenantProfile profile = tenantStore.createTenant("tenant", password.toCharArray());
		return tenantStore.authenticateSession(profile.id(), password.toCharArray()).orElseThrow();
	}

	private TenantDatabaseLifecycleManager.ProgressReporter progressCollector(List<String> progressEntries) {
		return (completedSteps, totalSteps, messageKey) -> progressEntries.add(completedSteps + "/" + totalSteps + ":" + messageKey);
	}
}
