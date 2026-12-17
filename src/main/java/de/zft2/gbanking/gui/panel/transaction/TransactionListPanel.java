package de.zft2.gbanking.gui.panel.transaction;

import static de.zft2.gbanking.util.TextValues.trimToNull;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.DBController.SplitTransfer;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.BookingNoteDetails;
import de.zft2.gbanking.db.dao.Recipient;
import de.zft2.gbanking.db.dao.enu.AccountType;
import de.zft2.gbanking.db.dao.enu.Source;
import de.zft2.gbanking.gui.GuiContext;
import de.zft2.gbanking.gui.enu.PageContext;
import de.zft2.gbanking.gui.panel.AbstractFilterableTablePanel;
import de.zft2.gbanking.gui.panel.overview.AccountsTransactionsOverviewPanel;
import de.zft2.gbanking.gui.panel.overview.TransactionsOverviewBasePanel;
import de.zft2.gbanking.gui.util.BookingPurposeDisplay;
import de.zft2.gbanking.gui.util.DateFormatUtils;
import de.zft2.gbanking.gui.util.FormControlUtils;
import de.zft2.gbanking.gui.util.FxTableUtils;
import de.zft2.gbanking.gui.util.FxNodeSupport;
import de.zft2.gbanking.gui.util.TableColumnFactory;
import de.zft2.gbanking.service.booking.BookingService;
import de.zft2.gbanking.service.booking.BookingRunningBalanceCalculator;
import de.zft2.gbanking.service.ServiceRegistry;
import de.zft2.gbanking.util.DecimalText;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Control;
import javafx.scene.control.DatePicker;
import de.zft2.gbanking.gui.util.FormValidation;
import de.zft2.gbanking.util.InputRules;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.Labeled;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.text.Text;
import javafx.util.Callback;

public class TransactionListPanel extends AbstractFilterableTablePanel<Booking> {

	private static final Logger log = LogManager.getLogger(TransactionListPanel.class);

	private static final String BOOKING_PRENOTIFICATION = "booking-prenotification";

	private static final double PURPOSE_COLUMN_MIN_WIDTH = 180;
	private static final double PURPOSE_COLUMN_PREF_WIDTH = 530;
	private static final double DATE_COLUMN_WIDTH = 88;

	private static final double AMOUNT_COLUMN_MIN_WIDTH = 92;
	private static final double AMOUNT_COLUMN_PREF_WIDTH = 100;
	private static final double REVIEW_REQUIRED_COLUMN_WIDTH = 40;
	private static final double TYPE_COLUMN_WIDTH = 40;
	private static final String REVIEW_REQUIRED_SYMBOL = "\u2605";
	private static final double FILTER_DATE_WIDTH = 115;
	private static final double FILTER_AMOUNT_WIDTH = 105;
	private static final double FILTER_CHOICE_WIDTH = 170;
	private static final double FILTER_TOGGLE_WIDTH = 32;
	private static final double FILTER_TEXT_MIN_WIDTH = 120;

	final TransactionsOverviewBasePanel parentPanel;
	private final BookingService bookingService;
	private final Label saldoValueLabel = new Label();
	private final Label transactionCountLabel = new Label();
	private final DecimalFormat amountFormat = FxTableUtils.createGermanDecimalFormat();
	private final Map<Integer, List<SplitTransfer>> splitTransfers = new LinkedHashMap<>();
	private final DatePicker dateFromFilter = new DatePicker();
	private final DatePicker dateToFilter = new DatePicker();
	private final TextField amountFromFilter = new TextField();
	private final TextField amountToFilter = new TextField();
	private final ComboBox<FilterChoice<Integer>> categoryFilter = new ComboBox<>();
	private final ComboBox<FilterChoice<TransactionFilter.BookingState>> bookingStateFilter = new ComboBox<>();
	private TableColumn<Booking, Boolean> selectedCol;
	private TableColumn<Booking, Boolean> reviewRequiredCol;
	private TableColumn<Booking, Booking> dateCol;
	private TableColumn<Booking, Booking> purposeCol;
	private TableColumn<Booking, String> categoryCol;
	private TableColumn<Booking, BigDecimal> amountCol;
	private TableColumn<Booking, Booking> balanceCol;
	private boolean updatingFilters;
	private boolean filterActive;
	private BigDecimal amountFromFilterValue;
	private BigDecimal amountToFilterValue;
	private final FormValidation filterValidation = new FormValidation();

	public TransactionListPanel(TransactionsOverviewBasePanel parent) {
		super(FXCollections.observableArrayList());
		this.parentPanel = parent;
		this.bookingService = ServiceRegistry.getService(BookingService.class);
		createInnerTransactionsPanel();
	}

	ObservableList<Booking> getMasterData() {
		return masterData;
	}

