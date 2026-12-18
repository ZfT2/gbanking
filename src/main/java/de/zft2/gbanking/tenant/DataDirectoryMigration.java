package de.zft2.gbanking.tenant;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleConsumer;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import de.zft2.gbanking.util.Hashes;

public final class DataDirectoryMigration {

	private static final Logger log = LogManager.getLogger(DataDirectoryMigration.class);
	private static final String DIRECTORY = "directory";
	private final Path configurationDirectory;
	private final Path workDirectory;

	@FunctionalInterface
	public interface Activation {
		void activate(Path target) throws IOException;
	}

	public DataDirectoryMigration(Path configurationDirectory, Path workDirectory) {
		this.configurationDirectory = configurationDirectory.toAbsolutePath().normalize();
		this.workDirectory = workDirectory.toAbsolutePath().normalize();
	}

	public static boolean isSameDirectory(Path first, Path second) throws IOException {
		return first.toAbsolutePath().normalize().equals(second.toAbsolutePath().normalize())
				|| (Files.exists(first) && Files.exists(second) && Files.isSameFile(first, second));
	}

	public void validateSelection(Path source, Path target) throws IOException {
		Path realSource = checkedDirectory(source);
		Path realTarget = checkedDirectory(target);
		if (realSource.startsWith(realTarget) || realTarget.startsWith(realSource)) {
			throw new IOException("Source and destination must be separate, non-nested directories");
		}
		checkEmpty(realTarget, false);
		if (!Files.isWritable(realTarget)) {
			throw new IOException("The destination directory is not writable: " + target);
		}
		for (Path local : List.of(configurationDirectory, workDirectory)) {
			Path canonical = canonicalLocation(local);
			if (canonical.startsWith(realSource) || canonical.startsWith(realTarget) || realTarget.startsWith(canonical)) {
				throw new IOException("Data migration must not overlap local configuration or work: " + local);
			}
		}
	}

	private static void checkEmpty(Path target, boolean ownsLock) throws IOException {
		try (var children = Files.list(target)) {
			if (children.anyMatch(path -> !ownsLock || !TenantLock.isLockFile(path))) {
				throw new IOException("The destination directory must be empty: " + target);
			}
		}
	}

	private static Path checkedDirectory(Path path) throws IOException {
		Path absolute = path.toAbsolutePath().normalize();
		if (!Files.isDirectory(absolute, LinkOption.NOFOLLOW_LINKS)) {
			throw new IOException("Linked or invalid directory: " + path);
		}
		return canonicalLocation(absolute);
	}

	private static void rejectLinks(Path path) throws IOException {
		for (Path current = path.toAbsolutePath(); current != null; current = current.getParent()) {
			BasicFileAttributes attributes = Files.readAttributes(current, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			if (attributes.isSymbolicLink() || attributes.isOther()) {
				throw new IOException("Unsupported linked or special file: " + current);
			}
		}
	}

	/** Returns false when activation succeeded but source entries need manual cleanup. */
	public boolean execute(Path sourceDirectory, Path targetDirectory, Activation activation, DoubleConsumer progress)
			throws IOException {
		return execute(sourceDirectory, targetDirectory, activation, progress, false);
	}

	public void copyPreservingSource(Path sourceDirectory, Path targetDirectory, Activation activation, DoubleConsumer progress)
			throws IOException {
		execute(sourceDirectory, targetDirectory, activation, progress, true);
	}

	void inspectPreservingSource(Path sourceDirectory, Activation action) throws IOException {
		Path source = checkedDirectory(sourceDirectory);
		try (TenantLock ignored = acquire(source)) {
			checkWorkDirectory(source);
			for (Path path : tree(source)) {
				if (!path.getParent().equals(source) || !TenantLock.isLockFile(path)) {
					checkEntry(path);
				}
			}
			action.activate(source);
			checkWorkDirectory(source);
		}
	}

	private boolean execute(Path sourceDirectory, Path targetDirectory, Activation activation, DoubleConsumer progress,
			boolean preserveSource) throws IOException {
		Path source = checkedDirectory(sourceDirectory);
		Path target = checkedDirectory(targetDirectory);
		validateSelection(source, target);
		try (TenantLock sourceLock = acquire(source)) {
			checkWorkDirectory(source);
			// Acquiring the target lock creates its persistent lock file.
			checkEmpty(target, false);
			try (TenantLock targetLock = acquire(target)) {
				checkEmpty(target, true);
				Map<Path, String> entries = snapshot(source);
				copy(source, target, entries, progress);
				verifyContents(target, entries);
				verifyContents(source, entries);
				checkWorkDirectory(source);
				activation.activate(target);
				log.info("Activated migrated data directory: {}", target);
				return preserveSource || cleanSource(source, entries);
			}
		}
	}

	private static Path canonicalLocation(Path path) throws IOException {
		Path parent = path.getParent();
		if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
			// Resolve ancestor aliases, but retain the selected entry for link validation.
			Path location = parent == null ? path : parent.toRealPath().resolve(path.getFileName());
			rejectLinks(location);
			return location.toRealPath();
		}
		if (parent == null) {
			throw new IOException("Unreachable filesystem root: " + path);
		}
		return (Files.exists(parent, LinkOption.NOFOLLOW_LINKS) ? parent.toRealPath() : canonicalLocation(parent))
				.resolve(path.getFileName());
	}

