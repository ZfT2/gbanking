package de.zft2.gbanking.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Month;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import de.zft2.gbanking.db.dao.BankAccess;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.BankAccountBalanceSnapshot;
import de.zft2.gbanking.db.dao.BankAccountIdentifier;
import de.zft2.gbanking.db.dao.BankAccountLimit;
import de.zft2.gbanking.db.dao.BankAccountRetrievalStatus;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.enu.AccountIdentifierType;
import de.zft2.gbanking.db.dao.enu.AccountType;
import de.zft2.gbanking.db.dao.enu.AccountRetrievalStatus;
import de.zft2.gbanking.db.dao.enu.Currency;
import de.zft2.gbanking.db.dao.enu.Source;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.testdata.TestDataFactory;

class DBControllerBankAccountTest extends DBControllerIntegrationBaseTest {

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void sharedIdentifiersShouldKeepCashAndPortfolioSeparate(boolean portfolioFirst) {
		BankAccount cash = TestDataFactory.createSampleAccount(null);
		cash.setAccountType(AccountType.CURRENT_ACCOUNT);
		BankAccount depot = TestDataFactory.createSampleAccount(null);
		depot.setAccountType(AccountType.DEPOT);
		depot.setIban(cash.getIban());
		depot.setBlz(cash.getBlz());
		depot.setNumber(cash.getNumber());
		db.insertOrUpdate(portfolioFirst ? depot : cash);
		db.insertOrUpdate(portfolioFirst ? cash : depot);
		assertNotEquals(cash.getId(), depot.getId());
		int cashId = cash.getId();
		int depotId = depot.getId();
		cash.setId(0);
		cash.setSubnumber(null);
		depot.setId(0);
		db.insertOrUpdate(cash);
		db.insertOrUpdate(depot);
		assertEquals(cashId, cash.getId());
		assertEquals(depotId, depot.getId());
		assertEquals(2, db.getAll(BankAccount.class).size());
		Map<String, Integer> ids = db.getCrossAccountsIdsByIbanOrNumber();
		assertEquals(cashId, ids.get(cash.getIban()));
		assertEquals(cashId, ids.get(cash.getBlz() + "/" + cash.getNumber()));
		assertEquals(cashId, ids.get(cash.getNumber()));
		BankAccount ambiguous = db.getById(BankAccount.class, cashId);
		ambiguous.setId(0);
		ambiguous.setAccountType(AccountType.UNKNOWN_ACCOUNT);
		assertThrows(GBankingException.class, () -> db.insertOrUpdate(ambiguous));
		assertEquals(2, db.getAll(BankAccount.class).size());
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void balanceSnapshotsShouldOnlyCoalesceConsecutiveIdenticalObservations(boolean dated) {
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		BankAccount other = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		LocalDate bankDate = dated ? LocalDate.of(2026, 12, 1) : null;
		LocalDateTime firstTime = LocalDateTime.of(2026, 12, 5, 10, 0);
		BankAccountBalanceSnapshot first = new BankAccountBalanceSnapshot(account.getId(), 10000, "READY", "FINTS", bankDate, firstTime);
		db.recordBankAccountBalanceSnapshot(first);
		BankAccountBalanceSnapshot repeated = new BankAccountBalanceSnapshot(account.getId(), 10000, "READY", "FINTS",
				bankDate, firstTime.plusHours(1));
		db.recordBankAccountBalanceSnapshot(repeated);
		assertEquals(List.of(repeated), db.getBankAccountBalanceSnapshots(account.getId()));
		db.recordBankAccountBalanceSnapshot(new BankAccountBalanceSnapshot(other.getId(), 10000, "READY", "FINTS", bankDate, firstTime));
		db.recordBankAccountBalanceSnapshot(new BankAccountBalanceSnapshot(account.getId(), 12000, "READY", "FINTS", bankDate, firstTime.plusHours(2)));
		db.recordBankAccountBalanceSnapshot(first);
		assertEquals(List.of(10000L, 12000L, 10000L), db.getBankAccountBalanceSnapshots(account.getId()).stream()
				.map(snapshot -> snapshot.amountMinor()).toList());
		db.recordBankAccountBalanceSnapshot(new BankAccountBalanceSnapshot(account.getId(), 10000, "ITBD", "ENABLEBANKING", bankDate, firstTime));
		db.recordBankAccountBalanceSnapshot(new BankAccountBalanceSnapshot(account.getId(), 10000, "ITBD", "FINTS", bankDate, firstTime));
		db.recordBankAccountBalanceSnapshot(new BankAccountBalanceSnapshot(account.getId(), 10000, "ITBD", "FINTS",
				dated ? null : firstTime.toLocalDate(), firstTime));
		assertEquals(6, db.getBankAccountBalanceSnapshots(account.getId()).size());
		assertEquals(1, db.getBankAccountBalanceSnapshots(other.getId()).size());
		assertThrows(GBankingException.class, () -> BankAccountBalanceSnapshot.of(account, new BigDecimal("0.001"), "READY", "FINTS", null));
		assertTrue(db.delete(account, null));
		assertTrue(db.getBankAccountBalanceSnapshots(account.getId()).isEmpty());
		assertEquals(1, db.getBankAccountBalanceSnapshots(other.getId()).size());
	}

	@Test
	void accountLimitsShouldOnlyRecordChanges() {
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		BankAccount other = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		LocalDateTime firstTime = LocalDateTime.of(2026, 12, 5, 10, 0);
		BankAccountLimit daily = new BankAccountLimit("T", 100000, null, firstTime);
		db.recordBankAccountLimit(account.getId(), daily);
		db.recordBankAccountLimit(account.getId(), new BankAccountLimit("T", 100000, null, firstTime.plusDays(1)));
		db.recordBankAccountLimit(other.getId(), daily);
		assertEquals(List.of(daily), db.getBankAccountLimits(account.getId()));
		BankAccountLimit period = new BankAccountLimit("Z", 100000, 30, firstTime.plusDays(2));
		db.recordBankAccountLimit(account.getId(), period);
		db.recordBankAccountLimit(account.getId(), daily);
		assertEquals(List.of(daily, period, daily), db.getBankAccountLimits(account.getId()));
		assertTrue(db.delete(account, null));
		assertTrue(db.getBankAccountLimits(account.getId()).isEmpty());
		assertEquals(List.of(daily), db.getBankAccountLimits(other.getId()));
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"INSERT INTO bankAccountBalanceSnapshot (account_id, amountMinor, balanceType, source, retrievedAt) VALUES (?, 0, 'READY', 'FINTS', '2026-12-05T10:00:00.000')",
			"INSERT INTO bankAccountLimit (account_id, limitType, amountMinor, createdAt) VALUES (?, 'T', 100000, '2026-12-05T10:00:00.000')",
			"INSERT INTO booking (account_id, amountMinor, updatedAt) VALUES (?, 0, strftime('%Y-%m-%dT%H:%M:%f', 'now'))",
			"INSERT INTO moneytransfer (account_id, moneytransferType, moneytransferStatus, amountMinor, updatedAt) VALUES (?, 1, 1, 100, strftime('%Y-%m-%dT%H:%M:%f', 'now'))",
			"INSERT INTO moneytransfer (account_id, moneytransferType, moneytransferStatus, amountMinor, updatedAt) VALUES (?, 1, 2, 100, strftime('%Y-%m-%dT%H:%M:%f', 'now'))",
			"UPDATE bankAccount SET balanceMinor = 1234 WHERE id = ?",
			"UPDATE bankAccount SET balanceMinor = 0 WHERE id = ?"
	})
	void accountCurrencyShouldBeProtectedWhenFinancialDataExists(String dataSql) throws SQLException {
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		try (PreparedStatement statement = DBController.getConnection().prepareStatement(dataSql)) {
			statement.setInt(1, account.getId());
			statement.executeUpdate();
		}
		BankAccount stored = db.getById(BankAccount.class, account.getId());
		stored.setAccountName("Edited account");
		db.insertOrUpdate(stored);

		try (PreparedStatement statement = DBController.getConnection().prepareStatement(
				"UPDATE bankAccount SET baseCurrency = ?, balanceMinor = NULL WHERE id = ?")) {
			statement.setInt(1, Currency.USD.getDbStateId());
			statement.setInt(2, account.getId());
			SQLException exception = assertThrows(SQLException.class, () -> statement.executeUpdate());
			assertTrue(exception.getMessage().contains("bankAccount currency cannot be changed"));
		}
		stored.setBaseCurrency(Currency.USD);
		assertThrows(GBankingException.class, () -> db.insertOrUpdate(stored));

		BankAccount unchanged = db.getById(BankAccount.class, account.getId());
		assertEquals(Currency.EUR, unchanged.getBaseCurrency());
		assertEquals(stored.getBalance(), unchanged.getBalance());
		assertEquals("Edited account", unchanged.getAccountName());
	}

