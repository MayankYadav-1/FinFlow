package com.mayank.finflow.account;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/accounts")
public class AccountController {
    private final AccountService service;
    private final com.mayank.finflow.transaction.TransactionService transactions;

    public AccountController(AccountService service,
                             com.mayank.finflow.transaction.TransactionService transactions) {
        this.service = service;
        this.transactions = transactions;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AccountResponse create(Authentication auth) {
        Account a = service.create(UUID.fromString(auth.getName()));
        return AccountResponse.from(a);
    }

    @GetMapping
    public List<AccountResponse> list(Authentication auth) {
        return service.listOwned(UUID.fromString(auth.getName())).stream()
                .map(AccountResponse::from)
                .toList();
    }

    @GetMapping("/{id}")
    public AccountResponse get(@PathVariable UUID id, Authentication auth) {
        return AccountResponse.from(service.getOwned(UUID.fromString(auth.getName()), id));
    }

    @PostMapping("/{id}/deposit")
    @ResponseStatus(HttpStatus.CREATED)
    public TransactionResponse deposit(@PathVariable UUID id,
                                       @RequestBody DepositRequest request,
                                       Authentication auth) {
        return TransactionResponse.from(
                transactions.deposit(UUID.fromString(auth.getName()), id, request.amount()));
    }

    public record DepositRequest(BigDecimal amount) {}

    public record AccountResponse(UUID id, String accountNumber, String currency, BigDecimal balance) {
        static AccountResponse from(Account a) {
            return new AccountResponse(a.getId(), a.getAccountNumber(), a.getCurrency(), a.getBalance());
        }
    }

    public record TransactionResponse(UUID id, String type, String status, BigDecimal amount, String currency) {
        static TransactionResponse from(com.mayank.finflow.transaction.TransactionRecord t) {
            return new TransactionResponse(t.getId(), t.getType().name(), t.getStatus().name(),
                    t.getAmount(), t.getCurrency());
        }
    }
}
