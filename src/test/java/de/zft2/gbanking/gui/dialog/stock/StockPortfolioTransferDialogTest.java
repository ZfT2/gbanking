package de.zft2.gbanking.gui.dialog.stock;

import static de.zft2.gbanking.service.ServiceStubbingUtil.createWithServices;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.Month;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import de.zft2.gbanking.BaseMessages;
import de.zft2.gbanking.db.dao.enu.Currency;
import de.zft2.gbanking.db.dao.enu.StockQuantityType;
import de.zft2.gbanking.db.dao.enu.StockTransactionType;
import de.zft2.gbanking.gui.JavaFxTestSupport;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.service.stock.StockPortfolioService.PortfolioSummary;
import de.zft2.gbanking.service.stock.StockPortfolioService.PositionSummary;
import de.zft2.gbanking.service.stock.StockPortfolioService.TransactionSummary;
import de.zft2.gbanking.service.stock.StockPortfolioTransferService;
import de.zft2.gbanking.service.stock.StockPortfolioTransferService.TransferPlan;
import de.zft2.gbanking.service.stock.StockPortfolioTransferService.DeliveryComparison;
import de.zft2.gbanking.service.stock.StockPortfolioTransferService.DeliveryDifference;
import de.zft2.gbanking.service.stock.StockPortfolioTransferService.PositionTransferPlan;
import javafx.application.Platform;
import javafx.css.PseudoClass;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.DatePicker;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.stage.Stage;
import javafx.stage.Window;

class StockPortfolioTransferDialogTest {

	@AfterEach
	void clearDependencyServices() {
		ServiceRegistry.resetServices();
	}

	@ParameterizedTest
	@CsvSource({ "9, '0,000000001', true", "9, '0,0000000001', false",
			"8, 0.00000001, true", "8, 0.000000001, false",
			"12, 0.000000000001, true", "12, 0.0000000000001, false",
			"9, 9223372036.854775807, true", "9, 9223372036.854775808, false",
			"8, 92233720368.54775807, true", "8, 92233720368.54775808, false",
			"12, 9223372.036854775807, true", "12, 9223372.036854775808, false",
			"9, 0, false", "9, -1, false" })
	void numericRulesShouldRejectUnrepresentableValuesWithoutRounding(int scale, String value, boolean valid) {
		var rule = StockDialogSupport.scaledRule(scale, true);
		assertEquals(valid, rule.valid().test(value));
		assertEquals(value, rule.normalize().apply(value));
	}

	@Test
	void amountRulesShouldPreserveRoundingExceptForExactCorporateAmounts() {
		var rounded = StockDialogSupport.amountRule(() -> Currency.EUR, false);
		var exact = StockDialogSupport.amountRule(() -> Currency.EUR, false, RoundingMode.UNNECESSARY);
		assertTrue(rounded.valid().test("1,234"));
		assertFalse(exact.valid().test("1,234"));
		assertTrue(exact.valid().test("1,230"));
		assertFalse(rounded.valid().test("-0,01"));
		assertTrue(rounded.valid().test("92233720368547758,07"));
		assertFalse(rounded.valid().test("92233720368547758,08"));
	}

	@Test
	void invalidOptionalDateTextShouldBlockTransferDespiteExistingPickerValue() {
		PortfolioSummary source = portfolio(1), target = portfolio(2);
		StockPortfolioTransferService service = mock(StockPortfolioTransferService.class);
		Runnable saved = mock(Runnable.class);
		JavaFxTestSupport.runFx(() -> {
			StockPortfolioTransferDialog dialog = createWithServices(
					() -> new StockPortfolioTransferDialog(null, source, List.of(target), saved), service);
			Parent root = dialog.dialog().getScene().getRoot();
			DatePicker date = (DatePicker) root.lookup(".date-picker");
			LocalDate previous = LocalDate.of(2026, Month.SEPTEMBER, 15);
			date.setValue(previous);
			date.getEditor().setText("not a date");
			Platform.runLater(() -> {
				DialogPane error = openDialog();
				((Button) error.lookupButton(javafx.scene.control.ButtonType.OK)).fire();
			});
			button(root, text("UI_STOCK_ACTION_TRANSFER")).fire();
			assertEquals(previous, date.getValue());
			assertEquals("not a date", date.getEditor().getText());
			assertTrue(date.getPseudoClassStates().contains(PseudoClass.getPseudoClass("invalid-input")));
			dialog.dialog().close();
		});
		verify(service, never()).findExistingDeliveries(any(), any(), any());
		verify(saved, never()).run();
	}

