package com.bondforge.core.risk;

import com.bondforge.core.curve.CurvePricer;
import com.bondforge.core.curve.YieldCurve;
import com.bondforge.core.elasticity.PriceYieldElasticity;
import com.bondforge.core.pricing.CashFlowPv;
import com.bondforge.core.pricing.PriceResult;
import com.bondforge.core.schedule.CashFlow;
import com.bondforge.core.schedule.ScheduleSpec;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * Computes analytic risk metrics in yield mode and effective risk metrics in curve mode (A5.5).
 */
public final class RiskCalculator {

    public static final double DEFAULT_BUMP_BP = 1.0;

    private RiskCalculator() {
    }

    /**
     * Analytic Macaulay duration, modified duration, convexity, DV01, and price-yield elasticity
     * for a bond priced in yield mode.
     */
    public static RiskMetrics computeAnalytic(ScheduleSpec spec, PriceResult priceResult) {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(priceResult, "priceResult");

        int f = priceResult.compoundingFrequency();
        double y = priceResult.yieldUsed();
        double onePlusYOverF = 1.0 + y / f;
        double dirtyPer100 = priceResult.dirtyPer100();

        double weightedTimeSum = 0.0;
        double convSum = 0.0;
        for (CashFlowPv pv : priceResult.cashFlowPvs()) {
            double tau = pv.tauPeriods();
            double pv100 = pv.pvPer100();
            weightedTimeSum += (tau / f) * pv100;
            convSum += pv100 * tau * (tau + 1.0);
        }

        double macaulay = weightedTimeSum / dirtyPer100;
        double modified = macaulay / onePlusYOverF;
        double convexity = convSum / (dirtyPer100 * (double) f * f * onePlusYOverF * onePlusYOverF);
        double dv01Per100 = modified * dirtyPer100 * 0.0001;
        double dv01Currency = dv01Per100 * spec.faceValue() / 100.0;
        PriceYieldElasticity.Result elasticity = PriceYieldElasticity.compute(modified, y);

        return new RiskMetrics(false, macaulay, modified, convexity, dv01Per100, dv01Currency, elasticity);
    }

    /**
     * Effective modified duration, effective convexity, and effective DV01 in curve mode
     * using central-difference parallel bumps (default 1 bp).
     */
    public static RiskMetrics computeEffective(
            ScheduleSpec spec,
            List<CashFlow> schedule,
            LocalDate settlementDate,
            YieldCurve curve,
            double shiftBp,
            double spreadBp) {
        return computeEffective(spec, schedule, settlementDate, curve, shiftBp, spreadBp, DEFAULT_BUMP_BP);
    }

    public static RiskMetrics computeEffective(
            ScheduleSpec spec,
            List<CashFlow> schedule,
            LocalDate settlementDate,
            YieldCurve curve,
            double shiftBp,
            double spreadBp,
            double bumpBp) {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(schedule, "schedule");
        Objects.requireNonNull(settlementDate, "settlementDate");
        Objects.requireNonNull(curve, "curve");
        if (bumpBp <= 0.0) {
            throw new IllegalArgumentException("bumpBp must be > 0, got: " + bumpBp);
        }

        PriceResult base = CurvePricer.price(spec, schedule, settlementDate, curve, shiftBp, spreadBp);
        PriceResult up = CurvePricer.price(spec, schedule, settlementDate, curve, shiftBp + bumpBp, spreadBp);
        PriceResult down = CurvePricer.price(spec, schedule, settlementDate, curve, shiftBp - bumpBp, spreadBp);

        double p0 = base.dirtyPer100();
        double pUp = up.dirtyPer100();
        double pDown = down.dirtyPer100();
        double dy = bumpBp * 1e-4;

        double effModified = (pDown - pUp) / (2.0 * p0 * dy);
        double effConvexity = (pUp + pDown - 2.0 * p0) / (p0 * dy * dy);
        double dv01Per100 = effModified * p0 * 0.0001;
        double dv01Currency = dv01Per100 * spec.faceValue() / 100.0;

        // Effective Macaulay is not uniquely defined without a single yield; report NaN and undefined elasticity.
        PriceYieldElasticity.Result elasticity = new PriceYieldElasticity.Result(false, null, null);
        return new RiskMetrics(true, Double.NaN, effModified, effConvexity, dv01Per100, dv01Currency, elasticity);
    }
}
