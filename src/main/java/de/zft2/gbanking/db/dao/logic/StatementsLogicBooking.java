package de.zft2.gbanking.db.dao.logic;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import de.zft2.gbanking.db.DaoSqlStatements;
import de.zft2.gbanking.db.SqlErrors;
import de.zft2.gbanking.db.StatementsConfig;
import de.zft2.gbanking.db.StatementsConfig.StatementType;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.BookingExternalReference;
import de.zft2.gbanking.db.dao.mapper.AbstractDaoMapper;
import de.zft2.gbanking.db.dao.mapper.BookingMapper;
import de.zft2.gbanking.util.TypeConverter;

public class StatementsLogicBooking extends StatementsLogicDefault<Booking> implements StatementsLogic<Booking> {

	@Override
	public SqlParameter getSqlParameter(Booking bK) {
		return new SqlParameter(null, null, false, true);
	}

	@Override
	public Booking insertOrUpdateSingle(Booking booking) {
		StatementType statementType = getStatementTypeForInsertOrUpdate(booking);
		AbstractDaoMapper<Booking, Void> mapperBase = StatementsConfig.getMapperForDaoType(Booking.class);
		BookingMapper mapper = (BookingMapper) mapperBase;

		try {
			executeInsertUpdateStatement(statementType, booking);
			upsertBookingDetails(booking, mapper);
			appendExternalReferences(List.of(booking));
		} catch (SQLException exception) {
			String errorKey = statementType == StatementType.UPDATE ? SqlErrors.ERROR_DB_UPDATE : SqlErrors.ERROR_DB_INSERT;
			throw databaseFailure(getText(errorKey, booking.getId()), exception);
		}

		return booking;
	}

	@Override
	public Set<Booking> insertAll(Set<Booking> bookings) {
		if (bookings == null || bookings.isEmpty()) {
			return Collections.emptySet();
		}

		AbstractDaoMapper<Booking, Void> mapperBase = StatementsConfig.getMapperForDaoType(Booking.class);
		BookingMapper mapper = (BookingMapper) mapperBase;
		String updateSql = StatementsConfig.getSqlStatement(Booking.class, StatementType.UPDATE);
		List<Booking> inserts = matching(bookings, booking -> booking.getId() <= 0);
		List<Booking> updates = matching(bookings, booking -> booking.getId() > 0);
		try {
			if (!inserts.isEmpty()) {
				executeInsertBatchWithReservedIds(DaoSqlStatements.SQL_SELECT_MAX_BOOKING_ID,
						DaoSqlStatements.SQL_INSERT_BOOKING_BATCH, inserts,
						(booking, statement) -> mapper.setParamsInsertWithId(booking, statement));
			}
			if (!updates.isEmpty()) {
				executeCachedBatchExactlyOnce(updateSql, updates,
						(booking, statement) -> mapper.setParamsFull(booking, statement));
			}
			persistBookingDetails(bookings, updates, mapper);
			appendExternalReferences(bookings);
			return bookings;
		} catch (SQLException exception) {
			throw databaseFailure(getText(SqlErrors.ERROR_DB), exception);
		}
	}

	public void appendExternalReferences(Collection<Booking> bookings) {
		List<ReferenceWrite> references = new ArrayList<>();
		for (Booking booking : bookings) {
			if (booking.getId() <= 0) {
				throw new IllegalArgumentException("External references require a persisted booking.");
			}
			booking.getExternalReferences().forEach(reference -> references.add(new ReferenceWrite(booking.getId(), reference)));
		}
		try {
			if (!references.isEmpty()) {
				executeCachedBatch(DaoSqlStatements.dml("SQL_INSERT_BOOKING_EXTERNAL_REFERENCE"), references, (entry, statement) -> {
					statement.setInt(1, entry.bookingId());
					statement.setString(2, entry.reference().namespace());
					statement.setString(3, entry.reference().type());
					statement.setString(4, entry.reference().value());
					statement.setTimestamp(5, TypeConverter.toSqlTimestampNow());
				});
			}
		} catch (SQLException exception) {
			throw databaseFailure(getText(SqlErrors.ERROR_DB), exception);
		}
	}

	private record ReferenceWrite(int bookingId, BookingExternalReference reference) {
	}

