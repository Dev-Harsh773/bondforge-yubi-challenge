package com.bondforge.core.risk;

import com.bondforge.core.curve.CurvePricer;
import com.bondforge.core.curve.YieldCurve;
import com.bondforge.core.pricing.PriceResult;
import com.bondforge.core.pricing.YieldPricer;
import com.bondforge.core.schedule.CashFlow;
import com.bondforge.core.schedule.ScheduleSpec;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Simulates parallel yield/curve shocks comparing full reprice vs duration and duration+convexity estimates (A5.6).
 */
public final class ShockSimulator {

    public static final double[] DEFAULT_SHOCKS_BP = {-100.0, -50.0, 50.0, 100.0};

    private ShockSimulator() {
    }

    public static List<ShockRow> simulateYieldShocks(
            ScheduleSpec spec,
            List<CashFlow> schedule,
            LocalDate settlementDate,
            double baseYieldDecimal,
            int zeroCompoundingFreq,
            double[] shocksBp) {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(schedule, "schedule");
        Objects.requireNonNull(settlementDate, "settlementDate");
        double[] shocks = (shocksBp == null || shocksBp.length == 0) ? DEFAULT_SHOCKS_BP : shocksBp;

        PriceResult base = YieldPricer.price(spec, schedule, settlementDate, baseYieldDecimal, zeroCompoundingFreq);
        RiskMetrics risk = RiskCalculator.computeAnalytic(spec, base);

        List<ShockRow> rows = new ArrayList<>(shocks.length);
        for (double shockBp : shocks) {
            double dy = shockBp * 1e-4;
            PriceResult shocked = YieldPricer.price(
                    spec, schedule, settlementDate, baseYieldDecimal + dy, zeroCompoundingFreq);
            rows.add(buildRow(shockBp, base, shocked, risk));
        }
        return Collections.unmodifiableList(rows);
    }

    public static List<ShockRow> simulateCurveShocks(
            ScheduleSpec spec,
            List<CashFlow> schedule,
            LocalDate settlementDate,
            YieldCurve curve,
            double baseShiftBp,
            double spreadBp,
            double[] shocksBp) {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(schedule, "schedule");
        Objects.requireNonNull(settlementDate, "settlementDate");
        Objects.requireNonNull(curve, "curve");
        double[] shocks = (shocksBp == null || shocksBp.length == 0) ? DEFAULT_SHOCKS_BP : shocksBp;

        PriceResult base = CurvePricer.price(spec, schedule, settlementDate, curve, baseShiftBp, spreadBp);
        RiskMetrics risk = RiskCalculator.computeEffective(spec, schedule, settlementDate, curve, baseShiftBp, spreadBp);

        List<ShockRow> rows = new ArrayList<>(shocks.length);
        for (double shockBp : shocks) {
            PriceResult shocked = CurvePricer.price(
                    spec, schedule, settlementDate, curve, baseShiftBp + shockBp, spreadBp);
            rows.add(buildRow(shockBp, base, shocked, risk));
        }
        return Collections.unmodifiableList(rows);
    }

    private static ShockRow buildRow(double shockBp, PriceResult base, PriceResult shocked, RiskMetrics risk) {
        double dy = shockBp * 1e-4;
        double baseDirty = base.dirtyPer100();
        double baseClean = base.cleanPer100();
        double shockedClean = shocked.cleanPer100();
        double absChange = shockedClean - baseClean;
        double pctChange = (absChange / baseDirty) * 100.0;

        double durDelta = (-risk.modifiedDurationYears() * dy) * baseDirty;
        double durConvDelta = (-risk.modifiedDurationYears() * dy
                + 0.5 * risk.convexityYearsSquared() * dy * dy) * baseDirty;

        double durEst = baseClean + durDelta;
        double durConvEst = baseClean + durConvDelta;
        return new ShockRow(
                shockBp,
                baseClean,
                shockedClean,
                absChange,
                pctChange,
                durEst,
                durConvEst,
                durEst - shockedClean,
                durConvEst - shockedClean
        );
    }
}