	@Test
	void emptyAccountCurrencyShouldRemainEditableAndFailedBulkChangesShouldBeAtomic() throws SQLException {
		BankAccount empty = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		BankAccount other = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		db.insertOrUpdate(TestDataFactory.createSampleBooking(other.getId()));
		empty.setParentAccountId(other.getId());
		empty.setBaseCurrency(Currency.USD);
		db.insertOrUpdate(empty);

		try (PreparedStatement statement = DBController.getConnection().prepareStatement(
				"UPDATE bankAccount SET baseCurrency = ? WHERE id IN (?, ?)")) {
			statement.setInt(1, Currency.JPY.getDbStateId());
			statement.setInt(2, empty.getId());
			statement.setInt(3, other.getId());
			assertThrows(SQLException.class, () -> statement.executeUpdate());
		}
		assertEquals(Currency.USD, db.getById(BankAccount.class, empty.getId()).getBaseCurrency());
		assertEquals(Currency.EUR, db.getById(BankAccount.class, other.getId()).getBaseCurrency());
	}

	@ParameterizedTest
	@ValueSource(ints = { 2, 3 })
	void accountHierarchyShouldRejectCyclesAndAllowValidChanges(int cycleLength) throws Exception {
		List<BankAccount> accounts = new ArrayList<>();
		for (int index = 0; index <= cycleLength; index++) {
			BankAccount account = TestDataFactory.createSampleAccount(null);
			account.setParentAccountId(index == 0 ? null : accounts.get(index - 1).getId());
			accounts.add(db.insertOrUpdate(account));
		}
		BankAccount child = accounts.get(1);
		BankAccount leaf = accounts.get(cycleLength);
		try (PreparedStatement statement = DBController.getConnection().prepareStatement("UPDATE bankAccount SET parentAccount_id = ? WHERE id = ?")) {
			statement.setInt(1, leaf.getId());
			statement.setInt(2, child.getId());
			SQLException exception = assertThrows(SQLException.class, () -> statement.executeUpdate());
			assertTrue(exception.getMessage().contains("invalid bankAccount data"));
		}
		assertEquals(child.getParentAccountId(), db.getById(BankAccount.class, child.getId()).getParentAccountId());
		child.setAccountName("Edited child");
		db.insertOrUpdate(child);
		assertEquals("Edited child", db.getById(BankAccount.class, child.getId()).getAccountName());
		leaf.setParentAccountId(accounts.get(0).getId());
		db.insertOrUpdate(leaf);
		assertEquals(leaf.getParentAccountId(), db.getById(BankAccount.class, leaf.getId()).getParentAccountId());
		leaf.setParentAccountId(null);
		db.insertOrUpdate(leaf);
		try (PreparedStatement statement = DBController.getConnection().prepareStatement("SELECT parentAccount_id FROM bankAccount WHERE id = ?")) {
			statement.setInt(1, leaf.getId());
			try (ResultSet rows = statement.executeQuery()) {
				assertTrue(rows.next());
				assertNull(rows.getObject(1));
			}
		}
	}

