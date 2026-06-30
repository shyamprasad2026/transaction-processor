package com.processor.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "transaction_state_stores")
public class TransactionStateStore {
    @Id
    private String transactionId;

    @Column(nullable = false)
    private String status; 
    
    private Long lastExecutedSequence;

    public TransactionStateStore() {}
    public TransactionStateStore(String transactionId, String status, Long lastExecutedSequence) {
        this.transactionId = transactionId;
        this.status = status;
        this.lastExecutedSequence = lastExecutedSequence;
    }

    public String getTransactionId() { return transactionId; }
    public void setTransactionId(String transactionId) { this.transactionId = transactionId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Long getLastExecutedSequence() { return lastExecutedSequence; }
    public void setLastExecutedSequence(Long lastExecutedSequence) { this.lastExecutedSequence = lastExecutedSequence; }
}
