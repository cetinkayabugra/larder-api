package com.larder.ledger;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

/** A request to move money from one account to another. */
public record Movement(Type type, UUID from, UUID to, long amountMinor, String reference) {

    public static final long MAX_AMOUNT_MINOR = 1_000_000_00L;

    public enum Type {
        TRANSFER,
        DEPOSIT
    }

    public Movement {
        reference = reference == null ? "" : reference.strip();
        if (amountMinor <= 0 || amountMinor > MAX_AMOUNT_MINOR) {
            throw new LedgerException(LedgerException.Code.INVALID_AMOUNT);
        }
        if (from.equals(to)) {
            throw new LedgerException(LedgerException.Code.SAME_ACCOUNT);
        }
    }

    /** Tells a genuine retry from a different request that reuses the same idempotency key. */
    String hash() {
        String canonical = String.join("\n", type.name(), from.toString(), to.toString(),
                Long.toString(amountMinor), reference);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java runtime provides SHA-256", e);
        }
    }
}
