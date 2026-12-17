package com.larder.ledger;

/** Every statement the ledger runs, in one place so they can be read and tested as a set. */
final class LedgerSql {

    private LedgerSql() {}

    static final String INSERT_ACCOUNT = """
            INSERT INTO accounts (id, customer_id, kind, name)
            VALUES (:id, :customer, :kind, :name)
            ON CONFLICT (id) DO NOTHING
            """;

    static final String FIND_ACCOUNTS = """
            SELECT id, customer_id, kind, name, currency, balance_minor
            FROM accounts WHERE customer_id = :customer ORDER BY created_at, id
            """;

    /**
     * Locks always go on in id order. Two transfers between the same accounts in opposite
     * directions therefore queue up instead of deadlocking.
     */
    static final String LOCK_ACCOUNTS = """
            SELECT id, customer_id, kind, name, currency, balance_minor
            FROM accounts WHERE id IN (:ids) AND customer_id = :customer
            ORDER BY id FOR UPDATE
            """;

    /** If another request holds the same key, this waits for it to finish, then inserts nothing. */
    static final String CLAIM_KEY = """
            INSERT INTO idempotency_keys (customer_id, key, request_hash, transaction_id)
            VALUES (:customer, :key, :hash, :tx)
            ON CONFLICT (customer_id, key) DO NOTHING
            """;

    static final String FIND_KEY = """
            SELECT request_hash, transaction_id
            FROM idempotency_keys WHERE customer_id = :customer AND key = :key
            """;

    static final String INSERT_TRANSACTION = """
            INSERT INTO transactions (id, customer_id, type, reference, currency)
            VALUES (:tx, :customer, :type, :reference, :currency)
            """;

    /** Changes one balance and records the line that explains it, together. */
    static final String POST = """
            WITH moved AS (
                UPDATE accounts SET balance_minor = balance_minor + :amount
                WHERE id = :account
                RETURNING id, currency, balance_minor
            )
            INSERT INTO postings (transaction_id, account_id, currency, amount_minor, balance_after_minor)
            SELECT :tx, id, currency, :amount, balance_minor FROM moved
            """;

    static final String INSERT_EVENT = """
            INSERT INTO outbox (event_type, aggregate_id, payload)
            VALUES ('MoneyMoved', :tx, jsonb_build_object(
                'transactionId', CAST(:tx AS text), 'type', CAST(:type AS text),
                'from', CAST(:from AS text), 'to', CAST(:to AS text),
                'amountMinor', CAST(:amount AS bigint), 'currency', CAST(:currency AS text)))
            """;

    static final String FIND_RECEIPT = """
            SELECT t.id, t.type, sent.account_id AS from_id, received.account_id AS to_id,
                   received.amount_minor, t.currency, t.reference, t.created_at
            FROM transactions t
            JOIN postings sent ON sent.transaction_id = t.id AND sent.amount_minor < 0
            JOIN postings received ON received.transaction_id = t.id AND received.amount_minor > 0
            WHERE t.id = :tx
            """;

    static final String OWNS_ACCOUNT = """
            SELECT count(*) FROM accounts WHERE id = :account AND customer_id = :customer
            """;

    /** Pages by id, so the list stays steady while new entries arrive. */
    static final String FIND_ENTRIES = """
            SELECT p.id, p.transaction_id, t.type, other.name AS other_account, t.reference,
                   p.amount_minor, p.balance_after_minor, t.created_at
            FROM postings p
            JOIN transactions t ON t.id = p.transaction_id
            JOIN postings q ON q.transaction_id = p.transaction_id AND q.account_id <> p.account_id
            JOIN accounts other ON other.id = q.account_id
            WHERE p.account_id = :account AND p.id < :before
            ORDER BY p.id DESC LIMIT :limit
            """;

    static final String RECONCILE = """
            SELECT (SELECT count(*) FROM transactions) AS transactions,
                   (SELECT coalesce(sum(amount_minor), 0) FROM postings) AS total,
                   (SELECT count(*) FROM accounts a
                    WHERE a.balance_minor <> (SELECT coalesce(sum(p.amount_minor), 0)
                                              FROM postings p WHERE p.account_id = a.id)) AS wrong
            """;
}
