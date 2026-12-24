CREATE TABLE audit_events (
    id BIGINT NOT NULL AUTO_INCREMENT,
    event_type VARCHAR(40) NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    correlation_id VARCHAR(36) NOT NULL,
    transfer_reference VARCHAR(36),
    account_id BIGINT,
    sender_account_id BIGINT,
    receiver_account_id BIGINT,
    amount DECIMAL(19, 2),
    currency VARCHAR(3),
    outcome VARCHAR(24) NOT NULL,
    reason_code VARCHAR(40),
    PRIMARY KEY (id),
    INDEX ix_audit_transfer_reference (transfer_reference, id),
    INDEX ix_audit_correlation_id (correlation_id, id),
    INDEX ix_audit_event_type (event_type, id)
) ENGINE=InnoDB;
