package com.larder.ledger;

import java.math.BigDecimal;

/** Proof that the books add up, worked out from the postings alone. */
public record Reconciliation(
        long transactions, BigDecimal sumOfAllPostings, long accountsThatDisagree) {

    public boolean balanced() {
        return sumOfAllPostings.signum() == 0 && accountsThatDisagree == 0;
    }
}
