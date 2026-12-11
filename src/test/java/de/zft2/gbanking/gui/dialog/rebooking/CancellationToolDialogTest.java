package de.zft2.gbanking.gui.dialog.rebooking;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.BookingAdditionalDetails;
import de.zft2.gbanking.db.dao.enu.BookingType;
import de.zft2.gbanking.db.dao.enu.Source;
import de.zft2.gbanking.gui.JavaFxTestSupport;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.service.account.CancellationService;
import de.zft2.gbanking.testdata.TestDataFactory;
import javafx.concurrent.Task;
import javafx.stage.Stage;

class CancellationToolDialogTest {

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();

	@AfterEach
	void resetServices() {
		ServiceRegistry.resetServices();
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void shouldSaveOnlyAfterConfirmationAndRefreshAfterSaving(boolean confirm) {
		var db = database.controller();
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		LocalDate date = LocalDate.of(2026, 4, 10);
		Booking booking = new Booking(account.getId(), date, date, "Bank reversal", BigDecimal.TEN, BookingType.DEPOSIT, 0);
		booking.setSource(Source.ONLINE);
		BookingAdditionalDetails details = new BookingAdditionalDetails();
		details.setStorno(true);
		booking.setAdditionalDetails(details);
		db.insertOrUpdate(booking);
		var preview = new CancellationService().detect(date, date, List.of(account));
		AtomicInteger refreshed = new AtomicInteger();
		AtomicInteger notifications = new AtomicInteger();
		JavaFxTestSupport.runFx(() -> {
			RebookingToolDialog dialog = new RebookingToolDialog(null, List.of(account)) {
				@Override
				boolean showCancellationSummary(CancellationService.Summary summary, List<BankAccount> accounts) {
					assertEquals(BookingType.DEPOSIT, db.getById(Booking.class, booking.getId()).getBookingType());
					return confirm;
				}
				@Override
				public void startBackgroundTask(Task<?> task, String name) {
					task.run();
				}
				@Override
				public void showInfo(Stage stage, String text) {
					notifications.incrementAndGet();
				}
				@Override
				public void showWarning(Stage stage, String text) {
					throw new AssertionError(text);
				}
			};
			dialog.handleCancellationSummary(preview, List.of(account), () -> {
				assertEquals(BookingType.CANCEL, db.getById(Booking.class, booking.getId()).getBookingType());
				refreshed.incrementAndGet();
			});
		});
		JavaFxTestSupport.runFx(() -> {
			assertEquals(confirm ? 1 : 0, refreshed.get());
			assertEquals(refreshed.get(), notifications.get());
		});
		assertEquals(confirm ? BookingType.CANCEL : BookingType.DEPOSIT, db.getById(Booking.class, booking.getId()).getBookingType());
	}
}
