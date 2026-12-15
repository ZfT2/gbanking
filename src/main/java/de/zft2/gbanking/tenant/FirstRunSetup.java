package de.zft2.gbanking.tenant;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Properties;
import java.util.function.DoubleConsumer;

import de.zft2.gbanking.util.Hashes;
import de.zft2.gbanking.util.PropertiesFileSupport;

public final class FirstRunSetup {

	private static final String MARKER = ".setup-complete";
	private static final String DATA_DIRECTORY = "dataDirectory";
	private static final String IMPORT_DIRECTORY = "importPropertiesDirectory";
	private final Path userDirectory;

	public FirstRunSetup(Path userDirectory) {
		this.userDirectory = userDirectory.toAbsolutePath().normalize();
	}

	public boolean isComplete() {
		return Files.isRegularFile(userDirectory.resolve(MARKER), LinkOption.NOFOLLOW_LINKS);
	}

	public static boolean hasLegacyData(Path directory) {
		return Files.isRegularFile(directory.resolve("tenants.properties"), LinkOption.NOFOLLOW_LINKS)
				|| Files.isRegularFile(directory.resolve("data").resolve("tenants.properties"), LinkOption.NOFOLLOW_LINKS)
				|| Files.isRegularFile(directory.resolve("properties").resolve("env.properties"), LinkOption.NOFOLLOW_LINKS);
	}

	public void startEmpty() throws IOException {
		run(null, progress -> {});
	}

	public void migrate(Path selectedDirectory) throws IOException {
		migrate(selectedDirectory, progress -> {});
	}

	public void migrate(Path selectedDirectory, DoubleConsumer progress) throws IOException {
		run(selectedDirectory.toAbsolutePath().normalize(), progress);
	}

