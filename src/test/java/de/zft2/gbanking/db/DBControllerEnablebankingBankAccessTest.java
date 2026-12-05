package de.zft2.gbanking.db;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import de.zft2.gbanking.db.dao.BankAccess;
import de.zft2.gbanking.db.dao.BankAccessEnablebanking;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.Psd2ClientConfiguration;
import de.zft2.gbanking.db.dao.enu.BankAccessType;
import de.zft2.gbanking.db.dao.enu.Psd2ClientMode;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.testdata.TestDataFactory;

class DBControllerEnablebankingBankAccessTest extends DBControllerIntegrationBaseTest {

	@Test
	void shouldPersistEnablebankingConfigurationAccessAndProviderAccountId() throws Exception {
		Psd2ClientConfiguration configuration = new Psd2ClientConfiguration();
		configuration.setApplicationId("application-id");
		configuration.setPrivateKeyPkcs8(new byte[] { 1, 2, 3 });
		configuration.setCallbackPrivateKeyPkcs8(new byte[] { 4, 5, 6 });
		configuration.setCallbackCertificate(new byte[] { 7, 8, 9 });
		db.insertOrUpdate(configuration);

		BankAccess access = enablebankingAccess(configuration.getId());
		access.getEnablebanking().setValidUntil(OffsetDateTime.parse("2026-01-01T00:30:00.1235+02:00"));
		access.getEnablebanking().setRateLimitUntil(OffsetDateTime.parse("2026-01-01T00:31:00+02:00"));
		db.insertOrUpdate(access);
		BankAccount account = TestDataFactory.createSampleAccount(access.getId());
		account.setProviderAccountId("stable-identification-hash");
		db.insertOrUpdate(account);

		Psd2ClientConfiguration loadedConfiguration = db.getById(Psd2ClientConfiguration.class, configuration.getId());
		BankAccess loadedAccess = db.getBankAccessById(access.getId());
		BankAccount loadedAccount = db.getById(BankAccount.class, account.getId());

		assertArrayEquals(new byte[] { 1, 2, 3 }, loadedConfiguration.getPrivateKeyPkcs8());
		assertEquals(Psd2ClientConfiguration.DEFAULT_CALLBACK_URL, loadedConfiguration.getCallbackUrl());
		assertEquals(BankAccessType.ENABLEBANKING, loadedAccess.getAccessType());
		assertNotNull(loadedAccess.getEnablebanking());
		assertEquals("session-id", loadedAccess.getEnablebanking().getSessionId());
		assertEquals("stable-identification-hash", loadedAccount.getProviderAccountId());
		assertEquals(OffsetDateTime.parse("2025-12-31T22:30:00.124Z"), loadedAccess.getEnablebanking().getValidUntil());
		assertEquals(OffsetDateTime.parse("2025-12-31T22:31:00Z"), loadedAccess.getEnablebanking().getRateLimitUntil());
		try (Statement statement = DBController.getConnection().createStatement();
				ResultSet row = statement.executeQuery("SELECT validUntil, rateLimitUntil FROM bankAccessEnablebanking")) {
			assertTrue(row.next());
			assertEquals("2025-12-31T22:30:00.124Z", row.getString(1));
			assertEquals("2025-12-31T22:31:00.000Z", row.getString(2));
			assertThrows(java.sql.SQLException.class, () -> statement.executeUpdate(
					"UPDATE bankAccessEnablebanking SET validUntil = '2026-01-01T00:30:00.000+02:00'"));
			assertEquals(1, statement.executeUpdate("UPDATE bankAccessEnablebanking SET rateLimitUntil = NULL"));
		}
	}

	@Test
	void commonBankAccessTableShouldOnlyContainSharedColumns() throws Exception {
		try (Statement statement = DBController.getConnection().createStatement();
				ResultSet columns = statement.executeQuery("PRAGMA table_info(bankAccess)")) {
			List<String> expectedColumns = List.of("id", "bankName", "active", "accessType", "updatedAt");
			java.util.ArrayList<String> actualColumns = new java.util.ArrayList<>();
			while (columns.next()) {
				actualColumns.add(columns.getString("name"));
			}
			assertEquals(expectedColumns, actualColumns);
			assertTrue(tableExists("bankAccessFints"));
			assertTrue(tableExists("bankAccessPaypal"));
			assertTrue(tableExists("bankAccessEnablebanking"));
			assertFalse(actualColumns.contains("blz"));
		}
	}

