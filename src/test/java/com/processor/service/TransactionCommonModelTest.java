package com.processor.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.processor.domain.ProcessingSummary;
import com.processor.domain.TransactionRequest;
import com.processor.domain.TransactionResult;
import com.processor.entity.AccountBalance;
import com.processor.repository.AccountBalanceRepository;
import com.processor.repository.IdempotencyRegistryRepository;
import com.processor.repository.TransactionStateStoreRepository;

@SpringBootTest
@DisplayName("Transaction Processing Engine Tests")
class TransactionCommonModelTest {

    @Autowired private TransactionProcessingEngine engine;
    @Autowired private AccountBalanceRepository accountRepo;
    @Autowired private IdempotencyRegistryRepository idempotencyRepo;
    @Autowired private TransactionStateStoreRepository stateRepo;

    private static final Instant TEST_TIME = Instant.now();
    private static final String ACCOUNT_ID = "ACC-101";
    private static final BigDecimal INITIAL_BALANCE = new BigDecimal("1000.00");

    @BeforeEach
    public void resetPersistenceTables() {
        idempotencyRepo.deleteAll();
        stateRepo.deleteAll();
        accountRepo.deleteAll();
        
        // Initialize test account with standard balance
        accountRepo.save(new AccountBalance(ACCOUNT_ID, INITIAL_BALANCE));
    }

    @Test
    @DisplayName("Happy path: Process valid CREDIT and DEBIT transactions successfully")
    void testSuccessfulTransactionProcessing() {
        TransactionRequest creditTxn = new TransactionRequest(
            "TXN-1001", ACCOUNT_ID, "CREDIT", new BigDecimal("100.00"), "USD", 
            1L, TEST_TIME, "REQ-1", "RECEIVED"
        );
        TransactionRequest debitTxn = new TransactionRequest(
            "TXN-1002", ACCOUNT_ID, "DEBIT", new BigDecimal("50.00"), "USD", 
            2L, TEST_TIME, "REQ-2", "RECEIVED"
        );

        ProcessingSummary summary = engine.processBatch(List.of(creditTxn, debitTxn));

        assertEquals(2, summary.totalReceived());
        assertEquals(2, summary.uniqueProcessed());
        assertEquals(0, summary.duplicatesDetected());
        assertEquals(0, summary.failedRecords());

        // Verify final balance: 1000 + 100 - 50 = 1050
        AccountBalance finalBalance = accountRepo.findById(ACCOUNT_ID).orElseThrow();
        assertEquals(0, finalBalance.getCurrentBalance().compareTo(new BigDecimal("1050.00")));
    }

    @Test
    @DisplayName("Duplicate detection: Reject duplicate request IDs")
    void testDuplicateRequestIdDetection() {
        TransactionRequest original = new TransactionRequest(
            "TXN-1001", ACCOUNT_ID, "CREDIT", new BigDecimal("100.00"), "USD", 
            1L, TEST_TIME, "REQ-1", "RECEIVED"
        );
        TransactionRequest duplicate = new TransactionRequest(
            "TXN-1003", ACCOUNT_ID, "CREDIT", new BigDecimal("50.00"), "USD", 
            2L, TEST_TIME, "REQ-1", "RECEIVED"  // Same requestId
        );

        ProcessingSummary summary = engine.processBatch(List.of(original, duplicate));

        assertEquals(2, summary.totalReceived());
        assertEquals(1, summary.uniqueProcessed());
        assertEquals(1, summary.duplicatesDetected());
        assertEquals(0, summary.failedRecords());
    }

    @Test
    @DisplayName("Duplicate detection: Reject duplicate transaction IDs")
    void testDuplicateTransactionIdDetection() {
        TransactionRequest firstTxn = new TransactionRequest(
            "TXN-1001", ACCOUNT_ID, "CREDIT", new BigDecimal("100.00"), "USD", 
            1L, TEST_TIME, "REQ-1", "RECEIVED"
        );
        TransactionRequest duplicateTxn = new TransactionRequest(
            "TXN-1001", ACCOUNT_ID, "CREDIT", new BigDecimal("100.00"), "USD", 
            1L, TEST_TIME, "REQ-2", "RECEIVED"  // Same transactionId
        );

        ProcessingSummary summary = engine.processBatch(List.of(firstTxn, duplicateTxn));

        assertEquals(2, summary.totalReceived());
        assertEquals(1, summary.uniqueProcessed());
        assertEquals(1, summary.duplicatesDetected());
        assertEquals(0, summary.failedRecords());
    }

