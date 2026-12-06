package de.zft2.gbanking.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.BankAccountRetrievalStatus;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.MoneyTransfer;
import de.zft2.gbanking.db.dao.enu.AccountRetrievalStatus;
import de.zft2.gbanking.db.dao.enu.Source;
import de.zft2.gbanking.testdata.TestDataFactory;

class TemporalPersistenceTest extends DBControllerIntegrationBaseTest {

	@Test
	void preservesDateOnlyValuesBeyondTheShortYearWindowAndTheirSqlRanges() throws Exception {
		int accountId = db.insertOrUpdate(TestDataFactory.createSampleAccount(null)).getId();
		LocalDate date = LocalDate.of(2092, 2, 29);
		MoneyTransfer transfer = TestDataFactory.createSampleMoneyTransfer(accountId);
		transfer.setRecipientId(db.insertOrUpdate(TestDataFactory.createSampleRecipient01()).getId());
		transfer.setExecutionDate(date);
		db.insertOrUpdate(transfer);
		Booking booking = TestDataFactory.createSampleBooking(accountId);
		booking.setDateBooking(date);
		booking.setDateValue(date.minusDays(1));
		db.insertOrUpdate(booking);

		assertEquals(date, db.getById(MoneyTransfer.class, transfer.getId()).getExecutionDate());
		assertEquals(date, db.getById(Booking.class, booking.getId()).getDateBooking());
		try (var statement = DBController.getConnection().createStatement();
				var rows = statement.executeQuery("""
						SELECT dateBooking, dateValue,
						    (SELECT executionDate FROM moneytransfer LIMIT 1) AS executionDate
						FROM booking WHERE dateBooking >= '2092-02-29' AND dateBooking < '2092-03-01'
						ORDER BY dateBooking
						""")) {
			assertTrue(rows.next());
			assertEquals("2092-02-29", rows.getString("dateBooking"));
			assertEquals("2092-02-28", rows.getString("dateValue"));
			assertEquals("2092-02-29", rows.getString("executionDate"));
		}
	}

	@Test
	void roundsRetrievalTimestampsAcrossDayBoundariesAndKeepsMetadataAsDateViews() throws Exception {
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		db.upsertBankAccountRetrievalStatus(new BankAccountRetrievalStatus(account.getId(),
				LocalDateTime.parse("2026-12-31T23:59:59.9995"), AccountRetrievalStatus.SUCCESS, 0, 0, null));
		assertEquals(LocalDateTime.of(2027, 1, 1, 0, 0), db.getBankAccountRetrievalStatus(account.getId()).retrievedAt());
		try (var statement = DBController.getConnection().createStatement();
				var rows = statement.executeQuery("SELECT retrievedAt FROM bankAccountRetrievalStatus")) {
			assertTrue(rows.next());
			assertEquals("2027-01-01T00:00:00.000", rows.getString(1));
		}
		LocalDate createdAt = db.getById(BankAccount.class, account.getId()).getCreatedAt();
		account.setAccountName("Edited");
		db.insertOrUpdate(account);
		assertEquals(createdAt, db.getById(BankAccount.class, account.getId()).getCreatedAt());
	}

	@Test
	void setsCreatedAtOnInsertKeepsItOnUpdateAndRejectsNonBooleanFlags() throws Exception {
		int accountId = db.insertOrUpdate(TestDataFactory.createSampleAccount(null)).getId();
		Booking booking = TestDataFactory.createSampleBooking(accountId);
		booking.setSource(Source.MANUELL);
		db.insertOrUpdate(booking);
		String query = "SELECT createdAt FROM booking WHERE id = " + booking.getId();
		try (var statement = DBController.getConnection().createStatement()) {
			String createdAt;
			try (var rows = statement.executeQuery(query)) {
				assertTrue(rows.next());
				createdAt = rows.getString(1);
			}
			assertTrue(createdAt.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}"), createdAt);
			booking.setPurpose("Edited");
			db.insertOrUpdate(booking);
			try (var rows = statement.executeQuery(query)) {
				assertTrue(rows.next());
				assertEquals(createdAt, rows.getString(1));
			}
			assertThrows(SQLException.class, () -> statement.executeUpdate(
					"UPDATE bankAccount SET isOfflineAccount = 2 WHERE id = " + accountId));
		}
	}

	@ParameterizedTest
	@CsvSource({
			"dateBooking, 2025-02-29",
			"dateValue, 2024-02-30",
			"dateBooking, 2026-01-01T00:00:00.000",
			"updatedAt, 2026-01-01T00:00:00",
			"updatedAt, 2026-02-29T00:00:00.000",
			"updatedAt, 2026-01-01T00:00:00.0001",
			"updatedAt, 2026-01-01T24:00:00.000",
			"createdAt, 2026-01-01T00:00:00"
	})
	void rejectsInvalidCalendarValuesAndNoncanonicalFormatsInDirectSql(String column, String value) throws Exception {
		int accountId = db.insertOrUpdate(TestDataFactory.createSampleAccount(null)).getId();
		Booking booking = TestDataFactory.createSampleBooking(accountId);
		booking.setSource(Source.MANUELL);
		db.insertOrUpdate(booking);
		try (var external = DriverManager.getConnection(DBController.getConnection().getMetaData().getURL());
				var statement = external.prepareStatement(
				"UPDATE booking SET " + column + " = ? WHERE id = ?")) {
			statement.setString(1, value);
			statement.setInt(2, booking.getId());
			SQLException exception = assertThrows(SQLException.class, () -> statement.executeUpdate());
			assertTrue(exception.getMessage().contains("SQLITE_CONSTRAINT_CHECK"), exception.getMessage());
			statement.setBytes(1, (column.equals("updatedAt") ? "2024-02-29T00:00:00.000" : "2024-02-29")
					.getBytes(java.nio.charset.StandardCharsets.UTF_8));
			assertThrows(SQLException.class, () -> statement.executeUpdate());
		}
		try (var statement = DBController.getConnection().createStatement()) {
			assertEquals(1, statement.executeUpdate(
					"UPDATE booking SET dateBooking = '2024-02-29', dateValue = NULL WHERE id = " + booking.getId()));
			assertThrows(SQLException.class, () -> statement.executeUpdate(
					"UPDATE booking SET updatedAt = NULL WHERE id = " + booking.getId()));
		}
		assertEquals(LocalDate.of(2024, 2, 29), db.getById(Booking.class, booking.getId()).getDateBooking());
	}
}