	@Test
	void unchangedInvalidQuantityShouldBeMarkedWithoutFilteringEdits() {
		PositionSummary position = new PositionSummary(1, 3, "Aktie", null, null, StockQuantityType.UNITS,
				new BigDecimal("0.0000000001"), null, null, null, null, Currency.EUR, null);
		JavaFxTestSupport.runFx(() -> {
			StockPositionTransferDialog dialog = new StockPositionTransferDialog(null, position, List.of(portfolio(2)),
					(target, quantity, date) -> { }, () -> { });
			TextField quantity = (TextField) dialog.dialog().getScene().getRoot().lookup(".text-field");
			assertNotNull(dialog.validation.error());
			assertEquals("0,0000000001", quantity.getText());
			assertTrue(quantity.getPseudoClassStates().contains(PseudoClass.getPseudoClass("invalid-input")));
			quantity.replaceText(0, quantity.getLength(), "1");
			assertNull(dialog.validation.error());
			quantity.replaceText(0, quantity.getLength(), "1invalid");
			assertEquals("1invalid", quantity.getText());
			assertNotNull(dialog.validation.error());
			dialog.dialog().close();
		});
	}

	@ParameterizedTest
	@CsvSource({ "430, 0, 430, true", "430, 430, 0, true", "430, 430, 430, true",
			"430, 0, 429, false", "430, 429, 430, false", "430, 430, 431, false",
			"0, 0, 430, false", "430, 0, 0, false", "0, 0, 0, false" })
	void transferStatusShouldAllowMissingCounterpartsButRejectMismatchedQuantities(
			BigDecimal expected, BigDecimal outgoing, BigDecimal incoming, boolean matches) {
		DeliveryDifference difference = new DeliveryDifference("Aktie", StockQuantityType.UNITS,
				expected, outgoing, incoming, 17, "SG1N28909355", "A2DG57");
		assertEquals(matches, difference.quantitiesMatch());
	}

