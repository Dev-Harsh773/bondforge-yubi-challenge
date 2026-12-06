package com.bondforge.validation;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Loads warning thresholds from {@code config/validation.properties} (never hard-coded in rules).
 */
public record ValidationConfig(
        double highCouponPct,
        int veryLongMaturityYears,
        double yieldFarFromCouponPct
) {
    private static final Path DEFAULT_PATH = Path.of("config", "validation.properties");

    public static ValidationConfig loadDefault() {
        if (Files.isRegularFile(DEFAULT_PATH)) {
            try {
                return load(DEFAULT_PATH);
            } catch (IOException ex) {
                throw new IllegalStateException("Failed to load " + DEFAULT_PATH, ex);
            }
        }
        return new ValidationConfig(20.0, 50, 10.0);
    }

    public static ValidationConfig load(Path path) throws IOException {
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(path)) {
            props.load(in);
        }
        double highCoupon = Double.parseDouble(props.getProperty("high_coupon_pct", "20.0").trim());
        int longMat = Integer.parseInt(props.getProperty("very_long_maturity_years", "50").trim());
        double farYield = Double.parseDouble(props.getProperty("yield_far_from_coupon_pct", "10.0").trim());
        return new ValidationConfig(highCoupon, longMat, farYield);
    }
}
