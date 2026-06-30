package com.processor.domain;

import java.util.List;

public record ProcessingSummary(
    long totalReceived,
    long uniqueProcessed,
    long duplicatesDetected,
    long failedRecords,
    List<TransactionResult> processedTransactions
) {}
