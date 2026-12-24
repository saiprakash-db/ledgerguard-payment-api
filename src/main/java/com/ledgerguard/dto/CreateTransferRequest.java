package com.ledgerguard.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;

public record CreateTransferRequest(
        @NotNull @Positive Long senderAccountId,
        @NotNull @Positive Long receiverAccountId,

        @NotNull
        @Positive
        @DecimalMax(value = "99999999999999999.99", message = "exceeds the supported amount")
        @Digits(integer = 17, fraction = 2, message = "must have at most 17 whole digits and 2 decimal places")
        BigDecimal amount,

        @NotBlank
        @Pattern(regexp = "INR", message = "must be INR")
        String currency
) {
}