	private void run(Path selectedDirectory, DoubleConsumer progress) throws IOException {
		Files.createDirectories(userDirectory);
		try (TenantLock ignored = TenantLock.tryAcquire(userDirectory)
				.orElseThrow(() -> new IOException("User data setup is already in progress: " + userDirectory))) {
			if (isComplete()) {
				throw new IOException("User data setup has already completed");
			}
			for (String name : List.of("data", "properties")) {
				if (Files.exists(userDirectory.resolve(name), LinkOption.NOFOLLOW_LINKS)) {
					throw new IOException("Existing user files require manual recovery: " + userDirectory.resolve(name));
				}
			}
			if (selectedDirectory != null) {
				copyLegacyData(selectedDirectory, progress);
			}
			Files.writeString(userDirectory.resolve(MARKER), "1\n", StandardCharsets.UTF_8,
					StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
		}
	}

	private void copyLegacyData(Path selected, DoubleConsumer progress) throws IOException {
		boolean dataOnly = Files.isRegularFile(selected.resolve("tenants.properties"), LinkOption.NOFOLLOW_LINKS);
		Path installation = dataOnly ? selected.getParent() : selected;
		if (installation == null) {
			throw new IOException("Invalid legacy directory: " + selected);
		}
		if (dataOnly && (!Files.isDirectory(installation.resolve("bin"))
				|| !selected.equals(installation.resolve("data")))) {
			throw new IOException("Select the original application directory to check for unfinished database work: " + selected);
		}
		Path oldProperties = installation.resolve("properties");
		Properties options = loadOptions(oldProperties.resolve("env.properties"));
		if (options.getProperty("pendingDataDirectory") != null && !options.getProperty("pendingDataDirectory").isBlank()) {
			throw new IOException("Finish or cancel the pending data directory migration in the previous installation first");
		}
		Path defaultData = installation.resolve("data").toAbsolutePath().normalize();
		String configuredData = options.getProperty(DATA_DIRECTORY);
		if (dataOnly && configuredData != null && !configuredData.isBlank()
				&& !resolveLegacyPath(installation, configuredData).equals(selected)) {
			throw new IOException("The previous installation uses a different data directory; select the application directory: " + installation);
		}
		Path source = dataOnly ? selected
				: resolveLegacyPath(installation, configuredData == null || configuredData.isBlank() ? "./data" : configuredData);
		if (!Files.isRegularFile(source.resolve("tenants.properties"), LinkOption.NOFOLLOW_LINKS)) {
			throw new IOException("No existing tenant registry found in " + source);
		}

		Path stage = Files.createTempDirectory(userDirectory, ".setup-");
		Path stagedProperties = stage.resolve("properties");
		boolean external = !dataOnly && !source.equals(defaultData);
		DataDirectoryMigration migration = new DataDirectoryMigration(userDirectory.resolve("properties"), installation.resolve("work"));
		if (external) {
			migration.inspectPreservingSource(source, ignored -> copyConfiguration(oldProperties, stagedProperties, options));
			options.setProperty(DATA_DIRECTORY, source.toString());
		} else {
			Path stagedData = Files.createDirectory(stage.resolve("data"));
			migration.copyPreservingSource(source, stagedData,
					destination -> copyConfiguration(oldProperties, stagedProperties, options), progress);
			options.setProperty(DATA_DIRECTORY, "./data");
		}
		preserveLegacyPath(options, IMPORT_DIRECTORY, "./properties/import", installation);
		for (String name : List.of("defaultDirImport", "defaultDirExport", "defaultDirImportBookings",
				"defaultDirExportBookings", "defaultDirImportMoneyTransfers", "defaultDirExportMoneyTransfers",
				"defaultDirImportStocks", "defaultDirExportStocks", "pendingDataDirectory")) {
			preserveLegacyPath(options, name, null, installation);
		}
		Files.createDirectories(stagedProperties);
		PropertiesFileSupport.storeAtomically(stagedProperties.resolve("env.properties"), options, "Environment Properties of the user app");
		if (Files.exists(stage.resolve("data"))) {
			Files.move(stage.resolve("data"), userDirectory.resolve("data"));
		}
		Files.move(stagedProperties, userDirectory.resolve("properties"));
		Files.delete(stage);
	}

	private static void copyConfiguration(Path source, Path target, Properties expected) throws IOException {
		if (Files.exists(source, LinkOption.NOFOLLOW_LINKS)) {
			if (!expected.equals(loadOptions(source.resolve("env.properties")))) {
				throw new IOException("Legacy configuration changed before copying: " + source);
			}
			copyProperties(source, target);
			if (!expected.equals(loadOptions(target.resolve("env.properties")))) {
				throw new IOException("Legacy configuration changed while copying: " + source);
			}
		}
	}

	private static Properties loadOptions(Path file) throws IOException {
		Properties options = new Properties();
		if (file != null && Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
			if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
				throw new IOException("Invalid legacy configuration file: " + file);
			}
			try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
				options.load(reader);
			}
		}
		return options;
	}

	private static void preserveLegacyPath(Properties options, String key, String defaultValue, Path installation) {
		String value = options.getProperty(key);
		if (value != null && !value.isBlank()) {
			Path path = Path.of(value.trim());
			if (!path.isAbsolute() && (defaultValue == null || !path.normalize().equals(Path.of(defaultValue).normalize()))) {
				options.setProperty(key, installation.resolve(path).normalize().toString());
			}
		}
	}

	private static Path resolveLegacyPath(Path installation, String value) {
		Path path = Path.of(value.trim());
		return (path.isAbsolute() ? path : installation.resolve(path)).toAbsolutePath().normalize();
	}

	private static void copyProperties(Path source, Path target) throws IOException {
		try (var paths = Files.walk(source)) {
			for (Path path : paths.toList()) {
				Path destination = target.resolve(source.relativize(path));
				if (Files.isSymbolicLink(path)) {
					throw new IOException("Linked legacy configuration is not supported: " + path);
				}
				if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
					Files.createDirectories(destination);
				} else if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
					String hash = Hashes.sha256HexOfFile(path);
					Files.copy(path, destination);
					if (!hash.equals(Hashes.sha256HexOfFile(destination)) || !hash.equals(Hashes.sha256HexOfFile(path))) {
						throw new IOException("Legacy configuration changed while copying: " + path);
					}
				} else {
					throw new IOException("Unsupported legacy configuration entry: " + path);
				}
			}
		}
	}
}
