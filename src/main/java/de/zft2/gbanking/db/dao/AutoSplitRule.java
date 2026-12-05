package de.zft2.gbanking.db.dao;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

import de.zft2.gbanking.util.Amounts;

public class AutoSplitRule extends Dao {

	public enum AmountType {
		FIXED(0), PERCENTAGE(1), REGEX(2), REMAINDER(3);

		private final int id;

		AmountType(int id) {
			this.id = id;
		}

		public int getId() {
			return id;
		}

		public static AmountType fromId(int id) {
			for (AmountType type : values()) {
				if (type.id == id) {
					return type;
				}
			}
			throw new IllegalArgumentException("Unknown split amount type: " + id);
		}
	}

	// A null purpose inherits the parent purpose; an empty string explicitly clears it.
	public record Item(AmountType amountType, BigDecimal amountValue, String regexGroup, Integer categoryId, String purpose,
			Integer targetAccountId) {
		public Item(AmountType amountType, BigDecimal amountValue, String regexGroup, Integer categoryId, String purpose) {
			this(amountType, amountValue, regexGroup, categoryId, purpose, null);
		}

		public Item {
			Objects.requireNonNull(amountType, "amountType");
		}

		public void validateAmount() {
			if (amountType == AmountType.FIXED || amountType == AmountType.PERCENTAGE) {
				Amounts.requirePositive(amountValue, "amountValue");
			}
		}
	}

	private BookingRule bookingRule = new BookingRule();
	private boolean active = true;
	private List<Item> items = List.of();

	public BookingRule getBookingRule() {
		return bookingRule;
	}

	public void setBookingRule(BookingRule bookingRule) {
		this.bookingRule = Objects.requireNonNull(bookingRule, "bookingRule");
	}

	public boolean isActive() {
		return active;
	}

	public void setActive(boolean active) {
		this.active = active;
	}

	public List<Item> getItems() {
		return items;
	}

	public void setItems(List<Item> items) {
		this.items = List.copyOf(items);
	}
}
