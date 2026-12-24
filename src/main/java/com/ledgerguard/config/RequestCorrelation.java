package com.ledgerguard.config;

import org.slf4j.MDC;

import java.util.UUID;

public final class RequestCorrelation {

    public static final String HEADER = "X-Correlation-ID";
    static final String LOG_FIELD = "correlation_id";

    private RequestCorrelation() {
    }

    static String normalizeOrCreate(String supplied) {
        return UuidFormat.isCanonical(supplied) ? UUID.fromString(supplied).toString() : UUID.randomUUID().toString();
    }

    public static String currentOrCreate() {
        String id = MDC.get(LOG_FIELD);
        return id == null ? UUID.randomUUID().toString() : id;
    }
}
