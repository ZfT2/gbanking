package de.zft2.gbanking.gui.panel.setting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import de.zft2.gbanking.db.DBController;
import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.db.dao.stock.StockDataSource;
import de.zft2.gbanking.db.dao.stock.StockQuoteFeed;
import de.zft2.gbanking.gui.JavaFxTestSupport;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.service.stock.quote.GenericQuoteFeed;
import de.zft2.gbanking.service.stock.quote.QuoteProviderSettings;
import javafx.scene.control.TextField;
import javafx.css.PseudoClass;
import javafx.stage.Stage;

class SettingsDialogQuoteFeedsTest {

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();

	@Test
	void shouldLoadAndSaveFeedsWithoutAJsonSetting() {
		DBController db = database.controller();
		GenericQuoteFeed feed = GenericQuoteFeed.create("Draft feed");
		QuoteProviderSettings.saveGenericFeeds(List.of(feed));
		int sourceId = db.getAll(StockQuoteFeed.class).get(0).getSourceId();

		JavaFxTestSupport.callFx(() -> {
			SettingsDialog dialog = new SettingsDialog(null);
			Stage window = dialog.createWindow();
			try {
				TextField name = field(dialog, "genericFeedNameField");
				TextField url = field(dialog, "genericFeedUrlField");
				assertEquals(feed.name(), name.getText());
				name.setText("Renamed feed");
				url.setText("https://example.test/{symbol}");
				Method save = SettingsDialog.class.getDeclaredMethod("saveProgramSettings");
				save.setAccessible(true);
				assertEquals(true, save.invoke(dialog));
			} finally {
				window.close();
			}

			return null;
		});

		GenericQuoteFeed saved = QuoteProviderSettings.getConfiguration().genericFeeds().get(0);
		assertEquals(feed.id(), saved.id());
		assertEquals("Renamed feed", saved.name());
		assertEquals("https://example.test/{symbol}", saved.urlTemplate());
		assertEquals("Renamed feed", db.getById(StockDataSource.class, sourceId).getSourceName());
	}

	@Test
	void shouldValidateUnselectedFeedsAndNeverFilterDelimiterInput() {
		GenericQuoteFeed good = GenericQuoteFeed.create("Good");
		GenericQuoteFeed invalid = new GenericQuoteFeed(java.util.UUID.randomUUID().toString(), "Invalid",
				"https://example.test/{unsupported}", good.format(), "", "", "", "", "date", "close", "", ',');
		QuoteProviderSettings.saveGenericFeeds(List.of(good, invalid));
		JavaFxTestSupport.callFx(() -> {
			SettingsDialog dialog = new SettingsDialog(null);
			Stage window = dialog.createWindow();
			try (var alerts = mockStatic(DialogWindowSupport.class)) {
				TextField delimiter = field(dialog, "genericFeedCsvDelimiterField");
				delimiter.setText("too long");
				assertEquals("too long", delimiter.getText());
				Method save = SettingsDialog.class.getDeclaredMethod("saveProgramSettings");
				save.setAccessible(true);
				assertFalse(Boolean.TRUE.equals(save.invoke(dialog)));
				assertEquals("Invalid", field(dialog, "genericFeedNameField").getText());
				assertTrue(field(dialog, "genericFeedUrlField").getPseudoClassStates()
						.contains(PseudoClass.getPseudoClass("invalid-input")));
			} finally {
				window.close();
			}
			return null;
		});
	}

	@Test
	void feedRulesShouldMatchTheSupportedConsumerSyntaxAndDefaults() {
		assertTrue(SettingsDialog.validFeedUrl(""));
		assertTrue(SettingsDialog.validFeedUrl("https://example.test/{symbol}?key={secret}&mic={mic}"));
		assertFalse(SettingsDialog.validFeedUrl("http://example.test/{symbol}"));
		assertFalse(SettingsDialog.validFeedUrl("https://example.test/{ticker}"));
		assertTrue(SettingsDialog.validFeedHeader("Authorization", "Bearer {secret}"));
		assertTrue(SettingsDialog.validFeedHeader("", ""));
		assertFalse(SettingsDialog.validFeedHeader("Invalid Header", "value"));
		assertFalse(SettingsDialog.validFeedHeader("Authorization", "value\r\nInjected: true"));
		assertTrue(SettingsDialog.validFeedDateFormat("UNIX_MILLISECONDS"));
		assertTrue(SettingsDialog.validFeedDateFormat(""));
		assertTrue(SettingsDialog.validFeedDateFormat("uuuu-MM-dd'T'HH:mm:ssXXX"));
		assertFalse(SettingsDialog.validFeedDateFormat("HH:mm"));
		assertFalse(SettingsDialog.validFeedDateFormat("yyyy-MM-dd"));
		assertFalse(SettingsDialog.validFeedDateFormat("uuuu-MM-dd'"));
		assertTrue(SettingsDialog.validExtractionPath("quotes.0.close"));
		assertFalse(SettingsDialog.validExtractionPath("$.quotes[0].close"));
		assertTrue(SettingsDialog.validDelimiter(""));
		assertTrue(SettingsDialog.validDelimiter(";"));
		assertFalse(SettingsDialog.validDelimiter("too long"));
		assertFalse(SettingsDialog.validDelimiter("\n"));
		assertFalse(SettingsDialog.validDelimiter("\""));
	}

	private static TextField field(SettingsDialog dialog, String name) throws ReflectiveOperationException {
		Field field = SettingsDialog.class.getDeclaredField(name);
		field.setAccessible(true);
		return TextField.class.cast(field.get(dialog));
	}
}
