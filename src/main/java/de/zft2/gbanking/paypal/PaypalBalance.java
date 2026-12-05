package de.zft2.gbanking.paypal;

import java.math.BigDecimal;
import java.time.LocalDate;

public record PaypalBalance(String currency, BigDecimal amount, LocalDate bankDate) {

	public PaypalBalance(String currency, BigDecimal amount) {
		this(currency, amount, null);
	}
}
