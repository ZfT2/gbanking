package de.zft2.gbanking.service.moneytransfer;

public record MoneyTransferExecutionResult(boolean successful, boolean wrongPin) {
}
