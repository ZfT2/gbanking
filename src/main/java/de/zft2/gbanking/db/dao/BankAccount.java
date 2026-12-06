package de.zft2.gbanking.db.dao;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.LocalDateTime;
import java.util.List;

import de.zft2.core.dto.Account;
import de.zft2.gbanking.db.dao.enu.AccountState;
import de.zft2.gbanking.db.dao.enu.AccountType;
import de.zft2.gbanking.db.dao.enu.Currency;

public class BankAccount extends Dao implements Serializable, Account<Booking> {
	/**
	 * 
	 */
	private static final long serialVersionUID = 1896883783278517707L;

	private Integer bankAccessId;
	private Integer parentAccountId;
	private String providerAccountId;
	private String accountName;
	private AccountType accountType;
	private Currency baseCurrency = Currency.EUR;
	private String iban;
	private String bic;
	private String number;
	private String subnumber;
	private String bankName;
	private String blz;
	private int hbciAccountType;
	private transient BankAccountLimit accountLimit;
	private String customerid;
	private String ownerName;
	private String ownerName2;
	private String country;
	private String creditorid;
	private boolean isSEPAAccount;
	private boolean isOfflineAccount;
	private AccountState accountState;
	private LocalDate closedAt;
	private BigDecimal balance;
	private LocalDate createdAt;
	private transient LocalDateTime sessionRetrievalAt;
	private transient String parentAccount;
	private transient String providerReferenceAccountKey;

	private List<BusinessCase> allowedBusinessCases;
	private List<Booking> bookings;

	public LocalDate getClosedAt() {
		return closedAt;
	}

	public void setClosedAt(LocalDate closedAt) {
		this.closedAt = closedAt;
	}

	public boolean isClosed() {
		return closedAt != null && !closedAt.isAfter(LocalDate.now(ZoneId.systemDefault()));
	}

	public String getDefaultAccountName() {
		return bankName + " - " + accountType + " - " + (iban != null ? iban : number);
	}

	public String getAccountName() {
		if (accountName != null) {
			return accountName;
		}
		return null;
	}

	public void setAccountName(String accountName) {
		this.accountName = accountName;
	}

	@Override
	public String getNamePP() {
		return getAccountName();
	}

	@Override
	public void setNamePP(String namePP) {
		setAccountName(namePP);
	}

	@Override
	public String getParentAccount() {
		return parentAccount;
	}

	@Override
	public void setParentAccount(String parentAccount) {
		this.parentAccount = parentAccount;
	}

	public String getProviderReferenceAccountKey() {
		return providerReferenceAccountKey;
	}

	public void setProviderReferenceAccountKey(String providerReferenceAccountKey) {
		this.providerReferenceAccountKey = providerReferenceAccountKey;
	}

	public Integer getBankAccessId() {
		return bankAccessId;
	}

	public void setBankAccessId(Integer bankAccessId) {
		this.bankAccessId = bankAccessId;
	}

	public Integer getParentAccountId() {
		return parentAccountId;
	}

	public void setParentAccountId(Integer parentAccountId) {
		this.parentAccountId = parentAccountId;
	}

	public String getProviderAccountId() {
		return providerAccountId;
	}

	public void setProviderAccountId(String providerAccountId) {
		this.providerAccountId = providerAccountId;
	}

	public AccountType getAccountType() {
		return accountType;
	}

	public void setAccountType(AccountType accountType) {
		this.accountType = accountType;
	}

	public Currency getBaseCurrency() {
		return baseCurrency;
	}

	public void setBaseCurrency(Currency baseCurrency) {
		this.baseCurrency = baseCurrency != null ? baseCurrency : Currency.EUR;
	}

	public String getCurrency() {
		return baseCurrency != null ? baseCurrency.name() : null;
	}

	public void setCurrency(String currency) {
		this.baseCurrency = Currency.forCodeOrDefault(currency, Currency.EUR);
	}

	public String getIban() {
		return iban;
	}

	public void setIban(String iban) {
		this.iban = iban;
	}

	public String getBic() {
		return bic;
	}

	public void setBic(String bic) {
		this.bic = bic;
	}

	public String getNumber() {
		return number;
	}

	public void setNumber(String number) {
		this.number = number;
	}

	public String getSubnumber() {
		return subnumber;
	}

	public void setSubnumber(String subnumber) {
		this.subnumber = subnumber;
	}

	public String getBankName() {
		return bankName;
	}

	public void setBankName(String bankName) {
		this.bankName = bankName;
	}

	public String getBlz() {
		return blz;
	}

	public void setBlz(String blz) {
		this.blz = blz;
	}

	public int getHbciAccountType() {
		return hbciAccountType;
	}

	public void setHbciAccountType(int hbciAccountType) {
		this.hbciAccountType = hbciAccountType;
	}

	/**
	 * Latest limit reported by the bank; persisted as history in {@code bankAccountLimit}, not loaded with the account.
	 */
	public BankAccountLimit getLimit() {
		return accountLimit;
	}

	public void setLimit(BankAccountLimit limit) {
		this.accountLimit = limit;
	}

	public String getCustomerid() {
		return customerid;
	}

	public void setCustomerid(String customerid) {
		this.customerid = customerid;
	}

	public String getOwnerName() {
		return ownerName;
	}

	public void setOwnerName(String ownerName) {
		this.ownerName = ownerName;
	}

	public String getOwnerName2() {
		return ownerName2;
	}

	public void setOwnerName2(String ownerName2) {
		this.ownerName2 = ownerName2;
	}

	public String getCountry() {
		return country;
	}

	public void setCountry(String country) {
		this.country = country;
	}

	public String getCreditorid() {
		return creditorid;
	}

	public void setCreditorid(String creditorid) {
		this.creditorid = creditorid;
	}

	public boolean isSEPAAccount() {
		return isSEPAAccount;
	}

	public void setSEPAAccount(boolean isSEPAAccount) {
		this.isSEPAAccount = isSEPAAccount;
	}

	public boolean isOfflineAccount() {
		return isOfflineAccount;
	}

	public void setOfflineAccount(boolean isOfflineAccount) {
		this.isOfflineAccount = isOfflineAccount;
	}

	public AccountState getAccountState() {
		return accountState;
	}

	public void setAccountState(AccountState accountState) {
		this.accountState = accountState;
	}

	public BigDecimal getBalance() {
		return balance;
	}

	public void setBalance(BigDecimal balance) {
		this.balance = balance;
	}

	public LocalDate getCreatedAt() {
		return createdAt;
	}

	public void setCreatedAt(LocalDate createdAt) {
		this.createdAt = createdAt;
	}

	public LocalDateTime getSessionRetrievalAt() {
		return sessionRetrievalAt;
	}

	public void setSessionRetrievalAt(LocalDateTime sessionRetrievalAt) {
		this.sessionRetrievalAt = sessionRetrievalAt;
	}

	public List<BusinessCase> getAllowedBusinessCases() {
		return allowedBusinessCases;
	}

	public void setAllowedBusinessCases(List<BusinessCase> allowedBusinessCases) {
		this.allowedBusinessCases = allowedBusinessCases;
	}

	public List<Booking> getBookings() {
		return bookings;
	}

	public void setBookings(List<Booking> bookings) {
		this.bookings = bookings;
	}

	@Override
	public String toString() {
		return accountName;
	}

}