	@Test
	void accountInsertShouldRejectClosingACycleWithDeferredForeignKeys() throws Exception {
		BankAccount template = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		var connection = DBController.getConnection();
		boolean autoCommit = connection.getAutoCommit();
		connection.setAutoCommit(false);
		try (Statement settings = connection.createStatement();
				PreparedStatement insert = connection.prepareStatement("""
						INSERT INTO bankAccount (id, parentAccount_id, accountName, baseCurrency, accountType,
						  accountSource, isSEPAAccount, isOfflineAccount, accountState, createdAt, updatedAt)
						SELECT ?, ?, accountName, baseCurrency, accountType, accountSource, isSEPAAccount,
						  isOfflineAccount, accountState, createdAt, updatedAt FROM bankAccount WHERE id = ?
						""")) {
			settings.execute("PRAGMA defer_foreign_keys=ON");
			insert.setInt(1, template.getId() + 1);
			insert.setInt(2, template.getId() + 2);
			insert.setInt(3, template.getId());
			assertEquals(1, insert.executeUpdate());
			insert.setInt(1, template.getId() + 2);
			insert.setInt(2, template.getId() + 1);
			SQLException exception = assertThrows(SQLException.class, () -> insert.executeUpdate());
			assertTrue(exception.getMessage().contains("invalid bankAccount data"));
		} finally {
			connection.rollback();
			connection.setAutoCommit(autoCommit);
		}
	}

