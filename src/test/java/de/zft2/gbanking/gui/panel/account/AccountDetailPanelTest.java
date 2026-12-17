package de.zft2.gbanking.gui.panel.account;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.Month;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import de.zft2.gbanking.BaseMessages;
import de.zft2.gbanking.db.DBControllerTestUtil;
import de.zft2.gbanking.db.DBController;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.AutoSplitRule;
import de.zft2.gbanking.db.dao.AutoSplitRule.AmountType;
import de.zft2.gbanking.db.dao.AutoSplitRule.Item;
import de.zft2.gbanking.db.dao.BookingRule;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.enu.BookingType;
import de.zft2.gbanking.gui.JavaFxTestSupport;
import de.zft2.gbanking.gui.dialog.DialogWindowSupport;
import de.zft2.gbanking.messages.Messages;
import de.zft2.gbanking.service.booking.AutoSplitService;
import de.zft2.gbanking.service.booking.AutoRebookingService;
import de.zft2.gbanking.testdata.TestDataFactory;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Alert.AlertType;
import javafx.scene.control.TextField;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.text.Text;

class AccountDetailPanelTest {
	@Test
	void requiresCorrectingAnUnchangedInvalidIbanBeforeSaving(@TempDir Path directory) {
		DBController db = DBController.getInstance(directory.toString());
		BankAccount account = TestDataFactory.createSampleAccount(null);
		account.setIban("DE88370400440532013000");
		account.setBic("COBADEFFXXX");
		db.insertOrUpdate(account);
		JavaFxTestSupport.runFx(() -> {
			AccountDetailPanel panel = new AccountDetailPanel(true);
			panel.updatePanelFieldValues(account);
			click(panel, "UI_BUTTON_EDIT");
			GridPane grid = getFormGrid(panel);
			TextField name = (TextField) fieldBox(grid, "UI_LABEL_ACCOUNT_NAME").getChildren().get(1);
			TextField iban = (TextField) fieldBox(grid, "UI_LABEL_IBAN").getChildren().get(1);
			name.setText("Renamed account");
			try (var dialogs = mockStatic(DialogWindowSupport.class)) {
				click(panel, "UI_BUTTON_SAVE");
				assertEquals(account.getAccountName(), db.getById(BankAccount.class, account.getId()).getAccountName());
				iban.setText("de89 3704 0044 0532 0130 00");
				click(panel, "UI_BUTTON_SAVE");
				assertEquals("Renamed account", db.getById(BankAccount.class, account.getId()).getAccountName());
				assertEquals("DE89370400440532013000", db.getById(BankAccount.class, account.getId()).getIban());
			}
		});
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void confirmsDeletingAllDependentSplitRulesIncludingInactiveOnes(boolean confirmed, @TempDir Path directory) {
		DBController db = DBController.getInstance(directory.toString());
		BankAccount account = TestDataFactory.createSampleAccount(null);
		account.setOfflineAccount(true);
		db.insertOrUpdate(account);
		BankAccount other = TestDataFactory.createSampleAccount(null);
		other.setOfflineAccount(true);
		db.insertOrUpdate(other);
		AutoSplitService service = new AutoSplitService();
		AutoSplitRule usedTwice = targetRule("Used twice", account, true);
		AutoSplitRule inactive = targetRule("Inactive", account, false);
		inactive.setActive(false);
		service.saveRule(inactive);
		AutoSplitRule unrelated = targetRule("Unrelated", other, false);
		Booking parent = db.insertOrUpdate(TestDataFactory.createBookingWithParams(other.getId(), null, "Used twice", -100, BookingType.REMOVAL));
		assertEquals(1, new AutoRebookingService().applyToNewBookings(List.of(parent)).splitBookings());
		List<Booking> children = db.getSplitBookings(parent.getId());
		JavaFxTestSupport.runFx(() -> {
			AccountDetailPanel panel = new AccountDetailPanel(true);
			panel.updatePanelFieldValues(account);
			AtomicReference<String> warning = new AtomicReference<>();
			try (var dialogs = mockStatic(DialogWindowSupport.class)) {
				dialogs.when(() -> DialogWindowSupport.showConfirmation(isNull(), eq(AlertType.WARNING), anyString(), anyString(),
						anyString(), any(ButtonType.class), any(ButtonType.class))).thenAnswer(invocation -> {
							warning.set(invocation.getArgument(4));
							return confirmed;
						});
				click(panel, "UI_BUTTON_DELETE");
			}
			String names = "Used twice (ID " + usedTwice.getId() + ")\nInactive (ID " + inactive.getId() + ")";
			assertEquals(Messages.getInstance().getFormattedMessage("ALERT_ACCOUNT_DELETE_TEXT", new Object[] {account.getAccountName(),
					BaseMessages.getTextStatic("ALERT_ACCOUNT_DELETE_NOT_LINKED")}) + "\n\n"
					+ Messages.getInstance().getFormattedMessage("ALERT_ACCOUNT_DELETE_SPLIT_RULES", new Object[] {2, names}), warning.get());
			assertEquals(!confirmed, db.getById(BankAccount.class, account.getId()) != null);
			assertEquals(!confirmed, db.getById(AutoSplitRule.class, usedTwice.getId()) != null);
			assertEquals(!confirmed, db.getById(AutoSplitRule.class, inactive.getId()) != null);
			assertNotNull(db.getById(AutoSplitRule.class, unrelated.getId()));
			assertNotNull(db.getById(BookingRule.class, usedTwice.getBookingRule().getId()));
			assertNotNull(db.getById(BookingRule.class, inactive.getBookingRule().getId()));
			for (Booking child : children) {
				assertEquals(!confirmed, db.getById(Booking.class, child.getCrossBookingId()) != null);
				Booking retained = db.getById(Booking.class, child.getId());
				assertEquals(confirmed ? null : usedTwice.getId(), retained.getSplitRuleId());
				assertEquals(confirmed ? null : account.getId(), retained.getCrossAccountId());
			}
		});
	}

	private AutoSplitRule targetRule(String name, BankAccount account, boolean bothParts) {
		AutoSplitRule rule = new AutoSplitRule();
		rule.getBookingRule().setName(name);
		rule.getBookingRule().setFilterPurposes(List.of(name));
		rule.setItems(List.of(new Item(AmountType.FIXED, BigDecimal.TEN, null, null, null, account.getId()),
				new Item(AmountType.REMAINDER, null, null, null, null, bothParts ? account.getId() : null)));
		new AutoSplitService().saveRule(rule);
		return rule;
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void shouldShowColoredOnlineBalanceBeforeUpdatedAtOnly(boolean fullDetails, @TempDir Path directory) {
		DBController db = DBController.getInstance(directory.toString());
		int accessId = db.insertOrUpdate(TestDataFactory.createSampleBankAccess("10000000")).getId();
		BankAccount account = TestDataFactory.createSampleAccount(accessId);
		JavaFxTestSupport.runFx(() -> {
			AccountDetailPanel panel = new AccountDetailPanel(fullDetails);
			HBox statusFields = getStatusFields(panel);
			HBox balanceField = assertInstanceOf(HBox.class, statusFields.getChildren().get(0));
			Text balance = assertInstanceOf(Text.class, balanceField.getChildren().get(1));
			assertFalse(balanceField.isManaged());
			account.setBalance(new BigDecimal("1234.56"));
			panel.updatePanelFieldValues(account);
			assertTrue(balanceField.isVisible());
			assertTrue(balanceField.isManaged());
			assertEquals("1.234,56", balance.getText());
			assertEquals(Color.DARKGREEN, balance.getFill());
			statusFields.autosize();
			statusFields.layout();
			assertTrue(statusFields.getChildren().get(1).getLayoutX() - balanceField.getBoundsInParent().getMaxX() >= 24);
			account.setBalance(new BigDecimal("-12.34"));
			panel.updatePanelFieldValues(account);
			assertEquals("-12,34", balance.getText());
			assertEquals(Color.RED, balance.getFill());
			account.setBalance(null);
			panel.updatePanelFieldValues(account);
			assertEquals("-,--", balance.getText());
			assertEquals(Color.BLACK, balance.getFill());
			account.setBalance(BigDecimal.ZERO);
			panel.updatePanelFieldValues(account);
			assertEquals("0,00", balance.getText());
			assertEquals(Color.BLACK, balance.getFill());
			account.setBankAccessId(null);
			panel.updatePanelFieldValues(account);
			assertFalse(balanceField.isVisible());
			assertFalse(balanceField.isManaged());
			panel.updatePanelFieldValues(null);
			assertEquals("", balance.getText());
			assertFalse(balanceField.isManaged());
		});
	}

	@Test
	void shouldSaveChangeAndClearClosureDatesOnlyInEditableAccountDetails(@TempDir Path directory) {
		DBController db = DBController.getInstance(directory.toString());
		BankAccount account = TestDataFactory.createSampleAccount(null);
		account.setIban("DE89370400440532013000");
		account.setBic("COBADEFFXXX");
		db.insertOrUpdate(account);
		JavaFxTestSupport.runFx(() -> {
			AccountDetailPanel panel = new AccountDetailPanel(true);
			panel.updatePanelFieldValues(account);
			GridPane grid = getFormGrid(panel);
			TextField date = (TextField) fieldBox(grid, "UI_LABEL_ACCOUNT_CLOSED_AT").getChildren().get(1);
			assertFalse(date.isEditable());
			click(panel, "UI_BUTTON_EDIT");
			assertTrue(date.isEditable());
			date.setText("15.06.2026");
			click(panel, "UI_BUTTON_SAVE");
			assertEquals(LocalDate.of(2026, Month.JUNE, 15), db.getById(BankAccount.class, account.getId()).getClosedAt());
			click(panel, "UI_BUTTON_EDIT");
			date.setText("16.06.2026");
			click(panel, "UI_BUTTON_SAVE");
			assertEquals(LocalDate.of(2026, Month.JUNE, 16), db.getById(BankAccount.class, account.getId()).getClosedAt());
			click(panel, "UI_BUTTON_EDIT");
			date.clear();
			click(panel, "UI_BUTTON_CANCEL");
			assertEquals("16.06.2026", date.getText());
			click(panel, "UI_BUTTON_EDIT");
			date.clear();
			click(panel, "UI_BUTTON_SAVE");
			assertNull(db.getById(BankAccount.class, account.getId()).getClosedAt());
		});
	}

	private void click(AccountDetailPanel panel, String labelKey) {
		TitledPane pane = (TitledPane) panel.getChildren().get(0);
		pane.getContent().lookupAll(".button").stream().filter(node -> node instanceof Button button
				&& button.getText().equals(BaseMessages.getTextStatic(labelKey)))
				.map(node -> (Button) node).findFirst().orElseThrow().fire();
	}

	@AfterEach
	void closeDatabase() {
		DBControllerTestUtil.closeAndNullifyConnection();
	}

	@Test
	void shouldArrangeReadonlyAccountDetailsInFourColumns() {
		JavaFxTestSupport.runFx(() -> assertLayout(new AccountDetailPanel(false), 0));
	}

	@Test
	void shouldArrangeFullAccountDetailsInFourColumns() {
		JavaFxTestSupport.runFx(() -> {
			GridPane grid = getFormGrid(new AccountDetailPanel(true));
			assertEquals(4, grid.getColumnConstraints().size());
			assertFieldPosition(grid, "UI_LABEL_ACCOUNT_NAME", 0, 0);
			assertFieldPosition(grid, "UI_LABEL_ACCOUNT_STATE", 1, 0);
			assertFieldPosition(grid, "UI_LABEL_OFFLINE_ACCOUNT", 2, 0);
			assertFieldPosition(grid, "UI_LABEL_CREATED_AT", 3, 0);
			assertLayout(grid, 1);
		});
	}

	private static void assertLayout(AccountDetailPanel panel, int firstRow) {
		GridPane grid = getFormGrid(panel);
		assertEquals(4, grid.getColumnConstraints().size());
		assertLayout(grid, firstRow);
	}

	private static void assertLayout(GridPane grid, int firstRow) {
		assertFieldPosition(grid, "UI_LABEL_OWNER", 0, firstRow);
		assertFieldPosition(grid, "UI_LABEL_IBAN", 1, firstRow);
		assertFieldPosition(grid, "UI_LABEL_BIC", 2, firstRow);
		assertFieldPosition(grid, "UI_LABEL_BANK", 3, firstRow);
		assertFieldPosition(grid, "UI_LABEL_OWNER_2", 0, firstRow + 1);
		assertFieldPosition(grid, "UI_LABEL_ACCOUNT_NUMBER", 1, firstRow + 1);
		assertFieldPosition(grid, "UI_LABEL_BLZ", 2, firstRow + 1);
		assertFieldPosition(grid, "UI_LABEL_BANK_ACCESS", 3, firstRow + 1);
		assertFieldPosition(grid, "UI_LABEL_ACCOUNT_TYPE", 0, firstRow + 2);
		assertFieldPosition(grid, "UI_LABEL_SUBNUMBER", 1, firstRow + 2);
		assertFieldPosition(grid, "UI_LABEL_CURRENCY", 2, firstRow + 2);
		assertFieldPosition(grid, "UI_LABEL_SEPA_ACCOUNT", 3, firstRow + 2);
		assertFieldPosition(grid, "UI_LABEL_ACCOUNT_CLOSED_AT", 0, firstRow + 3);
		assertEquals(firstRow + 4, grid.getRowCount());
		assertFieldPosition(grid, "UI_LABEL_ACCOUNT_RETRIEVAL_AT", 1, firstRow + 3);
		assertFieldPosition(grid, "UI_LABEL_ACCOUNT_RETRIEVAL_RESULT", 2, firstRow + 3);
		assertFieldPosition(grid, "UI_LABEL_ACCOUNT_RETRIEVAL_COUNTS", 3, firstRow + 3);
	}

	private static GridPane getFormGrid(AccountDetailPanel panel) {
		TitledPane titledPane = assertInstanceOf(TitledPane.class, panel.getChildren().get(0));
		HBox statusFields = getStatusFields(panel);
		HBox balance = assertInstanceOf(HBox.class, statusFields.getChildren().get(0));
		assertEquals(BaseMessages.getTextStatic("UI_LABEL_BANK_BALANCE") + ":", ((Label) balance.getChildren().get(0)).getText());
		HBox updatedAt = assertInstanceOf(HBox.class, statusFields.getChildren().get(1));
		Label updatedAtLabel = assertInstanceOf(Label.class, updatedAt.getChildren().get(0));
		assertEquals(BaseMessages.getTextStatic("UI_LABEL_UPDATED_AT") + ":", updatedAtLabel.getText());
		assertInstanceOf(Label.class, updatedAt.getChildren().get(1));
		VBox content = assertInstanceOf(VBox.class, titledPane.getContent());
		return assertInstanceOf(GridPane.class, content.getChildren().get(0));
	}

	private static HBox getStatusFields(AccountDetailPanel panel) {
		TitledPane titledPane = (TitledPane) panel.getChildren().get(0);
		HBox title = (HBox) titledPane.getGraphic();
		return (HBox) title.getChildren().get(1);
	}

	private static void assertFieldPosition(GridPane grid, String labelKey, int column, int row) {
		Node field = fieldBox(grid, labelKey);
		assertEquals(column, GridPane.getColumnIndex(field));
		assertEquals(row, GridPane.getRowIndex(field));
	}

	private static HBox fieldBox(GridPane grid, String labelKey) {
		String labelText = BaseMessages.getTextStatic(labelKey);
		return (HBox) grid.getChildren().stream()
				.filter(node -> node instanceof HBox box && box.getChildren().get(0) instanceof Label label
						&& labelText.equals(label.getText()))
				.findFirst()
				.orElseThrow(() -> new AssertionError("Missing field: " + labelKey));
	}
}