	@ParameterizedTest
	@ValueSource(strings = { "existing", "existing-in", "create", "cancel" })
	void deliveryConversionShouldLockQuantityAndDateAndRequireConfirmation(String scenario) {
		PortfolioSummary source = portfolio(1), target = portfolio(2);
		LocalDate date = LocalDate.of(2026, Month.SEPTEMBER, 16);
		boolean outgoing = !scenario.equals("existing-in");
		boolean existing = scenario.startsWith("existing");
		TransactionSummary transaction = new TransactionSummary(10,
				outgoing ? StockTransactionType.DELIVERY_OUT : StockTransactionType.DELIVERY_IN, 3,
				"Aktie", "SG1N28909355", null, date, BigDecimal.TEN, BigDecimal.ONE, BigDecimal.TEN, Currency.EUR, 0, true, null);
		PositionSummary position = new PositionSummary(1, 3, "Aktie", null, null, StockQuantityType.UNITS,
				BigDecimal.TEN, BigDecimal.ONE, null, null, null, Currency.EUR, null);
		PositionTransferPlan plan = new PositionTransferPlan(1, 2, 10, existing ? 20 : null, outgoing, date, position);
		StockPortfolioTransferService service = mock(StockPortfolioTransferService.class);
		when(service.preparePositionTransfer(source, target, 10)).thenReturn(plan);
		Runnable saved = mock(Runnable.class);
		AtomicReference<Throwable> failure = new AtomicReference<>();
		JavaFxTestSupport.runFx(() -> {
			StockPositionTransferDialog dialog = createWithServices(
					() -> new StockPositionTransferDialog(null, source, transaction, List.of(target), saved), service);
			Parent root = dialog.dialog().getScene().getRoot();
			assertFalse(((TextField) root.lookup(".text-field")).isEditable());
			assertTrue(root.lookup(".text-field").isDisabled());
			((TextField) root.lookup(".text-field")).setText("0,0000000001");
			DatePicker picker = (DatePicker) root.lookup(".date-picker");
			assertTrue(picker.isDisabled());
			assertEquals(date, picker.getValue());
			assertNull(dialog.validation.error());
			Platform.runLater(() -> {
				DialogPane pane = openDialog();
				try {
					String key = existing ? "UI_STOCK_DELIVERY_TRANSFER_LINK" : "UI_STOCK_DELIVERY_TRANSFER_CREATE";
					assertEquals(java.text.MessageFormat.format(text(key), target.displayName(),
							text(outgoing ? "UI_STOCK_DELIVERY_TRANSFER_IN" : "UI_STOCK_DELIVERY_TRANSFER_OUT"),
							"16.09.2026", text(outgoing ? "ENUM_STOCKTRANSACTIONTYPE_DELIVERY_IN" : "ENUM_STOCKTRANSACTIONTYPE_DELIVERY_OUT"),
							"SG1N28909355", "Aktie"), pane.getContentText());
					if (existing) {
						for (String detail : List.of("16.09.2026", "SG1N28909355", "Aktie",
								text(outgoing ? "ENUM_STOCKTRANSACTIONTYPE_DELIVERY_IN" : "ENUM_STOCKTRANSACTIONTYPE_DELIVERY_OUT"))) {
							assertTrue(pane.getContentText().contains(detail), detail);
						}
					}
				} catch (AssertionError error) {
					failure.set(error);
				} finally {
					var type = scenario.equals("cancel") ? javafx.scene.control.ButtonType.CANCEL : javafx.scene.control.ButtonType.OK;
					((Button) pane.lookupButton(type)).fire();
				}
			});
			button(root, text("UI_STOCK_ACTION_TRANSFER")).fire();
			dialog.dialog().close();
		});
		assertNull(failure.get());
		if (scenario.equals("cancel")) {
			verify(service, never()).convertPositionDelivery(any(), any(), any());
			verify(saved, never()).run();
		} else {
			verify(service).convertPositionDelivery(source, target, plan);
			verify(saved).run();
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "empty", "original", "entered", "manual", "cancel" })
	void transferShouldPreferOriginalDatesAndRequestAManualCutoffOnlyWhenNeeded(String scenario) {
		LocalDate original = LocalDate.of(2026, Month.SEPTEMBER, 15);
		LocalDate entered = original.plusDays(5);
		PortfolioSummary source = portfolio(1);
		PortfolioSummary target = portfolio(2);
		TransferPlan plan = new TransferPlan(1, 2, List.of(10), List.of(20), List.of(original), List.of(), original, true);
		StockPortfolioTransferService service = mock(StockPortfolioTransferService.class);
		LocalDate requested = scenario.equals("empty") || scenario.equals("manual") ? null : entered;
		when(service.findExistingDeliveries(source, target, requested)).thenReturn(scenario.equals("manual") ? null : plan);
		DeliveryDifference difference = new DeliveryDifference("Aktie", StockQuantityType.UNITS,
				new BigDecimal("200"), new BigDecimal("200"), new BigDecimal("199"), 17, "SG1N28909355", "A2DG57");
		DeliveryDifference matching = new DeliveryDifference("Weitere Aktie", StockQuantityType.UNITS,
				new BigDecimal("430"), BigDecimal.ZERO, new BigDecimal("430"), 18, "", "");
		when(service.compareDeliveries(source, target, null)).thenReturn(new DeliveryComparison(original, List.of(difference, matching)));
		when(service.compareDeliveries(source, target, entered)).thenReturn(new DeliveryComparison(entered, List.of()));
		Runnable saved = mock(Runnable.class);
		AtomicReference<Throwable> failure = new AtomicReference<>();

		JavaFxTestSupport.runFx(() -> {
			StockPortfolioTransferDialog dialog = createWithServices(
					() -> new StockPortfolioTransferDialog(null, source, List.of(target), saved), service);
			DatePicker date = (DatePicker) dialog.dialog().getScene().getRoot().lookup(".date-picker");
			assertNull(date.getValue());
			date.setValue(requested);
			Platform.runLater(() -> answerDateDialog(scenario, requested, entered, failure));
			button(dialog.dialog().getScene().getRoot(), text("UI_STOCK_ACTION_TRANSFER")).fire();
			dialog.dialog().close();
			List.copyOf(Window.getWindows()).forEach(window -> { if (window instanceof Stage stage) { stage.close(); } });
		});
		assertNull(failure.get());
		if (scenario.equals("cancel")) {
			verify(service, never()).transferExistingDeliveries(any(), any(), any(), any(), any());
			verify(saved, never()).run();
		} else {
			if (scenario.equals("manual")) {
				verify(service).transferManually(source, target, entered, BigDecimal.ONE);
			} else {
				verify(service).transferExistingDeliveries(source, target, plan, scenario.equals("entered") ? entered : null, BigDecimal.ONE);
			}
			verify(saved).run();
		}
	}

