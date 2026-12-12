package de.zft2.gbanking.gui.util;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.gui.enu.FileType;
import de.zft2.gbanking.messages.Messages;
import javafx.scene.control.ButtonType;
import javafx.stage.FileChooser;
import javafx.stage.Window;

/**
 * Central creation of the file choosers of the import and the export of files.
 *
 * <p>
 * The file chooser is not thread safe, therefore it has to be opened on the JavaFX thread. The
 * helper methods create the chooser, open it and remember the directory of the selected files.
 * </p>
 */
public final class FileChooserSupport {

	private FileChooserSupport() {
	}

	/**
	 * Opens a file chooser for a single file.
	 *
	 * @param owner           the owner window of the file chooser
	 * @param fileType        the type of the selected file
	 * @param directoryOption the option key of the directory of the file chooser
	 * @param saveDialog      true if a file has to be saved, false if a file has to be opened
	 * @return the selected file, null if the selection was cancelled
	 */
	public static Path chooseFile(Window owner, FileType fileType, String directoryOption, boolean saveDialog) {
		FileChooser chooser = createChooser(fileType, directoryOption);
		return saveDialog ? chooseSaveFile(owner, chooser, directoryOption)
				: FileChooserDirectorySupport.remember(chooser.showOpenDialog(owner), directoryOption);
	}

	/**
	 * Opens a configured save chooser and completes the selected format's extension.
	 * Confirms replacement if the completed filename identifies an existing file.
	 */
	public static Path chooseSaveFile(Window owner, FileChooser chooser, String directoryOption) {
		File selectedFile = chooser.showSaveDialog(owner);
		File targetFile = completeExtension(selectedFile, chooser.getSelectedExtensionFilter());
		if (targetFile != null && !targetFile.equals(selectedFile) && targetFile.exists()
				&& !DialogWindowSupport.showConfirmation(owner,
						Messages.getInstance().getFormattedMessage("UI_EXPORT_OVERWRITE_CONFIRM", targetFile.getName()),
						ButtonType.YES, ButtonType.NO)) {
			return null;
		}
		return FileChooserDirectorySupport.remember(targetFile, directoryOption);
	}

	private static File completeExtension(File file, FileChooser.ExtensionFilter filter) {
		if (file != null && filter.getExtensions().stream()
				.noneMatch(pattern -> file.getName().toLowerCase(Locale.ROOT).endsWith(pattern.substring(1).toLowerCase(Locale.ROOT)))) {
			return new File(file.getParentFile(), file.getName() + filter.getExtensions().get(0).substring(1));
		}
		return file;
	}

	/**
	 * Opens a file chooser for multiple files.
	 *
	 * @param owner           the owner window of the file chooser
	 * @param fileType        the type of the selected files
	 * @param directoryOption the option key of the directory of the file chooser
	 * @return the selected files, an empty list if the selection was cancelled
	 */
	public static List<Path> chooseFiles(Window owner, FileType fileType, String directoryOption) {
		FileChooser chooser = createChooser(fileType, directoryOption);
		return FileChooserDirectorySupport.remember(chooser.showOpenMultipleDialog(owner), directoryOption);
	}

	private static FileChooser createChooser(FileType fileType, String directoryOption) {
		FileChooser chooser = new FileChooser();
		FileChooserDirectorySupport.configure(chooser, directoryOption);
		chooser.getExtensionFilters()
				.setAll(new FileChooser.ExtensionFilter(fileType.getDescription(), fileType.getExtensionPatterns()));
		return chooser;
	}
}
