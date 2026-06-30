package com.processor.service;

import com.processor.domain.ProcessingSummary;
import com.processor.domain.TransactionRequest;
import com.processor.domain.TransactionResult;
import com.processor.entity.AccountBalance;
import com.processor.entity.IdempotencyRegistry;
import com.processor.entity.TransactionStateStore;
import com.processor.repository.AccountBalanceRepository;
import com.processor.repository.IdempotencyRegistryRepository;
import com.processor.repository.TransactionStateStoreRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
public class TransactionProcessingEngine {

    private static final Logger log = LoggerFactory.getLogger(TransactionProcessingEngine.class);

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

    public ProcessingSummary processBatch(List<TransactionRequest> batch) {
        if (batch == null || batch.isEmpty()) {
            return new ProcessingSummary(0, 0, 0, 0, List.of());
        }

        long totalReceived = batch.size();
        long uniqueProcessed = 0;
        long duplicatesDetected = 0;
        long failedRecords = 0;
        List<TransactionResult> resultsList = new ArrayList<>();

        for (TransactionRequest req : batch) {
            try {
                TransactionResult inlineResult = processWithIsolatedTransaction(req);
                resultsList.add(inlineResult);
                
                switch (inlineResult.status()) {
                    case "PROCESSED" -> uniqueProcessed++;
                    case "DUPLICATE" -> duplicatesDetected++;
                    default -> failedRecords++;
                }
            } catch (Exception ex) {
                failedRecords++;
                log.error("[SYSTEM_ERROR] Fatal processing exception context row hit", ex);
                resultsList.add(new TransactionResult(req.transactionId(), req.requestId(), "FAILED", "Internal system failure: " + ex.getMessage()));
            }
        }

        return new ProcessingSummary(totalReceived, uniqueProcessed, duplicatesDetected, failedRecords, List.copyOf(resultsList));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public TransactionResult processWithIsolatedTransaction(TransactionRequest req) {
        String validationError = checkSchemaConstraints(req);
        if (validationError != null) {
            log.warn("[VALIDATION_FAILURE] Mandatory field requirement constraint failure: {}", validationError);
            return new TransactionResult(req.transactionId() != null ? req.transactionId() : "BLANK", req.requestId() != null ? req.requestId() : "BLANK", "FAILED", validationError);
        }

        // Tier 1 Deduplication Check: Exact network layer requestId lookup
        Optional<IdempotencyRegistry> existingIdempotency = idempotencyRepo.findByRequestId(req.requestId());
        if (existingIdempotency.isPresent()) {
            log.info("[IDEMPOTENCY_MATCH] Intercepted exact request ID retry loop: {}", obfuscateToken(req.requestId()));
            return new TransactionResult(req.transactionId(), req.requestId(), "DUPLICATE", "Duplicate request caught at the edge gateway.");
        }

        // Tier 2 Deduplication Check: Business level transactionId validation
        Optional<TransactionStateStore> historicalTxState = stateRepo.findById(req.transactionId());
        if (historicalTxState.isPresent()) {
            if ("PROCESSED".equals(historicalTxState.get().getStatus())) {
                idempotencyRepo.save(new IdempotencyRegistry(req.requestId(), req.transactionId(), Instant.now()));
                log.info("[BUSINESS_DEDUPLICATION_MATCH] Cross-channel retry targeting completed transaction mapping: {}", req.transactionId());
                return new TransactionResult(req.transactionId(), req.requestId(), "DUPLICATE", "Duplicate transaction ID matched historical records.");
            }
        }

        // Out-Of-Order Resilient Handling State transition rule check
        if (req.sequenceNumber() != null && historicalTxState.isPresent()) {
            Long lastSequenceWatermark = historicalTxState.get().getLastExecutedSequence();
            if (lastSequenceWatermark != null && req.sequenceNumber() <= lastSequenceWatermark) {
                log.warn("[SEQUENCE_VIOLATION] Intercepted out-of-order stale record sequence value block for ID: {}. Received: {}, Existing Watermark: {}", req.transactionId(), req.sequenceNumber(), lastSequenceWatermark);
                return new TransactionResult(req.transactionId(), req.requestId(), "FAILED", "Sequence out of order. Mismatch error constraint.");
            }
        }

        // Core Accounting Ledger Balance Updates Mutations
        AccountBalance wallet = accountRepo.findById(req.accountId())
                .orElseGet(() -> accountRepo.save(new AccountBalance(req.accountId(), BigDecimal.ZERO)));

        BigDecimal nextBalanceValue;
        String type = req.transactionType().toUpperCase();

        if ("CREDIT".equals(type) || "REVERSAL".equals(type)) {
            nextBalanceValue = wallet.getCurrentBalance().add(req.amount());
        } else if ("DEBIT".equals(type)) {
            if (wallet.getCurrentBalance().compareTo(req.amount()) < 0) {
                return new TransactionResult(req.transactionId(), req.requestId(), "FAILED", "Business Rule Rejection: Insufficient funds.");
            }
            nextBalanceValue = wallet.getCurrentBalance().subtract(req.amount());
        } else {
            return new TransactionResult(req.transactionId(), req.requestId(), "FAILED", "Validation Rejection: Unsupported transaction type reference.");
        }

        wallet.setCurrentBalance(nextBalanceValue);
        accountRepo.save(wallet);

        // Commit tracking state markers to database tables
        stateRepo.save(new TransactionStateStore(req.transactionId(), "PROCESSED", req.sequenceNumber()));
        idempotencyRepo.save(new IdempotencyRegistry(req.requestId(), req.transactionId(), Instant.now()));

        log.info("[LEDGER_COMMIT_SUCCESS] Successfully committed atomic domain action records for ID: {}", req.transactionId());
        return new TransactionResult(req.transactionId(), req.requestId(), "PROCESSED", null);
    }

    private String checkSchemaConstraints(TransactionRequest req) {
        if (req == null) return "Missing root JSON payload reference bounds.";
        if (req.transactionId() == null || req.transactionId().isBlank()) return "Missing required transactionId.";
        if (req.requestId() == null || req.requestId().isBlank()) return "Missing required requestId/idempotencyKey.";
        if (req.accountId() == null || req.accountId().isBlank()) return "Missing required accountId.";
        if (req.transactionType() == null || req.transactionType().isBlank()) return "Missing required transactionType config field.";
        if (req.amount() == null || req.amount().compareTo(BigDecimal.ZERO) <= 0) return "Invalid numeric calculation target size configuration bounds.";
        return null;
    }

    private String obfuscateToken(String input) {
        if (input == null || input.length() <= 4) return "####";
        return input.substring(0, 2) + "####" + input.substring(input.length() - 2);
    }
}
