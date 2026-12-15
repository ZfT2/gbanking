package de.zft2.gbanking.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@EnabledOnOs(OS.WINDOWS)
class WindowsLauncherIntegrationTest {

	@TempDir
	Path tempDir;

	@Test
	void shouldRunBatchWhenPathContainsSpecialCharacters() throws Exception {
		Path directory = Files.createDirectory(tempDir.resolve("space & special"));
		Path launcher = directory.resolve("gbanking.vbs");
		Files.copy(Path.of("..", "..", "src", "assembly", "windows", "bin", "gbanking.vbs"), launcher);
		Files.writeString(directory.resolve("gbanking.bat"),
				"@echo off\r\nif not defined GBANKING_GUI_START exit /b 4\r\necho success>result.txt\r\nexit /b 0\r\n",
				StandardCharsets.US_ASCII);

		Process process = new ProcessBuilder("cscript.exe", "//nologo", launcher.toString())
				.directory(directory.toFile()).redirectErrorStream(true).start();
		boolean finished = process.waitFor(15, TimeUnit.SECONDS);
		if (!finished) {
			process.destroyForcibly();
		}
		assertTrue(finished, "The launcher did not finish");
		assertEquals(0, process.exitValue(), new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
		assertEquals("success", Files.readString(directory.resolve("result.txt")).trim());
	}

	@ParameterizedTest
	@CsvSource({ "16.0.2, amd64, false", "21.0.1, x86, false", "21.0.1, amd64, true" })
	void shouldCheckJavaBeforeLaunching(String version, String architecture, boolean valid) throws Exception {
		Path app = Files.createDirectory(tempDir.resolve("app & space"));
		Path bin = Files.createDirectory(app.resolve("bin"));
		Path javaDirectory = Files.createDirectory(tempDir.resolve("fake-java"));
		Path launcher = bin.resolve("gbanking.bat");
		Files.copy(Path.of("..", "..", "src", "assembly", "windows", "bin", "gbanking.bat"), launcher);
		Files.writeString(javaDirectory.resolve("java.cmd"),
				"@echo off\r\nif \"%1\"==\"-version\" (echo openjdk version \"" + version
						+ "\" 1>&2 & exit /b 0)\r\nif \"%1\"==\"-XshowSettings:properties\" (echo os.arch = "
						+ architecture + " 1>&2 & exit /b 0)\r\necho launched>\"" + app.resolve("started.txt") + "\"\r\n",
				StandardCharsets.US_ASCII);
		ProcessBuilder builder = new ProcessBuilder("cmd.exe", "/d", "/s", "/c", "\"\"" + launcher + "\"\"");
		builder.directory(app.toFile()).redirectErrorStream(true);
		builder.environment().put("PATH", javaDirectory + ";" + System.getenv("SystemRoot") + "\\System32");
		builder.environment().put("GBANKING_GUI_START", "1");
		Process process = builder.start();
		assertTrue(process.waitFor(15, TimeUnit.SECONDS));
		assertEquals(valid ? 0 : 1, process.exitValue(),
				new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
		assertEquals(valid, Files.exists(app.resolve("started.txt")));
	}
}
