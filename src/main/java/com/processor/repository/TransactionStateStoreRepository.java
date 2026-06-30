package com.processor.repository;

import com.processor.entity.TransactionStateStore;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository 
public interface TransactionStateStoreRepository extends JpaRepository<TransactionStateStore, String> {}
