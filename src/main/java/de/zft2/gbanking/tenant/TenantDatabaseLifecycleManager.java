package de.zft2.gbanking.tenant;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.UUID;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import de.zft2.gbanking.db.DBController;
import de.zft2.gbanking.db.DatabaseIntegrityException;
import de.zft2.gbanking.db.DatabaseSchema;
import de.zft2.gbanking.db.SqliteSidecarFiles;
import de.zft2.gbanking.util.FileCleanup;

public class TenantDatabaseLifecycleManager {

	private static final Logger log = LogManager.getLogger(TenantDatabaseLifecycleManager.class);
	private static final ProgressReporter NO_PROGRESS = (completedSteps, totalSteps, messageKey) -> {
	};

	private final TenantEncryptionManager encryptionManager;

	public TenantDatabaseLifecycleManager() {
		this(new TenantEncryptionManager());
	}

	TenantDatabaseLifecycleManager(TenantEncryptionManager encryptionManager) {
		this.encryptionManager = encryptionManager;
	}

	public OpenResult prepareDatabaseForOpen(TenantSession session, ProgressReporter progressReporter) throws IOException {
		ProgressReporter progress = progressReporter != null ? progressReporter : NO_PROGRESS;
		TenantPaths paths = session.paths();
		paths.createDirectories();
		Files.deleteIfExists(paths.databaseDecryptionTempFile());
		Files.deleteIfExists(paths.databaseEncryptionTempFile());

		boolean plaintextExists = Files.exists(paths.databaseFile(), LinkOption.NOFOLLOW_LINKS);
		if (plaintextExists && DatabaseSchema.isEmptyRemnant(paths.databaseFile())) {
			return recoverEmptyDatabase(session, progress);
		}
		if (plaintextExists || !Files.isRegularFile(paths.encryptedDatabaseFile())) {
			boolean recoveredPlaintext = plaintextExists && Files.isRegularFile(paths.encryptedDatabaseFile());
			progress.report(1, 4, recoveredPlaintext ? "UI_TENANT_DB_OPEN_PROGRESS_RECOVERY" : "UI_TENANT_DB_OPEN_PROGRESS_NEW");
			progress.report(2, 4, "UI_TENANT_DB_OPEN_PROGRESS_PLAINTEXT_READY");
			progress.report(3, 4, "UI_TENANT_DB_OPEN_PROGRESS_MOVE_SKIPPED");
			return new OpenResult(recoveredPlaintext, plaintextExists && SqliteSidecarFiles.anyExist(paths.databaseFile()), null, null);
		}

		progress.report(0, 4, "UI_TENANT_DB_OPEN_PROGRESS_DECRYPT");
		encryptionManager.decryptFile(paths.encryptedDatabaseFile(), paths.databaseDecryptionTempFile(), session.dataKey());
		progress.report(1, 4, "UI_TENANT_DB_OPEN_PROGRESS_AUTHENTICATED");
		progress.report(2, 4, "UI_TENANT_DB_OPEN_PROGRESS_MOVE");
		encryptionManager.moveAtomically(paths.databaseDecryptionTempFile(), paths.databaseFile());
		progress.report(3, 4, "UI_TENANT_DB_OPEN_PROGRESS_MOVED");
		return new OpenResult(false, false, null, null);
	}

	private OpenResult recoverEmptyDatabase(TenantSession session, ProgressReporter progress) throws IOException {
		TenantPaths paths = session.paths();
		if (!Files.isRegularFile(paths.encryptedDatabaseFile()) || SqliteSidecarFiles.anyExist(paths.databaseFile())) {
			throw new DatabaseIntegrityException("Empty database requires an encrypted recovery source and no unresolved SQLite sidecars");
		}
		Path backup = new TenantBackupManager().createRecoveryBackup(session);
		log.warn("Preserved empty database before recovery in encrypted backup: {}", backup);
		Path candidate = paths.databaseDecryptionTempFile();
		Path previous = paths.databaseFile().resolveSibling(".gbanking.db-" + UUID.randomUUID() + ".recovery");
		try {
			progress.report(0, 4, "UI_TENANT_DB_OPEN_PROGRESS_DECRYPT");
			encryptionManager.decryptFile(paths.encryptedDatabaseFile(), candidate, session.dataKey());
			DBController.validateDatabaseIntegrity(candidate, true);
			Files.move(paths.databaseFile(), previous);
			try {
				Files.move(candidate, paths.databaseFile());
			} catch (IOException | RuntimeException failure) {
				try {
					Files.move(previous, paths.databaseFile());
				} catch (IOException | RuntimeException rollbackFailure) {
					failure.addSuppressed(rollbackFailure);
					log.error("Could not restore database from {}", previous, rollbackFailure);
				}
				throw failure;
			}
			return new OpenResult(false, false, backup, previous);
		} catch (IOException | RuntimeException failure) {
			FileCleanup.deleteAfterFailure(candidate, failure);
			for (Path sidecar : SqliteSidecarFiles.of(candidate)) {
				FileCleanup.deleteAfterFailure(sidecar, failure);
			}
			throw failure;
		}
	}

