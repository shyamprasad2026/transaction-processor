package com.processor.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.processor.entity.IdempotencyRegistry;

public interface IdempotencyRegistryRepository extends JpaRepository<IdempotencyRegistry, Long> {
    Optional<IdempotencyRegistry> findByRequestId(String requestId);
}
