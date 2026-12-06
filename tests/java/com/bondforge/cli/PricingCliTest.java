package com.bondforge.cli;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertTrue;

class PricingCliTest {

    private static String captureStdout(Runnable action) {
        PrintStream oldOut = System.out;
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (PrintStream ps = new PrintStream(baos, true, StandardCharsets.UTF_8)) {
            System.setOut(ps);
            action.run();
        } finally {
            System.setOut(oldOut);
        }
        return baos.toString(StandardCharsets.UTF_8);
    }

    @Test
    void cliPriceParBond() {
        String out = captureStdout(() -> Main.main(new String[]{
                "price", "--issue", "2020-01-15", "--maturity", "2025-01-15",
                "--settle", "2020-01-15", "--coupon-pct", "5.0", "--freq", "SEMI_ANNUAL",
                "--day-count", "30/360 US", "--bdc", "UNADJUSTED", "--yield-pct", "5.0"
        }));
        assertTrue(out.contains("Clean=100.00000000"));
        assertTrue(out.contains("Accrued=0.00000000"));
        assertTrue(out.contains("Yield Shock Table"));
    }

    @Test
    void cliPriceZeroCoupon() {
        String out = captureStdout(() -> Main.main(new String[]{
                "price", "--issue", "2020-01-15", "--maturity", "2025-01-15",
                "--settle", "2020-01-15", "--coupon-pct", "0.0", "--freq", "ZERO",
                "--day-count", "30/360 US", "--bdc", "UNADJUSTED", "--yield-pct", "4.0"
        }));
        assertTrue(out.contains("Clean=82.1927"));
    }

    @Test
    void cliPriceDiscountSolvedToYtm() {
        String out = captureStdout(() -> Main.main(new String[]{
                "price", "--issue", "2020-01-15", "--maturity", "2025-01-15",
                "--settle", "2020-01-15", "--coupon-pct", "5.0", "--freq", "SEMI_ANNUAL",
                "--day-count", "30/360 US", "--bdc", "UNADJUSTED", "--clean-price", "95.5"
        }));
        assertTrue(out.contains("YTM Solved:"));
        assertTrue(out.contains("status=OK"));
        assertTrue(out.contains("Clean=95.50000000"));
    }

    @Test
    void cliPriceCurveWithShift() {
        String out = captureStdout(() -> Main.main(new String[]{
                "price", "--issue", "2025-01-15", "--maturity", "2030-01-15",
                "--settle", "2025-01-15", "--coupon-pct", "5.0", "--freq", "SEMI_ANNUAL",
                "--day-count", "ACT/365F", "--bdc", "UNADJUSTED",
                "--curve", "data/sample/curve_sample.csv", "--shift-bp", "50"
        }));
        assertTrue(out.contains("Effective ModDur="));
        assertTrue(out.contains("shift=50.00bp"));
    }

    @Test
    void cliElasticityOnSampleObservations() {
        String out = captureStdout(() -> Main.main(new String[]{
                "elasticity", "--observations", "data/sample/demand_observations.csv"
        }));
        assertTrue(out.contains("-1.222222"));
        assertTrue(out.contains("Log-Log OLS Slope:"));
    }
}
