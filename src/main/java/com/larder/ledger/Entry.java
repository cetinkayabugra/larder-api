package com.larder.ledger;

import java.time.OffsetDateTime;
import java.util.UUID;

/** One line of an account's history. {@code amountMinor} is negative when money left. */
public record Entry(
        long id,
        UUID transactionId,
        String type,
        String otherAccount,
        String reference,
        long amountMinor,
        long balanceAfterMinor,
        OffsetDateTime createdAt) {}
