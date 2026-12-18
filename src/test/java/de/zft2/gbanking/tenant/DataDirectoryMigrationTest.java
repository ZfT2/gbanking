package de.zft2.gbanking.tenant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import de.zft2.gbanking.util.Hashes;

class DataDirectoryMigrationTest {

	@TempDir
	Path root;
	private Path source;
	private Path target;
	private Path work;
	private DataDirectoryMigration migration;
	private Map<Path, String> original;

	@BeforeEach
	void prepare() throws IOException {
		source = Files.createDirectory(root.resolve("source"));
		target = Files.createDirectory(root.resolve("target"));
		work = Files.createDirectory(root.resolve("work"));
		migration = new DataDirectoryMigration(root.resolve("config"), work);
		write(source, "tenants.properties", "tenant-one and tenant-two");
		write(source, "institute.db", "public bank directory");
		for (String tenant : new String[] { "one", "two" }) {
			write(source, "tenant\\" + tenant + "\\db\\gbanking.db.enc", "encrypted " + tenant);
			write(source, "tenant\\" + tenant + "\\backup\\gbanking.db.weekly.gbbackup", "backup " + tenant);
			write(source, "tenant\\" + tenant + "\\accountStatements\\statement.pdf.enc", "statement " + tenant);
		}
		Files.createDirectory(source.resolve("empty-directory"));
		original = contents(source);
	}

	@Test
	void shouldCopyAndVerifyAllTenantsBeforeActivationAndKeepLocalWork() throws IOException {
		Path workFile = write(work, "unrelated.txt", "keep locally");
		write(work, "tenant\\unrelated\\db\\gbanking.db", "unrelated working database");
		AtomicReference<Double> progress = new AtomicReference<>();
		assertTrue(migration.execute(source, target, destination -> {
			assertEquals(target.toRealPath(), destination);
			assertEquals(original, contents(source));
			assertEquals(original, contents(target));
			assertTrue(TenantLock.tryAcquire(source).isEmpty());
			assertTrue(TenantLock.tryAcquire(target).isEmpty());
		}, value -> progress.set(value)));
		assertEquals(original, contents(target));
		assertTrue(contents(source).isEmpty());
		assertEquals("keep locally", Files.readString(workFile));
		assertEquals(1d, progress.get());
	}

	@Test
	void shouldPreserveSourceAfterCopyAndActivation() throws IOException {
		migration.copyPreservingSource(source, target, destination -> {
			assertEquals(original, contents(source));
			assertEquals(original, contents(destination));
			assertTrue(TenantLock.tryAcquire(source).isEmpty());
			assertTrue(TenantLock.tryAcquire(target).isEmpty());
		}, value -> {});
		assertEquals(original, contents(source));
		assertEquals(original, contents(target));
	}