	private void createInnerTransactionsPanel() {
		setPanelTitleByKey("UI_PANEL_TRANSACTIONS");
		configureTransactionCountLabel();
		setColumns(createColumns());
		configureDefaultSorting();
		configureTableLayout("transactions." + parentPanel.getPageContext().name());
		applyCompactColumnWidths();
		configureFooter();
		configureContextMenu();
		tableView.setFixedCellSize(70);
		configureBookingSelection();
		filteredData.addListener((ListChangeListener<Booking>) change -> updateSaldoLabel());
		updateSaldoLabel();

		if (parentPanel.getPageContext() == PageContext.ALL_TRANSACTIONS) {
			replaceBookingItems(bookingService.getAllBookings());
		}
	}

	private void configureFooter() {
		configureAdvancedFilters();
		filterText.setPrefWidth(360);
		filterText.setMinWidth(FILTER_TEXT_MIN_WIDTH);
		filterText.setMaxWidth(420);

		FlowPane advancedFilters = createAdvancedFilterPane();
		ToggleButton detailFilterToggle = createDetailFilterToggle(advancedFilters);
		Label searchLabel = new Label(getText("UI_LABEL_SEARCH"));
		HBox searchBox = new HBox(10, searchLabel, filterText, detailFilterToggle);
		searchBox.setAlignment(Pos.CENTER_LEFT);

		GridPane footer = new GridPane();
		bindFooterColumnWidth(footer, selectedCol);
		bindFooterColumnWidth(footer, reviewRequiredCol);
		bindFooterColumnWidth(footer, dateCol);
		bindFooterColumnWidth(footer, purposeCol);
		bindFooterColumnWidth(footer, categoryCol);
		bindFooterColumnWidth(footer, amountCol);
		footer.add(searchBox, 0, 0, 5, 1);
		footer.add(saldoValueLabel, 5, 0);
		footer.add(advancedFilters, 0, 1, 6, 1);
		GridPane.setMargin(advancedFilters, new Insets(8, 0, 0, 0));
		saldoValueLabel.setMinWidth(0);
		saldoValueLabel.setPrefWidth(110);
		saldoValueLabel.setMaxWidth(110);
		saldoValueLabel.setTextOverrun(OverrunStyle.ELLIPSIS);
		saldoValueLabel.setAlignment(Pos.CENTER_RIGHT);
		setBottom(footer);
	}

	private void configureAdvancedFilters() {
		FormControlUtils.applyLongDateConverter(dateFromFilter);
		FormControlUtils.applyLongDateConverter(dateToFilter);
		filterValidation.add(dateFromFilter, "UI_LABEL_DATE_FROM", false)
				.add(dateToFilter, "UI_LABEL_DATE_TO", false)
				.add(dateToFilter, "UI_LABEL_DATE_TO", () -> validDateRange(), "UI_VALIDATION_RANGE")
				.add(amountFromFilter, "UI_LABEL_AMOUNT_FROM", InputRules.DECIMAL)
				.add(amountToFilter, "UI_LABEL_AMOUNT_TO", InputRules.DECIMAL)
				.add(amountFromFilter, "UI_LABEL_AMOUNT_FROM", new InputRules.Rule(text -> text,
						text -> validAmountRange(), "UI_VALIDATION_RANGE"))
				.add(amountToFilter, "UI_LABEL_AMOUNT_TO", new InputRules.Rule(text -> text,
						text -> validAmountRange(), "UI_VALIDATION_RANGE"));
		configureAmountFilter(amountFromFilter, true);
		configureAmountFilter(amountToFilter, false);
		configureFilterWidth(dateFromFilter, FILTER_DATE_WIDTH);
		configureFilterWidth(dateToFilter, FILTER_DATE_WIDTH);
		configureFilterWidth(amountFromFilter, FILTER_AMOUNT_WIDTH);
		configureFilterWidth(amountToFilter, FILTER_AMOUNT_WIDTH);
		configureFilterWidth(categoryFilter, FILTER_CHOICE_WIDTH);
		configureFilterWidth(bookingStateFilter, FILTER_CHOICE_WIDTH);

		bookingStateFilter.getItems().setAll(List.of(
				new FilterChoice<>(TransactionFilter.BookingState.ALL, getText("UI_FILTER_ALL")),
				new FilterChoice<>(TransactionFilter.BookingState.BOOKED, getText("UI_FILTER_BOOKED")),
				new FilterChoice<>(TransactionFilter.BookingState.PRENOTIFICATION, getText("UI_FILTER_PRENOTIFICATION"))));
		bookingStateFilter.getSelectionModel().selectFirst();
		refreshFilterChoices();

		dateFromFilter.valueProperty().addListener((obs, oldValue, newValue) -> applyFilter());
		dateToFilter.valueProperty().addListener((obs, oldValue, newValue) -> applyFilter());
		dateFromFilter.getEditor().textProperty().addListener((obs, oldValue, newValue) -> {
			filterValidation.refresh();
			scheduleFilter();
		});
		dateToFilter.getEditor().textProperty().addListener((obs, oldValue, newValue) -> {
			filterValidation.refresh();
			scheduleFilter();
		});
		categoryFilter.valueProperty().addListener((obs, oldValue, newValue) -> applyFilter());
		bookingStateFilter.valueProperty().addListener((obs, oldValue, newValue) -> applyFilter());
	}

