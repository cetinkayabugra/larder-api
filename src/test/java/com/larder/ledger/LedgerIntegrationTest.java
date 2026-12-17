package com.larder.ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.larder.ledger.LedgerException.Code;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Runs the whole API against a real PostgreSQL, because the database is where the rules live. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LedgerIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired LedgerService ledger;
    @Autowired JdbcClient jdbc;

    @Value("${local.server.port}")
    int port;

    private final UUID customer = UUID.randomUUID();
    private Account current;
    private Account jar;

    @BeforeEach
    void fundAnAccountWithOneHundredPounds() {
        current = ledger.open(customer, Account.Kind.CURRENT, "Current");
        jar = ledger.open(customer, Account.Kind.JAR, "Holiday");
        ledger.deposit(customer, "fund", current.id(), 100_00);
    }

    @AfterEach
    void theBooksAlwaysBalance() {
        assertTrue(ledger.reconcile().balanced());
    }

    private Movement transfer(Account from, Account to, long amount) {
        return new Movement(Movement.Type.TRANSFER, from.id(), to.id(), amount, "");
    }

    private long balance(Account account) {
        return ledger.accounts(customer).stream()
                .filter(a -> a.id().equals(account.id()))
                .findFirst()
                .orElseThrow()
                .balanceMinor();
    }

    private static Code refusal(Runnable action) {
        return assertThrows(LedgerException.class, action::run).code();
    }

    private static <T> List<T> allAtOnce(List<Callable<T>> work) throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(16)) {
            List<T> results = new ArrayList<>();
            for (Future<T> f : pool.invokeAll(work)) {
                results.add(f.get());
            }
            return results;
        }
    }

    @Test
    void movesMoneyAndRecordsBothSides() {
        Receipt receipt = ledger.move(customer, "k", transfer(current, jar, 25_00));
        assertEquals(75_00, balance(current));
        assertEquals(25_00, balance(jar));
        Entry latest = ledger.entries(customer, current.id(), Long.MAX_VALUE, 10).get(0);
        assertEquals(receipt.transactionId(), latest.transactionId());
        assertEquals(-25_00, latest.amountMinor());
        assertEquals(75_00, latest.balanceAfterMinor());
        assertEquals("Holiday", latest.otherAccount());
    }

    @Test
    void refusesWhatItShould() {
        UUID stranger = UUID.randomUUID();
        Account payee = ledger.open(customer, Account.Kind.EXTERNAL, "Ada");
        assertEquals(Code.INSUFFICIENT_FUNDS,
                refusal(() -> ledger.move(customer, "a", transfer(current, jar, 100_01))));
        assertEquals(Code.ACCOUNT_NOT_FOUND,
                refusal(() -> ledger.move(stranger, "b", transfer(current, jar, 1))));
        assertEquals(Code.CANNOT_SEND_FROM_EXTERNAL,
                refusal(() -> ledger.move(customer, "c", transfer(payee, current, 1))));
        assertEquals(Code.ACCOUNT_NOT_FOUND,
                refusal(() -> ledger.entries(stranger, current.id(), Long.MAX_VALUE, 10)));
        assertEquals(100_00, balance(current));
    }

    @Test
    void aRefusedRequestCanBeRetriedWithTheSameKey() {
        Movement big = transfer(current, jar, 150_00);
        assertEquals(Code.INSUFFICIENT_FUNDS, refusal(() -> ledger.move(customer, "k", big)));
        ledger.deposit(customer, "top-up", current.id(), 50_00);
        ledger.move(customer, "k", big);
        assertEquals(0, balance(current));
    }

    @Test
    void aKeyCannotBeReusedForSomethingElse() {
        ledger.move(customer, "k", transfer(current, jar, 1_00));
        assertEquals(Code.IDEMPOTENCY_KEY_REUSED,
                refusal(() -> ledger.move(customer, "k", transfer(current, jar, 2_00))));
    }

    @Test
    void twentyCopiesOfOneRequestMoveMoneyOnce() throws Exception {
        List<Callable<Receipt>> work = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            work.add(() -> ledger.move(customer, "same", transfer(current, jar, 10_00)));
        }
        List<Receipt> receipts = allAtOnce(work);
        Set<UUID> ids = new HashSet<>();
        receipts.forEach(r -> ids.add(r.transactionId()));
        assertEquals(1, ids.size());
        assertEquals(1, receipts.stream().filter(r -> !r.replayed()).count());
        assertEquals(90_00, balance(current));
    }

    @Test
    void simultaneousTransfersCannotSpendTheSameMoneyTwice() throws Exception {
        List<Callable<Boolean>> work = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            String key = "race-" + i;
            work.add(() -> {
                try {
                    ledger.move(customer, key, transfer(current, jar, 3_00));
                    return true;
                } catch (LedgerException e) {
                    return false;
                }
            });
        }
        long paid = allAtOnce(work).stream().filter(ok -> ok).count();
        assertEquals(33, paid, "£100 covers thirty-three £3 transfers");
        assertEquals(1_00, balance(current));
        assertEquals(99_00, balance(jar));
    }

    @Test
    void transfersInOppositeDirectionsDoNotDeadlock() throws Exception {
        ledger.move(customer, "start", transfer(current, jar, 50_00));
        List<Callable<Receipt>> work = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            String key = "swap-" + i;
            Movement m = i % 2 == 0 ? transfer(current, jar, 1_00) : transfer(jar, current, 1_00);
            work.add(() -> ledger.move(customer, key, m));
        }
        allAtOnce(work);
        assertEquals(50_00, balance(current));
    }

    @Test
    void everyTransactionLeavesExactlyOneEvent() {
        UUID tx = ledger.move(customer, "k", transfer(current, jar, 1_00)).transactionId();
        ledger.move(customer, "k", transfer(current, jar, 1_00));
        long events = jdbc.sql("SELECT count(*) FROM outbox WHERE aggregate_id = :tx")
                .param("tx", tx).query(Long.class).single();
        assertEquals(1, events);
    }

    @Test
    void theDatabaseItselfRefusesToRewriteHistory() {
        assertThrows(DataAccessException.class,
                () -> jdbc.sql("UPDATE postings SET amount_minor = amount_minor + 1").update());
        assertThrows(DataAccessException.class, () -> jdbc.sql("DELETE FROM transactions").update());
    }

    @Test
    void theHttpApiAnswersWithTheRightStatus() throws Exception {
        String body = """
                {"fromAccountId":"%s","toAccountId":"%s","amountMinor":%d}""";
        String ok = body.formatted(current.id(), jar.id(), 500);
        assertEquals(201, send("h1", ok).statusCode());
        assertEquals(200, send("h1", ok).statusCode());
        HttpResponse<String> broke = send("h2", body.formatted(current.id(), jar.id(), 999_999));
        assertEquals(422, broke.statusCode());
        assertTrue(broke.body().contains("INSUFFICIENT_FUNDS"));
        assertEquals(400, send("h3", body.formatted(current.id(), jar.id(), -5)).statusCode());
        assertEquals(400, send(null, ok).statusCode());
        assertEquals(95_00, balance(current));
    }

    private HttpResponse<String> send(String key, String json)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/api/transfers"))
                .header("Content-Type", "application/json")
                .header("X-Customer-Id", customer.toString())
                .POST(HttpRequest.BodyPublishers.ofString(json));
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
