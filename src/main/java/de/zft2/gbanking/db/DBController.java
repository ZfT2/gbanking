package de.zft2.gbanking.db;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import de.zft2.gbanking.db.StatementsConfig.ResultType;
import de.zft2.gbanking.db.dao.BankAccess;
import de.zft2.gbanking.db.dao.BankAccount;
import de.zft2.gbanking.db.dao.BankAccountBalanceSnapshot;
import de.zft2.gbanking.db.dao.BankAccountIdentifier;
import de.zft2.gbanking.db.dao.BankAccountLimit;
import de.zft2.gbanking.db.dao.BankAccountRetrievalStatus;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.BusinessCase;
import de.zft2.gbanking.db.dao.Category;
import de.zft2.gbanking.db.dao.CategoryRule;
import de.zft2.gbanking.db.dao.Dao;
import de.zft2.gbanking.db.dao.InstituteBankLookup;
import de.zft2.gbanking.db.dao.Recipient;
import de.zft2.gbanking.db.dao.enu.AccountRetrievalStatus;
import de.zft2.gbanking.db.dao.enu.AccountIdentifierType;
import de.zft2.gbanking.db.dao.enu.BookingType;
import de.zft2.gbanking.db.dao.enu.Currency;
import de.zft2.gbanking.db.dao.enu.SourceGroup;
import de.zft2.gbanking.db.dao.logic.StatementsLogic;
import de.zft2.gbanking.db.dao.logic.StatementsLogicBooking;
import de.zft2.gbanking.db.dao.stock.StockSecurityPrice;
import de.zft2.gbanking.db.dao.stock.StockTransactionCashLeg;
import de.zft2.gbanking.db.dao.logic.StatementsLogicRecipient;
import de.zft2.gbanking.db.dao.mapper.AbstractDaoMapper;
import de.zft2.gbanking.db.dao.mapper.BookingMapper;
import de.zft2.gbanking.db.repository.BankAccessRepository;
import de.zft2.gbanking.db.repository.BookingRepository;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.logging.SensitiveDataMasker;
import de.zft2.gbanking.util.TypeConverter;

public class DBController extends DbExecutor {

	private static final Logger log = LogManager.getLogger(DBController.class);

	private DBController() {
	}

	private static final class Holder {

		private static final DBController INSTANCE = new DBController();

		private Holder() {
		}
	}

	public static DBController getInstance(String dbFilePath) {
		return getInstance(dbFilePath, null);
	}

	public static DBController getInstance(String dbFilePath, DbMigrationProgressListener migrationProgressListener) {
		DbConnectionHandler.initialize(dbFilePath, migrationProgressListener);

		return Holder.INSTANCE;
	}

	public static DBController getInstance(String dbFilePath, DbMigrationProgressListener migrationProgressListener,
			boolean allowMissingInstituteDatabase) {
		DbConnectionHandler.initialize(dbFilePath, migrationProgressListener, allowMissingInstituteDatabase);
		return Holder.INSTANCE;
	}

	public static boolean prepareInstituteDatabase(Path dataDirectory) {
		return DbConnectionHandler.prepareInstituteDatabaseFile(dataDirectory);
	}

	public static void validateDatabaseIntegrity(Path databaseFile, boolean fullIntegrityCheck) {
		DbConnectionHandler.validateDatabaseFileIntegrity(databaseFile, fullIntegrityCheck);
	}

	public static boolean hasOpenConnection() {
		return DbTransactionManager.withLifecycleLock(() -> {
			DbSession session = getSession();
			try {
				return session != null && session.isOpen();
			} catch (SQLException | RuntimeException exception) {
				log.warn("Could not inspect database connection state", exception);
				return false;
			}
		});
	}

	public <T> T executeInTransaction(Supplier<T> operation) {
		return withDbTransaction(operation);
	}

	public LocalDateTime getLastCommittedAt() {
		return withDbAccess(() -> getSession().lastCommittedAt());
	}

	public void executeInTransaction(Runnable operation) {
		withDbTransaction(operation);
	}

	public List<InstituteBankLookup> getInstituteBankLookup() {
		return withDbAccess(() -> {
			try {
				return jdbc().query(DaoSqlStatements.SQL_SELECT_BANK_NAME_LOOKUP, null, resultSet -> {
					List<InstituteBankLookup> banks = new ArrayList<>();
					while (resultSet.next()) {
						banks.add(new InstituteBankLookup(resultSet.getString("blz"), resultSet.getString("bic"),
								resultSet.getString("bankName")));
					}
					return banks;
				});
			} catch (SQLException | RuntimeException exception) {
				throw databaseReadFailure("Error reading institute bank lookup", exception);
			}
		});
	}

