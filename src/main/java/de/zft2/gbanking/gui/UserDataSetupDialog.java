package de.zft2.gbanking.gui;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import de.zft2.gbanking.BaseMessages;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.gui.progress.UserDataSetupProgressBarPanel;
import de.zft2.gbanking.tenant.FirstRunSetup;
import de.zft2.gbanking.util.AppPaths;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.stage.DirectoryChooser;
import javafx.stage.Stage;

final class UserDataSetupDialog implements BaseMessages {

	private static final Logger log = LogManager.getLogger(UserDataSetupDialog.class);
	private final Stage owner;

	UserDataSetupDialog(Stage owner) {
		this.owner = owner;
	}

	boolean run() {
		if (!AppPaths.isReleaseDistribution()) {
			return true;
		}
		FirstRunSetup setup = new FirstRunSetup(AppPaths.getUserBaseDirectory());
		if (setup.isComplete()) {
			return true;
		}
		Path legacy = AppPaths.getApplicationBaseDirectory();
		boolean detected = FirstRunSetup.hasLegacyData(legacy);
		ButtonType migrate = new ButtonType(getText("UI_SETUP_MIGRATE"), ButtonBar.ButtonData.OTHER);
		ButtonType choose = new ButtonType(getText("UI_SETUP_CHOOSE"), ButtonBar.ButtonData.OTHER);
		ButtonType empty = new ButtonType(getText("UI_SETUP_EMPTY"), ButtonBar.ButtonData.OTHER);
		List<ButtonType> buttons = new ArrayList<>();
		if (detected) {
			buttons.add(migrate);
		}
		buttons.add(choose);
		buttons.add(empty);
		buttons.add(ButtonType.CANCEL);
		String text = detected ? getText("UI_SETUP_FOUND", legacy.toString(), AppPaths.getUserBaseDirectory().toString())
				: getText("UI_SETUP_NEW", AppPaths.getUserBaseDirectory().toString());
		Optional<ButtonType> result = DialogWindowSupport.showChoice(owner, Alert.AlertType.CONFIRMATION,
				getText("UI_SETUP_TITLE"), null, text, buttons.toArray(new ButtonType[0]));
		if (result.isEmpty() || result.get() == ButtonType.CANCEL) {
			return false;
		}
		try {
			if (result.get() == empty) {
				setup.startEmpty();
			} else if (result.get() == migrate) {
				return migrate(setup, legacy);
			} else if (result.get() == choose) {
				DirectoryChooser chooser = new DirectoryChooser();
				chooser.setTitle(getText("UI_SETUP_CHOOSE_TITLE"));
				File selected = chooser.showDialog(owner);
				if (selected == null) {
					return false;
				}
				return migrate(setup, selected.toPath());
			} else {
				return false;
			}
			return true;
		} catch (IOException | IllegalArgumentException e) {
			log.error("Could not initialize user data", e);
			DialogWindowSupport.showAlert(owner, Alert.AlertType.ERROR, getText("UI_SETUP_FAILED", e.getMessage()));
			return false;
		}
	}

	private boolean migrate(FirstRunSetup setup, Path source) {
		var progress = new UserDataSetupProgressBarPanel(owner, setup, source);
		progress.runAndWait();
		if (progress.getFailure() == null) {
			return true;
		}
		DialogWindowSupport.showAlert(owner, Alert.AlertType.ERROR,
				getText("UI_SETUP_FAILED", progress.getFailure().getMessage()));
		return false;
	}
}
