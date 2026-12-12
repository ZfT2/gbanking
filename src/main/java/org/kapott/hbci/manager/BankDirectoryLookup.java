package org.kapott.hbci.manager;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

import de.zft2.gbanking.exception.GBankingException;

/**
 * Reads setup defaults without initializing the FinTS runtime or its callbacks.
 * Kept in this package to reuse the library's bank record parser.
 */
public final class BankDirectoryLookup {

	private static Properties directory;

	private BankDirectoryLookup() {
	}

	public static synchronized BankInfo find(String blz) {
		if (directory == null) {
			try (var stream = HBCIUtils.class.getResourceAsStream("/blz.properties")) {
				if (stream == null) {
					throw new GBankingException("FinTS bank directory resource is missing");
				}
				Properties loaded = new Properties();
				loaded.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
				directory = loaded;
			} catch (IOException exception) {
				throw new GBankingException("Could not read FinTS bank directory", exception);
			}
		}
		String entry = directory.getProperty(blz);
		return entry != null ? BankInfo.parse(entry) : null;
	}
}