	public void closeAndEncryptDatabase(TenantSession session, ProgressReporter progressReporter) throws IOException {
		ProgressReporter progress = progressReporter != null ? progressReporter : NO_PROGRESS;
		TenantPaths paths = session.paths();
		progress.report(0, 5, "UI_TENANT_DB_CLOSE_PROGRESS_CLOSE");
		DBController.resetConnection();
		progress.report(1, 5, "UI_TENANT_DB_CLOSE_PROGRESS_SIDECARS");
		removeSqliteSidecars(paths.databaseFile());
		Files.deleteIfExists(paths.databaseEncryptionTempFile());

		if (!Files.isRegularFile(paths.databaseFile())) {
			progress.report(5, 5, "UI_TENANT_DB_CLOSE_PROGRESS_NO_DATABASE");
			return;
		}

		progress.report(2, 5, "UI_TENANT_DB_CLOSE_PROGRESS_ENCRYPT");
		encryptionManager.encryptFile(paths.databaseFile(), paths.databaseEncryptionTempFile(), session);
		progress.report(3, 5, "UI_TENANT_DB_CLOSE_PROGRESS_VERIFY");
		encryptionManager.verifyFile(paths.databaseEncryptionTempFile(), session.dataKey());
		encryptionManager.moveAtomically(paths.databaseEncryptionTempFile(), paths.encryptedDatabaseFile());
		progress.report(4, 5, "UI_TENANT_DB_CLOSE_PROGRESS_DELETE");
		Files.delete(paths.databaseFile());
		progress.report(5, 5, "UI_TENANT_DB_CLOSE_PROGRESS_FINISHED");
	}

	static void removeSqliteSidecars(Path databaseFile) throws IOException {
		for (Path sidecar : SqliteSidecarFiles.of(databaseFile)) {
			Files.deleteIfExists(sidecar);
			if (Files.exists(sidecar)) {
				throw new IOException("SQLite sidecar file could not be removed: " + sidecar.getFileName());
			}
		}
	}

	public static final class OpenResult implements AutoCloseable {

		private final boolean recoveredPlaintext;
		private final boolean sqliteRecoveryRequired;
		private final Path recoveryBackup;
		private final Path previousDatabase;
		private boolean completed;

		private OpenResult(boolean recoveredPlaintext, boolean sqliteRecoveryRequired, Path recoveryBackup, Path previousDatabase) {
			this.recoveredPlaintext = recoveredPlaintext;
			this.sqliteRecoveryRequired = sqliteRecoveryRequired;
			this.recoveryBackup = recoveryBackup;
			this.previousDatabase = previousDatabase;
		}

		public boolean recoveredPlaintext() {
			return recoveredPlaintext;
		}

		public boolean sqliteRecoveryRequired() {
			return sqliteRecoveryRequired;
		}

		public Path recoveryBackup() {
			return recoveryBackup;
		}

		public void complete() throws IOException {
			if (previousDatabase != null) {
				Files.delete(previousDatabase);
			}
			completed = true;
		}

		@Override
		public void close() throws IOException {
			if (completed || previousDatabase == null) {
				return;
			}
			Path databaseFile = previousDatabase.resolveSibling(TenantPaths.DATABASE_FILE_NAME);
			try {
				DBController.resetConnection();
				removeSqliteSidecars(databaseFile);
				Files.deleteIfExists(databaseFile);
				Files.move(previousDatabase, databaseFile);
				completed = true;
			} catch (IOException | RuntimeException failure) {
				log.error("Could not restore original database from {}; encrypted safety backup: {}", previousDatabase, recoveryBackup, failure);
				throw failure;
			}
		}
	}

	@FunctionalInterface
	public interface ProgressReporter {

		void report(int completedSteps, int totalSteps, String messageKey);
	}
}
