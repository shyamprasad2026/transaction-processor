package com.processor.domain;

import java.math.BigDecimal;
import java.time.Instant;

public record TransactionRequest(
    String transactionId,
    String accountId,
    String transactionType, 
    BigDecimal amount,
    String currency,
    Long sequenceNumber,
    Instant eventTime,
    String requestId,       
    String status           
) {}
