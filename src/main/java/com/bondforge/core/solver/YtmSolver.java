package com.bondforge.core.solver;

import com.bondforge.core.pricing.CashFlowPv;
import com.bondforge.core.pricing.PriceResult;
import com.bondforge.core.pricing.YieldPricer;
import com.bondforge.core.schedule.CashFlow;
import com.bondforge.core.schedule.ScheduleSpec;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * Safeguarded Newton-Raphson + bisection YTM solver (A5.4).
 *
 * <p>Bracketing strategy: on the domain {@code y > -f} ({@code 1 + y/f > 0}), dirty price
 * {@code P(y)} is strictly decreasing and convex. Starting from {@code [max(-f + 1e-6, -0.5*f), 0.5]},
 * the lower bound is halved toward {@code -f} until {@code P(lo) >= targetDirty}, and the upper bound
 * is doubled until {@code P(hi) <= targetDirty}. Each iteration proposes a Newton step using the
 * analytic derivative {@code dP/dy}; if the step leaves the open bracket {@code (lo, hi)} or the
 * derivative is near zero, it falls back to bisection.
 */
public final class YtmSolver {

    public static final int DEFAULT_MAX_ITERATIONS = 100;
    public static final double PRICE_REL_TOL = 1e-12;
    public static final double STEP_TOL = 1e-14;

    private YtmSolver() {
    }

    public static YtmResult solve(
            ScheduleSpec spec,
            List<CashFlow> schedule,
            LocalDate settlementDate,
            double targetCleanPer100) {
        return solve(spec, schedule, settlementDate, targetCleanPer100,
                YieldPricer.DEFAULT_ZERO_COMPOUNDING_FREQ, DEFAULT_MAX_ITERATIONS);
    }

    public static YtmResult solve(
            ScheduleSpec spec,
            List<CashFlow> schedule,
            LocalDate settlementDate,
            double targetCleanPer100,
            int zeroCompoundingFreq,
            int maxIterations) {
        return solve(spec, schedule, settlementDate, targetCleanPer100, zeroCompoundingFreq, maxIterations, false);
    }

    public static YtmResult solve(
            ScheduleSpec spec,
            List<CashFlow> schedule,
            LocalDate settlementDate,
            double targetCleanPer100,
            int zeroCompoundingFreq,
            int maxIterations,
            boolean quantLibCompounding) {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(schedule, "schedule");
        Objects.requireNonNull(settlementDate, "settlementDate");

        if (!Double.isFinite(targetCleanPer100) || targetCleanPer100 <= 0.0) {
            return new YtmResult(SolverStatus.INVALID_PRICE, Double.NaN, 0, Double.NaN);
        }
        if (maxIterations < 1) {
            throw new IllegalArgumentException("maxIterations must be >= 1");
        }

        // Leverage YieldPricer at y = 0.0 to validate settlement and extract exact taus, cash flows, and accrued.
        PriceResult baseZero = YieldPricer.price(
                spec, schedule, settlementDate, 0.0, zeroCompoundingFreq, true, quantLibCompounding);
        int f = baseZero.compoundingFrequency();
        double targetDirty = targetCleanPer100 + baseZero.accruedPer100();
        double scaleTo100 = 100.0 / spec.faceValue();

        List<CashFlowPv> flows = baseZero.cashFlowPvs();
        int n = flows.size();
        double[] cfsPer100 = new double[n];
        double[] taus = new double[n];
        for (int i = 0; i < n; i++) {
            cfsPer100[i] = flows.get(i).cashFlowAmount() * scaleTo100;
            taus[i] = flows.get(i).tauPeriods();
        }

        double lo = Math.max(-f + 1e-6, -0.5 * f);
        double hi = 0.5;

        double pLo = evalPrice(cfsPer100, taus, f, lo);
        for (int step = 0; step < 60 && (!Double.isFinite(pLo) || pLo < targetDirty); step++) {
            lo = 0.5 * (lo - f);
            pLo = evalPrice(cfsPer100, taus, f, lo);
        }

        double pHi = evalPrice(cfsPer100, taus, f, hi);
        for (int step = 0; step < 60 && Double.isFinite(pHi) && pHi > targetDirty; step++) {
            hi = hi * 2.0 + 0.5;
            pHi = evalPrice(cfsPer100, taus, f, hi);
        }

        if (!Double.isFinite(pLo) || !Double.isFinite(pHi) || pLo < targetDirty || pHi > targetDirty) {
            return new YtmResult(SolverStatus.NO_BRACKET, Double.NaN, 0, Double.NaN);
        }

        double tol = PRICE_REL_TOL * Math.max(1.0, targetDirty);
        if (Math.abs(pLo - targetDirty) <= tol) {
            return new YtmResult(SolverStatus.OK, lo, 0, pLo - targetDirty);
        }
        if (Math.abs(pHi - targetDirty) <= tol) {
            return new YtmResult(SolverStatus.OK, hi, 0, pHi - targetDirty);
        }

        double y = (spec.couponRate() > lo && spec.couponRate() < hi)
                ? spec.couponRate()
                : 0.5 * (lo + hi);

        double prevY = y;
        double diff = Double.NaN;
        for (int iter = 1; iter <= maxIterations; iter++) {
            double base = 1.0 + y / f;
            double price = 0.0;
            double dPdy = 0.0;
            for (int i = 0; i < n; i++) {
                double pv = cfsPer100[i] / StrictMath.pow(base, taus[i]);
                price += pv;
                dPdy -= (taus[i] / f) * pv / base;
            }
            diff = price - targetDirty;
            if (Math.abs(diff) <= tol) {
                return new YtmResult(SolverStatus.OK, y, iter, diff);
            }

            if (diff > 0.0) {
                lo = y;
            } else {
                hi = y;
            }

            double nextY;
            if (Double.isFinite(dPdy) && Math.abs(dPdy) > 1e-18) {
                double newton = y - diff / dPdy;
                if (Double.isFinite(newton) && newton > lo && newton < hi) {
                    nextY = newton;
                } else {
                    nextY = 0.5 * (lo + hi);
                }
            } else {
                nextY = 0.5 * (lo + hi);
            }

            if (Math.abs(nextY - prevY) <= STEP_TOL && iter > 1) {
                double pNext = evalPrice(cfsPer100, taus, f, nextY);
                return new YtmResult(SolverStatus.OK, nextY, iter, pNext - targetDirty);
            }
            prevY = y;
            y = nextY;
        }

        return new YtmResult(SolverStatus.NO_CONVERGENCE, y, maxIterations, diff);
    }

    private static double evalPrice(double[] cfsPer100, double[] taus, int f, double y) {
        double base = 1.0 + y / f;
        if (base <= 0.0) {
            return Double.POSITIVE_INFINITY;
        }
        double sum = 0.0;
        for (int i = 0; i < cfsPer100.length; i++) {
            sum += cfsPer100[i] / StrictMath.pow(base, taus[i]);
        }
        return sum;
    }
}
