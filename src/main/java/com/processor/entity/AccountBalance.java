package com.processor.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity
@Table(name = "account_balances")
public class AccountBalance {
    @Id
    private String accountId;
    
    @Column(nullable = false)
    private BigDecimal currentBalance;

    @Version 
    private Long version;

    public AccountBalance() {}
    public AccountBalance(String accountId, BigDecimal currentBalance) {
        this.accountId = accountId;
        this.currentBalance = currentBalance;
    }

    public String getAccountId() { return accountId; }
    public void setAccountId(String accountId) { this.accountId = accountId; }
    public BigDecimal getCurrentBalance() { return currentBalance; }
    public void setCurrentBalance(BigDecimal currentBalance) { this.currentBalance = currentBalance; }
    public Long getVersion() { return version; }
}
