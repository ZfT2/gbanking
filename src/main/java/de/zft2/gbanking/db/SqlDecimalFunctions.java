package de.zft2.gbanking.db;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;

import org.sqlite.Function;

import de.zft2.gbanking.db.dao.enu.Currency;
import de.zft2.gbanking.exception.GBankingException;
import de.zft2.gbanking.util.Amounts;

final class SqlDecimalFunctions extends Function {

	private enum Operation {
		MINOR("gb_money_minor", 2), MATCH_MINOR("gb_money_match_minor", 2), DECIMAL("gb_money_decimal", 2),
		VALID("gb_decimal_valid", 1), COMPARE("gb_decimal_compare", 2);

		private final String name;
		private final int arguments;

		Operation(String name, int arguments) {
			this.name = name;
			this.arguments = arguments;
		}
	}

	private final Operation operation;

	private SqlDecimalFunctions(Operation operation) {
		this.operation = operation;
	}

	static void register(Connection connection) throws SQLException {
		for (Operation operation : Operation.values()) {
			Function.create(connection, operation.name, new SqlDecimalFunctions(operation),
					operation.arguments, Function.FLAG_DETERMINISTIC);
		}
	}

	@Override
	protected void xFunc() throws SQLException {
		String first = value_text(0);
		if (first == null) {
			if (operation == Operation.VALID) {
				result(1);
			} else {
				result();
			}
			return;
		}
		try {
			switch (operation) {
			case MINOR -> result(Amounts.toMinorUnits(new BigDecimal(first), currency()));
			case MATCH_MINOR -> {
				try {
					result(new BigDecimal(first).movePointRight(currency().getMinorUnitDigits()).longValueExact());
				} catch (ArithmeticException exception) {
					// An amount outside the target currency's units cannot match any stored integer.
					result();
				}
			}
			case DECIMAL -> result(Amounts.fromMinorUnits(Long.parseLong(first), currency()).toPlainString());
			case VALID -> result(first.equals(Amounts.decimalText(new BigDecimal(first))) ? 1 : 0);
			case COMPARE -> {
				String second = value_text(1);
				if (second == null) {
					result();
				} else {
					result(new BigDecimal(first).compareTo(new BigDecimal(second)));
				}
			}
			}
		} catch (NumberFormatException | GBankingException exception) {
			throw new SQLException("Ungültiger oder nicht exakt darstellbarer Geldwert.", exception);
		}
	}

	private Currency currency() throws SQLException {
		Currency currency = Currency.forInt(Integer.parseInt(value_text(1)));
		if (currency == null) {
			throw new SQLException("Für die exakte Geldspeicherung fehlt eine gültige Währung.");
		}
		return currency;
	}
}