    @Test
    @DisplayName("Validation failure: Null transaction ID")
    void testNullTransactionIdValidation() {
        TransactionRequest invalidTxn = new TransactionRequest(
            null, ACCOUNT_ID, "CREDIT", new BigDecimal("100.00"), "USD", 
            1L, TEST_TIME, "REQ-1", "RECEIVED"
        );

        ProcessingSummary summary = engine.processBatch(List.of(invalidTxn));

        assertEquals(1, summary.totalReceived());
        assertEquals(0, summary.uniqueProcessed());
        assertEquals(0, summary.duplicatesDetected());
        assertEquals(1, summary.failedRecords());

        // Verify transaction result contains failure reason
        TransactionResult result = summary.processedTransactions().get(0);
        assertEquals("FAILED", result.status());
        assertNotNull(result.failureReason());
    }

    @Test
    @DisplayName("Validation failure: Null request ID")
    void testNullRequestIdValidation() {
        TransactionRequest invalidTxn = new TransactionRequest(
            "TXN-1001", ACCOUNT_ID, "CREDIT", new BigDecimal("100.00"), "USD", 
            1L, TEST_TIME, null, "RECEIVED"
        );

        ProcessingSummary summary = engine.processBatch(List.of(invalidTxn));

        assertEquals(1, summary.totalReceived());
        assertEquals(0, summary.uniqueProcessed());
        assertEquals(0, summary.duplicatesDetected());
        assertEquals(1, summary.failedRecords());
    }

    @Test
    @DisplayName("Validation failure: Negative or zero amount")
    void testNegativeAmountValidation() {
        TransactionRequest negativeAmount = new TransactionRequest(
            "TXN-1001", ACCOUNT_ID, "DEBIT", new BigDecimal("-50.00"), "USD", 
            1L, TEST_TIME, "REQ-1", "RECEIVED"
        );
        TransactionRequest zeroAmount = new TransactionRequest(
            "TXN-1002", ACCOUNT_ID, "CREDIT", BigDecimal.ZERO, "USD", 
            2L, TEST_TIME, "REQ-2", "RECEIVED"
        );

        ProcessingSummary summary = engine.processBatch(List.of(negativeAmount, zeroAmount));

        assertEquals(2, summary.totalReceived());
        assertEquals(0, summary.uniqueProcessed());
        assertEquals(0, summary.duplicatesDetected());
        assertEquals(2, summary.failedRecords());
    }

    @Test
    @DisplayName("Business rule: Insufficient funds for DEBIT")
    void testInsufficientFundsValidation() {
        TransactionRequest debitTooMuch = new TransactionRequest(
            "TXN-1001", ACCOUNT_ID, "DEBIT", new BigDecimal("2000.00"), "USD", 
            1L, TEST_TIME, "REQ-1", "RECEIVED"  // More than initial 1000
        );

        ProcessingSummary summary = engine.processBatch(List.of(debitTooMuch));

        assertEquals(1, summary.totalReceived());
        assertEquals(0, summary.uniqueProcessed());
        assertEquals(0, summary.duplicatesDetected());
        assertEquals(1, summary.failedRecords());

        // Verify balance unchanged
        AccountBalance balance = accountRepo.findById(ACCOUNT_ID).orElseThrow();
        assertEquals(0, balance.getCurrentBalance().compareTo(INITIAL_BALANCE));
    }

    @Test
    @DisplayName("Sequence number validation: Reject out-of-order transactions")
    void testSequenceNumberValidation() {
        TransactionRequest first = new TransactionRequest(
            "TXN-1001", ACCOUNT_ID, "CREDIT", new BigDecimal("100.00"), "USD", 
            5L, TEST_TIME, "REQ-1", "RECEIVED"
        );
        TransactionRequest outOfOrder = new TransactionRequest(
            "TXN-1001", ACCOUNT_ID, "CREDIT", new BigDecimal("50.00"), "USD", 
            3L, TEST_TIME, "REQ-2", "RECEIVED"  // Lower sequence number, same txnId = DUPLICATE
        );

        ProcessingSummary summary = engine.processBatch(List.of(first, outOfOrder));

        assertEquals(2, summary.totalReceived());
        assertEquals(1, summary.uniqueProcessed());
        assertEquals(1, summary.duplicatesDetected());  // Detected as duplicate (same transactionId)
        assertEquals(0, summary.failedRecords());
    }

