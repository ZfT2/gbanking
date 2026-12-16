package de.zft2.gbanking.service.bankaccess;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Properties;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.kapott.hbci.passport.HBCIPassportPinTanDB;

import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.db.dao.BankAccess;
import de.zft2.gbanking.db.dao.Bpd;
import de.zft2.gbanking.db.dao.Setting;
import de.zft2.gbanking.db.dao.enu.HbciEncodingFilterType;
import de.zft2.gbanking.db.dao.enu.TanProcedure;
import de.zft2.gbanking.hbci.GBankingHBCICallback;
import de.zft2.gbanking.hbci.TanFallbackSettings;

class BankAccessSetupTest {

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();

	@Test
	void setupShouldPrefillWithoutSavingAndUseManualConnectionWithoutDirectoryEntry() {
		BankAccessService service = new BankAccessService();
		BankAccess access = service.prepareBankAccessSetup("00000000");
		assertNull(database.controller().getBankAccessByBlz("00000000"));
		assertNull(access.getFints().getTanProcedure());
		access.getFints().setTanProcedure(TanProcedure.APP_SECUREGO);
		access.getFints().setFallbackTanProcedure(TanProcedure.APP_SECUREGO_PLUS);
		access.getFints().setHbciURL("https://fints.example.test/custom");
		access.getFints().setPort(8443);
		access.getFints().setUserId("manual-user");
		access.getFints().setCustomerId("manual-customer");
		access.getFints().setSysId("12345");
		access.getFints().setHbciVersion("220");
		access.getFints().setFilterType(HbciEncodingFilterType.NONE);
		HBCIPassportPinTanDB passport = assertInstanceOf(HBCIPassportPinTanDB.class,
				service.initBankConnection(access, mock(GBankingHBCICallback.class)));
		try {
			assertEquals("944", passport.getCurrentTANMethod(false));
			assertEquals("fints.example.test/custom", passport.getHost());
			assertEquals(8443, passport.getPort());
			assertEquals("manual-user", passport.getUserId());
			assertEquals("manual-customer", passport.getCustomerId());
			assertEquals("12345", passport.getSysId());
			assertEquals("220", passport.getHBCIVersion());
			assertEquals(HbciEncodingFilterType.NONE.getDescription(), passport.getFilterType());
			Properties parameters = new Properties();
			parameters.setProperty("BPA.version", "1");
			passport.setBPD(parameters);
			passport.saveChanges();
			assertNull(database.controller().getBankAccessByBlz("00000000"));
			assertFalse(database.controller().getAll(Setting.class).stream()
					.anyMatch(setting -> setting.getAttribute().endsWith(".tan.fallback")));
		} finally {
			passport.close();
		}
		access.setAccounts(List.of());
		assertTrue(service.saveBankAccessAccountsToDB(access));
		BankAccess saved = database.controller().getBankAccessByBlz("00000000");
		assertEquals("fints.example.test/custom", saved.getFints().getHbciURL());
		assertEquals("12345", saved.getFints().getSysId());
		assertEquals(1, database.controller().getAllByParent(Bpd.class, saved.getId()).size());
		TanFallbackSettings.load(saved);
		assertSame(TanProcedure.APP_SECUREGO_PLUS, saved.getFints().getFallbackTanProcedure());
		saved.getFints().setTanProcedure(TanProcedure.APP_SECUREGO_PLUS);
		TanFallbackSettings.save(saved);
		assertNull(saved.getFints().getFallbackTanProcedure());
		saved.getFints().setTanProcedure(TanProcedure.CHIP_TAN_USB);
		saved.getFints().setFallbackTanProcedure(TanProcedure.APP_SECUREGO_PLUS);
		TanFallbackSettings.save(saved);
		Setting preference = database.controller().getAll(Setting.class).stream()
				.filter(setting -> setting.getAttribute().endsWith(".tan.fallback")).findFirst().orElseThrow();
		preference.setValue("99999");
		database.controller().insertOrUpdate(preference);
		TanFallbackSettings.load(saved);
		assertNull(saved.getFints().getFallbackTanProcedure());
		TanFallbackSettings.save(saved);
		assertFalse(database.controller().getAll(Setting.class).stream()
				.anyMatch(setting -> setting.getAttribute().endsWith(".tan.fallback")));
		saved.getFints().setFallbackTanProcedure(TanProcedure.APP_SECUREGO_PLUS);
		TanFallbackSettings.save(saved);
		assertTrue(service.deleteBankAccessFromDB(saved));
		assertFalse(database.controller().getAll(Setting.class).stream()
				.anyMatch(setting -> setting.getAttribute().endsWith(".tan.fallback")));
	}

