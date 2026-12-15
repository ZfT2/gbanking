package de.zft2.gbanking.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

@EnabledOnOs(OS.LINUX)
class LinuxLauncherIntegrationTest {

	@TempDir
	Path tempDir;

	@Test
	void shouldShowAnErrorForOldJava() throws Exception {
		Path launcher = prepareLauncher("1.8.0", "exit 0");
		assertEquals(1, run(launcher));
		assertTrue(Files.readString(tempDir.resolve("error.txt")).contains("Java 17 or newer"));
	}

	@Test
	void shouldLogAndShowApplicationStartupErrors() throws Exception {
		Path launcher = prepareLauncher("17.0.1", "echo startup-failed >&2\nexit 42");
		assertEquals(42, run(launcher));
		assertTrue(Files.readString(tempDir.resolve("error.txt")).contains("GBanking could not start"));
		assertTrue(Files.readString(tempDir.resolve("data/gbanking/logs/launcher.log")).contains("startup-failed"));
	}

	@Test
	void desktopEntryShouldStartRelocatedApplicationFromAnotherDirectory() throws Exception {
		assumeTrue(Files.isExecutable(Path.of("/usr/bin/gio")));
		Path app = Files.createDirectory(tempDir.resolve("original"));
		Path bin = Files.createDirectory(app.resolve("bin"));
		Path marker = tempDir.resolve("desktop-started");
		writeExecutable(bin.resolve("gbanking-gui.sh"), "#!/bin/sh\nprintf '%s' \"$PWD\" > \"$GBANKING_TEST_MARKER\"\n");
		Path desktop = app.resolve("GBanking.desktop");
		Files.copy(Path.of("..", "..", "src", "assembly", "linux", "GBanking.desktop"), desktop);
		app = Files.move(app, tempDir.resolve("GBanking ü % ' folder"));
		desktop = app.resolve("GBanking.desktop");
		ProcessBuilder builder = new ProcessBuilder("/usr/bin/gio", "launch", desktop.toString())
				.directory(tempDir.toFile()).redirectErrorStream(true);
		builder.environment().put("GBANKING_TEST_MARKER", marker.toString());
		Process process = builder.start();
		boolean finished = process.waitFor(15, TimeUnit.SECONDS);
		if (!finished) {
			process.destroyForcibly();
		}
		assertTrue(finished, "The desktop launcher did not finish");
		assertEquals(0, process.exitValue(), new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		while (!Files.exists(marker) && System.nanoTime() < deadline) {
			Thread.sleep(50);
		}
		assertTrue(Files.exists(marker), "The desktop entry did not start the launcher");
		assertEquals(app.toString(), Files.readString(marker));
	}

	private Path prepareLauncher(String version, String application) throws Exception {
		Path bin = Files.createDirectories(tempDir.resolve("app/bin"));
		Path launcher = bin.resolve("gbanking-gui.sh");
		Files.copy(Path.of("..", "..", "src", "assembly", "linux", "bin", "gbanking-gui.sh"), launcher);
		writeExecutable(bin.resolve("gbanking.sh"), "#!/bin/sh\n" + application + "\n");
		Path mock = Files.createDirectory(tempDir.resolve("mock"));
		writeExecutable(mock.resolve("java"), "#!/bin/sh\necho 'openjdk version \"" + version + "\"' >&2\n");
		writeExecutable(mock.resolve("zenity"), "#!/bin/sh\nprintf '%s' \"$*\" > \"$GBANKING_TEST_ERROR\"\n");
		return launcher;
	}

	private int run(Path launcher) throws Exception {
		ProcessBuilder builder = new ProcessBuilder("sh", launcher.toString()).redirectErrorStream(true);
		builder.environment().put("PATH", tempDir.resolve("mock") + ":" + System.getenv("PATH"));
		builder.environment().put("XDG_DATA_HOME", tempDir.resolve("data").toString());
		builder.environment().put("GBANKING_TEST_ERROR", tempDir.resolve("error.txt").toString());
		Process process = builder.start();
		boolean finished = process.waitFor(15, TimeUnit.SECONDS);
		if (!finished) {
			process.destroyForcibly();
		}
		assertTrue(finished, "The launcher did not finish");
		return process.exitValue();
	}

	private void writeExecutable(Path path, String content) throws Exception {
		Files.writeString(path, content);
		Files.setPosixFilePermissions(path, Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE,
				PosixFilePermission.OWNER_EXECUTE));
	}
}