	private FlowPane createAdvancedFilterPane() {
		Button resetButton = new Button(getText("UI_BUTTON_RESET_FILTER"));
		resetButton.setOnAction(event -> resetFilters());
		VBox resetBox = createFilterField("", resetButton);
		resetBox.setAlignment(Pos.BOTTOM_LEFT);

		FlowPane pane = new FlowPane(10, 6);
		pane.setAlignment(Pos.CENTER_LEFT);
		pane.getChildren().addAll(
				createFilterField(getText("UI_LABEL_DATE_FROM"), dateFromFilter),
				createFilterField(getText("UI_LABEL_DATE_TO"), dateToFilter),
				createFilterField(getText("UI_LABEL_AMOUNT_FROM"), amountFromFilter),
				createFilterField(getText("UI_LABEL_AMOUNT_TO"), amountToFilter),
				createFilterField(getText("UI_LABEL_CATEGORY"), categoryFilter),
				createFilterField(getText("UI_FILTER_BOOKING_STATE"), bookingStateFilter),
				resetBox);
		FxNodeSupport.setVisibleManaged(pane, false);
		return pane;
	}

	private ToggleButton createDetailFilterToggle(FlowPane advancedFilters) {
		ToggleButton toggle = FxNodeSupport.createDisclosureToggle(advancedFilters,
				getText("UI_FILTER_DETAILS_SHOW"), getText("UI_FILTER_DETAILS_HIDE"));
		configureFilterWidth(toggle, FILTER_TOGGLE_WIDTH);
		return toggle;
	}

	private VBox createFilterField(String labelText, Control control) {
		Label label = new Label(labelText);
		VBox field = new VBox(2, label, control);
		field.setAlignment(Pos.TOP_LEFT);
		return field;
	}

	private void configureAmountFilter(TextField field, boolean fromField) {
		field.setPromptText("0,00");
		field.textProperty().addListener((obs, oldValue, newValue) -> {
			BigDecimal parsedValue = parseFilterAmount(newValue);
			if (fromField) {
				amountFromFilterValue = parsedValue;
			} else {
				amountToFilterValue = parsedValue;
			}
			filterValidation.refresh();
			scheduleFilter();
		});
		field.focusedProperty().addListener((obs, wasFocused, isFocused) -> {
			if (!Boolean.TRUE.equals(isFocused)) {
				formatAmountFilter(field);
			}
		});
	}

	private BigDecimal parseFilterAmount(String value) {
		try {
			return DecimalText.parseGermanAmount(value);
		} catch (NumberFormatException ex) {
			return null;
		}
	}

	private boolean validAmountRange() {
		BigDecimal from = parseFilterAmount(amountFromFilter.getText());
		BigDecimal to = parseFilterAmount(amountToFilter.getText());
		return from == null || to == null || from.compareTo(to) <= 0;
	}

	private boolean validFilters() {
		if (!InputRules.DECIMAL.valid().test(amountFromFilter.getText())
				|| !InputRules.DECIMAL.valid().test(amountToFilter.getText())
				|| !validAmountRange()) {
			return false;
		}
		try {
			LocalDate from = filterDate(dateFromFilter);
			LocalDate to = filterDate(dateToFilter);
			return from == null || to == null || !from.isAfter(to);
		} catch (java.time.format.DateTimeParseException exception) {
			return false;
		}
	}

	private boolean validDateRange() {
		try {
			LocalDate from = filterDate(dateFromFilter);
			LocalDate to = filterDate(dateToFilter);
			return from == null || to == null || !from.isAfter(to);
		} catch (java.time.format.DateTimeParseException exception) {
			return true;
		}
	}

	private LocalDate filterDate(DatePicker picker) {
		String text = picker.getEditor().getText();
		return text == null || text.isBlank() ? null : picker.getConverter().fromString(text);
	}

	private void formatAmountFilter(TextField field) {
		BigDecimal amount = parseFilterAmount(field.getText());
		if (amount != null) {
			field.setText(TransactionFilter.formatGermanAmount(amount));
		}
	}

	private void configureFilterWidth(Control control, double width) {
		control.setMinWidth(width);
		control.setPrefWidth(width);
		control.setMaxWidth(width);
	}

