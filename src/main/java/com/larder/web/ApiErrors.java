package com.larder.web;

import com.larder.ledger.LedgerException;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Errors as RFC 9457 problem details, with a stable {@code code} the app can act on. */
@RestControllerAdvice
class ApiErrors extends ResponseEntityExceptionHandler {

    @ExceptionHandler(LedgerException.class)
    ResponseEntity<ProblemDetail> refused(LedgerException e) {
        int status = switch (e.code()) {
            case ACCOUNT_NOT_FOUND -> 404;
            case INVALID_AMOUNT, SAME_ACCOUNT -> 400;
            case CANNOT_SEND_FROM_EXTERNAL, CURRENCY_MISMATCH, INSUFFICIENT_FUNDS,
                    IDEMPOTENCY_KEY_REUSED -> 422;
        };
        ProblemDetail problem = ProblemDetail.forStatus(status);
        problem.setDetail(e.getMessage());
        problem.setProperty("code", e.code().name());
        return ResponseEntity.status(status).body(problem);
    }
}
