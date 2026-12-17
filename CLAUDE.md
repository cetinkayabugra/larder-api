# Larder API

Double-entry ledger: Java 21, Spring Boot 4.2, PostgreSQL. Read `README.md` first.

- Money is a `long` of minor units. Never `double` or `float`.
- Money moves only through `LedgerService.move`. Nothing else updates a balance or inserts a posting.
- Rules that must never break go in the database as constraints, then in Java for a friendly message.
- Lock accounts in id order, always through `LOCK_ACCOUNTS`.
- Anything that moves money takes an idempotency key.
- Never edit a migration that has been merged. Add a new one.
- `DemoCurrentCustomer` is not authentication. Don't bind the API beyond localhost while it exists.
- Someone else's account gets the same 404 as a missing one.

Run `./gradlew build` before calling anything done. The tests need Docker.
