package com.processor.repository;

import com.processor.entity.AccountBalance;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository 
public interface AccountBalanceRepository extends JpaRepository<AccountBalance, String> {}
