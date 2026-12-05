package de.zft2.gbanking.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import de.zft2.gbanking.db.dao.BookingRule;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.testdata.TestDataFactory;

class SqlitePortabilityTest extends DBControllerIntegrationBaseTest {

	@Test
	void nativeConstraintsShouldRollBackEntireMultirowStatements() throws Exception {
		int accountId = db.insertOrUpdate(TestDataFactory.createSampleAccount(null)).getId();
		try (var external = externalConnection(); var statement = external.createStatement()) {
			assertThrows(SQLException.class, () -> statement.executeUpdate("""
					INSERT INTO bankAccess(bankName, active, updatedAt) VALUES
					    ('Atomic first', 1, '2026-12-05T19:30:00.000'),
					    ('Atomic invalid', 2, '2026-12-05T19:30:00.000')
					"""));
			try (var rows = statement.executeQuery("SELECT COUNT(*) FROM bankAccess WHERE bankName = 'Atomic first'")) {
				assertTrue(rows.next());
				assertEquals(0, rows.getInt(1));
			}
			assertThrows(SQLException.class, () -> statement.executeUpdate("""
					INSERT INTO moneytransfer(account_id, moneytransferType, moneytransferStatus, amountMinor, updatedAt)
					VALUES (%1$d, 1, 1, 100, '2026-12-05T19:30:00.000'),
					       (%1$d, 1, 1, -100, '2026-12-05T19:30:00.000')
					""".formatted(accountId)));
			try (var rows = statement.executeQuery("SELECT COUNT(*) FROM moneytransfer WHERE account_id = " + accountId)) {
				assertTrue(rows.next());
				assertEquals(0, rows.getInt(1));
			}
		}
	}

	@Test
	void readsViewsChecksIntegrityAndEditsWithoutRegisteredFunctions() throws Exception {
		try (var external = externalConnection(); var statement = external.createStatement()) {
			try (var rows = statement.executeQuery("SELECT name FROM sqlite_master WHERE instr(lower(sql), 'gb_') > 0")) {
				assertFalse(rows.next(), "Schema must not require application SQL functions");
			}
			try (var views = statement.executeQuery("SELECT name FROM sqlite_master WHERE type = 'view'");
					var reader = external.createStatement()) {
				while (views.next()) {
					try (var ignored = reader.executeQuery("SELECT * FROM \"" + views.getString(1) + "\" LIMIT 1")) {
						ignored.next();
					}
				}
			}
			assertEquals(1, statement.executeUpdate("""
					INSERT INTO category(name, updatedAt) VALUES ('External', '2026-12-05T19:30:00.000')
					"""));
			assertEquals(1, statement.executeUpdate("UPDATE category SET name = 'Externally edited'"));
			assertEquals(2, statement.executeUpdate("""
					INSERT INTO category(name, updatedAt) VALUES
					    ('Äpfel', '2026-12-05T19:30:00.000'), ('äpfel', '2026-12-05T19:30:00.000')
					"""));
			assertThrows(SQLException.class, () -> statement.executeUpdate("""
					INSERT INTO category(name, updatedAt) VALUES ('', '2026-12-05T19:30:00.000')
					"""));
			try (var rows = statement.executeQuery("PRAGMA integrity_check")) {
				assertTrue(rows.next());
				assertEquals("ok", rows.getString(1));
			}
		}
	}

	@ParameterizedTest
	@CsvSource({
			"2.00000000000000000001, 10, true",
			"1.00000000000000000002, 1.00000000000000000001, false",
			"-100, -2, true",
			"-1.00000000000000000002, -1.00000000000000000001, true",
			"-0.1, 0, true",
			"0, -0.1, false",
			"999999999999999999999999999999, 1000000000000000000000000000000, true"
	})
	void validatesExternalDecimalBoundsExactlyInApplication(String lower, String upper, boolean valid) throws Exception {
		try (var external = externalConnection(); var statement = external.prepareStatement("""
				INSERT INTO ruleBooking(filterAmountFrom, filterAmountTo, name,
				    filterRecipientIsRegex, filterPurposeIsRegex, joinType, updatedAt)
				VALUES (?, ?, 'External rule', 0, 0, 1, '2026-12-05T19:30:00.000')
				""")) {
			statement.setString(1, lower);
			statement.setString(2, upper);
			assertEquals(1, statement.executeUpdate());
		}
		if (valid) {
			BookingRule rule = db.getAll(BookingRule.class).get(0);
			assertEquals(0, new BigDecimal(lower).compareTo(rule.getFilterAmountFrom()));
			assertEquals(0, new BigDecimal(upper).compareTo(rule.getFilterAmountTo()));
		} else {
			assertThrows(GBankingException.class, () -> db.getAll(BookingRule.class));
			BookingRule rule = new BookingRule();
			rule.setName("Invalid application rule");
			rule.setFilterAmountFrom(new BigDecimal(lower));
			rule.setFilterAmountTo(new BigDecimal(upper));
			assertThrows(GBankingException.class, () -> db.insertOrUpdate(rule));
		}
	}

	@ParameterizedTest
	@CsvSource({"1.00, 1", "+1, 1", "1e2, 100", "-0, 0", "01, 1", ".5, 0.5"})
	void normalizesValidExternalDecimalFormsOnlyOnSave(String value, String canonical) throws Exception {
		try (var external = externalConnection(); var statement = external.prepareStatement("""
				INSERT INTO ruleBooking(filterAmountFrom, name,
				    filterRecipientIsRegex, filterPurposeIsRegex, joinType, updatedAt)
				VALUES (?, 'External rule', 0, 0, 1, '2026-12-05T19:30:00.000')
				""")) {
			statement.setString(1, value);
			assertEquals(1, statement.executeUpdate());
		}
		BookingRule rule = db.getAll(BookingRule.class).get(0);
		assertEquals(0, new BigDecimal(canonical).compareTo(rule.getFilterAmountFrom()));
		try (var external = externalConnection(); var statement = external.createStatement()) {
			try (var rows = statement.executeQuery("SELECT filterAmountFrom FROM ruleBooking")) {
				assertTrue(rows.next());
				assertEquals(value, rows.getString(1));
			}
			db.insertOrUpdate(rule);
			try (var rows = statement.executeQuery("SELECT filterAmountFrom FROM ruleBooking")) {
				assertTrue(rows.next());
				assertEquals(canonical, rows.getString(1));
			}
			assertThrows(SQLException.class,
					() -> statement.executeUpdate("UPDATE ruleBooking SET filterAmountFrom = x'31'"));
		}
	}

	private Connection externalConnection() throws SQLException {
		Connection connection = DriverManager.getConnection(DBController.getConnection().getMetaData().getURL());
		try (var statement = connection.createStatement()) {
			statement.execute("PRAGMA foreign_keys = ON");
		} catch (SQLException exception) {
			connection.close();
			throw exception;
		}
		return connection;
	}
}
