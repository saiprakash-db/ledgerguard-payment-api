package com.ledgerguard.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.DynamicUpdate;

import java.time.Instant;

@Entity
@Table(name = "transfer_idempotency_records")
@DynamicUpdate
public class TransferIdempotencyRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "idempotency_key", nullable = false, length = 64, updatable = false)
    private byte[] idempotencyKey;

    @Column(name = "request_fingerprint", nullable = false, length = 64, updatable = false)
    private String requestFingerprint;

    @Column(name = "transfer_reference", length = 36)
    private String transferReference;

    @Column(name = "response_status")
    private Short responseStatus;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected TransferIdempotencyRecord() {
        // JPA uses this constructor when reading an existing record.
    }

    public TransferIdempotencyRecord(byte[] idempotencyKey, String requestFingerprint) {
        this.idempotencyKey = idempotencyKey.clone();
        this.requestFingerprint = requestFingerprint;
    }

    public void complete(String transferReference, short responseStatus) {
        this.transferReference = transferReference;
        this.responseStatus = responseStatus;
    }

    public String getRequestFingerprint() {
        return requestFingerprint;
    }

    public String getTransferReference() {
        return transferReference;
    }

    public Short getResponseStatus() {
        return responseStatus;
    }
}
