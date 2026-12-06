package com.bondforge.core.curve;

import com.bondforge.core.convention.DayCount;
import com.bondforge.core.convention.DayCountRegistry;
import com.bondforge.core.pricing.PricingException;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable zero-rate yield curve loaded from CSV with metadata and SHA-256 snapshot digest (A5.3).
 */
public final class YieldCurve {

    private static final CSVFormat CSV_FORMAT = CSVFormat.DEFAULT.builder()
            .setHeader()
            .setSkipHeaderRecord(true)
            .setIgnoreEmptyLines(true)
            .setTrim(true)
            .setCommentMarker('#')
            .build();

    private final LocalDate curveDate;
    private final Compounding compounding;
    private final DayCount dayCount;
    private final Interpolator interpolator;
    private final double[] tenors;
    private final double[] zeroRates;
    private final String sha256;

    public YieldCurve(
            LocalDate curveDate,
            Compounding compounding,
            DayCount dayCount,
            Interpolator interpolator,
            double[] tenors,
            double[] zeroRates,
            String sha256) {
        this.curveDate = Objects.requireNonNull(curveDate, "curveDate");
        this.compounding = Objects.requireNonNull(compounding, "compounding");
        this.dayCount = Objects.requireNonNull(dayCount, "dayCount");
        this.interpolator = Objects.requireNonNull(interpolator, "interpolator");
        if (tenors.length == 0 || tenors.length != zeroRates.length) {
            throw new IllegalArgumentException("Curve must have non-empty matching tenors and zeroRates");
        }
        this.tenors = tenors.clone();
        this.zeroRates = zeroRates.clone();
        this.sha256 = Objects.requireNonNull(sha256, "sha256");
    }

    public static YieldCurve loadCsv(Path path) throws IOException {
        return loadCsv(path, null);
    }

    public static YieldCurve loadCsv(Path path, Interpolator overrideInterpolator) throws IOException {
        Objects.requireNonNull(path, "path");
        byte[] bytes = Files.readAllBytes(path);
        String digest = sha256Hex(bytes);
        String text = new String(bytes, StandardCharsets.UTF_8);
        return parseText(text, digest, overrideInterpolator);
    }

