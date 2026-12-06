package com.bondforge.batch;

import com.bondforge.core.convention.BusinessDayConvention;
import com.bondforge.core.convention.Frequency;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Random;

/**
 * Deterministic seeded bond dataset generator for stress testing (A6.2).
 * Produces inputs only across all conventions, pricing modes, warning cases, and invalid-row causes.
 */
public final class DataGenerator {

    private static final String[] DAY_COUNTS = {
            "30/360 US", "30E/360", "ACT/360", "ACT/365F", "ACT/ACT ISDA", "ACT/ACT ICMA"
    };
    private static final String[] CALENDARS = {"WEEKENDS", "US_SAMPLE"};
    private static final Frequency[] FREQS = Frequency.values();
    private static final BusinessDayConvention[] BDCS = BusinessDayConvention.values();

    private DataGenerator() {
    }

    public static void generate(Path outFile, int count, long seed, double invalidRate) throws IOException {
        generate(outFile, count, seed, invalidRate, LocalDate.of(2025, 1, 15));
    }

    public static void generate(
            Path outFile, int count, long seed, double invalidRate, LocalDate curveDate) throws IOException {
        if (count < 1) {
            throw new IllegalArgumentException("count must be >= 1");
        }
        if (invalidRate < 0.0 || invalidRate > 1.0) {
            throw new IllegalArgumentException("invalidRate must be in [0, 1]");
        }
        if (outFile.getParent() != null) {
            Files.createDirectories(outFile.getParent());
        }

        Random rng = new Random(seed);
        CSVFormat fmt = CSVFormat.DEFAULT.builder().setRecordSeparator("\n").build();
        try (BufferedWriter writer = Files.newBufferedWriter(outFile, StandardCharsets.UTF_8);
             CSVPrinter csv = new CSVPrinter(writer, fmt)) {

            csv.printRecord(
                    "bond_id", "isin", "face_value", "coupon_rate_pct",
                    "issue_date", "maturity_date", "first_coupon_date",
                    "settlement_date", "trade_date", "settlement_lag",
                    "frequency", "day_count", "business_day_convention", "calendar", "eom",
                    "pricing_mode", "market_yield_pct", "clean_price", "spread_bps"
            );

            for (int i = 1; i <= count; i++) {
                String bondId = String.format(Locale.ROOT, "GEN-%06d", i);
                boolean makeInvalid = rng.nextDouble() < invalidRate;
                if (makeInvalid) {
                    writeInvalidRow(csv, i, bondId, curveDate);
                } else {
                    writeValidOrWarnRow(csv, i, bondId, rng, curveDate);
                }
            }
        }
    }