	/**
	 * Loads the bank account together with its business cases, but without its bookings.
	 */
	public BankAccount getBankAccountWithBusinessCases(int bankAccountId) {
		BankAccount bankAccount = getById(BankAccount.class, bankAccountId);
		if (bankAccount != null) {
			bankAccount.setAllowedBusinessCases(getAllByParent(BusinessCase.class, bankAccountId));
		}
		return bankAccount;
	}

	public BankAccountRetrievalStatus getBankAccountRetrievalStatus(int bankAccountId) {
		return withDbAccess(() -> {
			if (bankAccountId <= 0) {
				return null;
			}

			try {
				return jdbc().query(DaoSqlStatements.SQL_SELECT_BANKACCOUNT_RETRIEVAL_STATUS,
						statement -> statement.setInt(1, bankAccountId),
						resultSet -> resultSet.next() ? mapBankAccountRetrievalStatus(resultSet) : null);
			} catch (SQLException | RuntimeException exception) {
				throw databaseReadFailure("Error reading bank account retrieval status", exception);
			}
		});
	}

	public void upsertBankAccountRetrievalStatus(BankAccountRetrievalStatus retrievalStatus) {
		withDbTransaction(() -> {
			try {
				int affectedRows = jdbc().update(DaoSqlStatements.SQL_UPSERT_BANKACCOUNT_RETRIEVAL_STATUS,
						statement -> {
							statement.setInt(1, retrievalStatus.bankAccountId());
							statement.setString(2, TypeConverter.toDateTimeString(retrievalStatus.retrievedAt()));
							statement.setInt(3, retrievalStatus.result().getDbStateId());
							statement.setInt(4, retrievalStatus.newBookingCount());
							statement.setInt(5, retrievalStatus.pendingBookingCount());
							statement.setString(6, retrievalStatus.lastError());
						});
				if (affectedRows != 1) {
					throw new GBankingException("Bank account retrieval status was not saved");
				}
			} catch (SQLException exception) {
				throw new GBankingException("Error saving bank account retrieval status", exception);
			}
		});
	}

	public List<BankAccountBalanceSnapshot> getBankAccountBalanceSnapshots(int accountId) {
		return withDbAccess(() -> {
			try {
				return jdbc().query(DaoSqlStatements.dml("SQL_SELECT_BANKACCOUNT_BALANCE_SNAPSHOTS"),
						statement -> statement.setInt(1, accountId), rows -> {
							List<BankAccountBalanceSnapshot> snapshots = new ArrayList<>();
							while (rows.next()) {
								snapshots.add(new BankAccountBalanceSnapshot(rows.getInt("account_id"), rows.getLong("amountMinor"),
										rows.getString("balanceType"), rows.getString("source"),
										TypeConverter.toDate(rows.getString("bankDate")),
										TypeConverter.toLocalDateTime(rows.getString("retrievedAt"))));
							}
							return snapshots;
						});
			} catch (SQLException | RuntimeException exception) {
				throw databaseReadFailure("Error reading bank balance snapshots", exception);
			}
		});
	}

	public void recordBankAccountBalanceSnapshot(BankAccountBalanceSnapshot snapshot) {
		withDbTransaction(() -> {
			try {
				int refreshed = jdbc().update(DaoSqlStatements.dml("SQL_REFRESH_BANKACCOUNT_BALANCE_SNAPSHOT"),
						statement -> setBalanceSnapshotParams(snapshot, statement));
				if (refreshed == 0 && jdbc().update(DaoSqlStatements.dml("SQL_INSERT_BANKACCOUNT_BALANCE_SNAPSHOT"),
						statement -> setBalanceSnapshotParams(snapshot, statement)) != 1) {
					throw new GBankingException("Bank balance snapshot was not saved");
				}
			} catch (SQLException exception) {
				throw new GBankingException("Error saving bank balance snapshot", exception);
			}
		});
	}

	private void setBalanceSnapshotParams(BankAccountBalanceSnapshot snapshot, PreparedStatement statement) throws SQLException {
		statement.setInt(1, snapshot.accountId());
		statement.setLong(2, snapshot.amountMinor());
		statement.setString(3, snapshot.balanceType());
		statement.setString(4, snapshot.source());
		statement.setString(5, TypeConverter.toDateString(snapshot.bankDate()));
		statement.setString(6, TypeConverter.toDateTimeString(snapshot.retrievedAt()));
	}

	public List<BankAccountLimit> getBankAccountLimits(int accountId) {
		return withDbAccess(() -> {
			try {
				return jdbc().query(DaoSqlStatements.dml("SQL_SELECT_BANKACCOUNT_LIMITS"),
						statement -> statement.setInt(1, accountId), rows -> {
							List<BankAccountLimit> limits = new ArrayList<>();
							while (rows.next()) {
								int dayValue = rows.getInt("days");
								Integer days = rows.wasNull() ? null : dayValue;
								limits.add(new BankAccountLimit(rows.getString("limitType"), rows.getLong("amountMinor"),
										days, TypeConverter.toLocalDateTime(rows.getString("createdAt"))));
							}
							return limits;
						});
			} catch (SQLException | RuntimeException exception) {
				throw databaseReadFailure("Error reading bank account limits", exception);
			}
		});
	}

