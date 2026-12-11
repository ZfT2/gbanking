package de.zft2.gbanking.gui;

import static de.zft2.gbanking.service.ServiceStubbingUtil.createWithServices;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import de.zft2.gbanking.BaseMessages;
import de.zft2.gbanking.db.TestDatabaseExtension;
import de.zft2.gbanking.gui.enu.AccountGrouping;
import de.zft2.gbanking.gui.enu.PageContext;
import de.zft2.gbanking.gui.panel.overview.CategoryOverviewPanel;
import de.zft2.gbanking.service.BankingCapabilityService;
import de.zft2.gbanking.service.GBankingService;
import de.zft2.gbanking.service.ServiceRegistry;
import javafx.event.Event;
import javafx.scene.Scene;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.RadioMenuItem;
import javafx.scene.control.TabPane;

class GBankingMenuBarTest implements BaseMessages {

	@RegisterExtension
	static final TestDatabaseExtension database = new TestDatabaseExtension();

	private final GBankingGui gui = mock(GBankingGui.class);
	private final GBankingService bankingService = mock(GBankingService.class);
	private final BankingCapabilityService capabilities = mock(BankingCapabilityService.class);

	@AfterEach
	void clearDependencyServices() {
		ServiceRegistry.resetServices();
		JavaFxTestSupport.runFx(() -> GuiLayoutState.initialize(new HashMap<>()));
	}

	@Test
	void groupingMenuShouldUseTheSharedViewSetting() {
		JavaFxTestSupport.runFx(() -> {
			AccountGrouping previous = GuiLayoutState.accountGroupingProperty().get();
			try {
				GBankingMenuBar bar = createWithServices(() -> new GBankingMenuBar(gui), bankingService, capabilities);
				Menu menu = findMenu(findMenu(bar.getMenus(), "UI_MENU_VIEW").getItems(), "UI_MENU_VIEW_ACCOUNT_GROUPING");
				RadioMenuItem type = (RadioMenuItem) menu.getItems().get(1);
				type.fire();
				assertEquals(AccountGrouping.TYPE, GuiLayoutState.accountGroupingProperty().get());
				GuiLayoutState.accountGroupingProperty().set(AccountGrouping.BANK);
				Event.fireEvent(menu, new Event(Menu.ON_SHOWING));
				assertTrue(((RadioMenuItem) menu.getItems().get(2)).isSelected());
			} finally {
				GuiLayoutState.accountGroupingProperty().set(previous);
			}
		});
	}

	@Test
	void editMenuShouldGroupAdministrationViewsAndEmphasizeAccounts() {
		JavaFxTestSupport.runFx(() -> {
			GBankingMenuBar menuBar = createWithServices(() -> new GBankingMenuBar(gui), bankingService, capabilities);
			Menu editMenu = findMenu(menuBar.getMenus(), "UI_MENU_EDIT");
			Menu administrationMenu = findMenu(editMenu.getItems(), "UI_MENU_EDIT_ADMINISTRATION");

			assertEquals(List.of(getText("UI_MENU_EDIT_ALL_ACCOUNTS"),
					getText("UI_MENU_EDIT_ALL_STOCK_PORTFOLIOS"), getText("UI_MENU_EDIT_ALL_SECURITIES"),
					getText("UI_MENU_EDIT_ALL_TRANSACTIONS")),
					administrationMenu.getItems().stream().map(MenuItem::getText).toList());
			MenuItem accounts = editMenu.getItems().stream()
					.filter(item -> getText("UI_MENU_EDIT_ACCOUNTS").equals(item.getText()))
					.findFirst().orElseThrow();
			assertTrue(accounts.getStyleClass().contains("gbanking-emphasized-menu-item"));
			Menu editRules = findMenu(editMenu.getItems(), "UI_MENU_RULES");
			assertEquals(List.of(getText("UI_MENU_EDIT_CATEGORIES"), getText("UI_AUTO_REBOOKINGS"), getText("UI_AUTO_SPLITS")),
					editRules.getItems().stream().map(item -> item.getText()).toList());
			assertFalse(editMenu.getItems().stream().anyMatch(item -> getText("UI_AUTO_REBOOKINGS").equals(item.getText())));
			assertFalse(editMenu.getItems().stream().anyMatch(item -> getText("UI_AUTO_SPLITS").equals(item.getText())));
			Menu rulesMenu = findMenu(findMenu(menuBar.getMenus(), "UI_MENU_EXECUTE").getItems(), "UI_MENU_RULES");
			assertTrue(findMenu(menuBar.getMenus(), "UI_MENU_EXECUTE").getItems().stream()
					.anyMatch(item -> getText("UI_MENU_EXECUTE_ASSIGN_CANCELLATIONS").equals(item.getText())));
			assertEquals(List.of(getText("UI_MENU_APPLY_AUTO_REBOOKING_RULES"), getText("UI_MENU_APPLY_AUTO_SPLIT_RULES")),
					rulesMenu.getItems().stream().map(item -> item.getText()).toList());
			Menu viewMenu = findMenu(menuBar.getMenus(), "UI_MENU_VIEW");
			assertTrue(viewMenu.getItems().stream().anyMatch(item ->
					getText("UI_MENU_VIEW_ONLY_SECURITIES_WITH_HOLDINGS").equals(item.getText())));
		});
	}

