package com.mayank.finflow.transaction;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface TransactionRepository extends JpaRepository<TransactionRecord, UUID> {
    List<TransactionRecord> findTop50BySourceAccountIdOrDestinationAccountIdOrderByCreatedAtDesc(
            UUID sourceAccountId, UUID destinationAccountId);
}
