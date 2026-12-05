package de.zft2.gbanking.db.dao;

import java.io.Serializable;
import java.util.Locale;
import java.util.Set;

public record BookingExternalReference(String namespace, String type, String value) implements Serializable {

	private static final Set<String> PLACEHOLDERS = Set.of("NONREF", "NOTPROVIDED", "EREF+NONREF");

	public BookingExternalReference {
		if (namespace == null || namespace.isBlank() || type == null || type.isBlank() || value == null || value.isBlank()) {
			throw new IllegalArgumentException("External booking references require a namespace, type and value.");
		}
	}

	public static boolean isMeaningful(String value) {
		return value != null && !value.isBlank() && !isPlaceholder(value);
	}

	public static boolean isPlaceholder(String value) {
		return PLACEHOLDERS.contains(value.trim().toUpperCase(Locale.ROOT));
	}
}