	private static TenantLock acquire(Path directory) throws IOException {
		Path lockFile = directory.resolve("gbanking.lock");
		if (!Files.notExists(lockFile, LinkOption.NOFOLLOW_LINKS)) {
			rejectLinks(lockFile);
		}
		return TenantLock.tryAcquire(directory).orElseThrow(
				() -> new IOException("The data directory is already in use: " + directory));
	}

	private void checkWorkDirectory(Path source) throws IOException {
		Path tenants = source.resolve(TenantPaths.TENANT_DIRECTORY_NAME);
		if (!Files.notExists(tenants, LinkOption.NOFOLLOW_LINKS)) {
			Path canonicalWork = canonicalLocation(workDirectory);
			try (var children = Files.list(tenants)) {
				for (Path tenant : children.toList()) {
					Path workspace = canonicalWork.resolve(TenantPaths.TENANT_DIRECTORY_NAME).resolve(tenant.getFileName());
					if (!Files.notExists(workspace, LinkOption.NOFOLLOW_LINKS)) {
						rejectLinks(workspace);
						for (Path path : tree(workspace)) {
							checkEntry(path);
						}
					}
				}
			}
		}
	}

	private static List<Path> tree(Path root) throws IOException {
		try (var paths = Files.walk(root)) {
			return paths.filter(path -> !path.equals(root)).sorted().toList();
		} catch (UncheckedIOException e) {
			throw e.getCause();
		}
	}

	private static Map<Path, String> snapshot(Path root) throws IOException {
		Map<Path, String> entries = new LinkedHashMap<>();
		for (Path path : tree(root)) {
			if (!path.getParent().equals(root) || !TenantLock.isLockFile(path)) {
				checkEntry(path);
				entries.put(root.relativize(path), fingerprint(path));
			}
		}
		return entries;
	}

	private static void checkEntry(Path path) throws IOException {
		rejectLinks(path);
		String name = path.getFileName().toString();
		if (name.equals(TenantPaths.DATABASE_FILE_NAME) || name.startsWith(".gbanking.db-")
				|| name.endsWith(".db-wal") || name.endsWith(".db-shm") || name.endsWith(".db-journal")
				|| (name.startsWith(TenantPaths.DATABASE_FILE_NAME)
						&& !name.equals(TenantPaths.ENCRYPTED_DATABASE_FILE_NAME) && !name.endsWith(".gbbackup"))) {
			throw new IOException("Unresolved database files; open and close the tenant normally first: " + path);
		}
	}

	private static String fingerprint(Path path) throws IOException {
		return Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) ? DIRECTORY : Hashes.sha256HexOfFile(path);
	}

	private static void verifyContents(Path directory, Map<Path, String> expected) throws IOException {
		if (!snapshot(directory).equals(expected)) {
			throw new IOException("Directory changed or copy incomplete: " + directory);
		}
	}

	private static void copy(Path source, Path target, Map<Path, String> entries, DoubleConsumer progress) throws IOException {
		int completed = 0;
		for (Map.Entry<Path, String> entry : entries.entrySet()) {
			Path destination = target.resolve(entry.getKey());
			if (DIRECTORY.equals(entry.getValue())) {
				Files.createDirectory(destination);
			} else {
				Files.copy(source.resolve(entry.getKey()), destination);
				try (FileChannel channel = FileChannel.open(destination, StandardOpenOption.WRITE)) {
					channel.force(true);
				}
			}
			progress.accept((double) ++completed / entries.size());
		}
	}

	private static boolean cleanSource(Path source, Map<Path, String> entries) {
		List<Path> paths = entries.keySet().stream().sorted(Comparator.reverseOrder()).toList();
		for (Path relative : paths) {
			Path path = source.resolve(relative);
			try {
				if (!Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
					checkEntry(path);
					if (entries.get(relative).equals(fingerprint(path))) {
						Files.delete(path);
					}
				}
			} catch (IOException e) {
				log.warn("Retaining source entry after data migration: {}", path, e);
			}
		}
		try {
			if (snapshot(source).isEmpty()) {
				return true;
			}
		} catch (IOException e) {
			log.warn("Could not inspect source after data migration", e);
		}
		log.warn("New data directory is active; manually clean up remaining source entries in {}", source);
		return false;
	}
}
