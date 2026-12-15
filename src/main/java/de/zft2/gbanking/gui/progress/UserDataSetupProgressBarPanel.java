package de.zft2.gbanking.gui.progress;

import java.nio.file.Path;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import de.zft2.gbanking.gui.enu.ExportType;
import de.zft2.gbanking.gui.panel.account.AccountListPanel;
import de.zft2.gbanking.tenant.FirstRunSetup;
import javafx.concurrent.Task;
import javafx.stage.Window;

public final class UserDataSetupProgressBarPanel extends BaseFileProgressBarPanel {

	private static final Logger log = LogManager.getLogger(UserDataSetupProgressBarPanel.class);
	private final FirstRunSetup setup;
	private final Path source;
	private Throwable failure;

	public UserDataSetupProgressBarPanel(Window owner, FirstRunSetup setup, Path source) {
		super(owner);
		this.setup = setup;
		this.source = source;
	}

	@Override
	protected String getWindowTitle() {
		return getText("UI_SETUP_MIGRATE");
	}

	public void runAndWait() {
		showModalTask();
	}

	@Override
	protected void startTask(String fileName, ExportType exportType, AccountListPanel accountListPanel) {
		task = new Task<>() {
			@Override
			protected Void call() throws Exception {
				updateMessage(getText("UI_SETUP_MIGRATE"));
				updateProgress(-1, 1);
				setup.migrate(source, progress -> updateProgress(progress, 1));
				return null;
			}
		};
		startTaskDirectly("user-data-setup");
	}

	@Override
	protected void onTaskFailed(Throwable exception) {
		failure = exception;
		log.error("Could not copy user data", exception);
	}

	public Throwable getFailure() {
		return failure;
	}
}