	@Test
	void psd2ClientConfigurationShouldSupportUpdateListAndDelete() {
		Psd2ClientConfiguration configuration = new Psd2ClientConfiguration();
		configuration.setApplicationId("application-id");
		configuration.setPrivateKeyPkcs8(new byte[] { 1, 2, 3 });
		db.insertOrUpdate(configuration);

		configuration.setClientMode(Psd2ClientMode.CENTRAL_SERVICE);
		configuration.setApplicationId("updated-application-id");
		configuration.setCallbackUrl("https://127.0.0.1:19443/callback");
		configuration.setCallbackCertificate(new byte[] { 4, 5, 6 });
		db.insertOrUpdate(configuration);

		Psd2ClientConfiguration storedConfiguration = db.getById(Psd2ClientConfiguration.class, configuration.getId());
		assertEquals(Psd2ClientMode.CENTRAL_SERVICE, storedConfiguration.getClientMode());
		assertEquals("updated-application-id", storedConfiguration.getApplicationId());
		assertEquals("https://127.0.0.1:19443/callback", storedConfiguration.getCallbackUrl());
		assertArrayEquals(new byte[] { 4, 5, 6 }, storedConfiguration.getCallbackCertificate());
		assertEquals(configuration.getId(), db.getAll(Psd2ClientConfiguration.class).get(0).getId());

		assertTrue(db.delete(configuration, null));
		assertNull(db.getById(Psd2ClientConfiguration.class, configuration.getId()));
		assertTrue(db.getAll(Psd2ClientConfiguration.class).isEmpty());
	}

	@ParameterizedTest
	@CsvSource({ "HBCI,PAYPAL", "HBCI,ENABLEBANKING", "PAYPAL,HBCI",
			"PAYPAL,ENABLEBANKING", "ENABLEBANKING,HBCI", "ENABLEBANKING,PAYPAL" })
	void changingBankAccessTypeShouldRemoveObsoleteDetailRows(BankAccessType originalType,
			BankAccessType targetType) throws Exception {
		BankAccess original = db.insertOrUpdate(bankAccess(originalType));
		BankAccess replacement = bankAccess(targetType);
		replacement.setId(original.getId());

		db.insertOrUpdate(replacement);

		assertDetailType(original.getId(), targetType);
		assertEquals(targetType, db.getBankAccessById(original.getId()).getAccessType());
	}

	@ParameterizedTest
	@EnumSource(BankAccessType.class)
	void shouldRejectMismatchedDetailsAndParentTypeChanges(BankAccessType type) throws Exception {
		BankAccess access = db.insertOrUpdate(bankAccess(type));
		String table = detailTable(type);
		String columns = switch (type) {
		case HBCI -> "country, blz, userId, tanProcedure, bpdVersion, updVersion";
		case PAYPAL -> "userId, apiUsername, apiSignature";
		case ENABLEBANKING -> "psd2ClientConfiguration_id, aspspName, aspspCountry, psuType, sessionId";
		};
		String insertSql = "INSERT INTO %s (bankAccess_id, %s) SELECT ?, %s FROM %s WHERE bankAccess_id = ?"
				.formatted(table, columns, columns, table);
		try (Statement statement = DBController.getConnection().createStatement();
				PreparedStatement insert = DBController.getConnection().prepareStatement(insertSql)) {
			insert.setInt(2, access.getId());
			for (BankAccessType parentType : BankAccessType.values()) {
				int parentId = 100 + parentType.getDbStateId();
				statement.executeUpdate("""
						INSERT INTO bankAccess (id, bankName, active, accessType, updatedAt)
						VALUES (%d, 'Synthetic parent', 1, %d, strftime('%%Y-%%m-%%dT%%H:%%M:%%f', 'now'))
						""".formatted(parentId, parentType.getDbStateId()));
				insert.setInt(1, parentId);
				if (parentType == type) {
					assertEquals(1, insert.executeUpdate());
				} else {
					assertThrows(SQLException.class, () -> insert.executeUpdate());
					assertThrows(SQLException.class, () -> statement.executeUpdate(
							"UPDATE %s SET bankAccess_id = %d WHERE bankAccess_id = %d"
									.formatted(table, parentId, access.getId())));
					assertThrows(SQLException.class, () -> statement.executeUpdate(
							"UPDATE bankAccess SET accessType = %d WHERE id = %d"
									.formatted(parentType.getDbStateId(), access.getId())));
				}
			}
		}
		assertDetailType(access.getId(), type);
		assertEquals(type, db.getBankAccessById(access.getId()).getAccessType());
	}

