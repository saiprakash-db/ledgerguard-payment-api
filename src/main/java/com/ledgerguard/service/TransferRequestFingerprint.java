package com.ledgerguard.service;

import com.ledgerguard.dto.CreateTransferRequest;

import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

final class TransferRequestFingerprint {

    private TransferRequestFingerprint() {
    }

    static String of(CreateTransferRequest request) {
        // The validated fields cannot contain the separator. Retain this version for existing keys.
        String canonical = String.join("|",
                "v1",
                request.senderAccountId().toString(),
                request.receiverAccountId().toString(),
                request.amount().setScale(2, RoundingMode.UNNECESSARY).toPlainString(),
                request.currency());

        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 is unavailable.", failure);
        }
    }
}
