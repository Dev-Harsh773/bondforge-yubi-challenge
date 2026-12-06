package com.bondforge.core.elasticity;

import com.bondforge.core.pricing.PricingException;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Computes arc (midpoint) elasticity between consecutive (price, quantity) observations
 * and the deterministic log-log OLS slope over all points (A5.7).
 */
public final class DemandElasticity {

    private static final CSVFormat CSV_FORMAT = CSVFormat.DEFAULT.builder()
            .setHeader()
            .setSkipHeaderRecord(true)
            .setIgnoreEmptyLines(true)
            .setTrim(true)
            .setCommentMarker('#')
            .build();

    public record Observation(double price, double quantity) {
    }

    public record ArcPoint(
            int index,
            double p1,
            double q1,
            double p2,
            double q2,
            double arcElasticity
    ) {
    }

    public record DemandResult(
            List<ArcPoint> arcElasticities,
            double logLogSlope,
            double logLogIntercept,
            double rSquared
    ) {
    }

    private DemandElasticity() {
    }

    public static List<Observation> loadCsv(Path path) throws IOException {
        Objects.requireNonNull(path, "path");
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            return loadCsv(reader);
        }
    }

    public static List<Observation> loadCsv(Reader reader) throws IOException {
        Objects.requireNonNull(reader, "reader");
        List<Observation> obs = new ArrayList<>();
        try (CSVParser parser = CSV_FORMAT.parse(reader)) {
            if (!parser.getHeaderMap().containsKey("price") || !parser.getHeaderMap().containsKey("quantity")) {
                throw new PricingException("INVALID_ELASTICITY_INPUT", "header",
                        "Demand observations CSV must contain 'price' and 'quantity' columns",
                        "Provide header: price,quantity");
            }
            for (CSVRecord rec : parser) {
                String pRaw = rec.get("price");
                String qRaw = rec.get("quantity");
                double p;
                double q;
                try {
                    p = Double.parseDouble(pRaw);
                    q = Double.parseDouble(qRaw);
                } catch (NumberFormatException ex) {
                    throw new PricingException("NON_NUMERIC", "price/quantity",
                            "Non-numeric observation at row " + rec.getRecordNumber(),
                            "Provide finite positive decimal numbers");
                }
                obs.add(new Observation(p, q));
            }
        }
        return Collections.unmodifiableList(obs);
    }

    public static DemandResult analyze(List<Observation> observations) {
        Objects.requireNonNull(observations, "observations");
        if (observations.size() < 2) {
            throw new PricingException("INSUFFICIENT_OBSERVATIONS", "observations",
                    "At least 2 (price, quantity) observations are required, got: " + observations.size(),
                    "Provide at least 2 observation rows");
        }
        int n = observations.size();
        double[] lnP = new double[n];
        double[] lnQ = new double[n];
        for (int i = 0; i < n; i++) {
            Observation o = observations.get(i);
            if (!Double.isFinite(o.price()) || o.price() <= 0.0) {
                throw new PricingException("INVALID_ELASTICITY_INPUT", "price",
                        "Price must be finite and > 0 at index " + i + ", got: " + o.price(),
                        "Use strictly positive prices");
            }
            if (!Double.isFinite(o.quantity()) || o.quantity() <= 0.0) {
                throw new PricingException("INVALID_ELASTICITY_INPUT", "quantity",
                        "Quantity must be finite and > 0 at index " + i + ", got: " + o.quantity(),
                        "Use strictly positive quantities");
            }
            lnP[i] = StrictMath.log(o.price());
            lnQ[i] = StrictMath.log(o.quantity());
        }

        List<ArcPoint> arcs = new ArrayList<>(n - 1);
        for (int i = 1; i < n; i++) {
            Observation prev = observations.get(i - 1);
            Observation curr = observations.get(i);
            double dp = curr.price() - prev.price();
            if (dp == 0.0) {
                throw new PricingException("INVALID_ELASTICITY_INPUT", "price",
                        "Consecutive observations have identical price " + curr.price() + " at index " + i,
                        "Ensure consecutive prices differ for arc elasticity");
            }
            double avgQ = 0.5 * (prev.quantity() + curr.quantity());
            double avgP = 0.5 * (prev.price() + curr.price());
            double arc = ((curr.quantity() - prev.quantity()) / avgQ) / (dp / avgP);
            arcs.add(new ArcPoint(i, prev.price(), prev.quantity(), curr.price(), curr.quantity(), arc));
        }

        double sumX = 0.0;
        double sumY = 0.0;
        for (int i = 0; i < n; i++) {
            sumX += lnP[i];
            sumY += lnQ[i];
        }
        double meanX = sumX / n;
        double meanY = sumY / n;

        double sxx = 0.0;
        double sxy = 0.0;
        double syy = 0.0;
        for (int i = 0; i < n; i++) {
            double dx = lnP[i] - meanX;
            double dy = lnQ[i] - meanY;
            sxx += dx * dx;
            sxy += dx * dy;
            syy += dy * dy;
        }
        if (sxx == 0.0) {
            throw new PricingException("INVALID_ELASTICITY_INPUT", "price",
                    "All observation prices are identical; OLS slope is undefined",
                    "Provide observations across at least two distinct prices");
        }

        double slope = sxy / sxx;
        double intercept = meanY - slope * meanX;
        double r2 = syy == 0.0 ? 1.0 : (sxy * sxy) / (sxx * syy);

        return new DemandResult(Collections.unmodifiableList(arcs), slope, intercept, r2);
    }
}
