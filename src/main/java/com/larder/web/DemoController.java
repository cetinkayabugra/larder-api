package com.larder.web;

import com.larder.ledger.LedgerService;
import com.larder.ledger.Movement;
import com.larder.ledger.Receipt;
import com.larder.ledger.Reconciliation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Pretend money and a look at the whole ledger. Only there when {@code larder.demo=true}. */
@RestController
@RequestMapping("/api/demo")
@ConditionalOnProperty(name = "larder.demo", havingValue = "true")
class DemoController {

    record Deposit(
            @NotNull UUID accountId,
            @Positive @Max(Movement.MAX_AMOUNT_MINOR) long amountMinor) {}

    record Books(
            boolean balanced, long transactions, BigDecimal sumOfAllPostings, long accountsThatDisagree) {}

    private final LedgerService ledger;
    private final CurrentCustomer customer;

    DemoController(LedgerService ledger, CurrentCustomer customer) {
        this.ledger = ledger;
        this.customer = customer;
    }

    @PostMapping("/deposits")
    ResponseEntity<Receipt> deposit(
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 100) String key,
            @Valid @RequestBody Deposit body) {
        Receipt receipt = ledger.deposit(customer.id(), key, body.accountId(), body.amountMinor());
        return ResponseEntity.status(receipt.replayed() ? 200 : 201).body(receipt);
    }

    @GetMapping("/reconciliation")
    Books reconciliation() {
        Reconciliation r = ledger.reconcile();
        return new Books(r.balanced(), r.transactions(), r.sumOfAllPostings(), r.accountsThatDisagree());
    }
}
