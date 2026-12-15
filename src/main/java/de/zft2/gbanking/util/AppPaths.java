package de.zft2.gbanking.util;

import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.Map;

import de.zft2.core.config.ImportProperties;

public final class AppPaths {

	private static final Path CODE_SOURCE = determineCodeSource();
	private static final Path APPLICATION_BASE_DIRECTORY = determineApplicationBaseDirectory(CODE_SOURCE);
	private static final boolean RELEASE_DISTRIBUTION = isReleaseDistribution(CODE_SOURCE, APPLICATION_BASE_DIRECTORY);
	private static final Path USER_BASE_DIRECTORY = determineUserBaseDirectory();

	private AppPaths() {
	}

	public static Path getApplicationBaseDirectory() {
		return APPLICATION_BASE_DIRECTORY;
	}

	public static Path getUserBaseDirectory() {
		return USER_BASE_DIRECTORY;
	}

	public static boolean isReleaseDistribution() {
		return RELEASE_DISTRIBUTION;
	}

	public static boolean hasReleaseLayout(Path directory) {
		return Files.isDirectory(directory.resolve("bin")) && Files.isDirectory(directory.resolve("lib"));
	}

	static boolean isReleaseDistribution(Path codeSource, Path applicationDirectory) {
		if (Files.isDirectory(codeSource)) {
			return false;
		}
		if (!Files.isRegularFile(codeSource)) {
			throw new IllegalStateException("Application code source does not exist: " + codeSource);
		}
		boolean releaseLayout = hasReleaseLayout(applicationDirectory);
		if (!releaseLayout && codeSource.getParent() != null && hasName(codeSource.getParent(), "lib")) {
			throw new IllegalStateException("Incomplete release distribution: " + applicationDirectory);
		}
		return releaseLayout;
	}

	private static Path determineUserBaseDirectory() {
		String override = System.getProperty("gbanking.userDir");
		if (override != null && !override.isBlank()) {
			Path directory = Paths.get(override);
			if (!directory.isAbsolute()) {
				throw new IllegalStateException("The user data directory is not absolute: " + directory);
			}
			return directory.normalize();
		}
		if (!RELEASE_DISTRIBUTION) {
			return APPLICATION_BASE_DIRECTORY;
		}
		return determineUserBaseDirectory(System.getProperty("os.name"), System.getProperty("user.home"), System.getenv());
	}

	static Path determineUserBaseDirectory(String osName, String userHome, Map<String, String> environment) {
		if (userHome == null || userHome.isBlank()) {
			throw new IllegalStateException("The user home directory is not configured");
		}
		Path home = Paths.get(userHome);
		if (!home.isAbsolute()) {
			throw new IllegalStateException("The user home directory is not absolute: " + home);
		}
		String os = osName.toLowerCase(Locale.ROOT);
		if (os.startsWith("windows")) {
			return absoluteEnvironmentPath(environment.get("LOCALAPPDATA"), home.resolve("AppData").resolve("Local"))
					.resolve("GBanking").normalize();
		}
		if (os.startsWith("mac")) {
			return home.resolve("Library").resolve("Application Support").resolve("GBanking").normalize();
		}
		return absoluteEnvironmentPath(environment.get("XDG_DATA_HOME"), home.resolve(".local").resolve("share"))
				.resolve("gbanking").normalize();
	}

	private static Path absoluteEnvironmentPath(String value, Path fallback) {
		if (value != null && !value.isBlank()) {
			try {
				Path path = Paths.get(value);
				if (path.isAbsolute()) {
					return path;
				}
			} catch (InvalidPathException e) {
				return fallback;
			}
		}
		return fallback;
	}

	public static Path resolveInUserDirectory(String first, String... more) {
		return resolveInUserDirectory(Paths.get(first, more));
	}

	public static Path resolveInUserDirectory(Path path) {
		return path.isAbsolute() ? path.normalize() : USER_BASE_DIRECTORY.resolve(path).normalize();
	}

	public static Path resolveInApplicationDirectory(String path) {
		if (path == null || path.isBlank()) {
			return APPLICATION_BASE_DIRECTORY;
		}
		return resolveInApplicationDirectory(Paths.get(path.trim()));
	}

	public static Path resolveInApplicationDirectory(String first, String... more) {
		return resolveInApplicationDirectory(Paths.get(first, more));
	}

	public static Path resolveInApplicationDirectory(Path path) {
		if (path == null) {
			return APPLICATION_BASE_DIRECTORY;
		}
		return path.isAbsolute() ? path.normalize() : APPLICATION_BASE_DIRECTORY.resolve(path).normalize();
	}

	public static Path getImportPropertiesDirectory() {
		String configuredDirectory = System.getProperty(ImportProperties.IMPORT_PROPERTIES_DIRECTORY_PROPERTY);
		if (configuredDirectory == null || configuredDirectory.isBlank()) {
			return resolveInUserDirectory("properties", "import");
		}
		return resolveInUserDirectory(configuredDirectory);
	}

	private static Path determineCodeSource() {
		try {
			var source = AppPaths.class.getProtectionDomain().getCodeSource();
			if (source == null || source.getLocation() == null) {
				throw new IllegalStateException("Application code source is unavailable");
			}
			return Paths.get(source.getLocation().toURI()).toAbsolutePath().normalize();
		} catch (URISyntaxException | IllegalArgumentException e) {
			throw new IllegalStateException("Could not resolve application code source", e);
		}
	}

	private static Path determineApplicationBaseDirectory(Path codeSource) {
		if (Files.isRegularFile(codeSource)) {
			return resolveForJar(codeSource);
		}
		if (Files.isDirectory(codeSource)) {
			return resolveForClassesDirectory(codeSource);
		}
		throw new IllegalStateException("Application code source does not exist: " + codeSource);
	}

	private static Path resolveForJar(Path jarPath) {
		Path jarDirectory = jarPath.getParent();
		if (jarDirectory == null) {
			return Paths.get(".").toAbsolutePath().normalize();
		}

		Path parent = jarDirectory.getParent();
		if (hasName(jarDirectory, "lib") && parent != null) {
			return parent.normalize();
		}

		return jarDirectory.normalize();
	}

	private static Path resolveForClassesDirectory(Path classesDirectory) {
		Path directoryName = classesDirectory.getFileName();
		Path targetDirectory = classesDirectory.getParent();
		if (targetDirectory != null) {
			Path parent = targetDirectory.getParent();
			if (directoryName != null && hasName(targetDirectory, "target")
					&& ("classes".equals(directoryName.toString()) || "test-classes".equals(directoryName.toString())) && parent != null) {
				return parent.normalize();
			}
		}
		Path candidate = classesDirectory;
		while (candidate != null) {
			if (Files.isRegularFile(candidate.resolve("pom.xml")) && Files.isDirectory(candidate.resolve("src"))) {
				return candidate.normalize();
			}
			candidate = candidate.getParent();
		}
		return classesDirectory.normalize();
	}

	private static boolean hasName(Path path, String expectedName) {
		Path fileName = path.getFileName();
		return fileName != null && expectedName.equalsIgnoreCase(fileName.toString());
	}
}
