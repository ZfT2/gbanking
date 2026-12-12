package de.zft2.gbanking.service.bankaccess;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Objects;

import de.zft2.gbanking.hbci.HbciStatusMessageExtractor;

public record BankAccessSetupResult(boolean successful, String error, boolean manualSetupAvailable) {

	public static BankAccessSetupResult failure(Throwable failure) {
		boolean credentials = HbciStatusMessageExtractor.containsWrongPinFeedback(failure);
		boolean configuration = false;
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			credentials |= isCredentialMessage(cause.getMessage());
			configuration |= cause instanceof UnknownHostException || cause instanceof ConnectException
					|| cause instanceof NoRouteToHostException || cause instanceof SocketTimeoutException
					|| isConfigurationMessage(cause.getMessage());
		}
		return new BankAccessSetupResult(false, failure.getMessage(), !credentials && configuration);
	}

	public static BankAccessSetupResult failure(String error) {
		return new BankAccessSetupResult(false, error,
				!isCredentialMessage(error) && isConfigurationMessage(error));
	}

	private static boolean isCredentialMessage(String message) {
		String text = Objects.toString(message, "").toLowerCase(Locale.ROOT);
		boolean identity = text.contains("passwort") || text.contains("password") || text.contains("benutzerkennung")
				|| text.contains("username") || text.contains("userid");
		boolean invalid = text.contains("falsch") || text.contains("ungültig") || text.contains("gesperrt")
				|| text.contains("invalid") || text.contains("incorrect") || text.contains("locked");
		return HbciStatusMessageExtractor.containsWrongPinFeedback(message) || identity && invalid
				|| text.contains("http response code: 401") || text.contains("http response code: 403");
	}

	private static boolean isConfigurationMessage(String message) {
		String text = Objects.toString(message, "").toLowerCase(Locale.ROOT);
		return text.contains("no fints address available") || text.contains("http response code: 404")
				|| text.contains("http response code: 410");
	}
}
