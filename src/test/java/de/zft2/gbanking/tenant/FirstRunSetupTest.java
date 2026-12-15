package de.zft2.gbanking.tenant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FirstRunSetupTest {

	@TempDir
	Path root;

	@Test
	void shouldCopyLegacyDataAndConfigurationWithoutDeletingSource() throws IOException {
		Path installation = Files.createDirectory(root.resolve("old"));
		Path data = Files.createDirectories(installation.resolve("data"));
		Path properties = Files.createDirectory(installation.resolve("properties"));
		Files.writeString(data.resolve("tenants.properties"), "tenant.ids=one\n");
		Files.writeString(properties.resolve("env.properties"),
				"dataDirectory=./data\nimportPropertiesDirectory=./properties/import\ndefaultDirExport=exports\n");
		Path patterns = Files.createDirectory(properties.resolve("import"));
		Files.writeString(patterns.resolve("custom.properties"), "value=custom\n");
		Path target = root.resolve("new");
		FirstRunSetup setup = new FirstRunSetup(target);

		setup.migrate(installation);

		assertTrue(setup.isComplete());
		assertEquals("tenant.ids=one\n", Files.readString(data.resolve("tenants.properties")));
		assertEquals("tenant.ids=one\n", Files.readString(target.resolve("data").resolve("tenants.properties")));
		assertEquals("value=custom\n", Files.readString(target.resolve("properties/import/custom.properties")));
		Properties options = readProperties(target.resolve("properties/env.properties"));
		assertEquals("./data", options.getProperty("dataDirectory"));
		assertEquals("./properties/import", options.getProperty("importPropertiesDirectory"));
		assertEquals(installation.resolve("exports").toString(), options.getProperty("defaultDirExport"));
	}

	@Test
	void shouldKeepConfiguredExternalDataDirectory() throws IOException {
		Path installation = Files.createDirectory(root.resolve("old"));
		Path properties = Files.createDirectory(installation.resolve("properties"));
		Path external = Files.createDirectory(root.resolve("external"));
		Files.writeString(external.resolve("tenants.properties"), "tenant.ids=one\n");
		Files.writeString(properties.resolve("env.properties"), "dataDirectory=../external\n");
		Path target = root.resolve("new");

		new FirstRunSetup(target).migrate(installation);

		assertEquals(external.toString(), readProperties(target.resolve("properties/env.properties")).getProperty("dataDirectory"));
		assertTrue(Files.exists(external.resolve("tenants.properties")));
		assertFalse(Files.exists(target.resolve("data")));
	}

	@Test
	void shouldCopyConfigurationWhenSelectingTheOriginalDataDirectory() throws IOException {
		Path installation = Files.createDirectory(root.resolve("old"));
		Files.createDirectory(installation.resolve("bin"));
		Path data = Files.createDirectory(installation.resolve("data"));
		Path properties = Files.createDirectory(installation.resolve("properties"));
		Files.writeString(data.resolve("tenants.properties"), "tenant.ids=one\n");
		Files.writeString(properties.resolve("env.properties"), "language=de\n");
		Path target = root.resolve("new");
		new FirstRunSetup(target).migrate(data);
		assertEquals("de", readProperties(target.resolve("properties/env.properties")).getProperty("language"));
		assertEquals("tenant.ids=one\n", Files.readString(target.resolve("data/tenants.properties")));
		assertTrue(Files.exists(data.resolve("tenants.properties")));
	}

	@Test
	void shouldNotOverwriteExistingUserDataOrCopyAnOccupiedSource() throws IOException {
		Path installation = Files.createDirectory(root.resolve("old"));
		Files.createDirectory(installation.resolve("bin"));
		Path source = Files.createDirectory(installation.resolve("data"));
		Files.writeString(source.resolve("tenants.properties"), "tenant.ids=one\n");
		Path target = Files.createDirectory(root.resolve("new"));
		Path existing = Files.createDirectory(target.resolve("data"));
		Files.writeString(existing.resolve("important.txt"), "keep");
		FirstRunSetup setup = new FirstRunSetup(target);
		assertThrows(IOException.class, () -> setup.migrate(source));
		assertEquals("keep", Files.readString(existing.resolve("important.txt")));
		assertFalse(setup.isComplete());

		Path otherTarget = root.resolve("other");
		try (TenantLock ignored = TenantLock.tryAcquire(source).orElseThrow()) {
			IOException failure = assertThrows(IOException.class, () -> new FirstRunSetup(otherTarget).migrate(source));
			assertTrue(failure.getMessage().contains("already in use"));
		}
		assertTrue(Files.exists(source.resolve("tenants.properties")));
		assertFalse(new FirstRunSetup(otherTarget).isComplete());
	}

	@Test
	void shouldNotCopyPendingOrUnverifiableLegacyData() throws IOException {
		Path installation = Files.createDirectory(root.resolve("old"));
		Files.createDirectory(installation.resolve("bin"));
		Path data = Files.createDirectory(installation.resolve("data"));
		Path properties = Files.createDirectory(installation.resolve("properties"));
		Files.writeString(data.resolve("tenants.properties"), "tenant.ids=one\n");
		Files.writeString(properties.resolve("env.properties"), "pendingDataDirectory=elsewhere\n");
		FirstRunSetup setup = new FirstRunSetup(root.resolve("new"));
		IOException failure = assertThrows(IOException.class, () -> setup.migrate(installation));
		assertTrue(failure.getMessage().contains("pending data directory migration"));
		assertThrows(IOException.class, () -> setup.migrate(data));
		Path unrelated = Files.createDirectory(root.resolve("unrelated"));
		Files.writeString(unrelated.resolve("tenants.properties"), "tenant.ids=other\n");
		assertThrows(IOException.class, () -> setup.migrate(unrelated));
		assertTrue(Files.exists(data.resolve("tenants.properties")));
		assertFalse(setup.isComplete());
	}

	@Test
	void shouldNotReuseExternalDataWithUnresolvedLocalWork() throws IOException {
		Path installation = Files.createDirectory(root.resolve("old"));
		Path properties = Files.createDirectory(installation.resolve("properties"));
		Path external = Files.createDirectory(root.resolve("external"));
		Files.createDirectories(external.resolve("tenant").resolve("one"));
		Files.writeString(external.resolve("tenants.properties"), "tenant.ids=one\n");
		Files.writeString(properties.resolve("env.properties"), "dataDirectory=" + external.toString().replace("\\", "\\\\") + "\n");
		Path work = Files.createDirectories(installation.resolve("work").resolve("tenant").resolve("one").resolve("db"));
		Files.writeString(work.resolve("gbanking.db"), "unresolved");
		FirstRunSetup setup = new FirstRunSetup(root.resolve("new"));
		IOException failure = assertThrows(IOException.class, () -> setup.migrate(installation));
		assertTrue(failure.getMessage().contains("Unresolved database files"));
		assertTrue(Files.exists(work.resolve("gbanking.db")));
		assertFalse(setup.isComplete());
	}

	@Test
	void shouldNotSelectStaleDefaultDataWhenExternalDataIsConfigured() throws IOException {
		Path installation = Files.createDirectory(root.resolve("old"));
		Files.createDirectory(installation.resolve("bin"));
		Path data = Files.createDirectory(installation.resolve("data"));
		Path properties = Files.createDirectory(installation.resolve("properties"));
		Files.writeString(data.resolve("tenants.properties"), "tenant.ids=old\n");
		Files.writeString(properties.resolve("env.properties"), "dataDirectory=../external\n");
		FirstRunSetup setup = new FirstRunSetup(root.resolve("new"));
		assertThrows(IOException.class, () -> setup.migrate(data));
		assertFalse(setup.isComplete());
	}

	private Properties readProperties(Path path) throws IOException {
		Properties properties = new Properties();
		try (var reader = Files.newBufferedReader(path)) {
			properties.load(reader);
		}
		return properties;
	}
}