	@ParameterizedTest
	@ValueSource(ints = {0, 1})
	void categoryEntriesShouldActivateTheRequestedTabRegardlessOfSavedSelection(int savedTab) {
		JavaFxTestSupport.runFx(() -> {
			GuiLayoutState.initialize(new HashMap<>(Map.of("layout.tab.categories.main", Integer.toString(savedTab))));
			CategoryOverviewPanel panel = new CategoryOverviewPanel();
			new Scene(panel, 1500, 1000);
			panel.applyCss();
			panel.layout();
			TabPane tabs = (TabPane) panel.lookup(".tab-pane");
			assertEquals(savedTab, tabs.getSelectionModel().getSelectedIndex());
			when(gui.activateOverview(PageContext.CATEGORIES)).thenReturn(panel);
			doCallRealMethod().when(gui).activateCategories(anyBoolean());
			GBankingMenuBar bar = createWithServices(() -> new GBankingMenuBar(gui), bankingService, capabilities);
			Menu edit = findMenu(bar.getMenus(), "UI_MENU_EDIT");
			Menu rules = findMenu(edit.getItems(), "UI_MENU_RULES");
			MenuItem categories = edit.getItems().stream()
					.filter(item -> getText("UI_MENU_EDIT_CATEGORIES").equals(item.getText())).findFirst().orElseThrow();
			rules.getItems().get(0).fire();
			assertEquals(getText("UI_TAB_CATEGORY_RULES"), tabs.getSelectionModel().getSelectedItem().getText());
			categories.fire();
			assertEquals(getText("UI_TAB_CATEGORIES"), tabs.getSelectionModel().getSelectedItem().getText());
			rules.getItems().get(0).fire();
			assertEquals(getText("UI_TAB_CATEGORY_RULES"), tabs.getSelectionModel().getSelectedItem().getText());
			verify(gui, times(3)).activateOverview(PageContext.CATEGORIES);
		});
	}

	@Test
	void fileMenuShouldGroupStockCsvImportAndPortfolioPerformanceExports() {
		JavaFxTestSupport.runFx(() -> {
			GBankingMenuBar menuBar = createWithServices(() -> new GBankingMenuBar(gui), bankingService, capabilities);
			Menu fileMenu = findMenu(menuBar.getMenus(), "UI_MENU_FILE");
			Menu importMenu = findMenu(fileMenu.getItems(), "UI_MENU_FILE_IMPORT");
			Menu importStockMenu = findMenu(importMenu.getItems(), "UI_MENU_FILE_STOCK_PORTFOLIOS");
			assertEquals(List.of(getText("UI_MENU_FILE_CSV_FORMATS"), getText("UI_MENU_FILE_PP_XML")),
					importStockMenu.getItems().stream().map(MenuItem::getText).toList());

			Menu exportMenu = findMenu(fileMenu.getItems(), "UI_MENU_FILE_EXPORT");
			Menu exportStockMenu = findMenu(exportMenu.getItems(), "UI_MENU_FILE_STOCK_PORTFOLIOS");
			Menu portfolioPerformance = findMenu(exportStockMenu.getItems(), "UI_MENU_FILE_PORTFOLIO_PERFORMANCE");
			assertEquals(List.of(getText("UI_MENU_FILE_PP_PORTFOLIO_TRANSACTIONS"),
					getText("UI_MENU_FILE_PP_ACCOUNT_TRANSACTIONS"), getText("UI_MENU_FILE_PP_SECURITIES"),
					getText("UI_MENU_FILE_PP_PRICES")),
					portfolioPerformance.getItems().stream().map(MenuItem::getText).toList());
		});
	}

	private Menu findMenu(List<? extends MenuItem> items, String messageKey) {
		return items.stream().filter(Menu.class::isInstance).map(Menu.class::cast)
				.filter(menu -> getText(messageKey).equals(menu.getText())).findFirst().orElseThrow();
	}
}