	private void refreshFilterChoices() {
		Integer selectedCategoryId = getSelectedFilterValue(categoryFilter);
		Map<Integer, String> categories = new LinkedHashMap<>();
		boolean hasUncategorizedBookings = false;

		for (Booking booking : masterData) {
			if (booking.getCategory() == null) {
				hasUncategorizedBookings = true;
			} else {
				categories.putIfAbsent(booking.getCategory().getId(), getCategoryFilterLabel(booking));
			}
		}

		List<FilterChoice<Integer>> categoryChoices = new ArrayList<>();
		categoryChoices.add(new FilterChoice<>(null, getText("UI_FILTER_ALL")));
		if (hasUncategorizedBookings) {
			categoryChoices.add(new FilterChoice<>(TransactionFilter.UNCATEGORIZED_ID, getText("UI_FILTER_WITHOUT_CATEGORY")));
		}
		categories.entrySet().stream()
				.sorted(Map.Entry.comparingByValue(String.CASE_INSENSITIVE_ORDER))
				.map(entry -> new FilterChoice<>(entry.getKey(), entry.getValue()))
				.forEach(categoryChoices::add);

		updatingFilters = true;
		try {
			categoryFilter.getItems().setAll(categoryChoices);
			selectFilterValue(categoryFilter, selectedCategoryId);
		} finally {
			updatingFilters = false;
		}
		applyFilter();
	}

	private String getCategoryFilterLabel(Booking booking) {
		String categoryName = trimToNull(booking.getCategory().getFullName());
		return categoryName != null ? categoryName : Integer.toString(booking.getCategory().getId());
	}

	private <T> T getSelectedFilterValue(ComboBox<FilterChoice<T>> comboBox) {
		FilterChoice<T> choice = comboBox.getValue();
		return choice != null ? choice.value() : null;
	}

	private <T> void selectFilterValue(ComboBox<FilterChoice<T>> comboBox, T value) {
		comboBox.getItems().stream()
				.filter(choice -> Objects.equals(choice.value(), value))
				.findFirst()
				.ifPresentOrElse(comboBox.getSelectionModel()::select, comboBox.getSelectionModel()::selectFirst);
	}

	@Override
	protected void applyFilter() {
		if (updatingFilters || !validFilters()) {
			return;
		}
		super.applyFilter();
		boolean active = hasActiveFilter();
		if (active != filterActive) {
			filterActive = active;
			// The balance column is only filled without an active filter.
			tableView.refresh();
		}
		updateTransactionCount();
	}

	private void resetFilters() {
		updatingFilters = true;
		try {
			filterText.clear();
			dateFromFilter.setValue(null);
			dateToFilter.setValue(null);
			dateFromFilter.getEditor().clear();
			dateToFilter.getEditor().clear();
			amountFromFilter.clear();
			amountToFilter.clear();
			categoryFilter.getSelectionModel().selectFirst();
			bookingStateFilter.getSelectionModel().selectFirst();
		} finally {
			updatingFilters = false;
		}
		applyFilter();
	}

	private boolean hasActiveFilter() {
		return !normalize(filterText.getText()).isBlank()
				|| dateFromFilter.getValue() != null
				|| dateToFilter.getValue() != null
				|| !amountFromFilter.getText().isBlank()
				|| !amountToFilter.getText().isBlank()
				|| getSelectedFilterValue(categoryFilter) != null
				|| getSelectedFilterValue(bookingStateFilter) != TransactionFilter.BookingState.ALL;
	}

	private void configureContextMenu() {
		installRowContextMenu(new TransactionListPanelContextMenu(this));
	}

	private void configureBookingSelection() {
		onGuardedSelection(() -> parentPanel.getTransactionDetailPanel().confirmDiscardUnsavedSplitBookings(),
				booking -> handleBookingSelection(booking));
	}

	private List<TableColumn<Booking, ?>> createColumns() {
		selectedCol = createSelectAllSelectionColumn(
				booking -> booking.isSelected(), (booking, selected) -> booking.setSelected(selected));
		reviewRequiredCol = createReviewRequiredColumn();
		dateCol = TableColumnFactory.createValueColumn(getText("UI_TABLE_DATE"), booking -> booking);
		dateCol.setCellFactory(FxTableUtils.createFormattedCellFactory(
				booking -> DateFormatUtils.formatBookingAndValue(booking.getDateBooking(), booking.getDateValue())));
		dateCol.setComparator(Comparator.comparing(Booking::getDateBooking, Comparator.nullsFirst(LocalDate::compareTo)).thenComparingInt(Booking::getId));
		FxTableUtils.setFixedWidth(dateCol, DATE_COLUMN_WIDTH);
		purposeCol = createPurposeColumn();
		categoryCol = createCategoryColumn();
		amountCol = TableColumnFactory.createAmountColumn(getText("UI_TABLE_AMOUNT"), Booking::getAmount);
		amountCol.setCellFactory(FxTableUtils.createAutoFitBigDecimalAmountCellFactory(booking -> booking.isPrenotification()));
		FxTableUtils.setPreferredWidth(amountCol, AMOUNT_COLUMN_MIN_WIDTH, AMOUNT_COLUMN_PREF_WIDTH);
		balanceCol = TableColumnFactory.createValueColumn(getText("UI_TABLE_BALANCE"), booking -> booking);
		balanceCol.setCellFactory(createBalanceCol());
		FxTableUtils.setPreferredWidth(balanceCol, AMOUNT_COLUMN_MIN_WIDTH, AMOUNT_COLUMN_PREF_WIDTH);
		TableColumn<Booking, Source> typeCol = createTypeColumn();

		if (parentPanel.getPageContext() == PageContext.ACCOUNTS_TRANSACTIONS) {
			TableColumn<Booking, Booking> crossAccountCol = createCrossAccountColumn();
			return List.of(selectedCol, reviewRequiredCol, dateCol, purposeCol, categoryCol, amountCol, balanceCol, typeCol, crossAccountCol);
		}

		TableColumn<Booking, String> accountCol = TableColumnFactory.createTextColumn(getText("UI_TABLE_ACCOUNT"), Booking::getAccountName, 140, 180);
		return List.of(selectedCol, reviewRequiredCol, dateCol, purposeCol, categoryCol, amountCol, balanceCol, typeCol, accountCol);
	}