	// ------------------------------------------------------------
	// Tests - BankAccount update
	// ------------------------------------------------------------

	@Test
	void updateBankAccountSource_shouldPersistEveryAccount() {

		BankAccess ba = TestDataFactory.createSampleBankAccess("44444444");
		db.insertOrUpdate(ba);
		BankAccount acc01 = TestDataFactory.createSampleAccount(ba.getId());
		db.insertOrUpdate(acc01);

		BankAccount acc02 = TestDataFactory.createSampleAccount(ba.getId());
		db.insertOrUpdate(acc02);

		assertEquals(Source.ONLINE, acc01.getSource());
		assertEquals(Source.ONLINE, acc02.getSource());

		acc01.setSource(Source.MANUELL);
		acc02.setSource(Source.MANUELL);

		int updatedRows = db.executeSimpleUpdate(List.of(acc01, acc02),
				StatementsConfig.StatementType.UPDATE_ACCOUNT_SOURCE, null);

		assertEquals(2, updatedRows);
		assertEquals(Source.MANUELL, db.getById(BankAccount.class, acc01.getId()).getSource());
		assertEquals(Source.MANUELL, db.getById(BankAccount.class, acc02.getId()).getSource());
	}

	@Test
	void bankAccountSchema_shouldContainCreatedAtBeforeUpdatedAt() throws SQLException {

		int createdAtIndex = -1;
		int accountStateIndex = -1;
		int closedAtIndex = -1;
		int updatedAtIndex = -1;
		int createdAtNotNull = 0;
		int columnIndex = 0;

		try (Statement statement = DBController.getConnection().createStatement();
				ResultSet resultSet = statement.executeQuery("PRAGMA table_info(bankAccount)")) {
			while (resultSet.next()) {
				String columnName = resultSet.getString("name");
				if ("createdAt".equals(columnName)) {
					createdAtIndex = columnIndex;
					createdAtNotNull = resultSet.getInt("notnull");
				} else if ("updatedAt".equals(columnName)) {
					updatedAtIndex = columnIndex;
				} else if ("accountState".equals(columnName)) {
					accountStateIndex = columnIndex;
				} else if ("closedAt".equals(columnName)) {
					closedAtIndex = columnIndex;
					assertEquals(0, resultSet.getInt("notnull"));
				}
				columnIndex++;
			}
		}

		assertTrue(createdAtIndex >= 0);
		assertTrue(updatedAtIndex >= 0);
		assertEquals(1, createdAtNotNull);
		assertEquals(updatedAtIndex - 1, createdAtIndex);
		assertTrue(accountStateIndex >= 0);
		assertEquals(accountStateIndex + 1, closedAtIndex);
	}

	@Test
	void closedAtShouldSurviveAllAccountLoadsAndBeClearableWithoutLosingHistory() {
		BankAccess access = db.insertOrUpdate(TestDataFactory.createSampleBankAccess("44444444"));
		BankAccount account = TestDataFactory.createSampleAccount(access.getId());
		LocalDate date = LocalDate.of(2026, Month.SEPTEMBER, 10);
		account.setClosedAt(date);
		db.insertOrUpdate(account);
		Booking booking = db.insertOrUpdate(TestDataFactory.createSampleBooking(account.getId()));
		assertEquals(date, db.getById(BankAccount.class, account.getId()).getClosedAt());
		assertEquals(date, db.getAll(BankAccount.class).get(0).getClosedAt());
		assertEquals(date, db.getAllByParent(BankAccount.class, access.getId()).get(0).getClosedAt());
		assertEquals(date, db.getAll(BankAccount.class, "SQL_SELECT_ALL_ONLINE_BANKACCOUNTS").get(0).getClosedAt());
		account.setClosedAt(date.minusDays(1));
		db.insertOrUpdate(account);
		assertEquals(date.minusDays(1), db.getById(BankAccount.class, account.getId()).getClosedAt());
		account.setClosedAt(null);
		db.insertOrUpdate(account);
		assertNull(db.getById(BankAccount.class, account.getId()).getClosedAt());
		assertNotNull(db.getById(Booking.class, booking.getId()));
	}

