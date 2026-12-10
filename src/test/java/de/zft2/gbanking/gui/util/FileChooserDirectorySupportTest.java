package de.zft2.gbanking.gui.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.zft2.gbanking.gui.EnvironmentOptions;
import javafx.stage.FileChooser;

class FileChooserDirectorySupportTest {

	@TempDir
	private Path tempDirectory;

	@AfterEach
	void resetSupport() {
		FileChooserDirectorySupport.initialize(key -> null, (key, value) -> {
		}, () -> {
		});
	}

	@Test
	void shouldRememberDirectoryAndPersistOptions() {
		Map<String, String> options = new HashMap<>();
		AtomicInteger saveCounter = new AtomicInteger();
		FileChooserDirectorySupport.initialize(key -> options.get(key), (key, value) -> options.put(key, value),
				() -> saveCounter.incrementAndGet());
		Path selectedFile = tempDirectory.resolve("booking.csv");

		Path result = FileChooserDirectorySupport.remember(selectedFile.toFile(), EnvironmentOptions.DEFAULT_DIR_IMPORT_BOOKINGS);

		assertEquals(selectedFile, result);
		assertEquals(tempDirectory.toString(), options.get(EnvironmentOptions.DEFAULT_DIR_IMPORT_BOOKINGS));
		assertEquals(1, saveCounter.get());
	}

	@Test
	void shouldReturnAllSelectedFilesAndRememberTheirDirectoryOnce() {
		Map<String, String> options = new HashMap<>();
		AtomicInteger saveCounter = new AtomicInteger();
		FileChooserDirectorySupport.initialize(key -> options.get(key), (key, value) -> options.put(key, value),
				() -> saveCounter.incrementAndGet());
		Path firstFile = tempDirectory.resolve("orders-1.csv");
		Path secondFile = tempDirectory.resolve("orders-2.csv");

		List<Path> result = FileChooserDirectorySupport.remember(List.of(firstFile.toFile(), secondFile.toFile()),
				EnvironmentOptions.DEFAULT_DIR_IMPORT_MONEY_TRANSFERS);

		assertEquals(List.of(firstFile, secondFile), result);
		assertEquals(tempDirectory.toString(), options.get(EnvironmentOptions.DEFAULT_DIR_IMPORT_MONEY_TRANSFERS));
		assertEquals(1, saveCounter.get());
	}

	@Test
	void shouldRememberAndConfigureAllTransferDirectoriesIndependently() throws Exception {
		Map<String, String> options = new HashMap<>();
		Map<String, String> expected = new HashMap<>();
		FileChooserDirectorySupport.initialize(key -> options.get(key), (key, value) -> options.put(key, value), () -> {
		});
		for (String key : EnvironmentOptions.FILE_TRANSFER_DIRECTORIES) {
			Path directory = Files.createDirectories(tempDirectory.resolve(key));
			FileChooserDirectorySupport.remember(directory.resolve("file.csv").toFile(), key);
			expected.put(key, directory.toString());
			assertEquals(expected, options);
		}
		FileChooser chooser = new FileChooser();
		for (String key : EnvironmentOptions.FILE_TRANSFER_DIRECTORIES) {
			FileChooserDirectorySupport.configure(chooser, key);
			assertEquals(Path.of(expected.get(key)).toFile(), chooser.getInitialDirectory());
		}
	}
}
