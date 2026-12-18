package de.zft2.gbanking.hbci;

import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.cert.X509Certificate;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedTrustManager;

import org.kapott.hbci.comm.PinTanSSLTrustManager;
import org.kapott.hbci.exceptions.HBCI_Exception;

final class PinTanTlsSupport extends X509ExtendedTrustManager {

	private final PinTanSSLTrustManager delegate = new PinTanSSLTrustManager();

	private PinTanTlsSupport() {
	}

	/**
	 * Preserves the library's explicit checkcert=0 option without changing JVM-wide hostname verification.
	 * The extended trust manager prevents JSSE from adding hostname checks to this opt-out context.
	 */
	static SSLContext uncheckedContext() {
		try {
			SSLContext context = SSLContext.getInstance("TLS");
			context.init(null, new TrustManager[] { new PinTanTlsSupport() }, null);
			return context;
		} catch (GeneralSecurityException exception) {
			throw new HBCI_Exception("Cannot initialize explicitly unchecked FinTS TLS context", exception);
		}
	}

	@Override
	public X509Certificate[] getAcceptedIssuers() {
		return delegate.getAcceptedIssuers();
	}

	@Override
	public void checkClientTrusted(X509Certificate[] chain, String authType) {
		delegate.checkClientTrusted(chain, authType);
	}

	@Override
	public void checkServerTrusted(X509Certificate[] chain, String authType) {
		delegate.checkServerTrusted(chain, authType);
	}

	@Override
	public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket) {
		checkClientTrusted(chain, authType);
	}

	@Override
	public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket) {
		checkServerTrusted(chain, authType);
	}

	@Override
	public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {
		checkClientTrusted(chain, authType);
	}

	@Override
	public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {
		checkServerTrusted(chain, authType);
	}
}