    private static void writeValidOrWarnRow(
            CSVPrinter csv, int i, String bondId, Random rng, LocalDate curveDate) throws IOException {
        String isin = (i % 100 == 17) ? "US0378331000" : ""; // 1% invalid ISIN warning
        if (i % 250 == 42 && i > 250) {
            bondId = String.format(Locale.ROOT, "GEN-%06d", i - 250); // occasional duplicate ID warning
        }

        double face = switch (rng.nextInt(4)) {
            case 0 -> 100.0;
            case 1 -> 1000.0;
            case 2 -> 10000.0;
            default -> 50000.0;
        };

        Frequency freq = FREQS[rng.nextInt(FREQS.length)];
        String dc = DAY_COUNTS[rng.nextInt(DAY_COUNTS.length)];
        BusinessDayConvention bdc = BDCS[rng.nextInt(BDCS.length)];
        String cal = CALENDARS[rng.nextInt(CALENDARS.length)];
        boolean eom = rng.nextBoolean();

        LocalDate issue = LocalDate.of(2020 + rng.nextInt(5), 1 + rng.nextInt(12), 1 + rng.nextInt(28));
        int matChoice = rng.nextInt(20);
        LocalDate maturity;
        if (matChoice == 0) {
            maturity = issue.plusDays(30 + rng.nextInt(150)); // short maturity
        } else if (matChoice == 1 && i % 200 == 0) {
            maturity = issue.plusYears(55); // triggers VERY_LONG_MATURITY warning
        } else {
            maturity = issue.plusYears(1 + rng.nextInt(30));
        }

        String firstCoupon = "";
        if (!freq.isZero() && rng.nextInt(10) == 0 && maturity.isAfter(issue.plusYears(2))) {
            firstCoupon = issue.plusMonths(3 + rng.nextInt(9)).toString();
        }

        double couponPct;
        if (freq.isZero()) {
            couponPct = 0.0;
        } else if (i % 300 == 7) {
            couponPct = 24.0; // triggers HIGH_COUPON warning
        } else {
            couponPct = Math.round((0.5 + rng.nextDouble() * 9.5) * 100.0) / 100.0;
        }

        // Settlement: either explicit or trade_date + lag (kept on/after 2025-01-15 for curve compatibility)
        LocalDate baseSettle = issue.isBefore(LocalDate.of(2025, 1, 15))
                ? LocalDate.of(2025, 1, 15)
                : issue;
        if (!baseSettle.isBefore(maturity)) {
            baseSettle = issue;
        }
        String settleStr = "";
        String tradeStr = "";
        String lagStr = "";
        if (rng.nextBoolean()) {
            settleStr = baseSettle.toString();
        } else {
            tradeStr = baseSettle.toString();
            lagStr = String.valueOf(rng.nextInt(3));
        }

        int modeRoll = rng.nextInt(10);
        String mode;
        String yieldStr = "";
        String priceStr = "";
        String spreadStr = "";
        if (modeRoll < 6) {
            mode = "YIELD";
            double yPct;
            if (i % 150 == 3) {
                yPct = 0.0; // triggers ELASTICITY_UNDEFINED_AT_ZERO_YIELD
            } else if (i % 120 == 5) {
                yPct = -0.5; // triggers NEGATIVE_YIELD
            } else {
                yPct = Math.round((0.5 + rng.nextDouble() * 11.0) * 100.0) / 100.0;
            }
            yieldStr = String.format(Locale.ROOT, "%.4f", yPct);
        } else if (modeRoll < 9) {
            mode = "PRICE_TO_YIELD";
            double p = 75.0 + rng.nextDouble() * 45.0;
            priceStr = String.format(Locale.ROOT, "%.4f", p);
        } else {
            mode = "CURVE";
            spreadStr = String.format(Locale.ROOT, "%.2f", rng.nextDouble() * 150.0);
            // Keep CURVE-mode settlement inside [curveDate, curveDate + 5]
            LocalDate curveSettle = curveDate.plusDays(rng.nextInt(6));
            if (issue.isAfter(curveDate)) {
                issue = curveDate.minusYears(1);
            }
            if (!maturity.isAfter(curveSettle)) {
                maturity = curveSettle.plusYears(2);
            }
            settleStr = curveSettle.toString();
            tradeStr = "";
            lagStr = "";
        }

        csv.printRecord(
                bondId, isin,
                String.format(Locale.ROOT, "%.2f", face),
                String.format(Locale.ROOT, "%.4f", couponPct),
                issue.toString(), maturity.toString(), firstCoupon,
                settleStr, tradeStr, lagStr,
                freq.name(), dc, bdc.name(), cal, String.valueOf(eom),
                mode, yieldStr, priceStr, spreadStr
        );
    }

    private static void writeInvalidRow(CSVPrinter csv, int i, String bondId, LocalDate curveDate) throws IOException {
        int kind = i % 11;
        String face = "1000.00";
        String coupon = "5.00";
        String issue = "2022-01-15";
        String mat = "2027-01-15";
        String firstCpn = "";
        String settle = "2025-01-15";
        String freq = "SEMI_ANNUAL";
        String dc = "30/360 US";
        String bdc = "MODIFIED_FOLLOWING";
        String cal = "WEEKENDS";
        String mode = "YIELD";
        String yld = "4.50";
        String price = "";

        switch (kind) {
            case 0 -> face = "-500.00";
            case 1 -> coupon = "-2.00";
            case 2 -> mat = "2020-01-15";
            case 3 -> settle = "2021-01-15";
            case 4 -> settle = "2028-01-15";
            case 5 -> freq = "BIWEEKLY";
            case 6 -> dc = "ACT/999";
            case 7 -> cal = "MARS_CAL";
            case 8 -> yld = "-250.00";
            case 9 -> {
                mode = "CURVE";
                yld = "";
                settle = curveDate.plusDays(30).toString();
            }
            default -> {
                mode = "PRICE_TO_YIELD";
                yld = "";
                price = "0.00";
            }
        }
        csv.printRecord(
                bondId, "", face, coupon, issue, mat, firstCpn,
                settle, "", "", freq, dc, bdc, cal, "false",
                mode, yld, price, ""
        );
    }
}
