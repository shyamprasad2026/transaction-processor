package com.processor.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.processor.entity.TransactionStateStore;

public interface TransactionStateStoreRepository extends JpaRepository<TransactionStateStore, String> {}
