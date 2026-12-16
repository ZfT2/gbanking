package de.zft2.gbanking.hbci;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import de.zft2.gbanking.db.DBController;
import de.zft2.gbanking.db.StatementsConfig.StatementType;
import de.zft2.gbanking.db.dao.BankAccess;
import de.zft2.gbanking.db.dao.Setting;
import de.zft2.gbanking.db.dao.enu.DataType;
import de.zft2.gbanking.db.dao.enu.TanProcedure;
import de.zft2.gbanking.service.settings.SettingsStore;

public final class TanFallbackSettings {

	private static final Logger log = LogManager.getLogger(TanFallbackSettings.class);

	private TanFallbackSettings() {
	}

	private static String key(BankAccess access) {
		return "hbci.bankaccess." + access.getId() + ".tan.fallback";
	}

	public static void load(BankAccess access) {
		if (access.getId() <= 0) {
			return;
		}
		String value = SettingsStore.current().getString(key(access), "");
		TanProcedure procedure = null;
		if (!value.isBlank()) {
			try {
				procedure = TanProcedure.forInt(Integer.parseInt(value));
				if (!isReaderless(procedure)) {
					throw new IllegalArgumentException("Invalid fallback TAN procedure");
				}
			} catch (IllegalArgumentException exception) {
				log.warn("Ignoring invalid fallback TAN setting for bank access {}", access.getId(), exception);
				procedure = null;
			}
		}
		access.getFints().setFallbackTanProcedure(procedure);
	}

	public static boolean isReaderless(TanProcedure procedure) {
		return procedure != null && procedure != TanProcedure.UNKNOWN && !procedure.requiresConfiguredCardReader();
	}

	public static void save(BankAccess access) {
		if (access.getId() <= 0) {
			throw new IllegalArgumentException("Cannot save fallback TAN procedure without bank access ID");
		}
		TanProcedure procedure = access.getFints().getFallbackTanProcedure();
		if (procedure == null || procedure == access.getFints().getTanProcedure()) {
			remove(access);
			access.getFints().setFallbackTanProcedure(null);
			return;
		}
		if (!isReaderless(procedure)) {
			throw new IllegalArgumentException("Invalid fallback TAN procedure");
		}
		Setting setting = SettingsStore.current().find(key(access)).orElseGet(() -> new Setting());
		setting.setAttribute(key(access));
		setting.setValue(String.valueOf(procedure.getDbStateId()));
		setting.setDataType(DataType.INT);
		setting.setEditable(false);
		setting.setVisible(false);
		setting.setComment("Alternatives TAN-Verfahren ohne angeschlossenen Kartenleser");
		if (DBController.getInstance(".").insertOrUpdate(setting) == null) {
			throw new IllegalStateException("Could not save fallback TAN procedure");
		}
	}

	public static void remove(BankAccess access) {
		SettingsStore.current().find(key(access)).ifPresent(setting -> {
			if (!DBController.getInstance(".").delete(setting, StatementType.DELETE)) {
				throw new IllegalStateException("Could not delete fallback TAN procedure");
			}
		});
	}
}
