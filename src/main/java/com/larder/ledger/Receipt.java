package com.larder.ledger;

import java.time.OffsetDateTime;
import java.util.UUID;

/** A completed movement. {@code replayed} is true when a retry returned the original. */
public record Receipt(
        UUID transactionId,
        String type,
        UUID from,
        UUID to,
        long amountMinor,
        String currency,
        String reference,
        OffsetDateTime createdAt,
        boolean replayed) {}
