package com.mayank.finflow.transaction;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.UUID;

@RestController
@RequestMapping("/api/transfers")
public class TransferController {
    private final TransactionService service;

    public TransferController(TransactionService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Response transfer(@RequestHeader("Idempotency-Key") String idempotencyKey,
                             @Valid @RequestBody TransferRequest request,
                             Authentication auth) {
        TransactionRecord tx = service.transfer(
                UUID.fromString(auth.getName()),
                request.sourceAccountId(),
                request.destinationAccountId(),
                request.amount(),
                request.reference(),
                idempotencyKey
        );
        return Response.from(tx);
    }

    public record TransferRequest(
            @NotNull UUID sourceAccountId,
            @NotNull UUID destinationAccountId,
            @NotNull BigDecimal amount,
            String reference) {}

    public record Response(UUID id, String status, BigDecimal amount, String currency) {
        static Response from(TransactionRecord t) {
            return new Response(t.getId(), t.getStatus().name(), t.getAmount(), t.getCurrency());
        }
    }
}
