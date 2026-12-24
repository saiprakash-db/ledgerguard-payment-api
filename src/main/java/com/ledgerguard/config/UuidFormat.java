package com.ledgerguard.config;

import java.util.regex.Pattern;

public final class UuidFormat {

    public static final String CANONICAL =
            "[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}";
    private static final Pattern PATTERN = Pattern.compile(CANONICAL);

    private UuidFormat() {
    }

    static boolean isCanonical(String value) {
        return value != null && PATTERN.matcher(value).matches();
    }
}
