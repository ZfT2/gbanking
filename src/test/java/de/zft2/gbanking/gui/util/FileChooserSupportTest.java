package de.zft2.gbanking.gui.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import de.zft2.gbanking.gui.EnvironmentOptions;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import javafx.scene.control.ButtonType;
import javafx.stage.FileChooser;

class FileChooserSupportTest {

	@TempDir
	private Path directory;

	@ParameterizedTest
	@CsvSource({
			"*.xml, report, report.xml",
			"*.xml, report.xml, report.xml",
			"*.xml, report.XML, report.XML",
			"*.xml, report.txt, report.txt.xml",
			"*.xml, report.2026.12, report.2026.12.xml",
			"*.csv, report, report.csv",
			"*.fp3;*.xml, report, report.fp3",
			"*.fp3;*.xml, report.XML, report.XML",
			"*.sta;*.mt940;*.mta, report, report.sta",
			"*.sta;*.mt940;*.mta, report.MT940, report.MT940",
			"*.sta;*.mt940;*.mta, report.mta, report.mta",
			"*.zip, report, report.zip"
	})
	void shouldCompleteOnlyMissingExtensions(String patterns, String input, String expected) {
		FileChooser chooser = chooser(directory.resolve(input).toFile(), patterns);

		assertEquals(directory.resolve(expected), FileChooserSupport.chooseSaveFile(null, chooser, EnvironmentOptions.DEFAULT_DIR_EXPORT));
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void shouldRequireConfirmationForExistingCompletedTarget(boolean confirm) throws Exception {
		Path target = Files.writeString(directory.resolve("report.xml"), "original");
		FileChooser chooser = chooser(directory.resolve("report").toFile(), "*.xml");
		try (var dialogs = mockStatic(DialogWindowSupport.class)) {
			dialogs.when(() -> DialogWindowSupport.showConfirmation(isNull(), anyString(), eq(ButtonType.YES), eq(ButtonType.NO)))
					.thenReturn(confirm);

			assertEquals(confirm ? target : null, FileChooserSupport.chooseSaveFile(null, chooser, EnvironmentOptions.DEFAULT_DIR_EXPORT));
			assertEquals("original", Files.readString(target));
			dialogs.verify(() -> DialogWindowSupport.showConfirmation(isNull(), anyString(), eq(ButtonType.YES), eq(ButtonType.NO)));
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void shouldNotConfirmUnchangedOrCancelledSelection(boolean cancelled) throws Exception {
		Path target = Files.createFile(directory.resolve("report.xml"));
		FileChooser chooser = chooser(cancelled ? null : target.toFile(), "*.xml");
		try (var dialogs = mockStatic(DialogWindowSupport.class)) {
			assertEquals(cancelled ? null : target, FileChooserSupport.chooseSaveFile(null, chooser, EnvironmentOptions.DEFAULT_DIR_EXPORT));
			dialogs.verifyNoInteractions();
		}
	}

	private FileChooser chooser(File selection, String patterns) {
		FileChooser chooser = mock(FileChooser.class);
		var filter = new FileChooser.ExtensionFilter("Export", patterns.split(";"));
		when(chooser.getSelectedExtensionFilter()).thenReturn(filter);
		when(chooser.showSaveDialog(null)).thenReturn(selection);
		return chooser;
	}
}
