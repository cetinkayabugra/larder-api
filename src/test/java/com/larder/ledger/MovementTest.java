package com.larder.ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class MovementTest {

    private final UUID a = UUID.randomUUID();
    private final UUID b = UUID.randomUUID();

    private Movement of(long amount, String reference) {
        return new Movement(Movement.Type.TRANSFER, a, b, amount, reference);
    }

    @Test
    void refusesAmountsThatWouldMoveMoneyTheWrongWay() {
        for (long bad : new long[] {0, -1, Long.MIN_VALUE, Movement.MAX_AMOUNT_MINOR + 1}) {
            LedgerException e = assertThrows(LedgerException.class, () -> of(bad, ""));
            assertEquals(LedgerException.Code.INVALID_AMOUNT, e.code());
        }
    }

    @Test
    void refusesTheSameAccountTwice() {
        assertThrows(LedgerException.class,
                () -> new Movement(Movement.Type.TRANSFER, a, a, 1, ""));
    }

    @Test
    void hashMatchesARetryButNotAChangedRequest() {
        assertEquals(of(100, "Rent").hash(), of(100, " Rent ").hash());
        assertEquals(of(100, null).hash(), of(100, "").hash());
        assertNotEquals(of(100, "Rent").hash(), of(101, "Rent").hash());
        assertNotEquals(of(100, "Rent").hash(), of(100, "Food").hash());
    }
}
