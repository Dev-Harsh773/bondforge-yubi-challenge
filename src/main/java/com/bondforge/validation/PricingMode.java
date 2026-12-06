package com.bondforge.validation;

import java.util.Locale;

/**
 * Per-row pricing mode supported by batch and single-bond evaluation.
 */
public enum PricingMode {
    YIELD,
    CURVE,
    PRICE_TO_YIELD;

    public static PricingMode parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Pricing mode cannot be blank");
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        return switch (norm) {
            case "YIELD", "Y" -> YIELD;
            case "CURVE", "C" -> CURVE;
            case "PRICE_TO_YIELD", "PRICE", "YTM", "P2Y" -> PRICE_TO_YIELD;
            default -> throw new IllegalArgumentException("Unsupported pricing_mode: " + raw);
        };
    }
}
