package com.larder.ledger;

import java.util.UUID;

/** {@code balanceMinor} is in whole minor units: pence for GBP. */
public record Account(
        UUID id, UUID customerId, Kind kind, String name, String currency, long balanceMinor) {

    public enum Kind {
        /** Everyday spending money. */
        CURRENT,
        /** Money the customer has set aside. */
        JAR,
        /** Someone outside the bank, such as a payee. The only kind that may go below zero. */
        EXTERNAL
    }
}