    public static YieldCurve parseText(String csvText, String sha256, Interpolator overrideInterpolator) throws IOException {
        Objects.requireNonNull(csvText, "csvText");
        Map<String, String> meta = new HashMap<>();
        try (BufferedReader br = new BufferedReader(new StringReader(csvText))) {
            String line;
            while ((line = br.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                if (trimmed.startsWith("#")) {
                    String body = trimmed.substring(1).trim();
                    int eq = body.indexOf('=');
                    if (eq > 0) {
                        meta.put(body.substring(0, eq).trim().toLowerCase(Locale.ROOT),
                                body.substring(eq + 1).trim());
                    }
                } else {
                    break;
                }
            }
        }

        String rawDate = meta.get("curve_date");
        if (rawDate == null || rawDate.isBlank()) {
            throw new PricingException("CURVE_DATE_MISMATCH", "curve_date",
                    "Curve CSV missing '# curve_date=yyyy-MM-dd' metadata header",
                    "Add '# curve_date=yyyy-MM-dd' at top of curve CSV");
        }
        LocalDate curveDate;
        try {
            curveDate = LocalDate.parse(rawDate);
        } catch (DateTimeParseException ex) {
            throw new PricingException("BAD_DATE", "curve_date",
                    "Invalid curve_date '" + rawDate + "'",
                    "Use ISO yyyy-MM-dd format");
        }

        Compounding compounding = Compounding.parse(meta.getOrDefault("compounding", "ANNUAL"));
        DayCount dayCount = DayCountRegistry.defaultRegistry().get(meta.getOrDefault("day_count", "ACT/365F"));
        Interpolator interpolator = overrideInterpolator != null
                ? overrideInterpolator
                : Interpolator.parse(meta.getOrDefault("interpolation", "LINEAR_ZERO"));

        record Knot(double t, double z) {
        }
        List<Knot> knots = new ArrayList<>();
        try (CSVParser parser = CSV_FORMAT.parse(new StringReader(csvText))) {
            Map<String, Integer> headers = parser.getHeaderMap();
            boolean hasTenor = headers.containsKey("tenor_years");
            boolean hasDate = headers.containsKey("date");
            if ((!hasTenor && !hasDate) || !headers.containsKey("zero_rate_pct")) {
                throw new PricingException("INVALID_CURVE", "header",
                        "Curve CSV must contain ('tenor_years' or 'date') and 'zero_rate_pct'",
                        "Check curve CSV header");
            }
            for (CSVRecord rec : parser) {
                double t;
                if (hasTenor) {
                    t = Double.parseDouble(rec.get("tenor_years"));
                } else {
                    LocalDate d = LocalDate.parse(rec.get("date"));
                    t = dayCount.yearFraction(curveDate, d);
                }
                double z = Double.parseDouble(rec.get("zero_rate_pct")) / 100.0;
                if (!Double.isFinite(t) || t < 0.0 || !Double.isFinite(z)) {
                    throw new PricingException("NON_NUMERIC", "curve_row",
                            "Invalid curve knot at row " + rec.getRecordNumber(),
                            "Ensure finite non-negative tenors and finite rates");
                }
                knots.add(new Knot(t, z));
            }
        }
        if (knots.isEmpty()) {
            throw new PricingException("INVALID_CURVE", "curve",
                    "Curve CSV contains no data rows",
                    "Provide at least one tenor and zero_rate_pct row");
        }
        knots.sort(Comparator.comparingDouble(Knot::t));
        double[] tenors = new double[knots.size()];
        double[] zeros = new double[knots.size()];
        for (int i = 0; i < knots.size(); i++) {
            if (i > 0 && knots.get(i).t() == knots.get(i - 1).t()) {
                throw new PricingException("INVALID_CURVE", "tenor_years",
                        "Duplicate tenor " + knots.get(i).t() + " in curve CSV",
                        "Remove duplicate tenor rows");
            }
            tenors[i] = knots.get(i).t();
            zeros[i] = knots.get(i).z();
        }
        String digest = (sha256 != null) ? sha256 : sha256Hex(csvText.getBytes(StandardCharsets.UTF_8));
        return new YieldCurve(curveDate, compounding, dayCount, interpolator, tenors, zeros, digest);
    }

    public double discountFactor(double t) {
        return discountFactor(t, 0.0, 0.0);
    }

    public double discountFactor(double t, double shiftBp, double spreadBp) {
        if (t <= 0.0) {
            return 1.0;
        }
        double dfBase = interpolator.discountFactor(tenors, zeroRates, compounding, t);
        double delta = (shiftBp + spreadBp) * 1e-4;
        if (delta == 0.0) {
            return dfBase;
        }
        if (compounding == Compounding.CONTINUOUS) {
            return dfBase * StrictMath.exp(-delta * t);
        }
        double zBase = StrictMath.pow(dfBase, -1.0 / t) - 1.0;
        double onePlusZ = 1.0 + zBase + delta;
        if (onePlusZ <= 0.0) {
            throw new PricingException("YIELD_OUT_OF_DOMAIN", "shift_bp",
                    "Shifted annual zero rate <= -100% at tenor " + t,
                    "Reduce negative parallel shift or spread");
        }
        return StrictMath.pow(onePlusZ, -t);
    }

    public LocalDate curveDate() {
        return curveDate;
    }

    public Compounding compounding() {
        return compounding;
    }

    public DayCount dayCount() {
        return dayCount;
    }

    public Interpolator interpolator() {
        return interpolator;
    }

    public String sha256() {
        return sha256;
    }

    public int size() {
        return tenors.length;
    }

    private static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(data));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
