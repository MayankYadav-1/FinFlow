package com.mayank.finflow.account;

import com.mayank.finflow.user.User;
import com.mayank.finflow.user.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
public class AccountService {
    private final AccountRepository accounts;
    private final UserRepository users;

    public AccountService(AccountRepository accounts, UserRepository users) {
        this.accounts = accounts;
        this.users = users;
    }

    @Transactional
    public Account create(UUID userId) {
        User user = users.findById(userId).orElseThrow();
        String number = "FF" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();

        return accounts.save(new Account(
                UUID.randomUUID(), user, number, "INR", BigDecimal.ZERO, OffsetDateTime.now()
        ));
    }

    public List<Account> listOwned(UUID userId) {
        return accounts.findByUserIdOrderByCreatedAtAsc(userId);
    }

    public Account getOwned(UUID userId, UUID accountId) {
        return accounts.findByIdAndUserId(accountId, userId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found"));
    }
}