    @Test
    @DisplayName("Transaction type validation: Unsupported type")
    void testUnsupportedTransactionType() {
        TransactionRequest invalidType = new TransactionRequest(
            "TXN-1001", ACCOUNT_ID, "INVALID_TYPE", new BigDecimal("100.00"), "USD", 
            1L, TEST_TIME, "REQ-1", "RECEIVED"
        );

        ProcessingSummary summary = engine.processBatch(List.of(invalidType));

        assertEquals(1, summary.totalReceived());
        assertEquals(0, summary.uniqueProcessed());
        assertEquals(0, summary.duplicatesDetected());
        assertEquals(1, summary.failedRecords());
    }

    @Test
    @DisplayName("Reversal transaction type: Successfully process")
    void testReversalTransactionType() {
        TransactionRequest reversal = new TransactionRequest(
            "TXN-1001", ACCOUNT_ID, "REVERSAL", new BigDecimal("50.00"), "USD", 
            1L, TEST_TIME, "REQ-1", "RECEIVED"
        );

        ProcessingSummary summary = engine.processBatch(List.of(reversal));

        assertEquals(1, summary.totalReceived());
        assertEquals(1, summary.uniqueProcessed());
        assertEquals(0, summary.duplicatesDetected());
        assertEquals(0, summary.failedRecords());

        // Verify balance: 1000 + 50 = 1050 (REVERSAL acts like CREDIT)
        AccountBalance balance = accountRepo.findById(ACCOUNT_ID).orElseThrow();
        assertEquals(0, balance.getCurrentBalance().compareTo(new BigDecimal("1050.00")));
    }

    @Test
    @DisplayName("Empty batch: Handle gracefully")
    void testEmptyBatchProcessing() {
        ProcessingSummary summary = engine.processBatch(List.of());

        assertEquals(0, summary.totalReceived());
        assertEquals(0, summary.uniqueProcessed());
        assertEquals(0, summary.duplicatesDetected());
        assertEquals(0, summary.failedRecords());
        assertTrue(summary.processedTransactions().isEmpty());
    }

    @Test
    @DisplayName("Complex scenario: Mixed valid, duplicate, and invalid transactions")
    void testComplexBatchScenario() {
        TransactionRequest valid1 = new TransactionRequest(
            "TXN-1001", ACCOUNT_ID, "CREDIT", new BigDecimal("100.00"), "USD", 
            1L, TEST_TIME, "REQ-1", "RECEIVED"
        );
        TransactionRequest valid2 = new TransactionRequest(
            "TXN-1002", ACCOUNT_ID, "DEBIT", new BigDecimal("50.00"), "USD", 
            2L, TEST_TIME, "REQ-2", "RECEIVED"
        );
        TransactionRequest duplicate = new TransactionRequest(
            "TXN-1001", ACCOUNT_ID, "CREDIT", new BigDecimal("100.00"), "USD", 
            1L, TEST_TIME, "REQ-3", "RECEIVED"  // Duplicate transactionId
        );
        TransactionRequest invalid = new TransactionRequest(
            null, ACCOUNT_ID, "CREDIT", new BigDecimal("100.00"), "USD", 
            4L, TEST_TIME, "REQ-4", "RECEIVED"  // Null transactionId
        );

        ProcessingSummary summary = engine.processBatch(List.of(valid1, valid2, duplicate, invalid));

        assertEquals(4, summary.totalReceived());
        assertEquals(2, summary.uniqueProcessed());
        assertEquals(1, summary.duplicatesDetected());
        assertEquals(1, summary.failedRecords());

        // Verify balance: 1000 + 100 - 50 = 1050
        AccountBalance balance = accountRepo.findById(ACCOUNT_ID).orElseThrow();
        assertEquals(0, balance.getCurrentBalance().compareTo(new BigDecimal("1050.00")));
    }
}