	private static void answerDateDialog(String scenario, LocalDate requested, LocalDate entered, AtomicReference<Throwable> failure) {
		DialogPane pane = openDialog();
		try {
			if (scenario.equals("manual")) {
				assertTrue(pane.lookupAll(".label").stream().filter(node -> node instanceof Label)
						.anyMatch(node -> ((Label) node).getText().equals(text("UI_STOCK_PORTFOLIO_TRANSFER_MANUAL_HINT"))));
				TableView<?> differences = (TableView<?>) pane.lookup(".table-view");
				assertEquals(2, differences.getItems().size());
				assertEquals("Aktie", differences.getColumns().get(0).getCellData(0));
				assertEquals("199", differences.getColumns().get(4).getCellData(0));
				assertEquals("17", differences.getColumns().get(7).getCellData(0));
				assertEquals("SG1N28909355", differences.getColumns().get(8).getCellData(0));
				assertEquals("A2DG57", differences.getColumns().get(9).getCellData(0));
				assertEquals(text("UI_TABLE_STATUS"), differences.getColumns().get(10).getText());
				assertEquals(Boolean.FALSE, differences.getColumns().get(10).getCellData(0));
				assertEquals(Boolean.TRUE, differences.getColumns().get(10).getCellData(1));
				DatePicker cutoff = (DatePicker) pane.lookup(".date-picker");
				cutoff.getEditor().setText("not a date");
				button(pane, text("UI_STOCK_ACTION_TRANSFER")).fire();
				assertTrue(pane.getScene().getWindow().isShowing());
				assertTrue(cutoff.getPseudoClassStates().contains(PseudoClass.getPseudoClass("invalid-input")));
				cutoff.setValue(entered);
				assertTrue(differences.getItems().isEmpty());
			} else if (requested != null) {
				assertTrue(button(pane, text("UI_STOCK_PORTFOLIO_TRANSFER_USE_ORIGINAL")).isDefaultButton());
				assertFalse(button(pane, text("UI_STOCK_PORTFOLIO_TRANSFER_USE_ENTERED")).isDefaultButton());
			}
		} catch (AssertionError error) {
			failure.set(error);
		} finally {
			answerConfirmation(pane, scenario, requested);
		}
	}

	private static void answerConfirmation(DialogPane pane, String scenario, LocalDate requested) {
		if (scenario.equals("cancel")) {
			pane.getButtonTypes().stream().filter(type -> type.getButtonData() == ButtonBar.ButtonData.CANCEL_CLOSE)
					.findFirst().ifPresent(type -> ((Button) pane.lookupButton(type)).fire());
			return;
		}
		if (requested != null) {
			Platform.runLater(() -> button(openDialog(), text("UI_STOCK_ACTION_TRANSFER")).fire());
		}
		String key = requested == null ? "UI_STOCK_ACTION_TRANSFER"
				: scenario.equals("entered") ? "UI_STOCK_PORTFOLIO_TRANSFER_USE_ENTERED" : "UI_STOCK_PORTFOLIO_TRANSFER_USE_ORIGINAL";
		button(pane, text(key)).fire();
	}

	private static DialogPane openDialog() {
		return Window.getWindows().stream().filter(window -> window.isShowing() && window.getScene() != null
				&& window.getScene().getRoot() instanceof DialogPane).map(window -> (DialogPane) window.getScene().getRoot())
				.findFirst().orElseThrow();
	}

	private static Button button(Parent parent, String text) {
		return parent.lookupAll(".button").stream().filter(node -> node instanceof Button)
				.map(node -> (Button) node).filter(button -> button.getText().equals(text)).findFirst().orElseThrow();
	}

	private static String text(String key) {
		return BaseMessages.getTextStatic(key);
	}

	private static PortfolioSummary portfolio(int id) {
		return new PortfolioSummary(id, "Depot " + id, "Bank", "", LocalDate.of(2026, Month.JANUARY, 1),
				id + 10, "Konto", "Bank", "", Currency.EUR, BigDecimal.ZERO);
	}
}