	/**
	 * Appends the limit to the account's limit history unless it equals the latest recorded limit.
	 */
	public void recordBankAccountLimit(int accountId, BankAccountLimit limit) {
		withDbTransaction(() -> {
			try {
				jdbc().update(DaoSqlStatements.dml("SQL_INSERT_BANKACCOUNT_LIMIT_IF_CHANGED"), statement -> {
					statement.setInt(1, accountId);
					statement.setString(2, limit.limitType());
					statement.setLong(3, limit.amountMinor());
					statement.setObject(4, limit.days());
					statement.setString(5, TypeConverter.toDateTimeString(limit.createdAt()));
				});
			} catch (SQLException exception) {
				throw new GBankingException("Error saving bank account limit", exception);
			}
		});
	}

	public List<BankAccountIdentifier> getBankAccountIdentifiers(int bankAccountId) {
		return readBankAccountIdentifiers(DaoSqlStatements.SQL_SELECT_BANKACCOUNT_IDENTIFIERS_BY_ACCOUNT, bankAccountId);
	}

	public List<BankAccountIdentifier> getAllBankAccountIdentifiers() {
		return readBankAccountIdentifiers(DaoSqlStatements.SQL_SELECT_ALL_BANKACCOUNT_IDENTIFIERS, null);
	}

	private List<BankAccountIdentifier> readBankAccountIdentifiers(String sql, Integer bankAccountId) {
		return withDbAccess(() -> {
			try {
				return jdbc().query(sql,
						bankAccountId == null ? null : statement -> statement.setInt(1, bankAccountId),
						resultSet -> {
							List<BankAccountIdentifier> identifiers = new ArrayList<>();
							while (resultSet.next()) {
								identifiers.add(new BankAccountIdentifier(
										resultSet.getInt("id"),
										resultSet.getInt("account_id"),
										AccountIdentifierType.forInt(resultSet.getInt("propertyType")),
										resultSet.getString("value")));
							}
							return identifiers;
						}
				);
			} catch (SQLException | RuntimeException exception) {
				throw databaseReadFailure("Error reading bank account identifiers", exception);
			}
		});
	}

	public void replaceBankAccountIdentifiers(int bankAccountId, Collection<BankAccountIdentifier> identifiers) {
		if (bankAccountId <= 0) {
			throw new IllegalArgumentException("A persisted bank account is required");
		}
		List<BankAccountIdentifier> normalizedIdentifiers = normalizeBankAccountIdentifiers(bankAccountId, identifiers);
		withDbTransaction(() -> {
			try {
				jdbc().update(DaoSqlStatements.SQL_DELETE_BANKACCOUNT_IDENTIFIERS_BY_ACCOUNT,
						statement -> statement.setInt(1, bankAccountId));
				if (!normalizedIdentifiers.isEmpty()) {
					jdbc().batch(DaoSqlStatements.SQL_INSERT_BANKACCOUNT_IDENTIFIER,
							normalizedIdentifiers,
							(statement, identifier) -> {
								statement.setInt(1, bankAccountId);
								statement.setInt(2, identifier.propertyType().getDbStateId());
								statement.setString(3, identifier.value());
							});
				}
			} catch (SQLException exception) {
				throw new GBankingException("Error saving bank account identifiers", exception);
			}
		});
	}

	private List<BankAccountIdentifier> normalizeBankAccountIdentifiers(int bankAccountId, Collection<BankAccountIdentifier> identifiers) {
		if (identifiers == null || identifiers.isEmpty()) {
			return List.of();
		}
		Map<String, BankAccountIdentifier> uniqueIdentifiers = new LinkedHashMap<>();
		for (BankAccountIdentifier identifier : identifiers) {
			if (identifier == null || identifier.propertyType() == null || identifier.value() == null || identifier.value().isBlank()) {
				continue;
			}
			String value = identifier.value().trim();
			String key = identifier.propertyType().getDbStateId() + ":" + value.toLowerCase(Locale.ROOT);
			uniqueIdentifiers.putIfAbsent(key, new BankAccountIdentifier(0, bankAccountId, identifier.propertyType(), value));
		}
		return List.copyOf(uniqueIdentifiers.values());
	}

