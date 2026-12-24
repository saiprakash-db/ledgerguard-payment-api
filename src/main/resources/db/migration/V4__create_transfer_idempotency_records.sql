CREATE TABLE transfer_idempotency_records (
    id BIGINT NOT NULL AUTO_INCREMENT,
    idempotency_key VARBINARY(64) NOT NULL,
    request_fingerprint VARCHAR(64) NOT NULL,
    transfer_reference VARCHAR(36),
    response_status SMALLINT,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_transfer_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT uk_transfer_idempotency_reference UNIQUE (transfer_reference),
    CONSTRAINT fk_transfer_idempotency_reference FOREIGN KEY (transfer_reference)
        REFERENCES payment_transactions (reference),
    CONSTRAINT ck_transfer_idempotency_response CHECK (
        (transfer_reference IS NULL AND response_status IS NULL)
        OR (transfer_reference IS NOT NULL AND response_status IS NOT NULL AND response_status = 201)
    )
) ENGINE=InnoDB;
