package com.bondforge.core.convention;

import java.util.Locale;

/**
 * Coupon payment frequencies supported by the BondForge schedule and pricing engine.
 */
public enum Frequency {
    ANNUAL(1, 12),
    SEMI_ANNUAL(2, 6),
    QUARTERLY(4, 3),
    MONTHLY(12, 1),
    ZERO(0, 0);

    private final int periodsPerYear;
    private final int monthsPerPeriod;

    Frequency(int periodsPerYear, int monthsPerPeriod) {
        this.periodsPerYear = periodsPerYear;
        this.monthsPerPeriod = monthsPerPeriod;
    }

    public int periodsPerYear() {
        return periodsPerYear;
    }

    public int monthsPerPeriod() {
        return monthsPerPeriod;
    }

    public boolean isZero() {
        return this == ZERO;
    }

    /**
     * Parses a frequency name or common alias (case-insensitive).
     */
    public static Frequency parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Frequency cannot be blank");
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT)
                .replace('-', '_')
                .replace(' ', '_');
        return switch (norm) {
            case "ANNUAL", "A", "1", "YEARLY" -> ANNUAL;
            case "SEMI_ANNUAL", "SEMIANNUAL", "SA", "2", "SEMI" -> SEMI_ANNUAL;
            case "QUARTERLY", "Q", "4" -> QUARTERLY;
            case "MONTHLY", "M", "12" -> MONTHLY;
            case "ZERO", "Z", "ZERO_COUPON", "ZEROCOUPON", "0" -> ZERO;
            default -> throw new IllegalArgumentException("Unsupported frequency: " + raw);
        };
    }
}
