package de.zft2.gbanking.hbci;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import javax.smartcardio.CardException;
import javax.smartcardio.CardTerminal;
import javax.smartcardio.CardTerminals;
import javax.smartcardio.TerminalFactory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.kapott.hbci.smartcardio.ChipTanCardService;
import org.kapott.hbci.smartcardio.SmartCardService;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import de.zft2.gbanking.db.DBController;
import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.db.dao.Setting;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ChipTanUsbSupportTest {

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();

	private final DBController dbController = database.controller();

	@ParameterizedTest
	@CsvSource({ "false,,true,false,false", "true,,true,true,false", "true,Reader 01,true,true,false",
			"true,Other reader,true,false,false", "true,,false,false,false", "true,,true,false,true" })
	void availabilityShouldRequireEnabledMatchingReaderAndReportDetectionErrors(boolean enabled, String readerName,
			boolean connected, boolean expectedAvailable, boolean detectionError) throws CardException {
		ChipTanUsbSupport.ensureSettingsExist();
		for (Setting setting : dbController.getAll(Setting.class)) {
			if (setting.getAttribute().equals(ChipTanUsbSupport.SETTING_ENABLED)) {
				setting.setValue(Boolean.toString(enabled));
			} else if (setting.getAttribute().equals(ChipTanUsbSupport.SETTING_READER_NAME)) {
				setting.setValue(readerName != null ? readerName : "");
			} else {
				continue;
			}
			dbController.insertOrUpdate(setting);
		}
		TerminalFactory factory = mock(TerminalFactory.class);
		CardTerminals terminals = mock(CardTerminals.class);
		CardTerminal reader = mock(CardTerminal.class);
		when(factory.terminals()).thenReturn(terminals);
		when(reader.getName()).thenReturn("Reader 01");
		when(terminals.list()).thenReturn(connected ? List.of(reader) : List.of());
		if (detectionError) {
			when(terminals.list()).thenThrow(new CardException("PC/SC unavailable"));
		}
		try (MockedStatic<TerminalFactory> factories = Mockito.mockStatic(TerminalFactory.class)) {
			factories.when(() -> TerminalFactory.getDefault()).thenReturn(factory);
			if (detectionError) {
				assertThrows(IllegalStateException.class, () -> ChipTanUsbSupport.isConfiguredReaderAvailable());
			} else {
				assertEquals(expectedAvailable, ChipTanUsbSupport.isConfiguredReaderAvailable());
			}
			if (!enabled) {
				Mockito.verifyNoInteractions(factory);
			}
		}
	}

	@Test
	void shouldCreateChipTanSettingsOnlyOnce() {
		ChipTanUsbSupport.ensureSettingsExist();
		ChipTanUsbSupport.ensureSettingsExist();

		long enabledCount = dbController.getAll(Setting.class).stream()
				.filter(setting -> ChipTanUsbSupport.SETTING_ENABLED.equals(setting.getAttribute()))
				.count();
		long readerCount = dbController.getAll(Setting.class).stream()
				.filter(setting -> ChipTanUsbSupport.SETTING_READER_NAME.equals(setting.getAttribute()))
				.count();

		assertEquals(1, enabledCount);
		assertEquals(1, readerCount);
	}

	@Test
	void shouldReadConfiguredSettings() {
		ChipTanUsbSupport.ensureSettingsExist();
		Setting enabled = dbController.getAll(Setting.class).stream()
				.filter(setting -> ChipTanUsbSupport.SETTING_ENABLED.equals(setting.getAttribute()))
				.findFirst()
				.orElseThrow();
		Setting readerName = dbController.getAll(Setting.class).stream()
				.filter(setting -> ChipTanUsbSupport.SETTING_READER_NAME.equals(setting.getAttribute()))
				.findFirst()
				.orElseThrow();

		enabled.setValue("true");
		readerName.setValue("Reader 01");
		dbController.insertOrUpdate(enabled);
		dbController.insertOrUpdate(readerName);

		assertTrue(ChipTanUsbSupport.isEnabled());
		assertEquals("Reader 01", ChipTanUsbSupport.getConfiguredReaderName());
	}

	@Test
	void shouldPersistReaderActivationWithoutChangingReaderName() {
		ChipTanUsbSupport.ensureSettingsExist();
		Setting reader = dbController.getAll(Setting.class).stream()
				.filter(setting -> ChipTanUsbSupport.SETTING_READER_NAME.equals(setting.getAttribute()))
				.findFirst().orElseThrow();
		reader.setValue("Reader 01");
		dbController.insertOrUpdate(reader);

		assertFalse(ChipTanUsbSupport.isEnabled());
		ChipTanUsbSupport.enable();

		assertTrue(ChipTanUsbSupport.isEnabled());
		assertEquals("Reader 01", ChipTanUsbSupport.getConfiguredReaderName());
	}

	@Test
	void shouldRecognizeValidChipTanPayloads() {
		assertTrue(ChipTanUsbSupport.isChipTanPayload("0FA1BC"));
		assertTrue(ChipTanUsbSupport.isChipTanPayload(" 0fa1bc "));
		assertFalse(ChipTanUsbSupport.isChipTanPayload("12345"));
		assertFalse(ChipTanUsbSupport.isChipTanPayload("GG"));
		assertFalse(ChipTanUsbSupport.isChipTanPayload(null));
	}

	@Test
	void shouldDelegateTanRequestToSmartCardServiceUsingConfiguredReader() {
		ChipTanUsbSupport.ensureSettingsExist();
		Setting readerName = dbController.getAll(Setting.class).stream()
				.filter(setting -> ChipTanUsbSupport.SETTING_READER_NAME.equals(setting.getAttribute()))
				.findFirst()
				.orElseThrow();
		readerName.setValue("Reader 01");
		dbController.insertOrUpdate(readerName);

		ChipTanCardService cardService = mock(ChipTanCardService.class);
		when(cardService.getTan("0FA1BC")).thenReturn("123456");

		try (MockedStatic<SmartCardService> mockedStatic = Mockito.mockStatic(SmartCardService.class)) {
			mockedStatic.when(() -> SmartCardService.createInstance(ChipTanCardService.class, "Reader 01")).thenReturn(cardService);

			assertEquals("123456", ChipTanUsbSupport.requestTan("0FA1BC"));
		}
	}

	@Test
	void shouldUseFirstAvailableReaderWhenNoReaderNameConfigured() {
		ChipTanUsbSupport.ensureSettingsExist();

		ChipTanCardService cardService = mock(ChipTanCardService.class);
		when(cardService.getTan("0FA1BC")).thenReturn("654321");

		try (MockedStatic<SmartCardService> mockedStatic = Mockito.mockStatic(SmartCardService.class)) {
			mockedStatic.when(() -> SmartCardService.createInstance(eq(ChipTanCardService.class), isNull())).thenReturn(cardService);

			assertEquals("654321", ChipTanUsbSupport.requestTan("0FA1BC"));
		}
	}

	@Test
	void shouldExposeReaderSettingMetadata() {
		ChipTanUsbSupport.ensureSettingsExist();

		Setting enabled = dbController.getAll(Setting.class).stream()
				.filter(setting -> ChipTanUsbSupport.SETTING_ENABLED.equals(setting.getAttribute()))
				.findFirst()
				.orElseThrow();
		Setting readerName = dbController.getAll(Setting.class).stream()
				.filter(setting -> ChipTanUsbSupport.SETTING_READER_NAME.equals(setting.getAttribute()))
				.findFirst()
				.orElseThrow();

		assertNotNull(enabled.getComment());
		assertNotNull(readerName.getComment());
		assertTrue(enabled.isVisible());
		assertTrue(readerName.isVisible());
	}
}
