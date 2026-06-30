package com.processor.domain;

public record TransactionResult(
    String transactionId,
    String requestId,
    String status,          
    String failureReason
) {}
