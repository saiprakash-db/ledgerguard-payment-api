package com.ledgerguard.repository;

import com.ledgerguard.entity.AuditEvent;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.Repository;

public interface AuditEventRepository extends Repository<AuditEvent, Long> {

    AuditEvent save(AuditEvent event);

    Page<AuditEvent> findAll(Pageable pageable);

    Page<AuditEvent> findByTransferReference(String transferReference, Pageable pageable);
}
