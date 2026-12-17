package org.kapott.hbci.passport;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Properties;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.kapott.hbci.callback.HBCICallback;
import org.kapott.hbci.dialog.DialogContext;
import org.kapott.hbci.dialog.HBCIDialogSync;
import org.kapott.hbci.dialog.HBCIDialogSync.Mode;
import org.kapott.hbci.exceptions.HBCI_Exception;
import org.kapott.hbci.manager.Feature;
import org.kapott.hbci.manager.HBCIKernelImpl;
import org.kapott.hbci.manager.HBCIUser;
import org.kapott.hbci.manager.HBCIUtils;
import org.kapott.hbci.status.HBCIMsgStatus;

import de.zft2.gbanking.db.DBController;
import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.db.dao.BankAccess;
import de.zft2.gbanking.db.dao.enu.TanProcedure;
import de.zft2.gbanking.testdata.TestDataFactory;
import de.zft2.gbanking.hbci.ChipTanUsbSupport;
import de.zft2.gbanking.hbci.TanFallbackSettings;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class HBCIPassportPinTanDBTest {

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();

	private final DBController dbController = database.controller();
	private HBCICallback callback;

	@BeforeEach
	void initHbci() {
		callback = mock(HBCICallback.class);
		HBCIUtils.init(new Properties(), callback);
		// init keeps an existing thread group's callback, so replace that group explicitly.
		HBCIUtils.doneThread();
		HBCIUtils.initThread(new Properties(), callback);
	}

	@AfterEach
	void closeHbci() {
		HBCIUtils.doneThread();
	}

	@ParameterizedTest
	@CsvSource({ "true,APP_SECUREGO,912", "false,APP_SECUREGO,944", "false,APP_SECUREGO_PLUS,946",
			"false,CHIP_TAN_OPTICAL,946", "false,,946" })
	void fallbackShouldRespectAvailabilityAndAuthorizationWithoutReplacingPrimary(boolean readerAvailable,
			TanProcedure alternative, String expectedCode) {
		BankAccess access = readerAccess();
		access.getFints().setFallbackTanProcedure(alternative);
		access = dbController.insertOrUpdate(access);
		dbController.insertOrUpdatePD(access);
		TanFallbackSettings.save(access);
		try (MockedStatic<ChipTanUsbSupport> readers = Mockito.mockStatic(ChipTanUsbSupport.class)) {
			readers.when(() -> ChipTanUsbSupport.isConfiguredReaderAvailable()).thenReturn(readerAvailable);
			doAnswer(invocation -> {
				StringBuffer options = invocation.getArgument(4, StringBuffer.class);
				assertEquals("944:SecureGo|946:SecureGo plus", options.toString());
				options.replace(0, options.length(), "946");
				return null;
			}).when(callback).callback(any(), eq(HBCICallback.NEED_PT_SECMECH), any(), eq(HBCICallback.TYPE_TEXT), any());
			HBCIPassportPinTanDB passport = new HBCIPassportPinTanDB(access);
			try {
				assertEquals(expectedCode, passport.getCurrentTANMethod(false));
				passport.saveChanges();
				assertSame(TanProcedure.CHIP_TAN_USB, access.getFints().getTanProcedure());
				BankAccess stored = dbController.getBankAccessById(access.getId());
				assertSame(TanProcedure.CHIP_TAN_USB, stored.getFints().getTanProcedure());
				TanFallbackSettings.load(stored);
				assertSame(alternative, stored.getFints().getFallbackTanProcedure());
				passport.setAllowedTwostepMechanisms(List.of("912", "946"));
				assertEquals(readerAvailable ? "912" : "946", passport.getCurrentTANMethod(true));
				readers.when(() -> ChipTanUsbSupport.isConfiguredReaderAvailable()).thenReturn(true);
				HBCIPassportPinTanDB nextComputer = new HBCIPassportPinTanDB(stored);
				try {
					assertEquals("912", nextComputer.getCurrentTANMethod(false));
				} finally {
					nextComputer.close();
				}
				readers.verify(() -> ChipTanUsbSupport.isConfiguredReaderAvailable(), times(2));
			} finally {
				passport.close();
			}
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	void fallbackShouldAlsoHandleReaderProcedureSelectedDuringInitialNegotiation(boolean readerAvailable) {
		BankAccess access = readerAccess();
		access.getFints().setTanProcedure(null);
		access.getFints().setFallbackTanProcedure(TanProcedure.APP_SECUREGO);
		doAnswer(invocation -> {
			StringBuffer selection = invocation.getArgument(4, StringBuffer.class);
			selection.replace(0, selection.length(), "912");
			return null;
		}).when(callback).callback(any(), eq(HBCICallback.NEED_PT_SECMECH), any(), eq(HBCICallback.TYPE_TEXT), any());
		try (MockedStatic<ChipTanUsbSupport> readers = Mockito.mockStatic(ChipTanUsbSupport.class)) {
			readers.when(() -> ChipTanUsbSupport.isConfiguredReaderAvailable()).thenReturn(readerAvailable);
			HBCIPassportPinTanDB passport = new HBCIPassportPinTanDB(access);
			try {
				assertEquals(readerAvailable ? "912" : "944", passport.getCurrentTANMethod(false));
				assertEquals(!readerAvailable, passport.isUsingReaderFallback());
				readers.when(() -> ChipTanUsbSupport.isConfiguredReaderAvailable()).thenReturn(!readerAvailable);
				assertEquals(readerAvailable ? "912" : "944", passport.getCurrentTANMethod(false));
				readers.verify(() -> ChipTanUsbSupport.isConfiguredReaderAvailable(), times(1));
			} finally {
				passport.close();
			}
		}
	}

	@Test
	void fallbackShouldBootstrapThenRejectMissingChoicesOrCancelledSelection() {
		BankAccess access = readerAccess();
		Properties bpd = access.getFints().getBpd();
		access.getFints().setBpd(new Properties());
		access.getFints().setAllowedTwostepMechanisms(List.of());
		try (MockedStatic<ChipTanUsbSupport> readers = Mockito.mockStatic(ChipTanUsbSupport.class)) {
			readers.when(() -> ChipTanUsbSupport.isConfiguredReaderAvailable()).thenReturn(false);
			HBCIPassportPinTanDB passport = new HBCIPassportPinTanDB(access);
			try {
				assertEquals("999", passport.getCurrentTANMethod(false));
				passport.setBPD(bpd);
				passport.setAllowedTwostepMechanisms(List.of("912"));
				assertThrows(HBCI_Exception.class, () -> passport.getCurrentTANMethod(true));
				passport.setAllowedTwostepMechanisms(List.of("912", "944", "946"));
				doAnswer(invocation -> {
					invocation.getArgument(4, StringBuffer.class).setLength(0);
					return null;
				}).when(callback).callback(any(), eq(HBCICallback.NEED_PT_SECMECH), any(), eq(HBCICallback.TYPE_TEXT), any());
				assertThrows(HBCI_Exception.class, () -> passport.getCurrentTANMethod(true));
				assertSame(TanProcedure.CHIP_TAN_USB, access.getFints().getTanProcedure());
				assertTrue(passport.isUsingReaderFallback());
			} finally {
				passport.close();
			}
		}
	}

	private BankAccess readerAccess() {
		BankAccess access = TestDataFactory.createSampleBankAccess("12345671");
		access.getFints().setTanProcedure(TanProcedure.CHIP_TAN_USB);
		access.getFints().setAllowedTwostepMechanisms(List.of("912", "944", "946"));
		Properties bpd = new Properties();
		String prefix = "Params_1.TAN2StepPar6.ParTAN2Step.TAN2StepParams_";
		String[] codes = { "912", "944", "946" };
		String[] names = { "chipTAN USB", "SecureGo", "SecureGo plus" };
		for (int i = 0; i < codes.length; i++) {
			bpd.setProperty(prefix + (i + 1) + ".secfunc", codes[i]);
			bpd.setProperty(prefix + (i + 1) + ".name", names[i]);
		}
		access.getFints().setBpd(bpd);
		return access;
	}

	@Test
	void read_shouldLoadPersistedSynchronizationData() {
		Properties bpd = new Properties();
		bpd.setProperty("BPA.version", "12");
		Properties upd = new Properties();
		upd.setProperty("UPA.version", "34");
		BankAccess bankAccess = TestDataFactory.createSampleBankAccess("12345678");
		bankAccess.getFints().setBpd(bpd);
		bankAccess.getFints().setUpd(upd);
		bankAccess = dbController.insertOrUpdate(bankAccess);
		dbController.insertOrUpdatePD(bankAccess);

		HBCIPassportPinTanDB passport = new HBCIPassportPinTanDB("12345678");
		try {
			assertEquals(bankAccess.getFints().getSysId(), passport.getSysId());
			assertEquals(bankAccess.getFints().getHbciVersion(), passport.getHBCIVersion());
			assertEquals("946", passport.getCurrentTANMethod(false));
			assertEquals(bankAccess.getFints().getAllowedTwostepMechanisms(), passport.getAllowedTwostepMechanisms());
			assertDoesNotThrow(() -> passport.getAllowedTwostepMechanisms().clear());
			assertEquals("12", passport.getBPD().getProperty("BPA.version"));
			assertEquals("34", passport.getUPD().getProperty("UPA.version"));
		} finally {
			passport.close();
		}
	}

	@Test
	void read_shouldIgnoreBlankPersistedSynchronizationValues() {
		Properties bpd = new Properties();
		bpd.setProperty("BPA.version", "12");
		bpd.setProperty("BPA.kiname", "");
		Properties upd = new Properties();
		upd.setProperty("UPA.version", "34");
		upd.setProperty("KInfo.customerid", "");
		BankAccess bankAccess = TestDataFactory.createSampleBankAccess("87654321");
		bankAccess.getFints().setBpd(bpd);
		bankAccess.getFints().setUpd(upd);
		bankAccess = dbController.insertOrUpdate(bankAccess);
		dbController.insertOrUpdatePD(bankAccess);

		HBCIPassportPinTanDB passport = new HBCIPassportPinTanDB("87654321");
		try {
			assertNull(passport.getBPD().getProperty("BPA.kiname"));
			assertNull(passport.getUPD().getProperty("KInfo.customerid"));
			assertEquals(bankAccess.getFints().getUserId(), passport.getCustomerId(0));
		} finally {
			passport.close();
		}
	}

	@Test
	void readAndSaveChanges_shouldNormalizeBlankPassportValues() {
		BankAccess bankAccess = TestDataFactory.createSampleBankAccess("11223344");
		bankAccess.getFints().setCustomerId(" ");
		bankAccess.getFints().setSysId("");
		bankAccess.getFints().setHbciVersion(" ");
		bankAccess.getFints().setAllowedTwostepMechanisms(List.of("", "946", " "));
		bankAccess = dbController.insertOrUpdate(bankAccess);

		HBCIPassportPinTanDB passport = new HBCIPassportPinTanDB("11223344");
		try {
			assertEquals(bankAccess.getFints().getUserId(), passport.getCustomerId());
			assertEquals("0", passport.getSysId());
			assertEquals(List.of("946"), passport.getAllowedTwostepMechanisms());

			passport.saveChanges();
			BankAccess storedBankAccess = dbController.getBankAccessByBlz("11223344");
			assertEquals(bankAccess.getFints().getUserId(), storedBankAccess.getFints().getCustomerId());
			assertEquals("0", storedBankAccess.getFints().getSysId());
			assertEquals(List.of("946"), storedBankAccess.getFints().getAllowedTwostepMechanisms());
			assertNull(storedBankAccess.getFints().getHbciVersion());
		} finally {
			passport.close();
		}
	}

	@Test
	void saveChangesShouldPersistSelectedFlatexTanProcedure() {
		Properties bpd = new Properties();
		bpd.setProperty("Params_1.TAN2StepPar6.ParTAN2Step.TAN2StepParams_1.secfunc", "906");
		bpd.setProperty("Params_1.TAN2StepPar6.ParTAN2Step.TAN2StepParams_1.name", "iTAN-Card");
		bpd.setProperty("Params_1.TAN2StepPar6.ParTAN2Step.TAN2StepParams_2.secfunc", "907");
		bpd.setProperty("Params_1.TAN2StepPar6.ParTAN2Step.TAN2StepParams_2.name", "flateXSecure");
		BankAccess bankAccess = TestDataFactory.createSampleBankAccess("12345679");
		bankAccess.getFints().setBpd(bpd);
		bankAccess.getFints().setTanProcedure(TanProcedure.I_TAN);
		bankAccess.getFints().setAllowedTwostepMechanisms(List.of("906", "907"));
		bankAccess = dbController.insertOrUpdate(bankAccess);
		dbController.insertOrUpdatePD(bankAccess);

		HBCIPassportPinTanDB passport = new HBCIPassportPinTanDB("12345679");
		try {
			assertEquals("906", passport.getCurrentTANMethod(false));
			passport.setCurrentTANMethod("907");
			passport.saveChanges();

			BankAccess storedBankAccess = dbController.getBankAccessByBlz("12345679");
			assertSame(TanProcedure.APP_TAN, storedBankAccess.getFints().getTanProcedure());
		} finally {
			passport.close();
		}
	}

	@Test
	void bootstrapShouldUseRecheckedMethodForSigningAndThenSelectAuthorizedMethod() {
		BankAccess access = TestDataFactory.createSampleBankAccess("12345673");
		access.getFints().setTanProcedure(TanProcedure.APP_TAN);
		access.getFints().setAllowedTwostepMechanisms(List.of());
		Properties bpd = new Properties();
		bpd.setProperty("BPA.version", "0");
		access.getFints().setBpd(bpd);
		HBCIPassportPinTanDB passport = new HBCIPassportPinTanDB(access);
		try {
			assertEquals("907", passport.getCurrentTANMethod(false));
			assertTrue(passport.isSupported());
			assertEquals("999", passport.getCurrentTANMethod(false));
			assertEquals("999", passport.getSigFunction());
			assertEquals("1", passport.getProfileVersion());

			Properties bankParameters = new Properties();
			String prefix = "Params_1.TAN2StepPar6.ParTAN2Step.TAN2StepParams_1.";
			bankParameters.setProperty(prefix + "secfunc", "931");
			bankParameters.setProperty(prefix + "name", "pushTAN");
			passport.setBPD(bankParameters);
			passport.setAllowedTwostepMechanisms(List.of("931"));
			assertTrue(passport.isSupported());
			assertEquals("931", passport.getCurrentTANMethod(false));
			assertEquals("931", passport.getSigFunction());
			assertEquals("2", passport.getProfileVersion());
		} finally {
			passport.close();
		}
	}

	@ParameterizedTest
	@CsvSource({ "946,,false", "907;944;946,,true", "907;944;946,APP_SECUREGO,false" })
	void initialTanSelectionShouldUseAuthorizedMethodsAndPreserveExplicitChoice(String authorizedCodes,
			TanProcedure selectedProcedure, boolean selectionRequired) {
		BankAccess access = TestDataFactory.createSampleBankAccess("12345672");
		access.getFints().setTanProcedure(selectedProcedure);
		access.getFints().setAllowedTwostepMechanisms(List.of(authorizedCodes.split(";")));
		Properties bpd = new Properties();
		String prefix = "Params_1.TAN2StepPar6.ParTAN2Step.TAN2StepParams_";
		String[] codes = { "907", "944", "946" };
		String[] names = { "App TAN", "SecureGo", "SecureGo plus" };
		for (int i = 0; i < codes.length; i++) {
			bpd.setProperty(prefix + (i + 1) + ".secfunc", codes[i]);
			bpd.setProperty(prefix + (i + 1) + ".name", names[i]);
		}
		access.getFints().setBpd(bpd);
		HBCIPassportPinTanDB passport = new HBCIPassportPinTanDB(access);
		try {
			doAnswer(invocation -> {
				StringBuffer options = invocation.getArgument(4, StringBuffer.class);
				assertEquals("907:App TAN|944:SecureGo|946:SecureGo plus", options.toString());
				options.setLength(0);
				options.append("946");
				return null;
			}).when(callback).callback(eq(passport), eq(HBCICallback.NEED_PT_SECMECH), any(String.class),
					eq(HBCICallback.TYPE_TEXT), any(StringBuffer.class));

			assertEquals(selectedProcedure == null ? "946" : "944", passport.getCurrentTANMethod(false));
			verify(callback, times(selectionRequired ? 1 : 0)).callback(eq(passport),
					eq(HBCICallback.NEED_PT_SECMECH), any(String.class), eq(HBCICallback.TYPE_TEXT),
					any(StringBuffer.class));
		} finally {
			passport.close();
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void synchronizationShouldRequestSmsTanAndRespectCancellation(boolean cancelled) {
		// Exercise the bank flow that requests SCA during synchronization.
		Feature.INIT_FLIP_USER_INST.setEnabled(false);
		BankAccess access = TestDataFactory.createSampleBankAccess("12345670");
		access.getFints().setSysId("0");
		access.getFints().setTanProcedure(TanProcedure.M_TAN);
		access.getFints().setAllowedTwostepMechanisms(List.of("901"));
		HBCIPassportPinTanDB passport = new HBCIPassportPinTanDB(access);
		try {
			passport.setPIN("1234");
			doAnswer(invocation -> {
				if (cancelled) {
					throw new HBCI_Exception("TAN entry cancelled");
				}
				invocation.getArgument(4, StringBuffer.class).append("654321");
				return null;
			}).when(callback).callback(eq(passport), eq(HBCICallback.NEED_PT_TAN), contains("SMS challenge"),
					eq(HBCICallback.TYPE_TEXT), any(StringBuffer.class));
			HBCIMsgStatus response = synchronizationResponse();
			HBCIMsgStatus completed = new HBCIMsgStatus();
			completed.getData().setProperty("RetGlob.RetVal.code", "0010");
			completed.setData(completed.getData());
			HBCIKernelImpl kernel = mock(HBCIKernelImpl.class);
			when(kernel.getHBCIVersion()).thenReturn("300");
			when(kernel.rawDoIt(anyBoolean(), anyBoolean(), anyBoolean())).thenReturn(response).thenAnswer(invocation -> {
				assertArrayEquals(UserSig.encode("1234", "654321"), passport.sign(new byte[0]));
				return completed;
			}).thenReturn(completed);

			if (cancelled) {
				assertThrows(HBCI_Exception.class, () -> new HBCIUser(kernel, passport, false).fetchSysId());
				assertEquals("0", access.getFints().getSysId());
			} else {
				assertDoesNotThrow(() -> new HBCIUser(kernel, passport, false).fetchSysId());
				assertEquals("new-system-id", passport.getSysId());
				assertEquals("27", access.getFints().getBpdVersion());
				assertEquals("42", access.getFints().getUpdVersion());
				assertEquals("0010", completed.getData().getProperty("RetGlob.RetVal.code"));
				assertNull(completed.getData().getProperty("TAN2StepRes.challenge"));
			}

			verify(callback).callback(eq(passport), eq(HBCICallback.NEED_PT_TAN), contains("mobileTAN"),
					eq(HBCICallback.TYPE_TEXT), any(StringBuffer.class));
			assertEquals(0, access.getId());
			assertNull(dbController.getBankAccessByBlz("12345670"));
		} finally {
			passport.close();
		}
	}

	private HBCIMsgStatus synchronizationResponse() {
		Properties data = new Properties();
		data.setProperty("RetGlob.RetVal.code", "3060");
		data.setProperty("RetSeg.SegHead.ref", "4");
		data.setProperty("RetSeg.RetVal.code", "3920");
		data.setProperty("RetSeg.RetVal.parm", "901");
		data.setProperty("SyncRes.sysid", "new-system-id");
		data.setProperty("BPD.BPA.version", "27");
		data.setProperty("UPD.UPA.version", "42");
		String prefix = "BPD.Params_1.TAN2StepPar6.ParTAN2Step.TAN2StepParams_1.";
		data.setProperty(prefix + "secfunc", "901");
		data.setProperty(prefix + "name", "mobileTAN");
		data.setProperty(prefix + "inputinfo", "Enter the SMS TAN");
		data.setProperty(prefix + "process", "2");
		data.setProperty("TAN2StepRes.challenge", "SMS challenge");
		data.setProperty("TAN2StepRes.orderref", "sms-order");
		HBCIMsgStatus response = new HBCIMsgStatus();
		response.setData(data);
		return response;
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void synchronizationShouldKeepParametersWhenBpdIsMissingOrResponseFails(boolean failed) {
		BankAccess access = TestDataFactory.createSampleBankAccess("12345671");
		access.getFints().setTanProcedure(TanProcedure.M_TAN);
		access.getFints().setAllowedTwostepMechanisms(List.of("901"));
		HBCIPassportPinTanDB passport = new HBCIPassportPinTanDB(access);
		try {
			Properties existingBpd = passport.getBPD();
			HBCIMsgStatus response = synchronizationResponse();
			Properties data = response.getData();
			data.remove("TAN2StepRes.challenge");
			data.remove("TAN2StepRes.orderref");
			if (failed) {
				data.setProperty("RetGlob.RetVal.code", "9800");
			} else {
				data.keySet().removeIf(key -> key.toString().startsWith("BPD."));
			}
			response.setData(data);
			HBCIKernelImpl kernel = mock(HBCIKernelImpl.class);
			when(kernel.rawDoIt(anyBoolean(), anyBoolean(), anyBoolean())).thenReturn(response);
			HBCIDialogSync sync = new HBCIDialogSync(Mode.SYS_ID);
			DialogContext context = DialogContext.create(kernel, passport);

			if (failed) {
				assertThrows(HBCI_Exception.class, () -> sync.execute(context));
			} else {
				assertSame(response, sync.execute(context));
			}
			assertSame(existingBpd, passport.getBPD());
			assertNull(dbController.getBankAccessByBlz("12345671"));
		} finally {
			passport.close();
		}
	}
}