	@Test
	void insertUpdateBankAccount_shouldSetCreatedAtOnce() {

		BankAccount account = TestDataFactory.createSampleAccount(null);
		account.setSessionRetrievalAt(LocalDateTime.of(2026, Month.SEPTEMBER, 10, 9, 5));
		db.insertOrUpdate(account);

		BankAccount createdAccount = db.getById(BankAccount.class, account.getId());
		assertNotNull(createdAccount.getCreatedAt());
		assertNull(createdAccount.getSessionRetrievalAt());
		LocalDate createdAt = createdAccount.getCreatedAt();

		createdAccount.setAccountName("Updated account name");
		db.insertOrUpdate(createdAccount);

		BankAccount updatedAccount = db.getById(BankAccount.class, createdAccount.getId());
		assertEquals(createdAt, updatedAccount.getCreatedAt());
		assertEquals("Updated account name", updatedAccount.getAccountName());
	}

	@Test
	void hbciAccountType_shouldSurviveInsertLoadsAndUpdates() {
		BankAccess bankAccess = db.insertOrUpdate(TestDataFactory.createSampleBankAccess("44444444"));
		BankAccount account = TestDataFactory.createSampleAccount(bankAccess.getId());
		account.setHbciAccountType(7);
		db.insertOrUpdate(account);

		BankAccount loadedAccount = db.getById(BankAccount.class, account.getId());
		assertNotNull(loadedAccount);
		assertEquals(7, loadedAccount.getHbciAccountType());

		loadedAccount.setAccountName("Updated account");
		db.insertOrUpdate(loadedAccount);
		assertEquals(7, db.getById(BankAccount.class, account.getId()).getHbciAccountType());

		loadedAccount.setHbciAccountType(9);
		db.insertOrUpdate(loadedAccount);

		assertEquals(9, db.getAll(BankAccount.class).get(0).getHbciAccountType());
		assertEquals(9, db.getAllByParent(BankAccount.class, bankAccess.getId()).get(0).getHbciAccountType());
		assertEquals(9, db.getAll(BankAccount.class, "SQL_SELECT_ALL_ONLINE_BANKACCOUNTS").get(0).getHbciAccountType());
	}

	@Test
	void providerAccountIdAndBaseCurrencyShouldSurviveAllAccessPathsAndUpdates() {
		BankAccess bankAccess = db.insertOrUpdate(TestDataFactory.createSampleBankAccess("44444444"));
		BankAccount account = TestDataFactory.createSampleAccount(bankAccess.getId());
		account.setProviderAccountId("provider-account-initial");
		account.setBaseCurrency(Currency.USD);
		db.insertOrUpdate(account);

		assertProviderFields(db.getById(BankAccount.class, account.getId()), "provider-account-initial", Currency.USD);
		assertProviderFields(findById(db.getAll(BankAccount.class), account.getId()), "provider-account-initial", Currency.USD);
		assertProviderFields(findById(db.getAllByParent(BankAccount.class, bankAccess.getId()), account.getId()),
				"provider-account-initial", Currency.USD);

		account.setProviderAccountId("provider-account-updated");
		account.setBaseCurrency(Currency.GBP);
		db.insertOrUpdate(account);

		assertProviderFields(db.getById(BankAccount.class, account.getId()), "provider-account-updated", Currency.GBP);
		assertProviderFields(findById(db.getAll(BankAccount.class), account.getId()), "provider-account-updated", Currency.GBP);
		assertProviderFields(findById(db.getAllByParent(BankAccount.class, bankAccess.getId()), account.getId()),
				"provider-account-updated", Currency.GBP);
	}

	private static void assertProviderFields(BankAccount account, String providerAccountId, Currency baseCurrency) {
		assertNotNull(account);
		assertEquals(providerAccountId, account.getProviderAccountId());
		assertEquals(baseCurrency, account.getBaseCurrency());
	}