	private TableColumn<Booking, Boolean> createReviewRequiredColumn() {
		String reviewRequiredText = getText("UI_TABLE_REVIEW_REQUIRED");
		Label headerSymbol = new Label(REVIEW_REQUIRED_SYMBOL);
		headerSymbol.setAccessibleText(reviewRequiredText);
		headerSymbol.setTooltip(new Tooltip(reviewRequiredText));
		TableColumn<Booking, Boolean> column = new TableColumn<>();
		column.setGraphic(headerSymbol);
		column.setCellValueFactory(data -> {
			BookingNoteDetails details = data.getValue().getNoteDetails();
			return new ReadOnlyObjectWrapper<>(details != null && details.isReviewRequired());
		});
		column.setCellFactory(tableColumn -> new TableCell<>() {
			@Override
			protected void updateItem(Boolean reviewRequired, boolean empty) {
				super.updateItem(reviewRequired, empty);
				setText(!empty && Boolean.TRUE.equals(reviewRequired) ? REVIEW_REQUIRED_SYMBOL : null);
				setAlignment(Pos.CENTER);
			}
		});
		FxTableUtils.setFixedWidth(column, REVIEW_REQUIRED_COLUMN_WIDTH);
		return column;
	}

	private TableColumn<Booking, Source> createTypeColumn() {
		TableColumn<Booking, Source> column = TableColumnFactory.createValueColumn(getText("UI_TABLE_BOOKING_TYPE"), booking -> booking.getSource());
		column.setCellFactory(tableColumn -> new TableCell<>() {
			private final Tooltip sourceTooltip = new Tooltip();

			@Override
			protected void updateItem(Source source, boolean empty) {
				super.updateItem(source, empty);
				Source value = empty ? null : source;
				String sourceName = value != null ? value.toString() : null;
				setText(value != null ? value.getSymbol() : null);
				sourceTooltip.setText(sourceName);
				setTooltip(value != null ? sourceTooltip : null);
				setAccessibleText(sourceName);
				setAlignment(Pos.CENTER);
			}
		});
		FxTableUtils.setFixedWidth(column, TYPE_COLUMN_WIDTH);
		return column;
	}

	private void applyCompactColumnWidths() {
		purposeCol.setMinWidth(PURPOSE_COLUMN_MIN_WIDTH);
		purposeCol.setPrefWidth(PURPOSE_COLUMN_PREF_WIDTH);
		FxTableUtils.setPreferredWidth(amountCol, AMOUNT_COLUMN_MIN_WIDTH, AMOUNT_COLUMN_PREF_WIDTH);
		FxTableUtils.setPreferredWidth(balanceCol, AMOUNT_COLUMN_MIN_WIDTH, AMOUNT_COLUMN_PREF_WIDTH);
	}

	private TableColumn<Booking, Booking> createCrossAccountColumn() {
		TableColumn<Booking, Booking> column = TableColumnFactory.createValueColumn(getText("UI_TABLE_COUNTER_ACCOUNT"), booking -> booking);
		column.setCellFactory(this::createCrossAccountCell);
		FxTableUtils.setPreferredWidth(column, 140, 180);
		return column;
	}