	private static BankAccountRetrievalStatus mapBankAccountRetrievalStatus(ResultSet rs) throws SQLException {
		LocalDateTime retrievedAtValue = TypeConverter.toLocalDateTime(rs.getString("retrievedAt"));
		return new BankAccountRetrievalStatus(rs.getInt("bankAccount_id"), retrievedAtValue,
				AccountRetrievalStatus.forInt(rs.getInt("result")), rs.getInt("newBookingCount"), rs.getInt("pendingBookingCount"),
				rs.getString("lastError"));
	}
	
	public boolean updateBookingsWithRecipients(Map<Recipient, Set<Integer>> recipientBookingMap) {
		return withDbTransaction(() -> updateDaoListWithDetailIdList(recipientBookingMap, DaoSqlStatements.SQL_UPDATE_BOOKINGS_RECIPIENT));
	}

	public Recipient resolveRecipient(Recipient recipient) {
		return recipient != null ? insertOrUpdate(recipient) : null;
	}

	public Recipient resolveRecipientForImportedBooking(Recipient recipient) {
		if (recipient == null) {
			return null;
		}
		return withDbTransaction(() -> {
			StatementsLogic<Recipient> logic = StatementsConfig.getLogicForDaoType(Recipient.class);
			return ((StatementsLogicRecipient) logic).insertOrReuseForImportedBooking(recipient);
		});
	}

	public Recipient resolveRecipientForManualBooking(Booking booking, Recipient recipient) {
		Recipient currentRecipient = booking != null ? booking.getRecipient() : null;
		boolean manualBooking = booking != null && booking.getSource() != null
				&& booking.getSource().getGroup() == SourceGroup.GROUP_MANUELL;
		if (recipient != null && manualBooking && isRecipientEditable(currentRecipient)) {
			recipient.setId(currentRecipient.getId());
		}
		return resolveRecipient(recipient);
	}

	public boolean isRecipientEditable(Recipient recipient) {
		return matchesRecipientState(recipient, StatementsConfig.StatementType.SELECT_SPECIFIC_EDITABLE);
	}

	public boolean isRecipientDeletable(Recipient recipient) {
		return matchesRecipientState(recipient, StatementsConfig.StatementType.SELECT_SPECIFIC_DELETABLE);
	}

	private boolean matchesRecipientState(Recipient recipient, StatementsConfig.StatementType statementType) {
		return recipient != null && recipient.getId() > 0
				&& Boolean.TRUE.equals(getSingleResultField(recipient, statementType, Boolean.class));
	}

	public Recipient findPreferredRecipientByIban(String iban) {
		return withDbAccess(() -> {
			if (iban == null || iban.isBlank()) {
				return null;
			}

			AbstractDaoMapper<Recipient, ?> mapper = StatementsConfig.getMapperForDaoType(Recipient.class);
			try {
				return jdbc().query(DaoSqlStatements.SQL_SELECT_PREFERRED_RECIPIENT_BY_IBAN,
						statement -> {
							statement.setString(1, iban);
							statement.setString(2, iban);
						},
						resultSet -> resultSet.next() ? mapper.map(resultSet, ResultType.FULL) : null);
			} catch (SQLException | RuntimeException exception) {
				throw databaseReadFailure(getText(SqlErrors.ERROR_DB_SELECT), exception);
			}
		});
	}

	public int updateRecipientDefault(int recipientId, boolean defaultRecipient) {
		return withDbTransaction(() -> {
			if (recipientId <= 0) {
				return 0;
			}

			try {
				return jdbc().update(DaoSqlStatements.SQL_UPDATE_RECIPIENT_DEFAULT,
						statement -> {
							statement.setBoolean(1, defaultRecipient);
							statement.setTimestamp(2, TypeConverter.toSqlTimestampNow());
							statement.setInt(3, recipientId);
						});
			} catch (SQLException exception) {
				throw databaseFailure(getText(SqlErrors.ERROR_DB_UPDATE), exception);
			}
		});
	}

	public void updateBookingAdditionalNote(Booking booking) {
		if (booking == null || booking.getId() <= 0) {
			throw new IllegalArgumentException("A persisted booking is required");
		}

		withDbTransaction(() -> {
			AbstractDaoMapper<Booking, Void> mapperBase = StatementsConfig.getMapperForDaoType(Booking.class);
			BookingMapper mapper = (BookingMapper) mapperBase;
			try {
				if (mapper.hasAdditionalNoteData(booking)) {
					jdbc().update(DaoSqlStatements.SQL_INSERT_BOOKING_ADDITIONAL_NOTE,
							statement -> mapper.setParamsAdditionalNote(booking, statement));
				} else {
					jdbc().update(DaoSqlStatements.SQL_DELETE_BOOKING_ADDITIONAL_NOTE,
							statement -> statement.setInt(1, booking.getId()));
				}
			} catch (SQLException exception) {
				throw databaseFailure(getText(SqlErrors.ERROR_DB_UPDATE), exception);
			}
		});
	}
	
