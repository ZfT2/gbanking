package de.zft2.gbanking.db.dao;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

import de.zft2.gbanking.db.dao.BookingRule.JoinType;

/**
 * Category assignment with delegated search properties for the combined rule editor.
 */
public class CategoryRule extends Dao implements Serializable {

	private static final long serialVersionUID = 1674957549446339777L;

	private BookingRule bookingRule = new BookingRule();
	private Category category;
	private boolean overwriteExistingCategories = true;

	public BookingRule getBookingRule() {
		return bookingRule;
	}

	public void setBookingRule(BookingRule bookingRule) {
		this.bookingRule = Objects.requireNonNull(bookingRule, "bookingRule");
	}

	public Category getCategory() {
		return category;
	}

	public void setCategory(Category category) {
		this.category = category;
	}

	public boolean isOverwriteExistingCategories() {
		return overwriteExistingCategories;
	}

	public void setOverwriteExistingCategories(boolean overwriteExistingCategories) {
		this.overwriteExistingCategories = overwriteExistingCategories;
	}

	public String getName() {
		return bookingRule.getName();
	}

	public void setName(String name) {
		bookingRule.setName(name);
	}

	public LocalDate getFilterDateFrom() {
		return bookingRule.getFilterDateFrom();
	}

	public void setFilterDateFrom(LocalDate date) {
		bookingRule.setFilterDateFrom(date);
	}

	public LocalDate getFilterDateTo() {
		return bookingRule.getFilterDateTo();
	}

	public void setFilterDateTo(LocalDate date) {
		bookingRule.setFilterDateTo(date);
	}

	public BigDecimal getFilterAmountFrom() {
		return bookingRule.getFilterAmountFrom();
	}

	public void setFilterAmountFrom(BigDecimal amount) {
		bookingRule.setFilterAmountFrom(amount);
	}

	public BigDecimal getFilterAmountTo() {
		return bookingRule.getFilterAmountTo();
	}

	public void setFilterAmountTo(BigDecimal amount) {
		bookingRule.setFilterAmountTo(amount);
	}

	public String getFilterRecipientName() {
		return bookingRule.getFilterRecipientName();
	}

	public void setFilterRecipientName(String name) {
		bookingRule.setFilterRecipientName(name);
	}

	public String getFilterRecipientIban() {
		return bookingRule.getFilterRecipientIban();
	}

	public void setFilterRecipientIban(String iban) {
		bookingRule.setFilterRecipientIban(iban);
	}

	public String getFilterRecipientAccountNumber() {
		return bookingRule.getFilterRecipientAccountNumber();
	}

	public void setFilterRecipientAccountNumber(String number) {
		bookingRule.setFilterRecipientAccountNumber(number);
	}

	public List<String> getFilterPurposes() {
		return bookingRule.getFilterPurposes();
	}

	public void setFilterPurposes(List<String> purposes) {
		bookingRule.setFilterPurposes(purposes);
	}

	public JoinType getJoinType() {
		return bookingRule.getJoinType();
	}

	public void setJoinType(JoinType joinType) {
		bookingRule.setJoinType(joinType);
	}

	public JoinType getJoinTypePurpose() {
		return bookingRule.getJoinTypePurpose();
	}

	public void setJoinTypePurpose(JoinType joinType) {
		bookingRule.setJoinTypePurpose(joinType);
	}

	public boolean isFilterRecipientIsRegex() {
		return bookingRule.isFilterRecipientIsRegex();
	}

	public void setFilterRecipientIsRegex(boolean regex) {
		bookingRule.setFilterRecipientIsRegex(regex);
	}

	public boolean isFilterPurposeIsRegex() {
		return bookingRule.isFilterPurposeIsRegex();
	}

	public void setFilterPurposeIsRegex(boolean regex) {
		bookingRule.setFilterPurposeIsRegex(regex);
	}

	public List<BankAccount> getBankAccountList() {
		return bookingRule.getBankAccountList();
	}

	public void setBankAccountList(List<BankAccount> accounts) {
		bookingRule.setBankAccountList(accounts);
	}
}
