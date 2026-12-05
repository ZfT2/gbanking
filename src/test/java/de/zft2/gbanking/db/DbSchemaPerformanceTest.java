package de.zft2.gbanking.db;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.sqlite.SQLiteConfig;

import de.zft2.gbanking.db.repository.SqlTemplateRepository;

class DbSchemaPerformanceTest {

	private static final String EXPLAIN_QUERY_PLAN = "EXPLAIN QUERY PLAN ";
	private static final String SELECT_EXPLICIT_INDEXES_RESOURCE = "sql/test/select-explicit-indexes.sql";

	@Test
	void freshSchemaShouldNotCreateUnusedBookingCategoryRelation() throws Exception {
		try (Connection connection = openConnection()) {
			createBaseline(connection);
			try (Statement statement = connection.createStatement();
					ResultSet rows = statement.executeQuery(
							"SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'booking_category'")) {
				assertFalse(rows.next());
			}
		}
	}

	@Test
	void freshSchemaShouldProvidePurposeBuiltIndexesWithoutRedundantLegacyIndexes() throws Exception {
		try (Connection connection = openConnection()) {
			createBaseline(connection);

			Map<String, String> indexes = readExplicitIndexes(connection);
			assertTrue(indexes.get("idx_booking_account_root_amount_date")
					.contains("(account_id, amountMinor, dateBooking)"));
			assertTrue(indexes.get("idx_booking_account")
					.contains("(account_id, parentBooking_id, id DESC)"));
			assertTrue(indexes.get("idx_booking_cross_booking")
					.contains("WHERE crossBooking_id IS NOT NULL"));
			assertTrue(indexes.get("idx_rulebooking_bankaccount_account")
					.contains("(account_id, ruleBooking_id)"));
			assertFalse(indexes.containsKey("idx_booking_account_root_effective_date"));
			assertFalse(indexes.containsKey("idx_booking_parent"));
			assertFalse(indexes.containsKey("idx_bankmessage_bankaccess"));
			assertFalse(indexes.containsKey("uk_bankaccount_businesscase"));
			assertFalse(indexes.containsKey("idx_moneytransferforeign_moneytransfer_id"));
		}
	}

	@Test
	void hotQueries_shouldUsePurposeBuiltIndexes() throws Exception {
		try (Connection connection = openConnection()) {
			createBaseline(connection);

			String categoryPlan = assertPlanUses(connection, "SQL_FIND_CATEGORY",
					"idx_category_root_name", "Ärztliches", null);
			assertTrue(categoryPlan.contains("SEARCH cg USING INDEX idx_category_root_name (<expr>=?)"), categoryPlan);
			categoryPlan = assertPlanUses(connection, "SQL_FIND_CATEGORY", "idx_category_parent_name", "Ärztliches", 1);
			assertTrue(categoryPlan.contains("SEARCH cg USING INDEX idx_category_parent_name (parent_id=? AND <expr>=?)"),
					categoryPlan);
			assertPlanUses(connection, "SQL_SELECT_ALL_BOOKINGS_FULL_BY_ACCOUNT", "idx_booking_account", 1);
			assertPlanUses(connection, "SQL_FIND_CROSS_BOOKINGS_FULL", "idx_booking_account_root_amount_date",
					"DE00123456780000000000", "123456", "12.34", "2026-09-16", 1, 2, 3, 4);
			assertPlanUses(connection, "SQL_DELETE_BANKACCOUNT_BY_PRIMARY_ID", "idx_booking_account", 1);
			assertPlanUses(connection, "SQL_DELETE_BOOKING", "idx_booking_cross_booking", 1);
			assertPlanUses(connection, "SQL_SELECT_ALL_MONEYTRANSFERS_WITH_RECIPIENTS_BY_ACCOUNT_AND_STATE",
					"idx_moneytransfer_account_status", 1, 0);
			assertPlanUses(connection, "SQL_SELECT_ALL_MONEYTRANSFER_PROTOCOLS_BY_MONEYTRANSFER",
					"idx_moneytransferprotocol_transfer", 1);
			assertPlanUses(connection, "SQL_SELECT_PREFERRED_RECIPIENT_BY_IBAN", "idx_recipient_iban_lookup",
					"DE00123456780000000000", "DE00123456780000000000");
			assertPlanUses(connection, "SQL_SELECT_PREFERRED_RECIPIENT_BY_IBAN", "idx_booking_recipient_usage",
					"DE00123456780000000000", "DE00123456780000000000");
			assertPlanUses(connection, "SQL_SELECT_PREFERRED_RECIPIENT_BY_IBAN", "idx_moneytransfer_recipient_usage",
					"DE00123456780000000000", "DE00123456780000000000");
			String importPlan = assertPlanUses(connection, "SQL_SELECT_IMPORTED_STOCK_BATCH",
					"idx_stockimportbatch_completed_hash", 3, "SHA-256", "aBc123");
			assertTrue(importPlan.contains("(source_id=? AND hashAlgorithm=? AND contentHash=?)"),
					() -> "Missing full import hash lookup:\n" + importPlan);
			String cashLegPlan = assertPlanUses(connection, "SQL_SELECT_STOCK_CASH_LEGS_BY_ACCOUNT_AND_DATE_RANGE",
					"idx_stocktransactioncashleg_account", 1, "2026-09-14", "2026-09-16");
			assertTrue(cashLegPlan.contains("(account_id=? AND valueAt>? AND valueAt<?)"),
					() -> "Missing indexed cash-leg date range:\n" + cashLegPlan);
		}
	}

