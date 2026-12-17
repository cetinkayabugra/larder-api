-- A double-entry ledger. The rules that must never break are enforced here, in the database, so a
-- bug in the application (or someone with a SQL prompt) can't create or lose money.
-- All amounts are whole minor units: pence for GBP.

CREATE TABLE accounts (
    id            uuid        PRIMARY KEY,
    customer_id   uuid        NOT NULL,
    kind          text        NOT NULL CHECK (kind IN ('CURRENT', 'JAR', 'EXTERNAL')),
    name          text        NOT NULL CHECK (length(name) BETWEEN 1 AND 60),
    currency      char(3)     NOT NULL DEFAULT 'GBP',
    balance_minor bigint      NOT NULL DEFAULT 0,
    created_at    timestamptz NOT NULL DEFAULT now(),
    -- EXTERNAL accounts stand for everyone outside the bank, so only they may go below zero.
    CONSTRAINT no_overdraft CHECK (kind = 'EXTERNAL' OR balance_minor >= 0),
    UNIQUE (id, currency)
);
CREATE INDEX accounts_by_customer ON accounts (customer_id, created_at);

CREATE TABLE transactions (
    id          uuid        PRIMARY KEY,
    customer_id uuid        NOT NULL,
    type        text        NOT NULL CHECK (type IN ('TRANSFER', 'DEPOSIT')),
    reference   text        NOT NULL DEFAULT '' CHECK (length(reference) <= 60),
    currency    char(3)     NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    UNIQUE (id, currency)
);

CREATE TABLE postings (
    id                  bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transaction_id      uuid        NOT NULL,
    account_id          uuid        NOT NULL,
    currency            char(3)     NOT NULL,
    amount_minor        bigint      NOT NULL CHECK (amount_minor <> 0),
    balance_after_minor bigint      NOT NULL,
    -- Both keys include the currency, so one transaction can't mix currencies.
    FOREIGN KEY (transaction_id, currency) REFERENCES transactions (id, currency),
    FOREIGN KEY (account_id, currency) REFERENCES accounts (id, currency),
    UNIQUE (transaction_id, account_id)
);
CREATE INDEX postings_by_account ON postings (account_id, id DESC);

-- One row per accepted request. A retry finds the row and gets the original transaction back.
CREATE TABLE idempotency_keys (
    customer_id    uuid        NOT NULL,
    key            text        NOT NULL CHECK (length(key) BETWEEN 1 AND 100),
    request_hash   text        NOT NULL,
    transaction_id uuid        NOT NULL REFERENCES transactions (id) DEFERRABLE INITIALLY DEFERRED,
    created_at     timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (customer_id, key)
);

-- Events to publish, written in the same commit as the money they describe. A relay sends them to
-- Kafka later, so an event can't exist without its transaction, or the other way round.
CREATE TABLE outbox (
    id           bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_type   text        NOT NULL,
    aggregate_id uuid        NOT NULL,
    payload      jsonb       NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now(),
    published_at timestamptz
);
CREATE INDEX outbox_unpublished ON outbox (id) WHERE published_at IS NULL;

-- Every transaction has at least two postings and they add up to zero. Checked at commit, because
-- the postings go in one at a time.
CREATE FUNCTION check_transaction_balances() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    tx    uuid := CASE TG_TABLE_NAME WHEN 'transactions' THEN (to_jsonb(NEW) ->> 'id')::uuid
                                     ELSE (to_jsonb(NEW) ->> 'transaction_id')::uuid END;
    total numeric;
    lines integer;
BEGIN
    SELECT coalesce(sum(amount_minor), 0), count(*) INTO total, lines
    FROM postings WHERE transaction_id = tx;
    IF lines < 2 OR total <> 0 THEN
        RAISE EXCEPTION 'transaction % does not balance: % postings adding up to %', tx, lines, total
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END $$;

CREATE CONSTRAINT TRIGGER transaction_has_postings AFTER INSERT ON transactions
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_transaction_balances();
CREATE CONSTRAINT TRIGGER postings_balance AFTER INSERT ON postings
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_transaction_balances();

-- History is append-only. A mistake is put right with a new transaction, never by editing an old one.
CREATE FUNCTION forbid_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% is append-only', TG_TABLE_NAME USING ERRCODE = 'restrict_violation';
END $$;

CREATE TRIGGER transactions_append_only BEFORE UPDATE OR DELETE OR TRUNCATE ON transactions
    FOR EACH STATEMENT EXECUTE FUNCTION forbid_change();
CREATE TRIGGER postings_append_only BEFORE UPDATE OR DELETE OR TRUNCATE ON postings
    FOR EACH STATEMENT EXECUTE FUNCTION forbid_change();
