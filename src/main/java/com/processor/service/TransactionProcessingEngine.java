package com.processor.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.processor.domain.ProcessingSummary;
import com.processor.domain.TransactionRequest;
import com.processor.domain.TransactionResult;
import com.processor.entity.AccountBalance;
import com.processor.entity.IdempotencyRegistry;
import com.processor.entity.TransactionStateStore;
import com.processor.repository.AccountBalanceRepository;
import com.processor.repository.IdempotencyRegistryRepository;
import com.processor.repository.TransactionStateStoreRepository;

/**
 * TransactionProcessingEngine handles batch transaction processing with the following features:
 * - Idempotency via request ID and transaction ID deduplication
 * - Sequence number validation for out-of-order detection
 * - Balance management with insufficient funds validation
 * - Support for CREDIT, DEBIT, and REVERSAL transaction types
 * - Comprehensive logging and error handling
 */
@Service
public class TransactionProcessingEngine {

    private static final Logger log = LoggerFactory.getLogger(TransactionProcessingEngine.class);

    // Transaction type constants
    private static final String CREDIT = "CREDIT";
    private static final String DEBIT = "DEBIT";
    private static final String REVERSAL = "REVERSAL";
    private static final String PROCESSED = "PROCESSED";
    private static final String DUPLICATE = "DUPLICATE";
    private static final String FAILED = "FAILED";

    // Message constants
    private static final String MSG_VALIDATION_FAILURE = "[VALIDATION_FAILURE]";
    private static final String MSG_IDEMPOTENCY_MATCH = "[IDEMPOTENCY_MATCH]";
    private static final String MSG_BUSINESS_DEDUP_MATCH = "[BUSINESS_DEDUP_MATCH]";
    private static final String MSG_SEQUENCE_VIOLATION = "[SEQUENCE_VIOLATION]";
    private static final String MSG_SYSTEM_ERROR = "[SYSTEM_ERROR]";
    private static final String MSG_LEDGER_SUCCESS = "[LEDGER_SUCCESS]";

    private final AccountBalanceRepository accountRepo;
    private final IdempotencyRegistryRepository idempotencyRepo;
    private final TransactionStateStoreRepository stateRepo;

    public TransactionProcessingEngine(AccountBalanceRepository accountRepo,
                                       IdempotencyRegistryRepository idempotencyRepo,
                                       TransactionStateStoreRepository stateRepo) {
        this.accountRepo = accountRepo;
        this.idempotencyRepo = idempotencyRepo;
        this.stateRepo = stateRepo;
    }

    /**
     * Processes a batch of transactions and returns a summary of results.
     *
     * @param batch List of transactions to process
     * @return ProcessingSummary with metrics and individual results
     */
    public ProcessingSummary processBatch(List<TransactionRequest> batch) {
        if (batch == null || batch.isEmpty()) {
            return new ProcessingSummary(0, 0, 0, 0, List.of());
        }

        long totalReceived = batch.size();
        long uniqueProcessed = 0;
        long duplicatesDetected = 0;
        long failedRecords = 0;
        List<TransactionResult> resultsList = new ArrayList<>();

        for (TransactionRequest request : batch) {
            try {
                TransactionResult result = processWithIsolatedTransaction(request);
                resultsList.add(result);
                
                // Aggregate metrics based on transaction status
                switch (result.status()) {
                    case PROCESSED -> uniqueProcessed++;
                    case DUPLICATE -> duplicatesDetected++;
                    default -> failedRecords++;
                }
            } catch (Exception ex) {
                failedRecords++;
                log.error(MSG_SYSTEM_ERROR + " Fatal processing exception", ex);
                resultsList.add(new TransactionResult(
                    safeTxnId(request),
                    safeRequestId(request),
                    FAILED,
                    "Internal system failure: " + ex.getMessage()
                ));
            }
        }

        return new ProcessingSummary(totalReceived, uniqueProcessed, duplicatesDetected, failedRecords, List.copyOf(resultsList));
    }