	@Test
	void accountStatementsShouldUseAccountIndexWithoutTemporarySort() throws Exception {
		try (Connection connection = openConnection()) {
			createBaseline(connection);

			String plan = assertPlanUses(connection, "SQL_SELECT_ALL_BANKACCOUNT_STATEMENTS_BY_ACCOUNT",
					"idx_bankaccountstatement_account", 1);
			assertTrue(plan.contains("(account_id=?)"), () -> "Missing account lookup:\n" + plan);
			assertFalse(plan.contains("USE TEMP B-TREE"), () -> "Unexpected account statement sort:\n" + plan);
		}
	}

	private static Connection openConnection() throws SQLException {
		SQLiteConfig config = new SQLiteConfig();
		config.enforceForeignKeys(true);
		return DriverManager.getConnection("jdbc:sqlite::memory:", config.toProperties());
	}

	private static void createBaseline(Connection connection) throws SQLException {
		DbConnectionHandler.registerSqlFunctions(connection);
		try (Statement statement = connection.createStatement()) {
			for (String sql : SqlTemplateRepository.getMainBaselineStatements()) {
				statement.addBatch(sql);
			}
			statement.executeBatch();
		}
	}

	private static Map<String, String> readExplicitIndexes(Connection connection) throws IOException, SQLException {
		Map<String, String> indexes = new LinkedHashMap<>();
		try (Statement statement = connection.createStatement();
				ResultSet resultSet = statement.executeQuery(readResource(SELECT_EXPLICIT_INDEXES_RESOURCE))) {
			while (resultSet.next()) {
				indexes.put(resultSet.getString("name"), normalizeSql(resultSet.getString("sql")));
			}
		}
		return indexes;
	}

	private static String assertPlanUses(Connection connection, String sqlKey, String indexName, Object... parameters) throws SQLException {
		String sql = EXPLAIN_QUERY_PLAN + SqlTemplateRepository.getDml(sqlKey);
		StringBuilder plan = new StringBuilder();
		try (PreparedStatement statement = connection.prepareStatement(sql)) {
			for (int i = 0; i < parameters.length; i++) {
				statement.setObject(i + 1, parameters[i]);
			}
			try (ResultSet resultSet = statement.executeQuery()) {
				while (resultSet.next()) {
					plan.append(resultSet.getString("detail")).append(System.lineSeparator());
				}
			}
		}
		assertTrue(plan.toString().contains(indexName), () -> sqlKey + " did not use " + indexName + ":\n" + plan);
		return plan.toString();
	}

	private static String readResource(String resource) throws IOException {
		try (BufferedReader reader = openResource(resource)) {
			StringBuilder result = new StringBuilder();
			String line;
			while ((line = reader.readLine()) != null) {
				result.append(line).append(System.lineSeparator());
			}
			return result.toString();
		}
	}

	private static BufferedReader openResource(String resource) {
		InputStream input = DbSchemaPerformanceTest.class.getClassLoader().getResourceAsStream(resource);
		if (input == null) {
			throw new IllegalStateException("Missing test SQL resource: " + resource);
		}
		return new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
	}

	private static String normalizeSql(String sql) {
		return sql.replaceAll("\\s+", " ").trim();
	}
}
