package de.zft2.gbanking.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AppPathsTest {

	@Test
	void shouldDistinguishClassDirectoriesAndReleaseLayouts(@TempDir Path root) throws Exception {
		Path classes = Files.createDirectories(root.resolve("target/classes"));
		Path bin = Files.createDirectory(root.resolve("bin"));
		Path lib = Files.createDirectory(root.resolve("lib"));
		Path jar = Files.createFile(lib.resolve("gbanking.jar"));
		assertFalse(AppPaths.isReleaseDistribution(classes, root));
		assertTrue(AppPaths.hasReleaseLayout(root));
		assertTrue(AppPaths.isReleaseDistribution(jar, root));

		Files.delete(bin);
		assertFalse(AppPaths.hasReleaseLayout(root));
		assertFalse(AppPaths.isReleaseDistribution(classes, root));
		assertThrows(IllegalStateException.class, () -> AppPaths.isReleaseDistribution(jar, root));
		Path standalone = Files.createFile(root.resolve("gbanking.jar"));
		assertFalse(AppPaths.isReleaseDistribution(standalone, root));
		assertThrows(IllegalStateException.class, () -> AppPaths.isReleaseDistribution(root.resolve("missing"), root));
	}

	@Test
	void shouldUseDevelopmentAndReleasePathsWithExplicitOverrides(@TempDir Path root) throws Exception {
		Path home = root.resolve("home");
		Path override = root.resolve("configured");
		List<String> development = runProbe(home, null, null);
		assertEquals(AppPaths.getApplicationBaseDirectory().toString(), development.get(0));
		assertEquals(development.get(0), development.get(1));
		assertEquals("false", development.get(2));
		assertEquals(Path.of(development.get(0), "data").toString(), development.get(3));
		assertEquals(override.toString(), runProbe(home, override, null).get(1));
		assertTrue(executeProbe(home, Path.of("relative"), null, 1).contains("user data directory is not absolute"));
		assertFalse(Files.exists(home));

		Path project = Files.createDirectory(root.resolve("ide project"));
		Files.createDirectory(project.resolve("src"));
		Files.createFile(project.resolve("pom.xml"));
		Path classes = Files.createDirectories(project.resolve("out/production/gbanking"));
		Path classFile = classes.resolve("de/zft2/gbanking/util/AppPaths.class");
		Files.createDirectories(classFile.getParent());
		try (var input = AppPaths.class.getResourceAsStream("AppPaths.class")) {
			assertNotNull(input);
			Files.copy(input, classFile);
		}
		List<String> ide = runProbe(home, null, classes);
		assertEquals(project.toRealPath(), Path.of(ide.get(0)).toRealPath());
		assertEquals(ide.get(0), ide.get(1));
		assertEquals("false", ide.get(2));

		Path distribution = Files.createDirectory(root.resolve("distribution"));
		Files.createDirectory(distribution.resolve("bin"));
		Path lib = Files.createDirectory(distribution.resolve("lib"));
		Path jar = lib.resolve("gbanking.jar");
		try (var input = AppPaths.class.getResourceAsStream("AppPaths.class");
				var output = new JarOutputStream(Files.newOutputStream(jar))) {
			assertNotNull(input);
			output.putNextEntry(new JarEntry("de/zft2/gbanking/util/AppPaths.class"));
			input.transferTo(output);
			output.closeEntry();
		}
		List<String> release = runProbe(home, null, jar);
		assertEquals(distribution.toRealPath(), Path.of(release.get(0)).toRealPath());
		assertEquals(AppPaths.determineUserBaseDirectory(System.getProperty("os.name"), home.toString(), Map.of()).toString(),
				release.get(1));
		assertEquals("true", release.get(2));
		assertEquals(Path.of(release.get(1), "data").toString(), release.get(3));
		assertEquals(override.toString(), runProbe(home, override, jar).get(1));

		Path standaloneDirectory = Files.createDirectory(root.resolve("standalone"));
		Path standalone = Files.copy(jar, standaloneDirectory.resolve("gbanking.jar"));
		List<String> local = runProbe(home, null, standalone);
		assertEquals(standaloneDirectory.toRealPath(), Path.of(local.get(0)).toRealPath());
		assertEquals(local.get(0), local.get(1));
		assertEquals("false", local.get(2));

		Files.delete(distribution.resolve("bin"));
		assertTrue(executeProbe(home, null, jar, 1).contains("Incomplete release distribution"));
		assertFalse(Files.exists(home));
	}

	private List<String> runProbe(Path home, Path override, Path codeSource) throws Exception {
		return executeProbe(home, override, codeSource, 0).lines().toList();
	}

	private String executeProbe(Path home, Path override, Path codeSource, int expectedExit) throws Exception {
		List<String> command = new ArrayList<>();
		command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
		command.add("-Duser.home=" + home);
		if (override != null) {
			command.add("-Dgbanking.userDir=" + override);
		}
		command.add("-cp");
		String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
		command.add(codeSource == null ? classpath : codeSource + File.pathSeparator + classpath);
		command.add(StartupProbe.class.getName());
		ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
		builder.environment().remove("LOCALAPPDATA");
		builder.environment().remove("XDG_DATA_HOME");
		Process process = builder.start();
		boolean finished = process.waitFor(15, TimeUnit.SECONDS);
		if (!finished) {
			process.destroyForcibly();
		}
		assertTrue(finished, "The path probe did not finish");
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		assertEquals(expectedExit, process.exitValue(), output);
		return output;
	}

	public static class StartupProbe {
		public static void main(String[] args) {
			System.out.println(AppPaths.getApplicationBaseDirectory());
			System.out.println(AppPaths.getUserBaseDirectory());
			System.out.println(AppPaths.isReleaseDistribution());
			System.out.println(AppPaths.resolveInUserDirectory("data"));
		}
	}

	@Test
	void shouldUseOperatingSystemDataDirectories() {
		Path home = Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize().resolve("home");
		Path local = home.resolve("local");
		assertEquals(local.resolve("GBanking"),
				AppPaths.determineUserBaseDirectory("Windows 11", home.toString(), Map.of("LOCALAPPDATA", local.toString())));
		assertEquals(home.resolve("AppData").resolve("Local").resolve("GBanking"),
				AppPaths.determineUserBaseDirectory("Windows 11", home.toString(), Map.of()));
		assertEquals(home.resolve("Library").resolve("Application Support").resolve("GBanking"),
				AppPaths.determineUserBaseDirectory("Mac OS X", home.toString(), Map.of()));
		assertEquals(local.resolve("gbanking"),
				AppPaths.determineUserBaseDirectory("Linux", home.toString(), Map.of("XDG_DATA_HOME", local.toString())));
		assertEquals(home.resolve(".local").resolve("share").resolve("gbanking"),
				AppPaths.determineUserBaseDirectory("Linux", home.toString(), Map.of("XDG_DATA_HOME", "relative")));
		assertThrows(IllegalStateException.class, () -> AppPaths.determineUserBaseDirectory("Linux", "relative", Map.of()));
	}

	@Test
	void shouldResolveRelativePathsAgainstApplicationBaseDirectory() {
		Path baseDirectory = AppPaths.getApplicationBaseDirectory();

		assertEquals(baseDirectory.resolve("db").normalize(), AppPaths.resolveInApplicationDirectory("db"));
		assertEquals(baseDirectory.resolve(Path.of("properties", "gui.properties")).normalize(),
				AppPaths.resolveInApplicationDirectory("properties", "gui.properties"));
	}

	@Test
	void shouldKeepAbsolutePathsUnchanged() {
		Path absolutePath = Path.of(System.getProperty("java.io.tmpdir")).resolve("gbanking-path-test").toAbsolutePath().normalize();

		assertEquals(absolutePath, AppPaths.resolveInApplicationDirectory(absolutePath));
		assertEquals(absolutePath, AppPaths.resolveInApplicationDirectory(absolutePath.toString()));
	}

	@Test
	void shouldResolveApplicationBaseDirectoryToProjectOrDistributionRoot() {
		assertTrue(AppPaths.resolveInApplicationDirectory("LICENSE").toFile().exists());
	}
}
