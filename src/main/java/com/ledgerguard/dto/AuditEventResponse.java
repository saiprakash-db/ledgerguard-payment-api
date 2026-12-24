package com.ledgerguard.dto;

import java.math.BigDecimal;
import java.time.Instant;

public record AuditEventResponse(
        long id,
        String eventType,
        Instant occurredAt,
        String correlationId,
        String transferReference,
        Long accountId,
        Long senderAccountId,
        Long receiverAccountId,
        BigDecimal amount,
        String currency,
        String outcome,
        String reasonCode
) {
}