	public boolean updateBookingsWithCategories(Map<Category, Set<Integer>> categoryBookingMap) {
		return withDbTransaction(() -> updateDaoListWithDetailIdList(categoryBookingMap, DaoSqlStatements.SQL_UPDATE_BOOKINGS_CATEGORY));
	}

	public boolean updateBookingsWithCategoryRule(CategoryRule categoryRule, Set<Integer> bookingIds) {
		return withDbTransaction(() -> {
			if (categoryRule == null || categoryRule.getCategory() == null || categoryRule.getCategory().getId() <= 0 || categoryRule.getId() <= 0) {
				return false;
			}

			Set<Integer> normalizedBookingIds = positiveIds(bookingIds);
			if (normalizedBookingIds.isEmpty()) {
				return false;
			}

			try {
				int[] updateCounts = jdbc().batch(DaoSqlStatements.SQL_UPDATE_BOOKINGS_CATEGORY_RULE,
						normalizedBookingIds,
						(statement, bookingId) -> {
							statement.setInt(1, categoryRule.getCategory().getId());
							statement.setInt(2, categoryRule.getId());
							statement.setInt(3, bookingId);
						});
				return countUpdatedRows(updateCounts) > 0;
			} catch (SQLException exception) {
				throw databaseFailure(getText(SqlErrors.ERROR_DB_UPDATE), exception);
			}
		});
	}

	public int clearBookingCategories(Collection<Integer> selectedBookingIds) {
		return updateBookingsById(selectedBookingIds, DaoSqlStatements.SQL_CLEAR_BOOKING_CATEGORY, 1);
	}

	public int clearBookingCrossBookingIds(Collection<Integer> selectedBookingIds) {
		return updateBookingsById(selectedBookingIds, DaoSqlStatements.SQL_CLEAR_BOOKING_CROSS_BOOKING_ID, 3);
	}

	/**
	 * Runs the given update for every positive booking id; the statement expects the update timestamp followed by
	 * {@code bookingIdParameterCount} booking id parameters.
	 */
	private int updateBookingsById(Collection<Integer> selectedBookingIds, String sql, int bookingIdParameterCount) {
		return withDbTransaction(() -> {
			List<Integer> normalizedBookingIds = positiveIds(selectedBookingIds).stream().sorted().toList();
			if (normalizedBookingIds.isEmpty()) {
				return 0;
			}

			try {
				Timestamp updatedAt = TypeConverter.toSqlTimestampNow();
				return countUpdatedRows(jdbc().batch(sql, normalizedBookingIds, (statement, bookingId) -> {
					statement.setTimestamp(1, updatedAt);
					for (int index = 2; index <= bookingIdParameterCount + 1; index++) {
						statement.setInt(index, bookingId);
					}
				}));
			} catch (SQLException exception) {
				throw databaseFailure(getText(SqlErrors.ERROR_DB_UPDATE), exception);
			}
		});
	}
	private static Set<Integer> positiveIds(Collection<Integer> ids) {
		Set<Integer> normalizedIds = new HashSet<>();
		if (ids == null) {
			return normalizedIds;
		}
		for (Integer id : ids) {
			if (id != null && id > 0) {
				normalizedIds.add(id);
			}
		}
		return normalizedIds;
	}

	public void insertOrUpdatePD(BankAccess bankAccess) {
		withDbTransaction(() -> {
			StatementsLogic<BankAccess> logic = StatementsConfig.getLogicForDaoType(BankAccess.class);
			logic.updateSpecific(bankAccess);
		});
		// The parameter data decides which banking operations the bank access supports.
		BankCapabilityCache.invalidateBankAccess(bankAccess.getId());
	}

	public boolean insertBusinessCases(BankAccount bankAccount) {
		boolean result = withDbTransaction(() -> {
			StatementsLogic<BankAccount> logic = StatementsConfig.getLogicForDaoType(bankAccount.getClass());
			return logic.insertSpecific(bankAccount);
		});
		// The business cases of the account decide which banking operations are supported.
		BankCapabilityCache.invalidateAccount(bankAccount.getId());
		return result;
	}
	
	public boolean insertAccountBookings(Collection<Booking> bookingList) {
		return withDbTransaction(() -> {
			if (bookingList == null || bookingList.isEmpty()) {
				return false;
			}

			Set<Booking> bookingsByIdentity = Collections.newSetFromMap(new IdentityHashMap<>());
			bookingsByIdentity.addAll(bookingList);
			Set<Booking> bookingListDb = insertAll(bookingsByIdentity);
			return bookingListDb.stream().allMatch(booking -> booking.getId() > 0);
		});
	}

	public void appendBookingExternalReferences(Collection<Booking> bookings) {
		withDbTransaction(() -> new StatementsLogicBooking().appendExternalReferences(bookings));
	}
	