	@Test
	void bankAccountRetrievalStatus_shouldBeInsertedUpdatedAndDeletedWithAccount() {
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		LocalDateTime firstRetrieval = LocalDateTime.of(2026, Month.JULY, 16, 10, 15, 30, 123_000_000);
		db.upsertBankAccountRetrievalStatus(new BankAccountRetrievalStatus(account.getId(), firstRetrieval,
				AccountRetrievalStatus.FAILED, 0, 0, "Bank temporarily unavailable"));

		BankAccountRetrievalStatus failedStatus = db.getBankAccountRetrievalStatus(account.getId());
		assertEquals(firstRetrieval, failedStatus.retrievedAt());
		assertEquals(AccountRetrievalStatus.FAILED, failedStatus.result());
		assertEquals("Bank temporarily unavailable", failedStatus.lastError());

		LocalDateTime successfulRetrieval = firstRetrieval.plusMinutes(5);
		db.upsertBankAccountRetrievalStatus(new BankAccountRetrievalStatus(account.getId(), successfulRetrieval,
				AccountRetrievalStatus.SUCCESS, 4, 2, null));

		BankAccountRetrievalStatus successfulStatus = db.getBankAccountRetrievalStatus(account.getId());
		assertEquals(successfulRetrieval, successfulStatus.retrievedAt());
		assertEquals(AccountRetrievalStatus.SUCCESS, successfulStatus.result());
		assertEquals(4, successfulStatus.newBookingCount());
		assertEquals(2, successfulStatus.pendingBookingCount());
		assertNull(successfulStatus.lastError());

		db.delete(account, null);
		assertNull(db.getBankAccountRetrievalStatus(account.getId()));
	}

	@Test
	void bankAccountIdentifiers_shouldBeReplacedNormalizedAndDeletedWithAccount() throws SQLException {
		BankAccount account = db.insertOrUpdate(TestDataFactory.createSampleAccount(null));
		db.replaceBankAccountIdentifiers(account.getId(), List.of(
				new BankAccountIdentifier(0, account.getId(), AccountIdentifierType.ACCOUNT, "  Special-123  "),
				new BankAccountIdentifier(0, account.getId(), AccountIdentifierType.ACCOUNT, "special-123"),
				new BankAccountIdentifier(0, account.getId(), AccountIdentifierType.ACCOUNT_TRANSFER, "DE1234567890")));

		List<BankAccountIdentifier> identifiers = db.getBankAccountIdentifiers(account.getId());
		assertEquals(2, identifiers.size());
		assertTrue(identifiers.stream().anyMatch(identifier -> identifier.propertyType() == AccountIdentifierType.ACCOUNT
				&& "Special-123".equals(identifier.value())));
		try (Statement statement = DBController.getConnection().createStatement();
				ResultSet resultSet = statement.executeQuery(
						"SELECT propertyType, typeof(propertyType) FROM bankAccountIdentifiers WHERE value = 'Special-123'")) {
			assertTrue(resultSet.next());
			assertEquals(AccountIdentifierType.ACCOUNT.getDbStateId(), resultSet.getInt(1));
			assertEquals("integer", resultSet.getString(2));
		}

		db.replaceBankAccountIdentifiers(account.getId(), List.of(
				new BankAccountIdentifier(0, account.getId(), AccountIdentifierType.ACCOUNT_TRANSFER, "NEW-IDENTIFIER")));
		identifiers = db.getBankAccountIdentifiers(account.getId());
		assertEquals(1, identifiers.size());
		assertEquals("NEW-IDENTIFIER", identifiers.get(0).value());

		db.delete(account, null);
		assertTrue(db.getBankAccountIdentifiers(account.getId()).isEmpty());
	}

	@Test
	void insertManualBankAccountWithoutBankIdentifiers_shouldWork() {
		BankAccount account = TestDataFactory.createSampleAccount(null);
		account.setIban(null);
		account.setNumber(null);
		account.setSource(Source.MANUELL);
		account.setOfflineAccount(true);

		db.insertOrUpdate(account);

		BankAccount savedAccount = db.getById(BankAccount.class, account.getId());
		assertNotNull(savedAccount);
		assertEquals(Source.MANUELL, savedAccount.getSource());
		assertTrue(savedAccount.isOfflineAccount());
	}

	@Test
	void selectOnlineBankAccounts_shouldReturnOnlyAccountsLinkedToBankAccess() {
		BankAccess bankAccess = TestDataFactory.createSampleBankAccess("44444444");
		db.insertOrUpdate(bankAccess);
		BankAccount onlineAccount = TestDataFactory.createSampleAccount(bankAccess.getId());
		onlineAccount.setAccountName("Online account");
		db.insertOrUpdate(onlineAccount);
		BankAccount offlineAccount = TestDataFactory.createSampleAccount(null);
		offlineAccount.setAccountName("Offline account");
		db.insertOrUpdate(offlineAccount);

		List<BankAccount> accounts = db.getAll(BankAccount.class, "SQL_SELECT_ALL_ONLINE_BANKACCOUNTS");

		assertEquals(1, accounts.size());
		assertEquals(onlineAccount.getId(), accounts.get(0).getId());
		assertEquals("Online account", accounts.get(0).getAccountName());
	}
	
