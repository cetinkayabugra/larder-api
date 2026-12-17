package com.larder.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * NOT authentication: it believes whatever the header says. It stands in until sign-in is built.
 *
 * <p>With {@code larder.demo=false} there is no CurrentCustomer at all, so the app refuses to start
 * rather than run unprotected.
 */
@Component
@ConditionalOnProperty(name = "larder.demo", havingValue = "true")
class DemoCurrentCustomer implements CurrentCustomer {

    private final HttpServletRequest request;

    DemoCurrentCustomer(HttpServletRequest request) {
        this.request = request;
    }

    @Override
    public UUID id() {
        String header = request.getHeader("X-Customer-Id");
        try {
            return UUID.fromString(header == null ? "" : header);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "Send your customer id in the X-Customer-Id header.");
        }
    }
}
