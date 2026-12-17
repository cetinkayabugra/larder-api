package com.larder.ledger;

import com.larder.ledger.LedgerException.Code;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LedgerService {

    private record StoredKey(String requestHash, UUID transactionId) {}

    private final JdbcClient jdbc;

    public LedgerService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public Account open(UUID customer, Account.Kind kind, String name) {
        UUID id = UUID.randomUUID();
        insert(id, customer, kind, name);
        return new Account(id, customer, kind, name, "GBP", 0);
    }

    /** Adds pretend money. Its id comes from the customer's, so a retry is the same request. */
    @Transactional
    public Receipt deposit(UUID customer, String idempotencyKey, UUID into, long amountMinor) {
        UUID source = UUID.nameUUIDFromBytes(
                ("demo-funds:" + customer).getBytes(StandardCharsets.UTF_8));
        insert(source, customer, Account.Kind.EXTERNAL, "Demo funds");
        return move(customer, idempotencyKey,
                new Movement(Movement.Type.DEPOSIT, source, into, amountMinor, "Demo deposit"));
    }

    private void insert(UUID id, UUID customer, Account.Kind kind, String name) {
        jdbc.sql(LedgerSql.INSERT_ACCOUNT)
                .param("id", id)
                .param("customer", customer)
                .param("kind", kind.name())
                .param("name", name)
                .update();
    }

    @Transactional(readOnly = true)
    public List<Account> accounts(UUID customer) {
        return jdbc.sql(LedgerSql.FIND_ACCOUNTS)
                .param("customer", customer)
                .query(LedgerService::toAccount)
                .list();
    }

    /**
     * Moves money once, however many times the same request arrives.
     *
     * <p>The key, both postings, both balances and the event commit together or not at all. Row locks
     * make transfers on the same account take turns, so READ COMMITTED is enough: each one reads the
     * balance only after it holds the lock. It also lets a retry that waited on {@code CLAIM_KEY} see
     * what the first request committed.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Receipt move(UUID customer, String idempotencyKey, Movement m) {
        UUID tx = UUID.randomUUID();
        int claimed = jdbc.sql(LedgerSql.CLAIM_KEY)
                .param("customer", customer)
                .param("key", idempotencyKey)
                .param("hash", m.hash())
                .param("tx", tx)
                .update();
        if (claimed == 0) {
            return replay(customer, idempotencyKey, m);
        }

        List<Account> locked = jdbc.sql(LedgerSql.LOCK_ACCOUNTS)
                .param("ids", List.of(m.from(), m.to()))
                .param("customer", customer)
                .query(LedgerService::toAccount)
                .list();
        Account from = pick(locked, m.from());
        Account to = pick(locked, m.to());
        check(from, to, m);

        jdbc.sql(LedgerSql.INSERT_TRANSACTION)
                .param("tx", tx)
                .param("customer", customer)
                .param("type", m.type().name())
                .param("reference", m.reference())
                .param("currency", from.currency())
                .update();
        post(tx, from.id(), -m.amountMinor());
        post(tx, to.id(), m.amountMinor());
        jdbc.sql(LedgerSql.INSERT_EVENT)
                .param("tx", tx)
                .param("type", m.type().name())
                .param("from", from.id())
                .param("to", to.id())
                .param("amount", m.amountMinor())
                .param("currency", from.currency())
                .update();
        return receipt(tx, false);
    }

    /** Newest first. Pass the last id you were given as {@code before} to get the next page. */
    @Transactional(readOnly = true)
    public List<Entry> entries(UUID customer, UUID account, long before, int limit) {
        long owned = jdbc.sql(LedgerSql.OWNS_ACCOUNT)
                .param("account", account)
                .param("customer", customer)
                .query(Long.class)
                .single();
        if (owned == 0) {
            throw new LedgerException(Code.ACCOUNT_NOT_FOUND);
        }
        return jdbc.sql(LedgerSql.FIND_ENTRIES)
                .param("account", account)
                .param("before", before)
                .param("limit", limit)
                .query((rs, row) -> new Entry(
                        rs.getLong("id"),
                        rs.getObject("transaction_id", UUID.class),
                        rs.getString("type"),
                        rs.getString("other_account"),
                        rs.getString("reference"),
                        rs.getLong("amount_minor"),
                        rs.getLong("balance_after_minor"),
                        rs.getObject("created_at", OffsetDateTime.class)))
                .list();
    }

    @Transactional(readOnly = true)
    public Reconciliation reconcile() {
        return jdbc.sql(LedgerSql.RECONCILE)
                .query((rs, row) -> new Reconciliation(
                        rs.getLong("transactions"), rs.getBigDecimal("total"), rs.getLong("wrong")))
                .single();
    }

    private static void check(Account from, Account to, Movement m) {
        // Only a deposit may bring money in from outside, and only the demo can make one.
        boolean fromOutside = from.kind() == Account.Kind.EXTERNAL;
        if (fromOutside && m.type() != Movement.Type.DEPOSIT) {
            throw new LedgerException(Code.CANNOT_SEND_FROM_EXTERNAL);
        }
        if (!from.currency().equals(to.currency())) {
            throw new LedgerException(Code.CURRENCY_MISMATCH);
        }
        if (!fromOutside && from.balanceMinor() < m.amountMinor()) {
            throw new LedgerException(Code.INSUFFICIENT_FUNDS);
        }
    }

    private Receipt replay(UUID customer, String key, Movement m) {
        StoredKey stored = jdbc.sql(LedgerSql.FIND_KEY)
                .param("customer", customer)
                .param("key", key)
                .query((rs, row) -> new StoredKey(
                        rs.getString("request_hash"), rs.getObject("transaction_id", UUID.class)))
                .single();
        if (!stored.requestHash().equals(m.hash())) {
            throw new LedgerException(Code.IDEMPOTENCY_KEY_REUSED);
        }
        return receipt(stored.transactionId(), true);
    }

    private void post(UUID tx, UUID account, long amount) {
        jdbc.sql(LedgerSql.POST)
                .param("tx", tx)
                .param("account", account)
                .param("amount", amount)
                .update();
    }

    private Receipt receipt(UUID tx, boolean replayed) {
        return jdbc.sql(LedgerSql.FIND_RECEIPT)
                .param("tx", tx)
                .query((rs, row) -> new Receipt(
                        rs.getObject("id", UUID.class),
                        rs.getString("type"),
                        rs.getObject("from_id", UUID.class),
                        rs.getObject("to_id", UUID.class),
                        rs.getLong("amount_minor"),
                        rs.getString("currency"),
                        rs.getString("reference"),
                        rs.getObject("created_at", OffsetDateTime.class),
                        replayed))
                .single();
    }

    /** Someone else's account looks the same as a missing one, so ids can't be probed. */
    private static Account pick(List<Account> accounts, UUID id) {
        return accounts.stream()
                .filter(a -> a.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new LedgerException(Code.ACCOUNT_NOT_FOUND));
    }

    private static Account toAccount(ResultSet rs, int row) throws SQLException {
        return new Account(
                rs.getObject("id", UUID.class),
                rs.getObject("customer_id", UUID.class),
                Account.Kind.valueOf(rs.getString("kind")),
                rs.getString("name"),
                rs.getString("currency"),
                rs.getLong("balance_minor"));
    }
}
