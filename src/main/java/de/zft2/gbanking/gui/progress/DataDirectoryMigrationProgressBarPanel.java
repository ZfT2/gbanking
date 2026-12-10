package de.zft2.gbanking.gui.progress;

import java.nio.file.Path;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import de.zft2.gbanking.gui.EnvironmentOptions;
import de.zft2.gbanking.gui.enu.ExportType;
import de.zft2.gbanking.gui.panel.account.AccountListPanel;
import de.zft2.gbanking.tenant.DataDirectoryMigration;
import de.zft2.gbanking.tenant.DataDirectoryMigration.Activation;
import de.zft2.gbanking.util.AppPaths;
import javafx.concurrent.Task;
import javafx.stage.Stage;
import javafx.stage.Window;

public final class DataDirectoryMigrationProgressBarPanel extends BaseFileProgressBarPanel {

	private static final Logger log = LogManager.getLogger(DataDirectoryMigrationProgressBarPanel.class);
	private final Map<String, String> options;
	private final Activation activation;
	private boolean cleanupComplete;
	private Throwable failure;

	public DataDirectoryMigrationProgressBarPanel(Window parentWindow, Map<String, String> options,
			Activation activation) {
		super(parentWindow);
		this.options = options;
		this.activation = activation;
	}

	@Override
	protected String getWindowTitle() {
		return getText("UI_DATA_DIRECTORY_MIGRATION");
	}

	public void runAndWait() {
		Stage window = createNewFileImportProgressBarWindow();
		window.setOnCloseRequest(event -> event.consume());
		startTask(null, null, null);
		window.showAndWait();
	}

	@Override
	protected void startTask(String fileName, ExportType exportType, AccountListPanel accountListPanel) {
		task = new Task<>() {
			@Override
			protected Void call() throws Exception {
				updateMessage(getText("UI_DATA_DIRECTORY_MIGRATION"));
				updateProgress(-1, 1);
				String pending = options.get(EnvironmentOptions.PENDING_DATA_DIRECTORY);
				Path target = AppPaths.resolveInApplicationDirectory(pending);
				cleanupComplete = new DataDirectoryMigration(AppPaths.resolveInApplicationDirectory("properties"),
						EnvironmentOptions.resolveWorkDirectory())
						.execute(EnvironmentOptions.resolveDataDirectory(options), target, activation,
								progress -> updateProgress(progress, 1));
				return null;
			}
		};
		startTaskDirectly("data-directory-migration");
	}

	@Override
	protected void onTaskFailed(Throwable ex) {
		failure = ex;
		log.error("Data directory migration failed; tenant login is blocked", ex);
	}

	public Throwable getFailure() {
		return failure;
	}

	public boolean isCleanupComplete() {
		return cleanupComplete;
	}
}
