package com.processor.entity;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "idempotency_registries", indexes = {
    @Index(name = "idx_request_id", columnList = "requestId", unique = true)
})
public class IdempotencyRegistry {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String requestId; 
    
    private String associatedTransactionId;
    private Instant processedAt;

    public IdempotencyRegistry() {}
    public IdempotencyRegistry(String requestId, String associatedTransactionId, Instant processedAt) {
        this.requestId = requestId;
        this.associatedTransactionId = associatedTransactionId;
        this.processedAt = processedAt;
    }

    public Long getId() { return id; }
    public String getRequestId() { return requestId; }
    public String getAssociatedTransactionId() { return associatedTransactionId; }
    public Instant getProcessedAt() { return processedAt; }
}
