package com.bondforge.core.curve;

import java.util.Locale;

/**
 * Curve interpolation methods with flat zero-rate extrapolation (A5.3).
 */
public enum Interpolator {
    LINEAR_ZERO {
        @Override
        public double discountFactor(double[] tenors, double[] zeroRates, Compounding compounding, double t) {
            if (t <= 0.0) {
                return 1.0;
            }
            double z = interpolateZero(tenors, zeroRates, t);
            return dfFromZero(z, t, compounding);
        }
    },
    LOG_LINEAR_DF {
        @Override
        public double discountFactor(double[] tenors, double[] zeroRates, Compounding compounding, double t) {
            if (t <= 0.0) {
                return 1.0;
            }
            if (t <= tenors[0]) {
                return dfFromZero(zeroRates[0], t, compounding);
            }
            int last = tenors.length - 1;
            if (t >= tenors[last]) {
                return dfFromZero(zeroRates[last], t, compounding);
            }
            int idx = findSegment(tenors, t);
            double t0 = tenors[idx];
            double t1 = tenors[idx + 1];
            double df0 = dfFromZero(zeroRates[idx], t0, compounding);
            double df1 = dfFromZero(zeroRates[idx + 1], t1, compounding);
            double w = (t - t0) / (t1 - t0);
            double logDf = (1.0 - w) * StrictMath.log(df0) + w * StrictMath.log(df1);
            return StrictMath.exp(logDf);
        }
    };

    public abstract double discountFactor(double[] tenors, double[] zeroRates, Compounding compounding, double t);

    public static Interpolator parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Interpolation cannot be blank");
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        return switch (norm) {
            case "LINEAR_ZERO", "LINEAR" -> LINEAR_ZERO;
            case "LOG_LINEAR_DF", "LOG_LINEAR" -> LOG_LINEAR_DF;
            default -> throw new IllegalArgumentException("Unsupported interpolation: " + raw);
        };
    }

    static double interpolateZero(double[] tenors, double[] zeroRates, double t) {
        if (t <= tenors[0]) {
            return zeroRates[0];
        }
        int last = tenors.length - 1;
        if (t >= tenors[last]) {
            return zeroRates[last];
        }
        int idx = findSegment(tenors, t);
        double t0 = tenors[idx];
        double t1 = tenors[idx + 1];
        double w = (t - t0) / (t1 - t0);
        return zeroRates[idx] + w * (zeroRates[idx + 1] - zeroRates[idx]);
    }

    static double dfFromZero(double z, double t, Compounding compounding) {
        if (t <= 0.0) {
            return 1.0;
        }
        return switch (compounding) {
            case CONTINUOUS -> StrictMath.exp(-z * t);
            case ANNUAL -> StrictMath.pow(1.0 + z, -t);
        };
    }

    private static int findSegment(double[] tenors, double t) {
        for (int i = 0; i < tenors.length - 1; i++) {
            if (t >= tenors[i] && t <= tenors[i + 1]) {
                return i;
            }
        }
        return tenors.length - 2;
    }
}
