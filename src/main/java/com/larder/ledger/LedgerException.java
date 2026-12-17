package com.larder.ledger;

/** A request the ledger refused. Throwing it rolls the whole transaction back, so no money moves. */
public class LedgerException extends RuntimeException {

    public enum Code {
        INVALID_AMOUNT("The amount must be above zero and no more than the limit."),
        SAME_ACCOUNT("Choose two different accounts."),
        ACCOUNT_NOT_FOUND("That account doesn't exist."),
        CANNOT_SEND_FROM_EXTERNAL("Money can't be taken from a payee."),
        CURRENCY_MISMATCH("Both accounts must use the same currency."),
        INSUFFICIENT_FUNDS("There isn't enough money in that account."),
        IDEMPOTENCY_KEY_REUSED("That Idempotency-Key was already used for a different request.");

        private final String message;

        Code(String message) {
            this.message = message;
        }
    }

    private final Code code;

    public LedgerException(Code code) {
        super(code.message);
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
