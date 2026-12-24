package com.ledgerguard.repository;

import com.ledgerguard.entity.TransferIdempotencyRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface TransferIdempotencyRepository extends JpaRepository<TransferIdempotencyRecord, Long> {

    Optional<TransferIdempotencyRecord> findByIdempotencyKey(byte[] idempotencyKey);
}
