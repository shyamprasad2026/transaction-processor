package com.processor.repository;

import com.processor.entity.IdempotencyRegistry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.Optional;

@Repository 
public interface IdempotencyRegistryRepository extends JpaRepository<IdempotencyRegistry, Long> {
    Optional<IdempotencyRegistry> findByRequestId(String requestId);
}
