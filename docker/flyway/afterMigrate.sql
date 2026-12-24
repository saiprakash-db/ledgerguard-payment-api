-- Compose only. The migration user can grant rights on these tables after they exist.
GRANT SELECT, INSERT, UPDATE (balance, updated_at)
    ON ledgerguard.accounts TO 'ledgerguard_app'@'%';
GRANT SELECT, INSERT
    ON ledgerguard.payment_transactions TO 'ledgerguard_app'@'%';
GRANT SELECT, INSERT, UPDATE (transfer_reference, response_status)
    ON ledgerguard.transfer_idempotency_records TO 'ledgerguard_app'@'%';
GRANT SELECT, INSERT
    ON ledgerguard.audit_events TO 'ledgerguard_app'@'%';
