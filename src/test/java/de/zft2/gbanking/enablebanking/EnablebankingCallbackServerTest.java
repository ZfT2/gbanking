package de.zft2.gbanking.enablebanking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpsServer;

import de.zft2.gbanking.db.dao.Psd2ClientConfiguration;
import de.zft2.gbanking.enablebanking.EnablebankingCallbackMaterialService.CallbackMaterial;

class EnablebankingCallbackServerTest {

	private static CallbackMaterial material;

	@BeforeAll
	static void createMaterial() {
		material = new EnablebankingCallbackMaterialService().ensureMaterial(new Psd2ClientConfiguration());
	}

	@ParameterizedTest
	@CsvSource({
			"GET, /callback?state=wrong&code=attacker, 127.0.0.1",
			"GET, /callback?code=attacker, 127.0.0.1",
			"GET, /callback?state=wrong&error=access_denied, 127.0.0.1",
			"POST, /callback?state=expected&code=attacker, 127.0.0.1",
			"GET, /callback/other?state=expected&code=attacker, 127.0.0.1",
			"GET, /callback?state=expected&code=attacker, 192.0.2.1",
			"GET, /callback?state=expected, 127.0.0.1",
			"GET, /callback?state=expected&code=, 127.0.0.1",
			"GET, /callback?state=wrong&state=expected&code=attacker, 127.0.0.1"
	})
	void invalidRequestShouldNotTerminatePendingAuthorization(String method, String path, String address) throws Exception {
		HttpsServer listener = mock(HttpsServer.class);
		try (var factory = mockStatic(HttpsServer.class)) {
			factory.when(() -> HttpsServer.create(any(InetSocketAddress.class), eq(0))).thenReturn(listener);
			try (var server = new EnablebankingCallbackServer("https://localhost:8443/callback", "expected", material)) {
				HttpHandler handler = registeredHandler(listener);
				HttpExchange invalid = exchange(method, path, address);
				handler.handle(invalid);
				verify(invalid).sendResponseHeaders(eq(400), anyLong());
				assertTrue(assertThrows(EnablebankingException.class,
						() -> server.awaitAuthorizationCode(Duration.ZERO)).getMessage().contains("Zeitüberschreitung"));

				HttpExchange valid = exchange("GET", "/callback?state=expected&code=valid%2Bcode", "127.0.0.1");
				handler.handle(valid);

				assertEquals("valid+code", server.awaitAuthorizationCode(Duration.ZERO));
				verify(valid).sendResponseHeaders(eq(200), anyLong());
			}
		}
	}

	@Test
	void authenticatedErrorShouldTerminateAuthorization() throws Exception {
		HttpsServer listener = mock(HttpsServer.class);
		try (var factory = mockStatic(HttpsServer.class)) {
			factory.when(() -> HttpsServer.create(any(InetSocketAddress.class), eq(0))).thenReturn(listener);
			try (var server = new EnablebankingCallbackServer("https://localhost:8443/callback", "expected", material)) {
				HttpHandler handler = registeredHandler(listener);
				HttpExchange denied = exchange("GET", "/callback?state=expected&error=access_denied", "127.0.0.1");
				handler.handle(denied);

				assertTrue(assertThrows(EnablebankingException.class,
						() -> server.awaitAuthorizationCode(Duration.ZERO)).getMessage().contains("access_denied"));
				verify(denied).sendResponseHeaders(eq(400), anyLong());
			}
		}
	}

	private static HttpHandler registeredHandler(HttpsServer listener) {
		ArgumentCaptor<HttpHandler> captor = ArgumentCaptor.forClass(HttpHandler.class);
		verify(listener).createContext(eq("/callback"), captor.capture());
		return captor.getValue();
	}

	private static HttpExchange exchange(String method, String path, String address) {
		HttpExchange exchange = mock(HttpExchange.class);
		when(exchange.getRequestMethod()).thenReturn(method);
		when(exchange.getRequestURI()).thenReturn(URI.create(path));
		when(exchange.getRemoteAddress()).thenReturn(new InetSocketAddress(address, 12345));
		when(exchange.getResponseHeaders()).thenReturn(new Headers());
		when(exchange.getResponseBody()).thenReturn(new ByteArrayOutputStream());
		return exchange;
	}
}