	private TableCell<Booking, Booking> createCrossAccountCell(TableColumn<Booking, Booking> column) {
		return new TableCell<>() {
			private final Hyperlink accountLink = new Hyperlink();

			{
				accountLink.maxWidthProperty().bind(column.widthProperty().subtract(16));
				accountLink.setOnAction(event -> {
					Booking booking = getItem();
					if (booking != null) {
						navigateToCrossBooking(booking);
					}
				});
			}

			@Override
			protected void updateItem(Booking booking, boolean empty) {
				super.updateItem(booking, empty);
				List<SplitTransfer> transfers = empty || booking == null ? List.of()
						: splitTransfers.getOrDefault(booking.getId(), List.of());
				if (!transfers.isEmpty()) {
					VBox links = new VBox(2);
					for (SplitTransfer transfer : transfers) {
						links.getChildren().add(createSplitTransferLine(booking, transfer));
					}
					setText(null);
					setGraphic(links);
					return;
				}
				if (empty || booking == null || trimToNull(booking.getCrossAccountName()) == null) {
					setText(null);
					setGraphic(null);
					return;
				}

				if (hasLinkedCrossBooking(booking)) {
					accountLink.setText(booking.getCrossAccountName());
					setText(null);
					setGraphic(accountLink);
				} else {
					setText(booking.getCrossAccountName());
					setGraphic(null);
				}
			}
		};
	}

	private HBox createSplitTransferLine(Booking parent, SplitTransfer transfer) {
		BigDecimal amount = transfer.amount().abs().multiply(BigDecimal.valueOf(parent.getAmount().signum()));
		Label amountLabel = new Label(" (" + amountFormat.format(amount) + " " + transfer.currency().name() + ")");
		amountLabel.setMinWidth(Region.USE_PREF_SIZE);
		Labeled accountLabel;
		if (transfer.counterpartId() != null) {
			Hyperlink link = new Hyperlink(transfer.accountName());
			link.setPadding(Insets.EMPTY);
			link.setOnAction(event -> {
				Booking child = dbController.getByIdFull(Booking.class, transfer.bookingId());
				if (child != null) {
					navigateToCrossBooking(child);
				}
			});
			accountLabel = link;
		} else {
			accountLabel = new Label(transfer.accountName());
		}
		accountLabel.setMinWidth(0);
		accountLabel.setMaxWidth(Double.MAX_VALUE);
		accountLabel.setTooltip(new Tooltip(transfer.accountName() + amountLabel.getText()));
		HBox.setHgrow(accountLabel, Priority.ALWAYS);
		HBox line = new HBox(accountLabel, amountLabel);
		line.setAlignment(Pos.CENTER_LEFT);
		return line;
	}

	private TableColumn<Booking, String> createCategoryColumn() {
		TableColumn<Booking, String> column = TableColumnFactory.createTextColumn(getText("UI_LABEL_CATEGORY"), this::getCategoryFullName, 140, 180);
		column.setCellFactory(tableColumn -> new TableCell<>() {
			@Override
			protected void updateItem(String categoryName, boolean empty) {
				super.updateItem(categoryName, empty);
				setText(empty ? null : categoryName);
				setTooltip(empty ? null : createCategoryTooltip(getBookingFromRow()));
			}

			private Booking getBookingFromRow() {
				return getTableRow() != null ? getTableRow().getItem() : null;
			}
		});
		return column;
	}

	private Tooltip createCategoryTooltip(Booking booking) {
		if (booking == null || trimToNull(getCategoryFullName(booking)) == null) {
			return null;
		}
		String tooltipText = getCategoryRuleTooltipText(booking);
		return tooltipText != null ? new Tooltip(tooltipText) : null;
	}

	private String getCategoryRuleTooltipText(Booking booking) {
		if (booking.getCategoryRuleId() != null && booking.getCategoryRuleId() > 0) {
			return trimToNull(booking.getCategoryRuleName());
		}
		return getText("UI_BOOKING_CATEGORY_MANUAL_ASSIGNMENT");
	}

	private boolean hasLinkedCrossBooking(Booking booking) {
		return booking.getCrossAccountId() != null && booking.getCrossAccountId() > 0
				&& booking.getCrossBookingId() != null && booking.getCrossBookingId() > 0;
	}

	private void navigateToCrossBooking(Booking booking) {
		if (!hasLinkedCrossBooking(booking)) {
			return;
		}

		BankAccount crossAccount = dbController.getById(BankAccount.class, booking.getCrossAccountId());
		if (crossAccount == null) {
			return;
		}

		if (crossAccount.getAccountType() == AccountType.DEPOT) {
			GuiContext.showLinkedStockTransaction(booking);
		} else if (parentPanel instanceof AccountsTransactionsOverviewPanel accountsPanel) {
			accountsPanel.getAccountListPanel().selectAccount(crossAccount);
			selectBookingById(booking.getCrossBookingId());
		}
	}

	private void configureDefaultSorting() {
		dateCol.setSortType(TableColumn.SortType.DESCENDING);
		tableView.getSortOrder().setAll(Arrays.asList(dateCol));
		tableView.sort();
	}

