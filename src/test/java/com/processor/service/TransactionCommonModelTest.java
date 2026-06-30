package com.processor.service;

import com.processor.domain.ProcessingSummary;
import com.processor.domain.TransactionRequest;
import com.processor.entity.AccountBalance;
import com.processor.repository.AccountBalanceRepository;
import com.processor.repository.IdempotencyRegistryRepository;
import com.processor.repository.TransactionStateStoreRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class TransactionCommonModelTest {

    @Autowired private TransactionProcessingEngine engine;
    @Autowired private AccountBalanceRepository accountRepo;
    @Autowired private IdempotencyRegistryRepository idempotencyRepo;
    @Autowired private TransactionStateStoreRepository stateRepo;

    @BeforeEach
    void resetPersistenceTables() {
        idempotencyRepo.deleteAll();
        stateRepo.deleteAll();
        accountRepo.deleteAll();
        
        // Seed standard safe profile variables assets locations 
        accountRepo.save(new AccountBalance("ACC-101", new BigDecimal("1000.00")));
    }

    @Test
    @DisplayName("Verification Matrix: Confirm standard required matrix fields map cleanly to expected response properties counters metrics")
    void executeTargetMatrix() {
        TransactionRequest r1 = new TransactionRequest("TXN-1001", "ACC-101", "CREDIT", new BigDecimal("100.00"), "USD", 1L, Instant.now(), "REQ-1", "RECEIVED");
        TransactionRequest r2 = new TransactionRequest("TXN-1002", "ACC-101", "DEBIT", new BigDecimal("50.00"), "USD", 2L, Instant.now(), "REQ-2", "RECEIVED");
        TransactionRequest r3 = new TransactionRequest("TXN-1001", "ACC-101", "CREDIT", new BigDecimal("100.00"), "USD", 1L, Instant.now(), "REQ-1-DUB", "RECEIVED");
        TransactionRequest r4 = new TransactionRequest("TXN-1001", "ACC-101", "CREDIT", new BigDecimal("100.00"), "USD", 0L, Instant.now(), "REQ-3", "RECEIVED");
        TransactionRequest r5 = new TransactionRequest(null, "ACC-101", "DEBIT", new BigDecimal("-20.00"), "USD", 4L, Instant.now(), "REQ-4", "RECEIVED");

        ProcessingSummary metricSummary = engine.processBatch(List.of(r1, r2, r3, r4, r5));

        assertEquals(5, metricSummary.totalReceived());
        assertEquals(2, metricSummary.uniqueProcessed());    // r1 and r2 succeed
        assertEquals(1, metricSummary.duplicatesDetected()); // r3 duplicate caught
        assertEquals(2, metricSummary.failedRecords());      // r4 sequence block and r5 validation fault fail

        // Asset scale verification: 1000 + 100 - 50 = 1050
        AccountBalance resultWallet = accountRepo.findById("ACC-101").orElseThrow();
        assertEquals(0, resultWallet.getCurrentBalance().compareTo(new BigDecimal("1050.00")));
    }
}
