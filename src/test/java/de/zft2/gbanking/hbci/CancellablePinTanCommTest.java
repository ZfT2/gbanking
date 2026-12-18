package de.zft2.gbanking.hbci;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Properties;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.hbci4java.HBCI4JavaClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.kapott.hbci.callback.HBCICallback;
import org.kapott.hbci.comm.Filter;
import org.kapott.hbci.exceptions.HBCI_Exception;
import org.kapott.hbci.manager.HBCIUtils;
import org.kapott.hbci.manager.HBCIUtilsInternal;
import org.kapott.hbci.passport.HBCIPassportInternal;
import org.kapott.hbci.passport.AbstractPinTanPassport;
import org.kapott.hbci.protocol.MSG;

import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

class CancellablePinTanCommTest {

	private HBCICallback callback;

	@BeforeEach
	void prepareHbci() {
		HBCIUtils.doneThread();
		callback = mock(HBCICallback.class);
		HBCIUtils.init(new Properties(), callback);
		HBCIUtilsInternal.getCallback().status(null, HBCICallback.STATUS_MSG_SEND, (Object[]) null);
		verify(callback).status(null, HBCICallback.STATUS_MSG_SEND, (Object[]) null);
	}

	@AfterEach
	void cleanUpHbci() {
		HBCIUtils.doneThread();
	}

	@Test
	void setupShouldReplaceClientLeftByPreviousTest() {
		HBCIUtils.doneThread();
		HBCI4JavaClient previous = HBCIUtils.init(new Properties(), mock(HBCICallback.class));
		prepareHbci();
		assertNotSame(previous, HBCI4JavaClient.getCurrent(false));
	}