	@Test
	void deleteBankAccount_shouldRemove() {
		BankAccess ba = TestDataFactory.createSampleBankAccess("44444444");
		db.insertOrUpdate(ba);
		BankAccount acc01 = TestDataFactory.createSampleAccount(ba.getId());
		db.insertOrUpdate(acc01);
		Booking booking = TestDataFactory.createSampleBooking(acc01.getId());
		db.insertOrUpdate(booking);
		
		assertTrue(db.getById(BankAccount.class, acc01.getId()).getId() > 0);
		assertEquals(1, db.getAllByParentFull(Booking.class, acc01.getId()).size());

		boolean deleted = db.delete(acc01, null);
		assertTrue(deleted);

		List<BankAccount> left = db.getAll(BankAccount.class);
		assertTrue(left.isEmpty());
		assertTrue(db.getAllByParentFull(Booking.class, acc01.getId()).isEmpty());
		assertNotNull(db.getById(BankAccess.class, ba.getId()));
	}
	
	@Test
	void getAccountsIdsByAccountName_shouldWork() {

		BankAccess ba = TestDataFactory.createSampleBankAccess("44444444");
		db.insertOrUpdate(ba);
		BankAccount acc01 = TestDataFactory.createSampleAccount(ba.getId());
		db.insertOrUpdate(acc01);

		BankAccount acc02 = TestDataFactory.createSampleAccount(ba.getId());
		db.insertOrUpdate(acc02);

		Map<String, Integer> accountIdMap = db.getAccountsIdsByAccountName();

		assertTrue(!accountIdMap.isEmpty());
		
		assertEquals(2, accountIdMap.size());
		
		Iterator<Integer> mapIterator = accountIdMap.values().iterator();
		Integer firstId = mapIterator.next();
		Integer secondId = mapIterator.next();
		
		assertNotEquals(firstId, secondId);
	}
	
	@Test
	void getCrossAccountsIdsByIbanOrNumber_shouldWork() {

		BankAccess ba = TestDataFactory.createSampleBankAccess("44444444");
		db.insertOrUpdate(ba);
		BankAccount acc01 = TestDataFactory.createSampleAccount(ba.getId());
		db.insertOrUpdate(acc01);

		BankAccount acc02 = TestDataFactory.createSampleAccount(ba.getId());
		db.insertOrUpdate(acc02);

		Map<String, Integer> accountIdMap = db.getCrossAccountsIdsByIbanOrNumber();

		assertTrue(!accountIdMap.isEmpty());
		
		assertEquals(6, accountIdMap.size());
		
		Set<Integer> idSet = new HashSet<Integer>(accountIdMap.values());
		
		assertEquals(2, idSet.size());
		
		Iterator<Integer> setIterator = idSet.iterator();
		Integer firstId = setIterator.next();
		Integer secondId = setIterator.next();
		
		assertNotEquals(firstId, secondId);
	}

	@Test
	void getCrossAccountsIdsByIbanOrNumber_shouldExcludeAmbiguousNormalizedAccountNumbers() {
		BankAccess bankAccess = db.insertOrUpdate(TestDataFactory.createSampleBankAccess("44444444"));
		BankAccount firstAccount = TestDataFactory.createSampleAccount(bankAccess.getId());
		firstAccount.setBlz("11110000");
		firstAccount.setNumber("00001234");
		firstAccount = db.insertOrUpdate(firstAccount);
		BankAccount secondAccount = TestDataFactory.createSampleAccount(bankAccess.getId());
		secondAccount.setBlz("22220000");
		secondAccount.setNumber("1234");
		secondAccount = db.insertOrUpdate(secondAccount);

		Map<String, Integer> accountIdMap = db.getCrossAccountsIdsByIbanOrNumber();

		assertEquals(firstAccount.getId(), accountIdMap.get("11110000/1234"));
		assertEquals(secondAccount.getId(), accountIdMap.get("22220000/1234"));
		assertFalse(accountIdMap.containsKey("1234"));
	}
}