	private Callback<TableColumn<Booking, Booking>, TableCell<Booking, Booking>> createBalanceCol() {
		return column -> new javafx.scene.control.TableCell<>() {
			private final Text textNode = FxTableUtils.createAmountText();

			@Override
			protected void updateItem(Booking item, boolean empty) {
				super.updateItem(item, empty);
				FxTableUtils.clearAmountStyleClasses(this, textNode);
				setAlignment(Pos.CENTER_RIGHT);

				BigDecimal balance = empty || item == null || item.isPrenotification() || filterActive ? null : item.getBalance();
				if (balance == null) {
					setText(null);
					setGraphic(null);
					setStyle(null);
					return;
				}
				formatBalanceText(this, textNode, balance);
			}

			@Override
			public void updateSelected(boolean selected) {
				super.updateSelected(selected);
				Booking booking = getItem();
				BigDecimal balance = booking == null || booking.isPrenotification() || filterActive ? null : booking.getBalance();
				if (balance != null) {
					FxTableUtils.applyAmountTextStyle(textNode, balance);
				}
			}
		};
	}

	private void formatBalanceText(TableCell<Booking, Booking> tableCell, Text textNode, BigDecimal balance) {
		final HBox graphic = FxTableUtils.createAmountGraphic(textNode);
		textNode.setText(amountFormat.format(balance));
		FxTableUtils.applyAmountTextStyle(textNode, balance);
		FxTableUtils.ensureColumnFitsText(tableCell.getTableColumn(), textNode);
		tableCell.setText(null);
		tableCell.setGraphic(graphic);
		FxTableUtils.addAmountStyleClass(balance, false, tableCell, textNode);
	}

	@Override
	protected void updateRowStyle(TableRow<Booking> row, Booking booking) {
		int transfers = booking == null ? 0 : splitTransfers.getOrDefault(booking.getId(), List.of()).size();
		double height = Math.max(70, 12 + transfers * 28);
		row.setMinHeight(height);
		row.setPrefHeight(height);
		row.setMaxHeight(height);
		row.getStyleClass().removeAll(BOOKING_PRENOTIFICATION);
		if (booking != null && booking.isPrenotification()) {
			row.getStyleClass().add(BOOKING_PRENOTIFICATION);
		}
	}

	@Override
	protected Predicate<Booking> createFilterPredicate(String filter) {
		FilterChoice<TransactionFilter.BookingState> bookingState = bookingStateFilter.getValue();
		TransactionFilter.Criteria criteria = new TransactionFilter.Criteria(filter, filterDate(dateFromFilter), filterDate(dateToFilter),
				amountFromFilterValue, amountToFilterValue, getSelectedFilterValue(categoryFilter),
				bookingState != null ? bookingState.value() : TransactionFilter.BookingState.ALL);
		return TransactionFilter.createPredicate(criteria);
	}

	@Override
	protected boolean matchesFilter(Booking booking, String filter) {
		return createFilterPredicate(filter).test(booking);
	}

	private TableColumn<Booking, Booking> createPurposeColumn() {
		TableColumn<Booking, Booking> column = TableColumnFactory.createValueColumn(getText("UI_TABLE_PURPOSE"), booking -> booking);
		column.setCellFactory(this::createPurposeCell);
		FxTableUtils.setPreferredWidth(column, PURPOSE_COLUMN_MIN_WIDTH, PURPOSE_COLUMN_PREF_WIDTH);
		return column;
	}

	private TableCell<Booking, Booking> createPurposeCell(TableColumn<Booking, Booking> column) {
		return new TableCell<>() {
			private final Label recipientLabel = new Label();
			private final Label purposeLabel = new Label();
			private final ReadOnlyStringWrapper purposeText = new ReadOnlyStringWrapper();
			private final VBox graphic = new VBox(2, recipientLabel, purposeLabel);

			{
				recipientLabel.setStyle("-fx-font-weight: bold;");
				recipientLabel.setWrapText(true);
				purposeLabel.setWrapText(true);
				purposeLabel.textProperty().bind(BookingPurposeDisplay.text(purposeText));
				recipientLabel.maxWidthProperty().bind(column.widthProperty().subtract(16));
				purposeLabel.maxWidthProperty().bind(column.widthProperty().subtract(16));
				setContentDisplay(javafx.scene.control.ContentDisplay.GRAPHIC_ONLY);
				setAlignment(Pos.CENTER_LEFT);
			}

			@Override
			protected void updateItem(Booking booking, boolean empty) {
				super.updateItem(booking, empty);
				String recipientName = empty || booking == null ? null : trimToNull(getRecipientName(booking));
				String purpose = empty || booking == null ? null : trimToNull(booking.getPurpose());

				if (recipientName == null && purpose == null) {
					setGraphic(null);
					return;
				}

				recipientLabel.setText(recipientName);
				FxNodeSupport.setVisibleManaged(recipientLabel, recipientName != null);
				purposeText.set(purpose);
				FxNodeSupport.setVisibleManaged(purposeLabel, purpose != null);
				setGraphic(graphic);
			}
		};
	}

	private String getRecipientName(Booking booking) {
		return booking.getRecipient() != null ? booking.getRecipient().getName() : null;
	}