	private void upsertBookingDetails(Booking booking, BookingMapper mapper) throws SQLException {
		persistSingleDetail(booking, mapper.hasSepaData(booking), DaoSqlStatements.SQL_INSERT_BOOKING_ADDITIONAL_SEPA,
				DaoSqlStatements.SQL_DELETE_BOOKING_ADDITIONAL_SEPA, ps -> mapper.setParamsSepa(booking, ps));
		persistSingleDetail(booking, mapper.hasAdditionalData(booking), DaoSqlStatements.SQL_INSERT_BOOKING_ADDITIONAL,
				DaoSqlStatements.SQL_DELETE_BOOKING_ADDITIONAL, ps -> mapper.setParamsAdditional(booking, ps));
		persistSingleDetail(booking, mapper.hasAdditionalNoteData(booking), DaoSqlStatements.SQL_INSERT_BOOKING_ADDITIONAL_NOTE,
				DaoSqlStatements.SQL_DELETE_BOOKING_ADDITIONAL_NOTE, ps -> mapper.setParamsAdditionalNote(booking, ps));
		persistSingleDetail(booking, mapper.hasAdditionalSourceData(booking), DaoSqlStatements.SQL_INSERT_BOOKING_ADDITIONAL_SOURCE,
				DaoSqlStatements.SQL_DELETE_BOOKING_ADDITIONAL_SOURCE, ps -> mapper.setParamsAdditionalSource(booking, ps));
		persistSingleDetail(booking, mapper.hasAdditionalCreditcardData(booking), DaoSqlStatements.SQL_INSERT_BOOKING_ADDITIONAL_CREDITCARD,
				DaoSqlStatements.SQL_DELETE_BOOKING_ADDITIONAL_CREDITCARD, ps -> mapper.setParamsAdditionalCreditcard(booking, ps));
		persistSingleDetail(booking, mapper.hasForeignCurrencyData(booking), DaoSqlStatements.SQL_INSERT_BOOKING_ADDITIONAL_FOREIGNCURRENCY,
				DaoSqlStatements.SQL_DELETE_BOOKING_ADDITIONAL_FOREIGNCURRENCY, ps -> mapper.setParamsForeignCurrency(booking, ps));
		persistSingleDetail(booking, mapper.hasFeeData(booking), DaoSqlStatements.SQL_INSERT_BOOKING_FEE,
				DaoSqlStatements.SQL_DELETE_BOOKING_FEE, ps -> mapper.setParamsFee(booking, ps));
	}

	private void persistSingleDetail(Booking booking, boolean hasData, String insertSql, String deleteSql,
			SqlStatementBinder parameterBinder) throws SQLException {
		if (!hasData) {
			deleteDetailsById(deleteSql, booking);
			return;
		}
		executeCachedUpdateExactlyOnce(insertSql, parameterBinder);
	}

	private void persistBookingDetails(Set<Booking> bookings, List<Booking> updates, BookingMapper mapper)
			throws SQLException {
		persistDetailBatch(bookings, updates, mapper::hasSepaData,
				DaoSqlStatements.SQL_INSERT_BOOKING_ADDITIONAL_SEPA,
				DaoSqlStatements.SQL_DELETE_BOOKING_ADDITIONAL_SEPA,
				mapper::setParamsSepa);
		persistDetailBatch(bookings, updates, mapper::hasAdditionalData,
				DaoSqlStatements.SQL_INSERT_BOOKING_ADDITIONAL,
				DaoSqlStatements.SQL_DELETE_BOOKING_ADDITIONAL,
				mapper::setParamsAdditional);
		persistDetailBatch(bookings, updates, mapper::hasAdditionalNoteData,
				DaoSqlStatements.SQL_INSERT_BOOKING_ADDITIONAL_NOTE,
				DaoSqlStatements.SQL_DELETE_BOOKING_ADDITIONAL_NOTE,
				mapper::setParamsAdditionalNote);
		persistDetailBatch(bookings, updates, mapper::hasAdditionalSourceData,
				DaoSqlStatements.SQL_INSERT_BOOKING_ADDITIONAL_SOURCE,
				DaoSqlStatements.SQL_DELETE_BOOKING_ADDITIONAL_SOURCE,
				mapper::setParamsAdditionalSource);
		persistDetailBatch(bookings, updates, mapper::hasAdditionalCreditcardData,
				DaoSqlStatements.SQL_INSERT_BOOKING_ADDITIONAL_CREDITCARD,
				DaoSqlStatements.SQL_DELETE_BOOKING_ADDITIONAL_CREDITCARD,
				mapper::setParamsAdditionalCreditcard);
		persistDetailBatch(bookings, updates, mapper::hasForeignCurrencyData,
				DaoSqlStatements.SQL_INSERT_BOOKING_ADDITIONAL_FOREIGNCURRENCY,
				DaoSqlStatements.SQL_DELETE_BOOKING_ADDITIONAL_FOREIGNCURRENCY,
				mapper::setParamsForeignCurrency);
		persistDetailBatch(bookings, updates, mapper::hasFeeData,
				DaoSqlStatements.SQL_INSERT_BOOKING_FEE,
				DaoSqlStatements.SQL_DELETE_BOOKING_FEE,
				mapper::setParamsFee);
	}

	private void persistDetailBatch(Iterable<Booking> bookings, Iterable<Booking> updates,
			Predicate<Booking> hasDetails, String upsertSql, String deleteSql,
			SqlBatchBinder<Booking> upsertBinder) throws SQLException {
		List<Booking> upserts = matching(bookings, hasDetails);
		if (!upserts.isEmpty()) {
			executeCachedBatchExactlyOnce(upsertSql, upserts, upsertBinder);
		}
		deleteDetailsById(deleteSql, matching(updates, hasDetails.negate()));
	}
}