	@Test
	void shouldMigrateThroughAncestorAlias() throws IOException {
		Path alias = link(root.resolve("alias"), root.toRealPath());
		var aliased = new DataDirectoryMigration(alias.resolve("config"), alias.resolve("work"));
		aliased.copyPreservingSource(alias.resolve("source"), alias.resolve("target"),
				destination -> assertEquals(target.toRealPath(), destination), value -> {});
		assertEquals(original, contents(source));
		assertEquals(original, contents(target));
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void shouldRejectSelectedDirectoryLink(boolean linkedSource) throws IOException {
		Path alias = link(root.resolve("selected"), (linkedSource ? source : target).toRealPath());
		assertThrows(IOException.class, () -> migration.validateSelection(
				linkedSource ? alias : source, linkedSource ? target : alias));
		assertEquals(original, contents(source));
		assertTrue(contents(target).isEmpty());
	}

	@Test
	void shouldRejectInternalLinksAndWorkHazardsThroughAncestorAlias() throws IOException {
		Path alias = link(root.resolve("alias"), root.toRealPath());
		var aliased = new DataDirectoryMigration(alias.resolve("config"), alias.resolve("work"));
		Path internal = link(source.resolve("linked-data"), target.toRealPath());
		assertThrows(IOException.class, () -> aliased.copyPreservingSource(alias.resolve("source"),
				alias.resolve("target"), destination -> failActivation(), value -> {}));
		Files.delete(internal);
		Path workspace = Files.createDirectories(work.resolve("tenant/one"));
		Path linkedWork = link(workspace.resolve("linked-work"), target.toRealPath());
		assertThrows(IOException.class, () -> aliased.inspectPreservingSource(
				alias.resolve("source"), destination -> failActivation()));
		Files.delete(linkedWork);
		write(work, "tenant\\one\\db\\gbanking.db", "unresolved");
		IOException failure = assertThrows(IOException.class, () -> aliased.inspectPreservingSource(
				alias.resolve("source"), destination -> failActivation()));
		assertTrue(failure.getMessage().contains("Unresolved database files"));
		assertTrue(contents(target).isEmpty());
	}

	@Test
	void shouldRejectOverlappingLocalDirectoriesThroughAncestorAlias() throws IOException {
		Path alias = link(root.resolve("alias"), root.toRealPath());
		var aliased = new DataDirectoryMigration(alias.resolve("target/config"), alias.resolve("work"));
		IOException failure = assertThrows(IOException.class, () -> aliased.validateSelection(source, target));
		assertTrue(failure.getMessage().contains("must not overlap"));
		assertThrows(IOException.class, () -> migration.validateSelection(alias.resolve("source"), source));
		assertThrows(IOException.class, () -> migration.validateSelection(source, alias.resolve("work")));
	}

	@ParameterizedTest
	@CsvSource({ ".hidden", "new-file.txt" })
	void shouldRejectDestinationFilledAfterSelection(String name) throws IOException {
		migration.validateSelection(source, target);
		write(target, name, "foreign data");
		assertThrows(IOException.class, () -> executeWithoutActivation());
		assertEquals(original, contents(source));
		assertEquals("foreign data", Files.readString(target.resolve(name)));
	}

	@ParameterizedTest
	@CsvSource({
			"source, tenant\\one\\db\\gbanking.db",
			"source, tenant\\one\\db\\gbanking.db-wal",
			"source, tenant\\one\\db\\gbanking.db.enc.tmp",
			"source, tenant\\one\\db\\.gbanking.db-example.recovery",
			"work, tenant\\two\\db\\gbanking.db",
			"work, tenant\\two\\db\\gbanking.db-shm"
	})
	void shouldNotMigrateUnresolvedDatabaseFiles(String location, String file) throws IOException {
		Path remnant = write("source".equals(location) ? source : work, file, "newer unencrypted data");
		assertThrows(IOException.class, () -> executeWithoutActivation());
		assertEquals("newer unencrypted data", Files.readString(remnant));
		assertTrue(contents(target).isEmpty());
	}

	@Test
	void shouldRejectNestedAndLocalWorkDestinationsAndLockedSource() throws IOException {
		Path nested = Files.createDirectory(source.resolve("nested"));
		assertThrows(IOException.class, () -> migration.validateSelection(source, nested));
		assertThrows(IOException.class, () -> migration.validateSelection(source, work));
		assertThrows(IOException.class, () -> migration.execute(source, work, destination -> failActivation(), value -> {}));
		try (TenantLock lock = TenantLock.tryAcquire(source).orElseThrow()) {
			assertThrows(IOException.class, () -> executeWithoutActivation());
		}
	}

	@Test
	void shouldNotMigrateOrRemoveAnExistingOccupancyMarker() throws IOException {
		Path marker = write(source, DirectoryMarker.FILE_NAME, "computer=other-pc");
		assertThrows(DirectoryMarker.Conflict.class, () -> executeWithoutActivation());
		assertEquals("computer=other-pc", Files.readString(marker));
		assertEquals(original, contents(source));
		assertTrue(contents(target).isEmpty());
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void shouldKeepSourceAndRequireEmptyDestinationAfterFailure(boolean interrupt) throws IOException {
		Class<? extends Exception> failureType = interrupt ? IllegalStateException.class : IOException.class;
		assertThrows(failureType,
				() -> migration.execute(source, target, destination -> failActivation(), value -> {
					if (interrupt) {
						throw new IllegalStateException("Simulated interruption");
					}
					try {
						write(target, "tenants.properties", "foreign data");
					} catch (IOException e) {
						throw new java.io.UncheckedIOException(e);
					}
				}));
		assertEquals(original, contents(source));
		Map<Path, String> partial = contents(target);
		assertFalse(partial.isEmpty());
		if (!interrupt) {
			assertEquals("foreign data", Files.readString(target.resolve("tenants.properties")));
		}
		assertThrows(IOException.class, () -> executeWithoutActivation());
		assertEquals(partial, contents(target));
	}

	@Test
	void shouldKeepBothCopiesWhenConfigurationCannotBeSaved() throws IOException {
		assertThrows(IOException.class, () -> migration.execute(source, target, destination -> {
			assertEquals(original, contents(target));
			throw new IOException("Configuration is read-only");
		}, value -> {}));
		assertEquals(original, contents(source));
		assertEquals(original, contents(target));
	}

	@ParameterizedTest
	@CsvSource({ "source, tenants.properties", "target, tenants.properties", "work, tenant\\one\\db\\gbanking.db" })
	void shouldDetectChangedContentsBeforeActivation(String location, String file) {
		assertThrows(IOException.class, () -> migration.execute(source, target, destination -> failActivation(), value -> {
			if (value == 1d) {
				try {
					Path directory = switch (location) {
					case "source" -> source;
					case "target" -> target;
					default -> work;
					};
					write(directory, file, "tenant-one and tenant-XXX");
				} catch (IOException e) {
					throw new java.io.UncheckedIOException(e);
				}
			}
		}));
		assertTrue(Files.exists(source.resolve("tenants.properties")));
	}

	@Test
	void shouldKeepActivatedTargetAndChangedSourceEntriesWhenCleanupFails() throws IOException {
		assertFalse(migration.execute(source, target, destination -> {
			write(source, "tenants.properties", "new source data");
			write(source, "new-file.txt", "foreign data");
		}, value -> {}));
		assertEquals(original, contents(target));
		assertEquals("new source data", Files.readString(source.resolve("tenants.properties")));
		assertEquals("foreign data", Files.readString(source.resolve("new-file.txt")));
	}

	private void executeWithoutActivation() throws IOException {
		migration.execute(source, target, destination -> failActivation(), value -> {});
	}

	private Path link(Path path, Path destination) throws IOException {
		if (File.separatorChar != '\\') {
			return Files.createSymbolicLink(path, destination);
		}
		try {
			// Directory junctions exercise Windows reparse points without a symlink privilege.
			Process process = new ProcessBuilder("cmd.exe", "/c", "mklink", "/J", path.toString(), destination.toString())
					.redirectErrorStream(true).start();
			String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.Charset.defaultCharset());
			assertEquals(0, process.waitFor(), output);
			return path;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IOException("Interrupted while creating a directory junction", e);
		}
	}

	private void failActivation() {
		throw new AssertionError("Must not activate a new data directory");
	}

	private Path write(Path directory, String relative, String content) throws IOException {
		Path file = directory.resolve(relative.replace('\\', File.separatorChar));
		Files.createDirectories(file.getParent());
		return Files.writeString(file, content);
	}

	private Map<Path, String> contents(Path directory) throws IOException {
		Map<Path, String> result = new LinkedHashMap<>();
		try (var paths = Files.walk(directory)) {
			for (Path file : paths.filter(path -> !path.equals(directory)
					&& (!path.getParent().equals(directory) || !TenantLock.isLockFile(path))).toList()) {
				result.put(directory.relativize(file), Files.isDirectory(file) ? "directory" : Hashes.sha256HexOfFile(file));
			}
		}
		return result;
	}
}
