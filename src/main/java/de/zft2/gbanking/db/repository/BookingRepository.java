package de.zft2.gbanking.db.repository;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import de.zft2.gbanking.db.DaoSqlStatements;
import de.zft2.gbanking.db.DbSession;
import de.zft2.gbanking.db.StatementsConfig.ResultType;
import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.BookingExternalReference;
import de.zft2.gbanking.db.dao.Dao;

public final class BookingRepository extends JdbcDaoRepository<Booking> {

	public BookingRepository(DbSession session) {
		super(Booking.class, session);
	}

	@Override
	public Booking findById(int id, ResultType resultType) throws SQLException {
		Booking booking = super.findById(id, resultType);
		if (booking != null) {
			loadReferences(List.of(booking));
		}
		return booking;
	}

	@Override
	public List<Booking> findAll(Query query, Dao criteria) throws SQLException {
		List<Booking> bookings = super.findAll(query, criteria);
		loadReferences(bookings);
		return bookings;
	}

	public void loadReferences(List<Booking> bookings) throws SQLException {
		Map<Integer, Booking> byId = new HashMap<>();
		bookings.forEach(booking -> byId.put(booking.getId(), booking));
		consumeByIds(DaoSqlStatements.dml("SQL_SELECT_BOOKING_EXTERNAL_REFERENCES"), byId.keySet(), rows -> {
			while (rows.next()) {
				byId.get(rows.getInt("booking_id")).addExternalReferences(List.of(new BookingExternalReference(
						rows.getString("referenceNamespace"), rows.getString("referenceType"), rows.getString("referenceValue"))));
			}
			return null;
		});
	}

	@Override
	protected String selectByIdSql(ResultType resultType) {
		return resultType.isWithRelations()
				? DaoSqlStatements.SQL_SELECT_BOOKING_FULL_BY_ID
				: super.selectByIdSql(resultType);
	}

	@Override
	protected ResultType rowResultType(ResultType requestedResultType) {
		return requestedResultType.isWithRelations() ? ResultType.FULL : ResultType.WITHOUT_RELATIONS;
	}
}
