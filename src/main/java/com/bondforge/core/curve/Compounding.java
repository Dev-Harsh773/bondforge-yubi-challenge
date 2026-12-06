package com.bondforge.core.curve;

import java.util.Locale;

/**
 * Zero-rate compounding convention for a {@link YieldCurve}.
 */
public enum Compounding {
    CONTINUOUS,
    ANNUAL;

    public static Compounding parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Compounding cannot be blank");
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "CONTINUOUS", "CONT" -> CONTINUOUS;
            case "ANNUAL", "ANN", "COMPOUNDED" -> ANNUAL;
            default -> throw new IllegalArgumentException("Unsupported compounding: " + raw);
        };
    }
}
