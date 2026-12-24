package com.ledgerguard.dto;

import java.math.BigDecimal;
import java.time.Instant;

public record AccountResponse(
        Long id,
        String accountNumber,
        String accountHolderName,
        BigDecimal balance,
        String currency,
        Instant createdAt,
        Instant updatedAt
) {
}
