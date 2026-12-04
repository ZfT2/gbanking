package de.zft2.gbanking.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.LocalDate;
import java.time.Month;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.enu.AccountState;
import de.zft2.gbanking.db.dao.enu.AccountType;
import de.zft2.gbanking.db.dao.enu.Currency;
import de.zft2.gbanking.db.dao.enu.Source;
import de.zft2.gbanking.db.dao.stock.StockPortfolio;
import de.zft2.gbanking.db.dao.stock.StockPortfolioSettlementAccount;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.service.stock.StockPortfolioAdministrationService;
import de.zft2.gbanking.service.stock.StockPortfolioAdministrationService.PortfolioSaveRequest;
import de.zft2.gbanking.testdata.TestDataFactory;

class StockPortfolioAdministrationServiceTest extends DBControllerIntegrationBaseTest {

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void shouldCreateAndEditOfflinePortfolioWithSettlementHistory(boolean sameStart) {
		BankAccount firstSettlement = createAccount("Verrechnung A", AccountType.CURRENT_ACCOUNT);
		BankAccount secondSettlement = createAccount("Verrechnung B", AccountType.DEPOT_ACCOUNT);
		StockPortfolioAdministrationService service = new StockPortfolioAdministrationService();
		LocalDate openedAt = LocalDate.of(2026, Month.JANUARY, 2);
		LocalDate initialValidFrom = openedAt.plusDays(1);

		var created = service.save(request(null, "Offline-Depot", firstSettlement.getId(), openedAt, initialValidFrom));
		int firstRelationId = db.getById(StockPortfolio.class, created.portfolioId()).getCurrentSettlementRelationId();

		BankAccount depotAccount = db.getById(BankAccount.class, created.accountId());
		assertEquals(AccountType.DEPOT, depotAccount.getAccountType());
		assertEquals(Source.MANUELL, depotAccount.getSource());
		assertTrue(depotAccount.isOfflineAccount());
		assertEquals(firstSettlement.getId(), created.settlementAccountId());
		assertEquals(openedAt, created.openedAt());
		assertEquals(initialValidFrom, created.settlementValidFrom());

		LocalDate changeDate = sameStart ? initialValidFrom : LocalDate.of(2026, Month.SEPTEMBER, 16);
		var edited = service.save(request(created.portfolioId(), "Depot geändert", secondSettlement.getId(),
				openedAt, changeDate));

		assertEquals("Depot geändert", edited.name());
		assertEquals(secondSettlement.getId(), edited.settlementAccountId());
		StockPortfolio portfolio = db.getById(StockPortfolio.class, edited.portfolioId());
		var relations = db.getAllByParent(StockPortfolioSettlementAccount.class, edited.portfolioId());
		assertEquals(sameStart ? 1 : 2, relations.size());
		assertEquals(sameStart ? null : changeDate,
				db.getById(StockPortfolioSettlementAccount.class, firstRelationId).getValidTo());
		assertEquals(changeDate, edited.settlementValidFrom());
		assertEquals(secondSettlement.getId(), db.getById(StockPortfolioSettlementAccount.class,
				portfolio.getCurrentSettlementRelationId()).getAccountId());
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void failedAssignmentInsertShouldRollBackPortfolioAndAccountWrites(boolean create) throws Exception {
		BankAccount firstSettlement = createAccount("Verrechnung A", AccountType.CURRENT_ACCOUNT);
		BankAccount secondSettlement = createAccount("Verrechnung B", AccountType.DEPOT_ACCOUNT);
		StockPortfolioAdministrationService service = new StockPortfolioAdministrationService();
		LocalDate openedAt = LocalDate.of(2026, Month.JANUARY, 2);
		var original = service.save(request(null, "Original", firstSettlement.getId(), openedAt, openedAt));
		int relationId = db.getById(StockPortfolio.class, original.portfolioId()).getCurrentSettlementRelationId();
		int accountsBefore = db.getAll(BankAccount.class).size();
		var changed = request(create ? null : original.portfolioId(), "Changed", secondSettlement.getId(),
				openedAt, openedAt.plusDays(1), openedAt.plusYears(1));
		try (var statement = DBController.getConnection().createStatement()) {
			statement.execute("""
					CREATE TRIGGER reject_test_settlement BEFORE INSERT ON stockPortfolioSettlementAccount
					BEGIN SELECT RAISE(FAIL, 'simulated settlement write failure'); END
					""");
			try {
				assertThrows(GBankingException.class, () -> service.save(changed));
			} finally {
				statement.execute("DROP TRIGGER reject_test_settlement");
			}
		}
		assertEquals(accountsBefore, db.getAll(BankAccount.class).size());
		assertEquals(1, db.getAll(StockPortfolio.class).size());
		assertEquals(1, db.getAll(StockPortfolioSettlementAccount.class).size());
		assertEquals(original, service.getPortfolios().get(0));
		assertEquals(relationId,
				db.getById(StockPortfolio.class, original.portfolioId()).getCurrentSettlementRelationId());
		assertNull(db.getById(StockPortfolioSettlementAccount.class, relationId).getValidTo());
	}

	private PortfolioSaveRequest request(Integer portfolioId, String name, int settlementAccountId,
			LocalDate openedAt, LocalDate validFrom) {
		return request(portfolioId, name, settlementAccountId, openedAt, validFrom, null);
	}

	private PortfolioSaveRequest request(Integer portfolioId, String name, int settlementAccountId,
			LocalDate openedAt, LocalDate validFrom, LocalDate closedAt) {
		return new PortfolioSaveRequest(portfolioId, name, "Max Mustermann", null, null, "4711", null,
				"Testbank", null, null, Currency.EUR, AccountState.ACTIVE, true, openedAt, closedAt,
				settlementAccountId, validFrom);
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void closureShouldUseTheDepotAccountWithOrWithoutTheLegacyColumn(boolean legacy) throws Exception {
		if (legacy) {
			installLegacyClosure();
		}
		try {
			BankAccount settlement = createAccount("Settlement", AccountType.CURRENT_ACCOUNT);
			settlement.setClosedAt(LocalDate.of(2024, Month.JANUARY, 1));
			db.insertOrUpdate(settlement);
			StockPortfolioAdministrationService service = new StockPortfolioAdministrationService();
			LocalDate openedAt = LocalDate.of(2025, Month.JANUARY, 1);
			LocalDate closedAt = openedAt.plusYears(1);
			var details = service.save(request(null, "Depot", settlement.getId(), openedAt, openedAt, closedAt));
			BankAccount account = db.getById(BankAccount.class, details.accountId());
			assertEquals(closedAt, account.getClosedAt());
			assertEquals(closedAt, details.closedAt());
			assertEquals(AccountState.ACTIVE, account.getAccountState());
			StockPortfolio portfolio = db.getById(StockPortfolio.class, details.portfolioId());
			portfolio.setOpenedAt(closedAt.minusDays(1));
			db.insertOrUpdate(portfolio);
			details = service.save(request(details.portfolioId(), "Depot", settlement.getId(),
					openedAt.minusYears(1), openedAt, closedAt.minusDays(2)));
			assertEquals(closedAt.minusDays(2), details.closedAt());
			details = service.save(request(details.portfolioId(), "Depot", settlement.getId(),
					closedAt, closedAt, closedAt.plusYears(1)));
			assertEquals(closedAt, details.openedAt());
			account.setClosedAt(closedAt.plusDays(2));
			db.insertOrUpdate(account);
			assertEquals(closedAt.plusDays(2), service.getPortfolios().get(0).closedAt());
			account.setClosedAt(null);
			db.insertOrUpdate(account);
			assertNull(service.getPortfolios().get(0).closedAt());
			service.save(request(details.portfolioId(), "Depot", settlement.getId(), openedAt, openedAt, closedAt));
			assertNull(service.save(request(details.portfolioId(), "Depot", settlement.getId(), openedAt, openedAt)).closedAt());
			assertNull(db.getById(BankAccount.class, details.accountId()).getClosedAt());
		} finally {
			if (legacy) {
				try (var statement = DBController.getConnection().createStatement()) {
					statement.execute("DROP TRIGGER sync_stockportfolio_closure_insert");
					statement.execute("DROP TRIGGER sync_stockportfolio_closure_update");
					statement.execute("DROP TRIGGER sync_bankaccount_stockportfolio_closure_update");
					statement.execute("ALTER TABLE stockPortfolio DROP COLUMN closedAt");
				}
			}
		}
	}

	private void installLegacyClosure() throws Exception {
		try (var statement = DBController.getConnection().createStatement()) {
			statement.execute("""
					ALTER TABLE stockPortfolio ADD COLUMN closedAt TEXT
					CHECK (closedAt IS NULL OR openedAt < closedAt)
					""");
			statement.execute("""
					CREATE TRIGGER sync_stockportfolio_closure_insert AFTER INSERT ON stockPortfolio BEGIN
					  UPDATE bankAccount SET closedAt = COALESCE(NEW.closedAt, closedAt) WHERE id = NEW.account_id;
					  UPDATE stockPortfolio SET closedAt = (SELECT closedAt FROM bankAccount WHERE id = NEW.account_id)
					  WHERE id = NEW.id;
					END
					""");
			statement.execute("""
					CREATE TRIGGER sync_stockportfolio_closure_update AFTER UPDATE OF closedAt ON stockPortfolio BEGIN
					  UPDATE bankAccount SET closedAt = NEW.closedAt
					  WHERE id = NEW.account_id AND closedAt IS NOT NEW.closedAt;
					END
					""");
			statement.execute("""
					CREATE TRIGGER sync_bankaccount_stockportfolio_closure_update AFTER UPDATE OF closedAt ON bankAccount BEGIN
					  UPDATE stockPortfolio SET closedAt = NEW.closedAt
					  WHERE account_id = NEW.id AND closedAt IS NOT NEW.closedAt;
					END
					""");
		}
	}

	private BankAccount createAccount(String name, AccountType accountType) {
		BankAccount account = TestDataFactory.createSampleAccount(null);
		account.setAccountName(name);
		account.setAccountType(accountType);
		account.setSource(Source.MANUELL);
		account.setAccountState(AccountState.ACTIVE);
		account.setBaseCurrency(Currency.EUR);
		account.setNumber(name);
		return db.insertOrUpdate(account);
	}
}