	@Test
	void tlsShouldRemainCheckedUnlessPassportExplicitlyDisablesIt(@TempDir Path directory) throws Exception {
		Path store = directory.resolve("test.p12");
		String executable = System.getProperty("os.name").startsWith("Windows") ? "keytool.exe" : "keytool";
		Process certificate = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", executable).toString(),
				"-genkeypair", "-alias", "test", "-keyalg", "RSA", "-dname", "CN=wrong.example", "-validity", "1",
				"-storetype", "PKCS12", "-keystore", store.toString(), "-storepass", "test-password", "-noprompt")
				.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
		try {
			assertTrue(certificate.waitFor(30, TimeUnit.SECONDS));
			assertEquals(0, certificate.exitValue());
		} finally {
			certificate.destroyForcibly();
		}
		KeyStore keys = KeyStore.getInstance("PKCS12");
		try (var input = Files.newInputStream(store)) {
			keys.load(input, "test-password".toCharArray());
		}
		KeyManagerFactory keyManager = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
		keyManager.init(keys, "test-password".toCharArray());
		SSLContext serverTls = SSLContext.getInstance("TLS");
		serverTls.init(keyManager.getKeyManagers(), null, null);
		SSLContext defaultTls = SSLContext.getDefault();
		HttpsServer server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.setHttpsConfigurator(new HttpsConfigurator(serverTls));
		AtomicReference<String> requestUri = new AtomicReference<>();
		server.createContext("/fints", exchange -> {
			requestUri.set(exchange.getRequestURI().toASCIIString());
			exchange.getRequestBody().readAllBytes();
			exchange.sendResponseHeaders(200, 5);
			try (var output = exchange.getResponseBody()) {
				output.write("reply".getBytes(StandardCharsets.ISO_8859_1));
			}
		});
		server.start();
		try {
			AbstractPinTanPassport passport = mock(AbstractPinTanPassport.class);
			Filter filter = mock(Filter.class);
			when(passport.getCommFilter()).thenReturn(filter);
			when(passport.getHost()).thenReturn("127.0.0.1/fints/a%2Fb?value=a%2Bb");
			when(passport.getPort()).thenReturn(server.getAddress().getPort());
			when(passport.getCheckCert()).thenReturn(true);
			when(filter.encode("request")).thenReturn(new byte[] {1});
			when(filter.decode("reply")).thenReturn("result");
			MSG message = mock(MSG.class);
			when(message.toString(0)).thenReturn("request");
			CancellablePinTanComm checked = new CancellablePinTanComm(passport, new HbciCancellation());
			checked.ping(message);
			assertThrows(HBCI_Exception.class, () -> checked.pong(null));
			checked.closeConnection();
			when(passport.getCheckCert()).thenReturn(false);
			CancellablePinTanComm unchecked = new CancellablePinTanComm(passport, new HbciCancellation());
			unchecked.ping(message);
			assertEquals("result", unchecked.pong(null).toString());
			unchecked.closeConnection();
			assertEquals("/fints/a%2Fb?value=a%2Bb", requestUri.get());
			assertSame(defaultTls, SSLContext.getDefault());
		} finally {
			server.stop(0);
		}
	}

	@Test
	void cancelledResponseShouldBeWrappedAsHbciException() {
		HBCIPassportInternal passport = mock(HBCIPassportInternal.class);
		Filter filter = mock(Filter.class);
		when(passport.getCommFilter()).thenReturn(filter);
		when(filter.encode("request")).thenReturn(new byte[0]);
		MSG message = mock(MSG.class);
		when(message.toString(0)).thenReturn("request");
		HttpClient client = mock(HttpClient.class);
		CompletableFuture<HttpResponse<byte[]>> response = new CompletableFuture<>();
		when(client.<byte[]>sendAsync(any(), any())).thenReturn(response);
		HbciCancellation cancellation = new HbciCancellation();
		CancellablePinTanComm comm = new CancellablePinTanComm(passport, cancellation, client,
				URI.create("http://127.0.0.1/fints"));
		comm.ping(message);
		assertTrue(cancellation.cancel());

		HBCI_Exception exception = assertThrows(HBCI_Exception.class, () -> comm.pong(null));
		assertInstanceOf(CancellationException.class, exception.getCause());
	}

	@Test
	void cancellationShouldReleaseBlockedResponseAndAllowNextExchangeOnSameWorker() throws Exception {
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		var serverWorkers = Executors.newFixedThreadPool(2);
		var worker = Executors.newSingleThreadExecutor();
		CountDownLatch received = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		AtomicReference<byte[]> body = new AtomicReference<>();
		AtomicReference<String> contentType = new AtomicReference<>();
		server.setExecutor(serverWorkers);
		server.createContext("/wait", exchange -> {
			exchange.getRequestBody().readAllBytes();
			received.countDown();
			try {
				release.await(10, TimeUnit.SECONDS);
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
			} finally {
				exchange.close();
			}
		});
		server.createContext("/ok", exchange -> {
			body.set(exchange.getRequestBody().readAllBytes());
			contentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
			byte[] response = "encoded".getBytes(StandardCharsets.ISO_8859_1);
			exchange.sendResponseHeaders(200, response.length);
			try (var output = exchange.getResponseBody()) {
				output.write(response);
			}
		});
		server.start();
		HbciCancellation cancellation = new HbciCancellation();
		try {
			HBCIPassportInternal passport = mock(HBCIPassportInternal.class);
			Filter filter = mock(Filter.class);
			when(passport.getCommFilter()).thenReturn(filter);
			when(filter.encode("request")).thenReturn(new byte[] {1, 2, 3});
			when(filter.decode("encoded")).thenReturn("decoded");
			MSG message = mock(MSG.class);
			when(message.toString(0)).thenReturn("request");
			String address = "http://127.0.0.1:" + server.getAddress().getPort();
			CancellablePinTanComm blocked = new CancellablePinTanComm(passport, cancellation,
					HttpClient.newHttpClient(), URI.create(address + "/wait"));
			verify(callback).callback(eq(passport), eq(HBCICallback.NEED_CONNECTION), anyString(),
					eq(HBCICallback.TYPE_NONE), any(StringBuffer.class));
			blocked.ping(message);
			var waiting = worker.submit(() -> {
				assertThrows(HBCI_Exception.class, () -> blocked.pong(null));
				return Thread.currentThread().isInterrupted();
			});
			assertTrue(received.await(5, TimeUnit.SECONDS));
			assertTrue(cancellation.cancel());
			assertFalse(waiting.get(3, TimeUnit.SECONDS));
			assertThrows(HbciOperationCancelledException.class, () -> cancellation.startRequest(() -> {
				throw new AssertionError("Cancelled sessions must not send another request");
			}));
			CancellablePinTanComm next = new CancellablePinTanComm(passport, new HbciCancellation(),
					HttpClient.newHttpClient(), URI.create(address + "/ok"));
			assertEquals("decoded", worker.submit(() -> {
				next.ping(message);
				return next.pong(null).toString();
			}).get(5, TimeUnit.SECONDS));
			assertArrayEquals(new byte[] {1, 2, 3}, body.get());
			assertEquals("application/octet-stream", contentType.get());
			next.closeConnection();
		} finally {
			cancellation.finish();
			release.countDown();
			server.stop(0);
			serverWorkers.shutdownNow();
			worker.shutdownNow();
		}
	}
}
