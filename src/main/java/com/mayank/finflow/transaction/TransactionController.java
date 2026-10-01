package com.mayank.finflow.transaction;

import com.mayank.finflow.account.AccountService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/transactions")
public class TransactionController {
    private final AccountService accounts;
    private final TransactionRepository transactions;
    private final TransactionService transactionService;

    public TransactionController(AccountService accounts,
                                 TransactionRepository transactions,
                                 TransactionService transactionService) {
        this.accounts = accounts;
        this.transactions = transactions;
        this.transactionService = transactionService;
    }

    @GetMapping("/account/{accountId}")
    public List<TransactionRecord> list(@PathVariable UUID accountId, Authentication auth) {
        UUID userId = UUID.fromString(auth.getName());
        accounts.getOwned(userId, accountId);

        return transactions.findTop50BySourceAccountIdOrDestinationAccountIdOrderByCreatedAtDesc(
                accountId, accountId);
    }

    @PostMapping("/transfer")
    @ResponseStatus(HttpStatus.CREATED)
    public TransactionRecord transfer(@RequestBody TransferRequest request,
                                      @RequestHeader("Idempotency-Key") String idempotencyKey,
                                      Authentication auth) {

        UUID userId = UUID.fromString(auth.getName());

        return transactionService.transfer(
                userId,
                request.sourceAccountId(),
                request.destinationAccountId(),
                request.amount(),
                request.reference(),
                idempotencyKey
        );
    }

    public record TransferRequest(
            UUID sourceAccountId,
            UUID destinationAccountId,
            BigDecimal amount,
            String reference
    ) {}
}