	@ParameterizedTest
	@EnumSource(BankAccessType.class)
	void shouldRollBackAccessAndObsoleteDetailsWhenTypeChangeFails(BankAccessType originalType) throws Exception {
		BankAccess original = db.insertOrUpdate(bankAccess(originalType));
		BankAccessType targetType = switch (originalType) {
		case HBCI -> BankAccessType.PAYPAL;
		case PAYPAL -> BankAccessType.ENABLEBANKING;
		case ENABLEBANKING -> BankAccessType.HBCI;
		};
		BankAccess replacement = bankAccess(targetType);
		replacement.setId(original.getId());
		replacement.setBankName("Must be rolled back");
		switch (targetType) {
		case HBCI -> replacement.getFints().setUserId(null);
		case PAYPAL -> replacement.getPaypal().setUserId(null);
		case ENABLEBANKING -> replacement.getEnablebanking().setSessionId(null);
		}

		assertThrows(GBankingException.class, () -> db.insertOrUpdate(replacement));

		BankAccess restored = db.getBankAccessById(original.getId());
		assertEquals(originalType, restored.getAccessType());
		assertEquals(original.getBankName(), restored.getBankName());
		assertDetailType(original.getId(), originalType);
		if (originalType == BankAccessType.HBCI) {
			assertEquals(original.getFints().getAllowedTwostepMechanisms(),
					restored.getFints().getAllowedTwostepMechanisms());
		}
	}

	@ParameterizedTest
	@EnumSource(BankAccessType.class)
	void shouldAllowMatchingDetailUpdatesAndCascadeDeletion(BankAccessType type) throws Exception {
		BankAccess access = db.insertOrUpdate(bankAccess(type));
		access.setBankName("Updated bank");

		db.insertOrUpdate(access);

		assertEquals("Updated bank", db.getBankAccessById(access.getId()).getBankName());
		assertDetailType(access.getId(), type);
		assertTrue(db.delete(access, null));
		assertDetailRowCounts(access.getId(), 0, 0, 0);
	}

	private BankAccess bankAccess(BankAccessType type) {
		if (type == BankAccessType.ENABLEBANKING) {
			Psd2ClientConfiguration configuration = db.insertOrUpdate(new Psd2ClientConfiguration());
			return enablebankingAccess(configuration.getId());
		}
		BankAccess access = TestDataFactory.createSampleBankAccess("44444444");
		access.setAccessType(type);
		if (type == BankAccessType.PAYPAL) {
			access.getPaypal().setUserId("paypal-user");
			access.getPaypal().setApiUsername("paypal-api-user");
			access.getPaypal().setApiSignature("paypal-signature");
		}
		return access;
	}

	private static String detailTable(BankAccessType type) {
		return switch (type) {
		case HBCI -> "bankAccessFints";
		case PAYPAL -> "bankAccessPaypal";
		case ENABLEBANKING -> "bankAccessEnablebanking";
		};
	}

	private void assertDetailType(int bankAccessId, BankAccessType type) throws Exception {
		assertDetailRowCounts(bankAccessId, type == BankAccessType.HBCI ? 1 : 0,
				type == BankAccessType.PAYPAL ? 1 : 0, type == BankAccessType.ENABLEBANKING ? 1 : 0);
	}

	private BankAccess enablebankingAccess(int configurationId) {
		BankAccess access = new BankAccess();
		access.setAccessType(BankAccessType.ENABLEBANKING);
		access.setBankName("Example Bank");
		access.setActive(true);
		BankAccessEnablebanking details = new BankAccessEnablebanking();
		details.setPsd2ClientConfigurationId(configurationId);
		details.setAspspName("Example Bank");
		details.setAspspCountry("DE");
		details.setPsuType("personal");
		details.setSessionId("session-id");
		details.setValidUntil(OffsetDateTime.now(ZoneOffset.UTC).plusDays(30));
		access.setEnablebanking(details);
		return access;
	}

	private boolean tableExists(String name) throws Exception {
		try (var statement = DBController.getConnection().prepareStatement(
				"SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?")) {
			statement.setString(1, name);
			try (ResultSet result = statement.executeQuery()) {
				return result.next();
			}
		}
	}

	private void assertDetailRowCounts(int bankAccessId, int expectedFints, int expectedPaypal,
			int expectedEnablebanking) throws Exception {
		assertEquals(expectedFints, countDetailRows(
				"SELECT COUNT(*) FROM bankAccessFints WHERE bankAccess_id = ?", bankAccessId));
		assertEquals(expectedPaypal, countDetailRows(
				"SELECT COUNT(*) FROM bankAccessPaypal WHERE bankAccess_id = ?", bankAccessId));
		assertEquals(expectedEnablebanking, countDetailRows(
				"SELECT COUNT(*) FROM bankAccessEnablebanking WHERE bankAccess_id = ?", bankAccessId));
	}

	private int countDetailRows(String sql, int bankAccessId) throws Exception {
		try (PreparedStatement statement = DBController.getConnection().prepareStatement(sql)) {
			statement.setInt(1, bankAccessId);
			try (ResultSet result = statement.executeQuery()) {
				assertTrue(result.next());
				return result.getInt(1);
			}
		}
	}
}
