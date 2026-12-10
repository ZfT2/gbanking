package de.zft2.gbanking.gui.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import de.zft2.gbanking.db.DBController;
import de.zft2.gbanking.db.DBControllerTestUtil;
import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.gui.JavaFxTestSupport;
import de.zft2.gbanking.service.settings.SettingsStore;
import javafx.beans.property.SimpleStringProperty;

class BookingPurposeDisplayTest {

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();

	@BeforeEach
	void loadSetting() {
		JavaFxTestSupport.runFx(() -> BookingPurposeDisplay.reload());
	}

	@AfterEach
	void restoreDefault() {
		JavaFxTestSupport.runFx(() -> {
			var setting = SettingsStore.current().find(BookingPurposeDisplay.LINE_BREAKS).orElseThrow();
			setting.setValue("true");
			database.controller().insertOrUpdate(setting);
			BookingPurposeDisplay.reload();
		});
	}

	@ParameterizedTest
	@MethodSource("purposes")
	void shouldOnlyReplaceRunsOfOrdinarySpaces(String source, String expected) {
		assertEquals(expected, BookingPurposeDisplay.format(source));
	}

	static Stream<String[]> purposes() {
		return Stream.of(new String[] { null, null }, new String[] { "", "" },
				new String[] { "one two", "one two" }, new String[] { "one  two", "one\ntwo" },
				new String[] { "one    two   three", "one\ntwo\nthree" },
				new String[] { "  one  ", "\none\n" }, new String[] { "one\ntwo\r\nthree", "one\ntwo\r\nthree" },
				new String[] { "one\t\t two\u00a0\u00a0three", "one\t\t two\u00a0\u00a0three" });
	}

	@Test
	void savedSettingShouldUpdateExistingBindingsAndKeepRawValues() {
		JavaFxTestSupport.runFx(() -> {
			var raw = new SimpleStringProperty("one  two");
			var display = BookingPurposeDisplay.text(raw);
			assertEquals("one\ntwo", display.get());
			var setting = SettingsStore.current().find(BookingPurposeDisplay.LINE_BREAKS).orElseThrow();
			setting.setValue("false");
			database.controller().insertOrUpdate(setting);
			BookingPurposeDisplay.reload();
			assertEquals("one  two", display.get());
			BookingPurposeDisplay.ensureSettingsExist();
			assertEquals("false", SettingsStore.current().find(BookingPurposeDisplay.LINE_BREAKS).orElseThrow().getValue());
			raw.set("other   purpose");
			assertEquals(raw.get(), display.get());
			setting.setValue("true");
			database.controller().insertOrUpdate(setting);
			BookingPurposeDisplay.reload();
			assertEquals("other\npurpose", display.get());
			assertEquals("other   purpose", raw.get());
		});
	}

	@Test
	void reloadShouldUseTheActiveTenant(@TempDir Path otherTenant) {
		JavaFxTestSupport.runFx(() -> {
			var setting = SettingsStore.current().find(BookingPurposeDisplay.LINE_BREAKS).orElseThrow();
			setting.setValue("false");
			database.controller().insertOrUpdate(setting);
			BookingPurposeDisplay.reload();
			DBControllerTestUtil.closeAndNullifyConnection();
			try {
				DBController.getInstance(otherTenant.toString());
				BookingPurposeDisplay.reload();
				assertEquals("one\ntwo", BookingPurposeDisplay.format("one  two"));
			} finally {
				DBControllerTestUtil.closeAndNullifyConnection();
				database.controller();
				BookingPurposeDisplay.reload();
			}
			assertEquals("one  two", BookingPurposeDisplay.format("one  two"));
		});
	}
}