	public Booking findCrossBooking(Booking booking) {
		return withDbAccess(() -> {
			if (booking == null || booking.getRecipient() == null) {
				return null;
			}

			AbstractDaoMapper<Booking, ?> mapper = StatementsConfig.getMapperForDaoType(Booking.class);
			try {
				Booking result = jdbc().query(DaoSqlStatements.SQL_FIND_CROSS_BOOKINGS_FULL,
						statement -> {
							statement.setString(1, booking.getRecipient().getIban());
							statement.setString(2, booking.getRecipient().getAccountNumber());
							statement.setBigDecimal(3, booking.getAmount().negate());
							statement.setString(4, TypeConverter.toDateString(booking.getDateBooking()));
							statement.setInt(5, BookingType.REBOOKING_OUT.getDbStateId());
							statement.setInt(6, BookingType.REBOOKING_IN.getDbStateId());
							statement.setInt(7, BookingType.AUTO_REBOOKING_OUT.getDbStateId());
							statement.setInt(8, BookingType.AUTO_REBOOKING_IN.getDbStateId());
						},
						resultSet -> resultSet.next() ? mapper.map(resultSet, ResultType.FULL) : null);
				if (result != null) {
					withExternalReferences(List.of(result));
				}
				return result;
			} catch (SQLException | RuntimeException exception) {
				throw databaseReadFailure(getText(SqlErrors.ERROR_DB_FIND), exception);
			}
		});
	}

	public List<Booking> getSplitBookings(int parentBookingId) {
		return withDbAccess(() -> {
			AbstractDaoMapper<Booking, ?> mapper = StatementsConfig.getMapperForDaoType(Booking.class);
			try {
				return jdbc().query(DaoSqlStatements.SQL_SELECT_SPLIT_BOOKINGS_FULL_BY_PARENT,
						statement -> statement.setInt(1, parentBookingId),
						resultSet -> {
							List<Booking> bookings = new ArrayList<>();
							while (resultSet.next()) {
								bookings.add(mapper.map(resultSet, ResultType.FULL));
							}
							return withExternalReferences(bookings);
						});
			} catch (SQLException | RuntimeException exception) {
				throw databaseReadFailure(getText(SqlErrors.ERROR_DB_SELECT), exception);
			}
		});
	}

	public List<Booking> getBookingsByIds(Collection<Integer> bookingIds) {
		return readFullBookings("SQL_SELECT_BOOKINGS_FULL_BY_IDS", bookingIds, List.of());
	}

	public List<Booking> getBookingsByAccountIds(Collection<Integer> accountIds) {
		return readFullBookings("SQL_SELECT_BOOKINGS_FULL_BY_ACCOUNT_IDS", accountIds, List.of());
	}

	public List<Booking> getAutoRebookingCandidates(Collection<Integer> bookingIds) {
		return readFullBookings("SQL_AUTO_REBOOKING_BY_IDS", bookingIds, List.of());
	}

	public List<Booking> getAutoSplitCandidates(Collection<Integer> bookingIds) {
		return readFullBookings("SQL_AUTO_SPLIT_BY_IDS", bookingIds, List.of());
	}

	public List<Booking> getAutoSplitCandidates(Collection<Integer> accountIds, LocalDate from, LocalDate to) {
		return readFullBookings("SQL_AUTO_SPLIT_BY_ACCOUNTS_AND_DATES", accountIds, List.of(from, to));
	}

	public List<Booking> getAutoRebookingCandidates(Collection<Integer> accountIds, LocalDate from, LocalDate to) {
		return readFullBookings("SQL_AUTO_REBOOKING_BY_ACCOUNTS_AND_DATES", accountIds,
				List.of(from, to));
	}

	private List<Booking> readFullBookings(String sqlKey, Collection<Integer> ids, List<LocalDate> dates) {
		return readBookingSelection(sqlKey, ids, dates, rows -> {
			AbstractDaoMapper<Booking, ?> mapper = StatementsConfig.getMapperForDaoType(Booking.class);
			List<Booking> bookings = new ArrayList<>();
			while (rows.next()) {
				bookings.add(mapper.map(rows, ResultType.FULL));
			}
			return withExternalReferences(bookings);
		});
	}

	private List<Booking> withExternalReferences(List<Booking> bookings) throws SQLException {
		new BookingRepository(getSession()).loadReferences(bookings);
		return bookings;
	}

	public Set<Integer> getSplitParentIds(Collection<Integer> bookingIds) {
		return readBookingIds("SQL_SELECT_SPLIT_PARENT_IDS", bookingIds);
	}

	public Set<Integer> getBookingIncomingLinkIds(Collection<Integer> bookingIds) {
		return readBookingIds("SQL_SELECT_BOOKING_INCOMING_LINKS", bookingIds);
	}

