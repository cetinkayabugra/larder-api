package com.larder.web;

import com.larder.ledger.Account;
import com.larder.ledger.Entry;
import com.larder.ledger.LedgerService;
import com.larder.ledger.Movement;
import com.larder.ledger.Receipt;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
class LedgerController {

    record OpenAccount(@NotNull Account.Kind kind, @NotBlank @Size(max = 60) String name) {}

    record Transfer(
            @NotNull UUID fromAccountId,
            @NotNull UUID toAccountId,
            @Positive @Max(Movement.MAX_AMOUNT_MINOR) long amountMinor,
            @Size(max = 60) String reference) {}

    private final LedgerService ledger;
    private final CurrentCustomer customer;

    LedgerController(LedgerService ledger, CurrentCustomer customer) {
        this.ledger = ledger;
        this.customer = customer;
    }

    @PostMapping("/accounts")
    @ResponseStatus(HttpStatus.CREATED)
    Account open(@Valid @RequestBody OpenAccount body) {
        return ledger.open(customer.id(), body.kind(), body.name().strip());
    }

    @GetMapping("/accounts")
    List<Account> accounts() {
        return ledger.accounts(customer.id());
    }

    @GetMapping("/accounts/{id}/entries")
    List<Entry> entries(
            @PathVariable("id") UUID id,
            @RequestParam(name = "before", defaultValue = "9223372036854775807") long before,
            @RequestParam(name = "limit", defaultValue = "30") @Min(1) @Max(100) int limit) {
        return ledger.entries(customer.id(), id, before, limit);
    }

    /** 201 when money moved, 200 when this key had already been used and nothing new happened. */
    @PostMapping("/transfers")
    ResponseEntity<Receipt> transfer(
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 100) String key,
            @Valid @RequestBody Transfer body) {
        Receipt receipt = ledger.move(customer.id(), key, new Movement(
                Movement.Type.TRANSFER, body.fromAccountId(), body.toAccountId(),
                body.amountMinor(), body.reference()));
        return ResponseEntity.status(receipt.replayed() ? 200 : 201).body(receipt);
    }
}
