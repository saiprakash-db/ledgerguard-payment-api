package com.ledgerguard.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record CreateAccountRequest(
        @NotBlank
        @Pattern(regexp = "[0-9]{6,20}", message = "must contain 6 to 20 digits")
        String accountNumber,

        @NotBlank
        @Size(max = 120)
        String accountHolderName,

        @NotNull
        @PositiveOrZero
        @DecimalMax(value = "99999999999999999.99", message = "exceeds the supported balance")
        @Digits(integer = 17, fraction = 2, message = "must have at most 17 whole digits and 2 decimal places")
        BigDecimal initialBalance,

        @NotBlank
        @Pattern(regexp = "INR", message = "must be INR")
        String currency
) {
}