	@Test
	void normalSetupShouldUseDirectoryDefaultsAndRetainStoredCorrections() {
		BankAccessService service = new BankAccessService();
		BankAccess access = service.prepareBankAccessSetup("12030000");
		assertNotNull(access.getBankName());
		assertNotNull(access.getFints().getHbciURL());
		assertEquals(443, access.getFints().getPort());
		assertEquals(HbciEncodingFilterType.BASE64, access.getFints().getFilterType());
		assertNull(access.getFints().getTanProcedure());
		access.getFints().setUserId("user");
		HBCIPassportPinTanDB initialPassport = assertInstanceOf(HBCIPassportPinTanDB.class,
				service.initBankConnection(access, mock(GBankingHBCICallback.class)));
		try {
			assertNull(access.getFints().getTanProcedure());
			assertEquals("999", initialPassport.getCurrentTANMethod(false));
		} finally {
			initialPassport.close();
		}
		access.getFints().setTanProcedure(TanProcedure.APP_SECUREGO_PLUS);
		access.getFints().setHbciURL("https://fints.example.test/override");
		access.getFints().setPort(8443);
		access = database.controller().insertOrUpdate(access);
		BankAccess draft = service.prepareBankAccessSetup("12030000");
		assertEquals(0, draft.getId());
		assertEquals(TanProcedure.APP_SECUREGO_PLUS, draft.getFints().getTanProcedure());
		draft.getFints().setHbciURL("https://fints.example.test/corrected");
		HBCIPassportPinTanDB passport = assertInstanceOf(HBCIPassportPinTanDB.class,
				service.initBankConnection(draft, mock(GBankingHBCICallback.class)));
		try {
			assertEquals("946", passport.getCurrentTANMethod(false));
			assertEquals("fints.example.test/corrected", passport.getHost());
			assertEquals(8443, passport.getPort());
			draft.setId(access.getId());
			passport.saveChanges();
			assertEquals("https://fints.example.test/override",
					database.controller().getBankAccessByBlz("12030000").getFints().getHbciURL());
		} finally {
			passport.close();
		}
		draft.setAccounts(List.of());
		assertTrue(service.saveBankAccessAccountsToDB(draft));
		assertEquals("fints.example.test/corrected",
				database.controller().getBankAccessByBlz("12030000").getFints().getHbciURL());
	}

	@ParameterizedTest
	@MethodSource("connectionFailures")
	void shouldOfferManualSetupForKnownConnectionFailures(Throwable cause) {
		assertTrue(BankAccessSetupResult.failure(new IllegalStateException("Setup failed", cause)).manualSetupAvailable());
	}

	static Stream<Throwable> connectionFailures() {
		return Stream.of(new UnknownHostException(), new ConnectException(), new SocketTimeoutException(),
				new IllegalArgumentException("No FinTS address available for bank code: 00000000"),
				new IllegalStateException("Server returned HTTP response code: 404"));
	}

	@Test
	void credentialFailuresShouldTakePrecedenceAndUnknownFailuresShouldNotOfferManualSetup() {
		Throwable mixed = new IllegalStateException("9942: PIN ungültig", new UnknownHostException());
		assertFalse(BankAccessSetupResult.failure(mixed).manualSetupAvailable());
		assertFalse(BankAccessSetupResult.failure(
				new IllegalStateException("Benutzerkennung gesperrt", new UnknownHostException())).manualSetupAvailable());
		assertFalse(BankAccessSetupResult.failure("Password incorrect; HTTP response code: 404").manualSetupAvailable());
		assertFalse(BankAccessSetupResult.failure("Login gesperrt").manualSetupAvailable());
		assertFalse(BankAccessSetupResult.failure("Server returned HTTP response code: 400").manualSetupAvailable());
		assertFalse(BankAccessSetupResult.failure(new IllegalStateException("Unknown error")).manualSetupAvailable());
		assertTrue(BankAccessSetupResult.failure("Server returned HTTP response code: 404").manualSetupAvailable());
		assertFalse(BankAccessSetupResult.failure("+9942::PIN falsch'+9050::HTTP response code: 404'").manualSetupAvailable());
	}
}
