package com.ledgerguard.service;

import com.ledgerguard.dto.CreateTransferRequest;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class TransferRequestFingerprintTest {

    @Test
    void normalizesDecimalScaleAndIncludesEveryTransferField() {
        String original = fingerprint(1, 2, "10.00", "INR");

        assertThat(original).matches("[0-9a-f]{64}");
        assertThat(fingerprint(1, 2, "10.0", "INR")).isEqualTo(original);
        assertThat(fingerprint(1, 2, "1E+1", "INR")).isEqualTo(original);
        assertThat(fingerprint(3, 2, "10.00", "INR")).isNotEqualTo(original);
        assertThat(fingerprint(1, 3, "10.00", "INR")).isNotEqualTo(original);
        assertThat(fingerprint(1, 2, "10.01", "INR")).isNotEqualTo(original);
        assertThat(fingerprint(1, 2, "10.00", "USD")).isNotEqualTo(original);
    }

    private String fingerprint(long sender, long receiver, String amount, String currency) {
        return TransferRequestFingerprint.of(new CreateTransferRequest(sender, receiver, new BigDecimal(amount), currency));
    }
}
