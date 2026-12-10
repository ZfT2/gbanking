package de.zft2.gbanking.db;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteOpenMode;

import de.zft2.gbanking.db.repository.SqlTemplateRepository;

public final class DatabaseSchema {

	private static final Set<String> CORE_TABLES = Set.of("bankaccess", "bankaccount", "booking", "recipient", "category");
	private static final String SCHEMA_OBJECTS = "SELECT type, name FROM main.sqlite_schema WHERE name NOT GLOB 'sqlite_*'";

	private DatabaseSchema() {
	}

	public static boolean isEmptyRemnant(Path databaseFile) {
		if (!Files.isRegularFile(databaseFile, LinkOption.NOFOLLOW_LINKS)) {
			throw new DatabaseIntegrityException("Database is not a regular file: " + databaseFile);
		}
		SQLiteConfig config = new SQLiteConfig();
		config.setReadOnly(true);
		config.setOpenMode(SQLiteOpenMode.OPEN_URI);
		// Read-only WAL opens can create sidecars; immutable must never hide an existing WAL.
		String location = databaseFile.toAbsolutePath().toUri().toASCIIString()
				+ (SqliteSidecarFiles.anyExist(databaseFile) ? "" : "?immutable=1");
		try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + location, config.toProperties())) {
			if (hasCoreTables(connection)) {
				return false;
			}
			if (hasOnlySettingObjects(connection) && hasOnlyMigrationSettings(connection)) {
				try (var statement = connection.createStatement(); var rows = statement.executeQuery("PRAGMA main.integrity_check")) {
					if (!rows.next() || !"ok".equals(rows.getString(1))) {
						throw new DatabaseIntegrityException("Invalid SQLite database; refusing automatic recovery: " + databaseFile);
					}
				}
				return true;
			}
			throw new DatabaseIntegrityException("Incomplete database schema; refusing to replace possible user data: " + databaseFile);
		} catch (SQLException exception) {
			throw new DatabaseIntegrityException("Could not inspect database schema: " + databaseFile, exception);
		}
	}

	static void requireApplicationSchema(Connection connection) throws SQLException {
		if (!hasCoreTables(connection)) {
			throw new DatabaseIntegrityException("Incomplete GBanking database schema; refusing to initialize or back up this file");
		}
	}

	private static boolean hasCoreTables(Connection connection) throws SQLException {
		Set<String> tables = new HashSet<>();
		try (var statement = connection.createStatement(); var rows = statement.executeQuery(SCHEMA_OBJECTS)) {
			while (rows.next()) {
				if ("table".equals(rows.getString("type"))) {
					tables.add(rows.getString("name").toLowerCase(Locale.ROOT));
				}
			}
		}
		return tables.containsAll(CORE_TABLES);
	}

	private static boolean hasOnlySettingObjects(Connection connection) throws SQLException {
		try (var statement = connection.createStatement(); var rows = statement.executeQuery(SCHEMA_OBJECTS)) {
			while (rows.next()) {
				if (!"table".equals(rows.getString("type")) || !"setting".equals(rows.getString("name"))) {
					return false;
				}
			}
		}
		return true;
	}

	private static boolean hasOnlyMigrationSettings(Connection connection) throws SQLException {
		try (var statement = connection.createStatement();
				var tables = statement.executeQuery("SELECT 1 FROM main.sqlite_schema WHERE type = 'table' AND name = 'setting'")) {
			if (!tables.next()) {
				return true;
			}
		}
		Set<String> attributes = new HashSet<>(Set.of("db.schema.version", "app.version.lastStarted"));
		for (var script : SqlTemplateRepository.getVersionScripts()) {
			attributes.add(script.getSettingKey());
		}
		try (var statement = connection.createStatement();
				var rows = statement.executeQuery("SELECT attribute, editable, visible, dataType FROM main.setting")) {
			while (rows.next()) {
				if (!attributes.contains(rows.getString("attribute")) || !"0".equals(rows.getString("editable"))
						|| !"0".equals(rows.getString("visible")) || rows.getInt("dataType") != 8) {
					return false;
				}
			}
		}
		return true;
	}
}
