package de.zft2.gbanking.service.moneytransfer;

import de.zft2.gbanking.db.dao.enu.DataType;
import de.zft2.gbanking.service.settings.SettingDefinition;
import de.zft2.gbanking.service.settings.SettingsStore;

public final class MoneyTransferSettings {

	public static final String REFRESH_TRANSACTIONS = "moneytransfer.refresh.transactions";
	private static final SettingDefinition REFRESH = new SettingDefinition(REFRESH_TRANSACTIONS, "true", DataType.BOOLEAN,
			true, true, "Umsaetze nach erfolgreichen Ueberweisungen automatisch abrufen");

	private MoneyTransferSettings() {
	}

	public static void ensureSettingsExist() {
		SettingsStore.current().ensure(REFRESH);
	}

	public static boolean isTransactionRefreshEnabled() {
		ensureSettingsExist();
		return SettingsStore.current().getBoolean(REFRESH_TRANSACTIONS, true);
	}
}
