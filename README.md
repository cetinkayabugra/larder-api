# Larder API

The ledger behind Larder, a made-up bank. It moves money between accounts using double-entry bookkeeping, and keeps the books right when requests are repeated or arrive at the same moment.

Java 21, Spring Boot 4.2, PostgreSQL 16, Flyway, Testcontainers.

## Run it

You need JDK 21 and Docker Desktop, with Docker running.

```powershell
winget install Microsoft.OpenJDK.21
winget install Docker.DockerDesktop
```

Then, in this folder:

```powershell
.\gradlew.bat test       # runs every test against a real PostgreSQL in Docker
.\gradlew.bat bootRun    # starts PostgreSQL and the API on http://127.0.0.1:8080
```

On macOS or Linux, use `./gradlew`.

## Try it

```powershell
$api = "http://127.0.0.1:8080/api"
$me  = @{ "X-Customer-Id" = [guid]::NewGuid() }
function Post($path, $body, $key) {
  $headers = $me.Clone(); if ($key) { $headers["Idempotency-Key"] = $key }
  Invoke-RestMethod "$api/$path" -Method Post -Headers $headers -ContentType "application/json" -Body ($body | ConvertTo-Json)
}

$current = Post "accounts" @{ kind = "CURRENT"; name = "Current" }
$jar     = Post "accounts" @{ kind = "JAR"; name = "Lisbon trip" }
Post "demo/deposits" @{ accountId = $current.id; amountMinor = 10000 } "fund-1"
Post "transfers" @{ fromAccountId = $current.id; toAccountId = $jar.id; amountMinor = 2500 } "move-1"
Post "transfers" @{ fromAccountId = $current.id; toAccountId = $jar.id; amountMinor = 2500 } "move-1"   # replayed = True, no money moves
Invoke-RestMethod "$api/accounts" -Headers $me
Invoke-RestMethod "$api/demo/reconciliation" -Headers $me
```

## Endpoints

| Request | What it does |
| --- | --- |
| `POST /api/accounts` | Opens a `CURRENT` account, a `JAR`, or an `EXTERNAL` payee |
| `GET /api/accounts` | Your accounts and balances |
| `GET /api/accounts/{id}/entries?before=&limit=` | History, newest first. Pass the last `id` as `before` for the next page |
| `POST /api/transfers` | Moves money. Needs an `Idempotency-Key` header |
| `POST /api/demo/deposits` | Adds pretend money. Demo only |
| `GET /api/demo/reconciliation` | Proves the books add up. Demo only |

Amounts are whole pence. Errors are RFC 9457 problem details with a `code`, such as `INSUFFICIENT_FUNDS`.

## Decisions worth knowing

**The database enforces the rules.** A check at commit makes every transaction's postings add up to zero. Balances can't go below zero, history can't be edited, and one transaction can't mix currencies. A bug in the Java code can't break any of these.

**Retries are safe.** The idempotency key is saved in the same commit as the money. Two copies arriving together can't both win: the second waits on the first, then gets the original receipt. A key reused for a different request is refused, and a refused transfer leaves its key free to try again.

**Transfers on one account take turns.** Each transfer locks both account rows before reading a balance, so two can't spend the same money. Locks always go on in id order, so opposite transfers can't deadlock. The cost is that one very busy account becomes a queue.

**Balances are stored as well as derived.** Reading a balance is then a single row. Reconciliation rebuilds every balance from the postings and reports any that disagree.

**Events wait in an outbox.** You can't commit to PostgreSQL and publish to Kafka in one step, so the event is saved with the money and will be sent afterwards.

## Not ready for real use

- **There is no sign-in.** The API believes the `X-Customer-Id` header, so it only listens on your own computer. With `larder.demo=false` it refuses to start.
- The outbox fills up but nothing reads it yet.
- GBP only for now.

## Next

1. Sign-in with OAuth2 and JWTs, replacing `DemoCurrentCustomer`
2. Card payments with authorise and capture, plus round-ups
3. Outbox relay to Kafka
4. Multi-currency with FX
5. Settlement netting
