package com.ledgerguard.dto;

import java.math.BigDecimal;

public record AccountBalanceResponse(Long id, BigDecimal balance, String currency) {
}