    /**
     * Processes a single transaction with isolation (REQUIRES_NEW propagation).
     * Ensures data consistency through deduplication and state management.
     *
     * @param request Transaction request to process
     * @return TransactionResult with status and failure reason if applicable
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public TransactionResult processWithIsolatedTransaction(TransactionRequest request) {
        // Step 1: Validate input
        String validationError = validateRequest(request);
        if (validationError != null) {
            log.warn(MSG_VALIDATION_FAILURE + " {}", validationError);
            return new TransactionResult(
                safeTxnId(request),
                safeRequestId(request),
                FAILED,
                validationError
            );
        }

        // Step 2: Check for request ID idempotency (Tier 1)
        if (isRequestIdDuplicate(request)) {
            log.info(MSG_IDEMPOTENCY_MATCH + " Duplicate request ID: {}", obfuscateToken(request.requestId()));
            return new TransactionResult(request.transactionId(), request.requestId(), DUPLICATE,
                "Duplicate request ID detected.");
        }

        // Step 3: Check for transaction ID deduplication (Tier 2)
        Optional<TransactionStateStore> existingState = stateRepo.findById(request.transactionId());
        if (existingState.isPresent() && PROCESSED.equals(existingState.get().getStatus())) {
            recordIdempotency(request);
            log.info(MSG_BUSINESS_DEDUP_MATCH + " Transaction {} already processed", request.transactionId());
            return new TransactionResult(request.transactionId(), request.requestId(), DUPLICATE,
                "Duplicate transaction ID detected.");
        }

        // Step 4: Validate sequence ordering
        String sequenceError = validateSequenceNumber(request, existingState);
        if (sequenceError != null) {
            log.warn(MSG_SEQUENCE_VIOLATION + " {}", sequenceError);
            return new TransactionResult(request.transactionId(), request.requestId(), FAILED, sequenceError);
        }

        // Step 5: Process ledger update
        TransactionResult ledgerResult = processLedgerUpdate(request);
        if (!PROCESSED.equals(ledgerResult.status())) {
            return ledgerResult;
        }

        // Step 6: Commit state tracking
        recordTransactionState(request);
        recordIdempotency(request);
        log.info(MSG_LEDGER_SUCCESS + " Transaction {} committed successfully", request.transactionId());

        return ledgerResult;
    }

    /**
     * Validates all required fields of a transaction request.
     */
    private String validateRequest(TransactionRequest request) {
        if (request == null) {
            return "Transaction request is null.";
        }
        if (request.transactionId() == null || request.transactionId().isBlank()) {
            return "Transaction ID is required.";
        }
        if (request.requestId() == null || request.requestId().isBlank()) {
            return "Request ID (idempotency key) is required.";
        }
        if (request.accountId() == null || request.accountId().isBlank()) {
            return "Account ID is required.";
        }
        if (request.transactionType() == null || request.transactionType().isBlank()) {
            return "Transaction type is required.";
        }
        if (request.amount() == null || request.amount().compareTo(BigDecimal.ZERO) <= 0) {
            return "Amount must be a positive number.";
        }
        return null;
    }

    /**
     * Checks if a request ID has been processed before (idempotency check).
     */
    private boolean isRequestIdDuplicate(TransactionRequest request) {
        return idempotencyRepo.findByRequestId(request.requestId()).isPresent();
    }

    /**
     * Validates sequence number ordering for transactions.
     */
    private String validateSequenceNumber(TransactionRequest request, Optional<TransactionStateStore> existingState) {
        if (request.sequenceNumber() != null && existingState.isPresent()) {
            Long lastSequence = existingState.get().getLastExecutedSequence();
            if (lastSequence != null && request.sequenceNumber() <= lastSequence) {
                return String.format("Out-of-order sequence: received %d, last executed %d",
                    request.sequenceNumber(), lastSequence);
            }
        }
        return null;
    }

    /**
     * Processes the ledger update based on transaction type.
     */
    private TransactionResult processLedgerUpdate(TransactionRequest request) {
        AccountBalance account = getOrCreateAccount(request.accountId());
        String txnType = request.transactionType().toUpperCase();

        BigDecimal newBalance;
        if (CREDIT.equals(txnType) || REVERSAL.equals(txnType)) {
            newBalance = account.getCurrentBalance().add(request.amount());
        } else if (DEBIT.equals(txnType)) {
            if (account.getCurrentBalance().compareTo(request.amount()) < 0) {
                return new TransactionResult(request.transactionId(), request.requestId(), FAILED,
                    "Insufficient funds. Current balance: " + account.getCurrentBalance());
            }
            newBalance = account.getCurrentBalance().subtract(request.amount());
        } else {
            return new TransactionResult(request.transactionId(), request.requestId(), FAILED,
                "Unsupported transaction type: " + txnType);
        }

        account.setCurrentBalance(newBalance);
        accountRepo.save(account);

        return new TransactionResult(request.transactionId(), request.requestId(), PROCESSED, null);
    }

    /**
     * Records the transaction in state store for deduplication.
     */
    private void recordTransactionState(TransactionRequest request) {
        stateRepo.save(new TransactionStateStore(request.transactionId(), PROCESSED, request.sequenceNumber()));
    }

    /**
     * Records the request in idempotency registry for deduplication.
     */
    private void recordIdempotency(TransactionRequest request) {
        idempotencyRepo.save(new IdempotencyRegistry(request.requestId(), request.transactionId(), Instant.now()));
    }

    /**
     * Retrieves or creates an account with zero balance if it doesn't exist.
     */
    private AccountBalance getOrCreateAccount(String accountId) {
        return accountRepo.findById(accountId)
            .orElseGet(() -> accountRepo.save(new AccountBalance(accountId, BigDecimal.ZERO)));
    }

    /**
     * Returns a safe transaction ID, defaulting to "UNKNOWN" if null.
     */
    private String safeTxnId(TransactionRequest request) {
        return request != null && request.transactionId() != null ? request.transactionId() : "UNKNOWN";
    }

    /**
     * Returns a safe request ID, defaulting to "UNKNOWN" if null.
     */
    private String safeRequestId(TransactionRequest request) {
        return request != null && request.requestId() != null ? request.requestId() : "UNKNOWN";
    }

    /**
     * Obfuscates sensitive token data for logging (e.g., REQ-1 -> RE####-1).
     */
    private String obfuscateToken(String token) {
        if (token == null || token.length() <= 4) {
            return "****";
        }
        return token.substring(0, 2) + "****" + token.substring(token.length() - 2);
    }
}
