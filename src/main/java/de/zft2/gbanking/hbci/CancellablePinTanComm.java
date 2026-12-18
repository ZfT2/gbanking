package de.zft2.gbanking.hbci;

import java.io.IOException;
import java.net.Authenticator;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

import javax.net.ssl.SSLContext;

import org.kapott.hbci.comm.Comm;
import org.kapott.hbci.comm.PinTanProxyAuthenticator;
import org.kapott.hbci.exceptions.HBCI_Exception;
import org.kapott.hbci.manager.HBCIUtilsInternal;
import org.kapott.hbci.manager.MsgGen;
import org.kapott.hbci.passport.AbstractPinTanPassport;
import org.kapott.hbci.passport.HBCIPassportInternal;
import org.kapott.hbci.protocol.MSG;

/**
 * Retains hbci4java's FinTS framing while allowing an in-flight HTTP exchange to be cancelled.
 */
public final class CancellablePinTanComm extends Comm {

	private final HbciCancellation cancellation;
	private final HttpClient client;
	private final URI endpoint;
	private CompletableFuture<HttpResponse<byte[]>> response;

	public CancellablePinTanComm(AbstractPinTanPassport passport, HbciCancellation cancellation) {
		this(passport, cancellation, createClient(passport), endpoint(passport));
	}

	private static URI endpoint(AbstractPinTanPassport passport) {
		URI address = URI.create("https://" + passport.getHost());
		try {
			URI origin = new URI("https", null, address.getHost(), passport.getPort(), null, null, null);
			String query = address.getRawQuery();
			return URI.create(origin + address.getRawPath() + (query != null ? "?" + query : ""));
		} catch (URISyntaxException exception) {
			throw new HBCI_Exception("Invalid FinTS endpoint", exception);
		}
	}

	CancellablePinTanComm(HBCIPassportInternal passport, HbciCancellation cancellation, HttpClient client, URI endpoint) {
		super(passport);
		this.cancellation = cancellation;
		this.client = client;
		this.endpoint = endpoint;
	}

	private static HttpClient createClient(AbstractPinTanPassport passport) {
		try {
			String trustStore = passport.getCertFile();
			if (passport.getCheckCert() && trustStore != null && !trustStore.isBlank()) {
				System.setProperty("javax.net.ssl.trustStore", trustStore);
			}
			HttpClient.Builder builder = HttpClient.newBuilder().connectTimeout(Duration.ofMinutes(1))
					.version(HttpClient.Version.HTTP_1_1).followRedirects(HttpClient.Redirect.NEVER);
			if (!passport.getCheckCert()) {
				builder.sslContext(PinTanTlsSupport.uncheckedContext());
			} else {
				builder.sslContext(SSLContext.getDefault());
			}
			String proxy = passport.getProxy();
			Authenticator authenticator = Authenticator.getDefault();
			if (proxy != null && !proxy.isBlank()) {
				String[] address = proxy.split(":");
				if (address.length != 2) {
					throw new IllegalArgumentException("Invalid FinTS proxy address");
				}
				builder.proxy(ProxySelector.of(new InetSocketAddress(address[0], Integer.parseInt(address[1]))));
				authenticator = new PinTanProxyAuthenticator(passport);
			}
			if (authenticator != null) {
				builder.authenticator(authenticator);
			}
			return builder.build();
		} catch (java.security.NoSuchAlgorithmException exception) {
			throw new HBCI_Exception("Cannot initialize FinTS TLS context", exception);
		}
	}

	@Override
	protected void ping(MSG message) {
		try {
			HttpRequest request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofMinutes(5))
					.header("Content-Type", "application/octet-stream")
					.POST(HttpRequest.BodyPublishers.ofByteArray(filter.encode(message.toString(0)))).build();
			response = cancellation.startRequest(() -> client.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray()));
		} catch (RuntimeException exception) {
			HBCI_Exception failure = new HBCI_Exception(HBCIUtilsInternal.getLocMsg("EXCMSG_SENDERR"), exception);
			failure.setFatal(true);
			throw failure;
		}
	}

	@Override
	protected StringBuffer pong(MsgGen generator) {
		try {
			HttpResponse<byte[]> received = response.get();
			cancellation.throwIfRequested();
			if (received.statusCode() >= 400) {
				throw new IOException("FinTS HTTP status " + received.statusCode());
			}
			return new StringBuffer(filter.decode(new String(received.body(), StandardCharsets.ISO_8859_1)));
		} catch (InterruptedException exception) {
			cancellation.closeRequest();
			Thread.currentThread().interrupt();
			throw new HBCI_Exception("FinTS communication interrupted", exception);
		} catch (CancellationException | ExecutionException | IOException exception) {
			throw new HBCI_Exception(HBCIUtilsInternal.getLocMsg("EXCMSG_RECVERR"), exception);
		}
	}

	@Override
	protected void closeConnection() {
		cancellation.closeRequest();
	}
}
