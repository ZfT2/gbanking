package de.zft2.gbanking.mapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import de.zft2.gbanking.db.dao.Booking;
import de.zft2.gbanking.db.dao.BookingFee;
import de.zft2.gbanking.db.dao.enu.Currency;
import de.zft2.gbanking.exception.GBankingException;

class BookingCurrencyMapperTest {

	@ParameterizedTest
	@CsvSource({"EUR, 12.345", "JPY, 12.34"})
	void rejectsSourceMoneyWithFractionalMinorUnits(Currency currency, BigDecimal amount) {
		assertThrows(GBankingException.class, () -> BookingCurrencyMapper.mapAmounts(new Booking(), amount,
				currency.name(), currency, null, null, null));
		assertThrows(GBankingException.class, () -> BookingCurrencyMapper.createFee(amount, currency.name(), currency));
		Currency baseCurrency = currency == Currency.JPY ? Currency.EUR : Currency.JPY;
		assertThrows(GBankingException.class, () -> BookingCurrencyMapper.createForeignCurrencyDetails(
				BigDecimal.TEN, baseCurrency, amount, currency.name(), null));
	}

	@Test
	void mapAmounts_shouldDefaultOnlyMissingAmountCurrencyToAccountCurrency() {
		Booking booking = new Booking();

		BookingCurrencyMapper.mapAmounts(booking, new BigDecimal("12.34"), null, Currency.CHF,
				null, null, null);

		assertEquals(new BigDecimal("12.34"), booking.getAmount());
		assertNull(booking.getForeignCurrencyDetails());
	}

	@Test
	void mapAmounts_shouldRejectForeignAmountWithoutConvertedBaseAmount() {
		Booking booking = new Booking();
		BigDecimal amount = new BigDecimal("10.00");

		GBankingException exception = assertThrows(GBankingException.class,
				() -> BookingCurrencyMapper.mapAmounts(booking, amount, "USD", Currency.EUR,
						null, null, null));

		assertTrue(exception.getMessage().contains("keinen Betrag in der Kontowährung EUR"));
	}

	@Test
	void mapAmounts_shouldNormalizeExchangeRateToForeignTimesRateEqualsBase() {
		Booking booking = new Booking();

		BookingCurrencyMapper.mapAmounts(booking, new BigDecimal("8.75"), "EUR", Currency.EUR,
				new BigDecimal("10.00"), "USD", new BigDecimal("1.142857"));

		assertEquals(new BigDecimal("0.875"), booking.getForeignCurrencyDetails().getExchangeRateToBaseCurrency());
	}

	@Test
	void mapAmounts_shouldNormalizeForeignAmountSign() {
		Booking booking = new Booking();

		BookingCurrencyMapper.mapAmounts(booking, new BigDecimal("-8.75"), "EUR", Currency.EUR,
				new BigDecimal("10.00"), "USD", null);

		assertEquals(new BigDecimal("-10.00"), booking.getForeignCurrencyDetails().getForeignAmount());
	}

	@Test
	void currency_shouldRejectExplicitUnknownCodeAndFeeShouldDefaultMissingCurrency() {
		GBankingException exception = assertThrows(GBankingException.class, () -> Currency.forCode("ZZZ"));
		BookingFee fee = BookingCurrencyMapper.createFee(new BigDecimal("1.25"), null, Currency.GBP);

		assertTrue(exception.getMessage().contains("Währung ZZZ wird noch nicht unterstützt"));
		assertEquals(Currency.GBP, fee.getCurrency());
	}

	@Test
	void currency_shouldMapExtendedCurrencySet() {
		assertEquals(40, Currency.values().length);
		assertEquals(Currency.PEN, Currency.forInt(40));
		assertEquals(Currency.MXN, Currency.forCode("mxn"));
		assertEquals(2, Currency.EUR.getMinorUnitDigits());
		assertEquals(0, Currency.JPY.getMinorUnitDigits());
	}

	@Test
	void createFee_shouldRejectCurrencyWithoutAmount() {
		assertThrows(GBankingException.class,
				() -> BookingCurrencyMapper.createFee(null, "USD", Currency.EUR));
	}
}