	private String getCategoryFullName(Booking booking) {
		return booking.getCategory() != null ? booking.getCategory().getFullName() : null;
	}

	void handleBookingSelection(Booking booking) {
		log.log(Level.INFO, () -> getText("LOG_BOOKING_SELECTED", booking.getId()));

		Recipient recipient = dbController.getByIdFull(Recipient.class, booking.getRecipientId());
		booking.setRecipient(recipient);
		parentPanel.getTransactionDetailPanel().updatePanelFieldValues(booking);

		if (parentPanel instanceof AccountsTransactionsOverviewPanel parent) {
			parent.enableTransactionDetailPanel();
		}
	}

	public void updateModelBooking(List<Booking> bookingList) {
		replaceBookingItems(bookingList);
	}

	public void clearBookingSelection() {
		tableView.getSelectionModel().clearSelection();
	}

	public void updatePanelBorder(String title) {
		setPanelTitle(title);
	}

	public void reload() {
		if (parentPanel.getPageContext() == PageContext.ALL_TRANSACTIONS) {
			replaceBookingItems(bookingService.getAllBookings());
		}
	}

	void refreshAfterAdditionalNoteChange() {
		applyFilter();
		tableView.refresh();
	}

	public boolean selectBookingById(Integer bookingId) {
		if (bookingId == null || bookingId <= 0) {
			return false;
		}

		Booking bookingToSelect = masterData.stream()
				.filter(candidate -> candidate.getId() == bookingId)
				.findFirst()
				.orElse(null);
		if (bookingToSelect == null) {
			return false;
		}

		applyFilter();
		if (!filteredData.contains(bookingToSelect)) {
			resetFilters();
		}
		tableView.getSelectionModel().select(bookingToSelect);
		tableView.scrollTo(bookingToSelect);
		return true;
	}

	private void replaceBookingItems(List<Booking> bookingList) {
		splitTransfers.clear();
		if (parentPanel.getPageContext() == PageContext.ACCOUNTS_TRANSACTIONS) {
			for (SplitTransfer transfer : dbController.getSplitTransfers(bookingList.stream().map(booking -> booking.getId()).toList())) {
				splitTransfers.computeIfAbsent(transfer.parentId(), ignored -> new ArrayList<>()).add(transfer);
			}
		}
		tableView.setFixedCellSize(splitTransfers.values().stream().anyMatch(transfers -> transfers.size() > 2) ? -1 : 70);
		BookingRunningBalanceCalculator.applyTo(bookingList);
		applyCompactColumnWidths();
		replaceItems(bookingList);
		updateTransactionCount();
		refreshFilterChoices();
		tableView.refresh();
	}

	/**
	 * Places the transaction count right-aligned next to the panel title.
	 */
	private void configureTransactionCountLabel() {
		transactionCountLabel.setAlignment(Pos.CENTER_RIGHT);
		setPanelTitleRightNode(transactionCountLabel);
	}

	/**
	 * Shows the number of transactions of the current account (or of all accounts) in the title row.
	 * As soon as a filter is active, the number of the filtered transactions is shown and marked
	 * as filtered.
	 */
	private void updateTransactionCount() {
		int transactionCount = filterActive ? filteredData.size() : masterData.size();
		FxNodeSupport.setVisibleManaged(transactionCountLabel, filterActive || transactionCount > 0);
		String messageKey = filterActive ? "UI_PANEL_TRANSACTIONS_COUNT_FILTERED" : "UI_PANEL_TRANSACTIONS_COUNT";
		transactionCountLabel.setText(getText(messageKey, transactionCount));
	}

	private void updateSaldoLabel() {
		BigDecimal saldo = filteredData.stream()
				.filter(booking -> !booking.isPrenotification())
				.map(Booking::getAmount)
				.filter(Objects::nonNull)
				.reduce(BigDecimal.ZERO, BigDecimal::add);
		saldoValueLabel.setText(amountFormat.format(saldo));
		FxTableUtils.clearAmountStyleClasses(saldoValueLabel);
		FxTableUtils.addAmountStyleClass(saldo, false, saldoValueLabel);
		saldoValueLabel.setStyle(saldo.signum() == 0 ? "" : "-fx-text-fill: " + FxTableUtils.amountCssColor(saldo) + ";");
	}

	/**
	 * Aligns a footer column to the corresponding table column. Only the preferred width is
	 * bound, because a minimum width that follows the table column would enlarge the minimum
	 * width of the whole panel and the panel would no longer fit into a narrow window.
	 */
	private <T> void bindFooterColumnWidth(GridPane footer, TableColumn<Booking, T> column) {
		ColumnConstraints constraints = new ColumnConstraints();
		constraints.prefWidthProperty().bind(column.widthProperty());
		footer.getColumnConstraints().add(constraints);
	}

	private record FilterChoice<T>(T value, String label) {

		@Override
		public String toString() {
			return label;
		}
	}
}
