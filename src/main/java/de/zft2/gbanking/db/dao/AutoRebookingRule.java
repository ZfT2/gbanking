package de.zft2.gbanking.db.dao;

import java.util.Objects;

public class AutoRebookingRule extends Dao {

	private BookingRule bookingRule = new BookingRule();
	private int targetAccountId;
	private boolean active = true;

	public BookingRule getBookingRule() {
		return bookingRule;
	}

	public void setBookingRule(BookingRule bookingRule) {
		this.bookingRule = Objects.requireNonNull(bookingRule, "bookingRule");
	}

	public int getTargetAccountId() {
		return targetAccountId;
	}

	public void setTargetAccountId(int targetAccountId) {
		this.targetAccountId = targetAccountId;
	}

	public boolean isActive() {
		return active;
	}

	public void setActive(boolean active) {
		this.active = active;
	}
}