	private Set<Integer> readBookingIds(String sqlKey, Collection<Integer> bookingIds) {
		return new LinkedHashSet<>(readBookingSelection(sqlKey, bookingIds, List.of(), rows -> {
			List<Integer> ids = new ArrayList<>();
			while (rows.next()) {
				ids.add(rows.getInt("id"));
			}
			return ids;
		}));
	}

	public record SplitTransfer(int parentId, int bookingId, int accountId, String accountName,
			Integer counterpartId, BigDecimal amount, Currency currency) {
	}

	public List<SplitTransfer> getSplitTransfers(Collection<Integer> parentIds) {
		return readBookingSelection("SQL_SELECT_SPLIT_TRANSFERS", parentIds, List.of(), rows -> {
			List<SplitTransfer> transfers = new ArrayList<>();
			while (rows.next()) {
				int counterpartId = rows.getInt("crossBooking_id");
				transfers.add(new SplitTransfer(rows.getInt("parentBooking_id"), rows.getInt("id"),
						rows.getInt("crossAccount_id"), rows.getString("accountName"),
						counterpartId > 0 ? counterpartId : null, rows.getBigDecimal("amount"),
						Currency.forInt(rows.getInt("baseCurrency"))));
			}
			return transfers;
		});
	}

	private <T> List<T> readBookingSelection(String sqlKey, Collection<Integer> ids, List<LocalDate> dates,
			JdbcOperations.ResultExtractor<List<T>> extractor) {
		return withDbAccess(() -> {
			List<Integer> validIds = new ArrayList<>(positiveIds(ids));
			List<T> bookings = new ArrayList<>();
			try {
				for (int start = 0; start < validIds.size(); start += 500) {
					List<Integer> chunk = validIds.subList(start, Math.min(start + 500, validIds.size()));
					String sql = String.format(DaoSqlStatements.dml(sqlKey),
							String.join(", ", Collections.nCopies(chunk.size(), "?")));
					bookings.addAll(jdbc().query(sql, statement -> bindBookingSelectionParameters(statement, chunk, dates), extractor));
				}
				return bookings;
			} catch (SQLException exception) {
				throw databaseReadFailure(getText(SqlErrors.ERROR_DB_SELECT), exception);
			}
		});
	}

	private void bindBookingSelectionParameters(PreparedStatement statement, List<Integer> ids, List<LocalDate> dates) throws SQLException {
		int parameter = 1;
		for (int id : ids) {
			statement.setInt(parameter++, id);
		}
		for (LocalDate date : dates) {
			statement.setString(parameter++, TypeConverter.toDateString(date));
		}
	}

	public boolean hasImportedStockBatch(int sourceId, String hashAlgorithm, String contentHash) {
		return withDbAccess(() -> {
			try {
				return jdbc().query(DaoSqlStatements.SQL_SELECT_IMPORTED_STOCK_BATCH,
						statement -> {
							statement.setInt(1, sourceId);
							statement.setString(2, hashAlgorithm);
							statement.setString(3, contentHash);
						},
						resultSet -> resultSet.next());
			} catch (SQLException | RuntimeException exception) {
				throw databaseReadFailure(getText(SqlErrors.ERROR_DB_SELECT), exception);
			}
		});
	}

	public Map<Integer, StockSecurityPrice> getLatestStockPricesByPortfolio(int portfolioId) {
		return withDbAccess(() -> {
			AbstractDaoMapper<StockSecurityPrice, ?> mapper = StatementsConfig.getMapperForDaoType(StockSecurityPrice.class);
			try {
				return jdbc().query(DaoSqlStatements.SQL_SELECT_STOCK_LATEST_PRICES_BY_PORTFOLIO,
						statement -> statement.setInt(1, portfolioId),
						resultSet -> {
							Map<Integer, StockSecurityPrice> prices = new LinkedHashMap<>();
							while (resultSet.next()) {
								prices.put(resultSet.getInt("security_id"), mapper.map(resultSet, ResultType.WITHOUT_RELATIONS));
							}
							return prices;
						});
			} catch (SQLException | RuntimeException exception) {
				throw databaseReadFailure(getText(SqlErrors.ERROR_DB_SELECT), exception);
			}
		});
	}

	public List<StockTransactionCashLeg> getStockCashLegsByAccountAndDateRange(int accountId, LocalDate from, LocalDate to) {
		return withDbAccess(() -> executeSqlSelectStatementForList(
				DaoSqlStatements.SQL_SELECT_STOCK_CASH_LEGS_BY_ACCOUNT_AND_DATE_RANGE, StockTransactionCashLeg.class,
				List.of(accountId, from.toString(), to.plusDays(1).toString())));
	}

	public Map<String, Integer> getAccountsIdsByAccountName() {
		return withDbAccess(() -> {
			StatementsLogic<BankAccount> logic = StatementsConfig.getLogicForDaoType(BankAccount.class);
			return logic.getTableIds(BankAccount.class, SqlFields.ACCOUNT_ACCOUNTNAME, null);
		});
	}
	
