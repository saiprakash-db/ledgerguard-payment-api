package com.ledgerguard.dto;

import java.math.BigDecimal;
import java.time.Instant;

public record TransferResponse(
        String reference,
        long senderAccountId,
        long receiverAccountId,
        BigDecimal amount,
        String currency,
        String status,
        Instant createdAt
) {
}
