package com.processor.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.processor.entity.AccountBalance;

public interface AccountBalanceRepository extends JpaRepository<AccountBalance, String> {}