	public Map<String, Integer> getCrossAccountsIdsByIbanOrNumber() {
		return withDbAccess(() -> {
			StatementsLogic<BankAccount> logic = StatementsConfig.getLogicForDaoType(BankAccount.class);
			return logic.getTableIds(BankAccount.class, "iban", "number");
		});
	}
	
	public BankAccess getBankAccessById(int id) {
		return getById(BankAccess.class, id);
	}
	
	public BankAccess getBankAccessByBlz(String blz) {
		return readBankAccess(DaoSqlStatements.SQL_SELECT_BANKACCESS_BY_BLZ, statement -> statement.setString(1, blz));
	}

	public BankAccess getBankAccessByBlzAndUserId(String blz, String userId) {
		boolean paypal = "PAYPAL".equalsIgnoreCase(blz);
		String sql = paypal ? DaoSqlStatements.SQL_SELECT_BANKACCESS_PAYPAL_BY_USER_ID
				: DaoSqlStatements.SQL_SELECT_BANKACCESS_BY_BLZ_AND_USER_ID;
		return readBankAccess(sql, statement -> {
			int index = 1;
			if (!paypal) {
				statement.setString(index++, blz);
			}
			statement.setString(index, userId);
		});
	}
	
	public <T extends Dao> Set<T> insertAll(Set<T> entityList) {
		if (entityList.isEmpty())
			return Collections.emptySet();

		Map<T, Integer> originalIds = new IdentityHashMap<>();
		entityList.forEach(entity -> originalIds.put(entity, entity.getId()));
		return withDbTransaction(() -> {
			DbTransactionManager.onRollback(() -> originalIds.forEach(Dao::setId));
			StatementsLogic<T> logic = StatementsConfig.getLogicForDaoType(detectListType(entityList));
			return logic.insertAll(entityList);
		});
	}
	
	public void printAccountsInDB() {
		if (!log.isDebugEnabled()) {
			return;
		}
		withDbAccess(() -> {
			try {
				jdbc().query(DaoSqlStatements.SQL_SELECT_ALL_BANKACCOUNTS, null, resultSet -> {
					while (resultSet.next()) {
						log.debug("id = {}, accountName = {}, accountType = {}, iban = {}, bic = {}, number = {}, bankName = {}",
								resultSet.getInt("id"),
								resultSet.getString(SqlFields.ACCOUNT_ACCOUNTNAME),
								resultSet.getString("accountType"),
								SensitiveDataMasker.maskIban(resultSet.getString("iban")),
								resultSet.getString("bic"),
								SensitiveDataMasker.maskAccountNumber(resultSet.getString("number")),
								resultSet.getString(SqlFields.BANKNAME));
					}
					return null;
				});
			} catch (SQLException | RuntimeException exception) {
				throw databaseReadFailure(getText(SqlErrors.ERROR_DB_SELECT), exception);
			}
		});
	}

	public void printBookingsInDB() {
		if (!log.isDebugEnabled()) {
			return;
		}
		withDbAccess(() -> {
			try {
				jdbc().query(DaoSqlStatements.SQL_SELECT_ALL_BOOKINGS, null, resultSet -> {
					while (resultSet.next()) {
						log.debug("id = {}, account_id = {}, dateBooking = {}, dateValue = {}, purpose = {}, amount = {}, typ = {}, crossAccount_id = {}",
								resultSet.getInt("id"),
								resultSet.getInt(SqlFields.ACCOUNT_ACCOUNTID),
								resultSet.getString(SqlFields.BOOKING_DATEBOOKING),
								resultSet.getString("dateValue"),
								SensitiveDataMasker.describeText(resultSet.getString(SqlFields.BOOKING_PURPOSE)),
								SensitiveDataMasker.describeAmount(resultSet.getBigDecimal(SqlFields.BOOKING_AMOUNT)),
								resultSet.getString(SqlFields.BOOKING_BOOKINGTYPE),
								resultSet.getInt("crossAccount_id"));
					}
					return null;
				});
			} catch (SQLException | RuntimeException exception) {
				throw databaseReadFailure(getText(SqlErrors.ERROR_DB_SELECT), exception);
			}
		});
	}
	
	private BankAccess readBankAccess(String sql, JdbcOperations.StatementBinder binder) {
		return withDbAccess(() -> {
			try {
				BankAccessRepository repository = (BankAccessRepository) getSession().repositoryCatalog().repository(BankAccess.class);
				return repository.findFirst(sql, binder);
			} catch (SQLException | RuntimeException exception) {
				throw databaseReadFailure(getText(SqlErrors.ERROR_DB_SELECT), exception);
			}
		});
	}
}
