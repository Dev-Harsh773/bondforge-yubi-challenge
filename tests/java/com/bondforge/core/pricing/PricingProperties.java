package com.bondforge.core.pricing;

import com.bondforge.core.convention.BusinessDayConvention;
import com.bondforge.core.convention.DayCountRegistry;
import com.bondforge.core.convention.Frequency;
import com.bondforge.core.risk.RiskCalculator;
import com.bondforge.core.risk.RiskMetrics;
import com.bondforge.core.risk.ShockRow;
import com.bondforge.core.risk.ShockSimulator;
import com.bondforge.core.schedule.CashFlow;
import com.bondforge.core.schedule.ScheduleGenerator;
import com.bondforge.core.schedule.ScheduleSpec;
import com.bondforge.core.solver.SolverStatus;
import com.bondforge.core.solver.YtmResult;
import com.bondforge.core.solver.YtmSolver;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.DoubleRange;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Scale;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PricingProperties {

    private static final DayCountRegistry DC = DayCountRegistry.defaultRegistry();

    @Provide
    Arbitrary<Frequency> couponFrequencies() {
        return Arbitraries.of(Frequency.ANNUAL, Frequency.SEMI_ANNUAL, Frequency.QUARTERLY, Frequency.MONTHLY);
    }

    @Provide
    Arbitrary<String> dayCounts() {
        return Arbitraries.of("30/360 US", "30E/360", "ACT/360", "ACT/365F", "ACT/ACT ISDA", "ACT/ACT ICMA");
    }

    @Property(tries = 1000)
    void cleanPlusAccruedEqualsDirty(
            @ForAll("couponFrequencies") Frequency freq,
            @ForAll("dayCounts") String dcName,
            @ForAll @IntRange(min = 1, max = 20) int years,
            @ForAll @IntRange(min = 0, max = 360) int settleOffsetDays,
            @ForAll @DoubleRange(min = 0.0, max = 0.12) double coupon,
            @ForAll @DoubleRange(min = -0.03, max = 0.20) double yield) {

        LocalDate issue = LocalDate.of(2020, 1, 15);
        LocalDate maturity = issue.plusYears(years);
        LocalDate settle = issue.plusDays(Math.min(settleOffsetDays, years * 360));
        ScheduleSpec spec = ScheduleSpec.builder(issue, maturity)
                .frequency(freq)
                .dayCount(DC.get(dcName))
                .businessDayConvention(BusinessDayConvention.MODIFIED_FOLLOWING)
                .couponRate(coupon)
                .build();
        PriceResult res = YieldPricer.price(spec, ScheduleGenerator.generate(spec), settle, yield);
        assertEquals(res.dirtyPer100(), res.cleanPer100() + res.accruedPer100(), 1e-10);
    }

    @Property(tries = 1000)
    void priceStrictlyDecreasingInYield(
            @ForAll("couponFrequencies") Frequency freq,
            @ForAll @IntRange(min = 1, max = 20) int years,
            @ForAll @DoubleRange(min = 0.0, max = 0.12) double coupon,
            @ForAll @DoubleRange(min = -0.04, max = 0.15) double y1,
            @ForAll @DoubleRange(min = 0.0001, max = 0.10) @Scale(4) double dy) {

        LocalDate issue = LocalDate.of(2021, 3, 15);
        ScheduleSpec spec = ScheduleSpec.builder(issue, issue.plusYears(years))
                .frequency(freq)
                .dayCount(DC.get("ACT/ACT ICMA"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .couponRate(coupon)
                .build();
        List<CashFlow> sched = ScheduleGenerator.generate(spec);
        PriceResult p1 = YieldPricer.price(spec, sched, issue, y1);
        PriceResult p2 = YieldPricer.price(spec, sched, issue, y1 + dy);
        assertTrue(p1.dirtyPer100() > p2.dirtyPer100());
    }

    @Property(tries = 1000)
    void priceToYtmRoundTrip(
            @ForAll("couponFrequencies") Frequency freq,
            @ForAll @IntRange(min = 1, max = 20) int years,
            @ForAll @IntRange(min = 0, max = 300) int settleOffsetDays,
            @ForAll @DoubleRange(min = 0.01, max = 0.10) double coupon,
            @ForAll @DoubleRange(min = -0.02, max = 0.20) double trueY) {

        LocalDate issue = LocalDate.of(2020, 1, 15);
        LocalDate settle = issue.plusDays(Math.min(settleOffsetDays, years * 360));
        ScheduleSpec spec = ScheduleSpec.builder(issue, issue.plusYears(years))
                .frequency(freq)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .couponRate(coupon)
                .build();
        List<CashFlow> sched = ScheduleGenerator.generate(spec);
        PriceResult orig = YieldPricer.price(spec, sched, settle, trueY);
        YtmResult solved = YtmSolver.solve(spec, sched, settle, orig.cleanPer100());
        assertEquals(SolverStatus.OK, solved.status());
        PriceResult repriced = YieldPricer.price(spec, sched, settle, solved.yieldDecimal());
        assertEquals(orig.cleanPer100(), repriced.cleanPer100(), 1e-9);
    }

    @Property(tries = 1000)
    void parBondAtCouponDateHasClean100AndAccrued0(
            @ForAll("couponFrequencies") Frequency freq,
            @ForAll @IntRange(min = 1, max = 20) int years,
            @ForAll @DoubleRange(min = 0.005, max = 0.15) @Scale(3) double rate) {

        LocalDate issue = LocalDate.of(2020, 1, 15);
        ScheduleSpec spec = ScheduleSpec.builder(issue, issue.plusYears(years))
                .frequency(freq)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .couponRate(rate)
                .build();
        PriceResult res = YieldPricer.price(spec, ScheduleGenerator.generate(spec), issue, rate);
        assertEquals(100.0, res.cleanPer100(), 1e-9);
        assertEquals(0.0, res.accruedPer100(), 1e-12);
    }

    @Property(tries = 1000)
    void zeroCouponClosedForm(
            @ForAll @IntRange(min = 1, max = 30) int years,
            @ForAll @DoubleRange(min = -0.02, max = 0.15) double yield) {

        LocalDate issue = LocalDate.of(2020, 1, 15);
        ScheduleSpec spec = ScheduleSpec.builder(issue, issue.plusYears(years))
                .frequency(Frequency.ZERO)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .build();
        PriceResult res = YieldPricer.price(spec, ScheduleGenerator.generate(spec), issue, yield, 1);
        double expected = 100.0 / StrictMath.pow(1.0 + yield, years);
        assertEquals(expected, res.cleanPer100(), 1e-10);
    }

    @Property(tries = 1000)
    void annuityClosedForm(
            @ForAll("couponFrequencies") Frequency freq,
            @ForAll @IntRange(min = 1, max = 25) int years,
            @ForAll @DoubleRange(min = 0.01, max = 0.12) double coupon,
            @ForAll @DoubleRange(min = 0.005, max = 0.15) @Scale(3) double yield) {

        LocalDate issue = LocalDate.of(2020, 1, 15);
        ScheduleSpec spec = ScheduleSpec.builder(issue, issue.plusYears(years))
                .frequency(freq)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .couponRate(coupon)
                .build();
        int f = freq.periodsPerYear();
        int n = years * f;
        double r = yield / f;
        double c = 100.0 * coupon / f;
        double expected = c * (1.0 - StrictMath.pow(1.0 + r, -n)) / r + 100.0 * StrictMath.pow(1.0 + r, -n);
        PriceResult res = YieldPricer.price(spec, ScheduleGenerator.generate(spec), issue, yield);
        assertEquals(expected, res.cleanPer100(), 1e-9);
    }

    @Property(tries = 1000)
    void analyticVsBumpDurationAndDv01(
            @ForAll("couponFrequencies") Frequency freq,
            @ForAll @IntRange(min = 1, max = 20) int years,
            @ForAll @DoubleRange(min = 0.01, max = 0.10) double coupon,
            @ForAll @DoubleRange(min = 0.0, max = 0.12) double yield) {

        LocalDate issue = LocalDate.of(2020, 1, 15);
        ScheduleSpec spec = ScheduleSpec.builder(issue, issue.plusYears(years))
                .frequency(freq)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .couponRate(coupon)
                .build();
        List<CashFlow> sched = ScheduleGenerator.generate(spec);
        PriceResult base = YieldPricer.price(spec, sched, issue, yield);
        RiskMetrics risk = RiskCalculator.computeAnalytic(spec, base);

        double h = 1e-5;
        double pUp = YieldPricer.price(spec, sched, issue, yield + h).dirtyPer100();
        double pDown = YieldPricer.price(spec, sched, issue, yield - h).dirtyPer100();
        double bumpModDur = (pDown - pUp) / (2.0 * base.dirtyPer100() * h);
        double bumpDv01 = bumpModDur * base.dirtyPer100() * 0.0001;

        assertEquals(risk.modifiedDurationYears(), bumpModDur, 1e-5);
        assertEquals(risk.dv01Per100(), bumpDv01, 1e-6);
    }

    @Property(tries = 1000)
    void analyticVsBumpConvexity(
            @ForAll("couponFrequencies") Frequency freq,
            @ForAll @IntRange(min = 1, max = 20) int years,
            @ForAll @DoubleRange(min = 0.01, max = 0.10) double coupon,
            @ForAll @DoubleRange(min = 0.0, max = 0.12) double yield) {

        LocalDate issue = LocalDate.of(2020, 1, 15);
        ScheduleSpec spec = ScheduleSpec.builder(issue, issue.plusYears(years))
                .frequency(freq)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .couponRate(coupon)
                .build();
        List<CashFlow> sched = ScheduleGenerator.generate(spec);
        PriceResult base = YieldPricer.price(spec, sched, issue, yield);
        RiskMetrics risk = RiskCalculator.computeAnalytic(spec, base);

        double h = 1e-4;
        double p0 = base.dirtyPer100();
        double pUp = YieldPricer.price(spec, sched, issue, yield + h).dirtyPer100();
        double pDown = YieldPricer.price(spec, sched, issue, yield - h).dirtyPer100();
        double bumpConv = (pUp + pDown - 2.0 * p0) / (p0 * h * h);

        assertEquals(risk.convexityYearsSquared(), bumpConv, 1e-3);
    }

    @Property(tries = 1000)
    void durationConvexityApproximationBeatsDurationAlone(
            @ForAll("couponFrequencies") Frequency freq,
            @ForAll @IntRange(min = 2, max = 20) int years,
            @ForAll @DoubleRange(min = 0.01, max = 0.10) double coupon,
            @ForAll @DoubleRange(min = 0.02, max = 0.12) double yield) {

        LocalDate issue = LocalDate.of(2020, 1, 15);
        ScheduleSpec spec = ScheduleSpec.builder(issue, issue.plusYears(years))
                .frequency(freq)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .couponRate(coupon)
                .build();
        List<ShockRow> rows = ShockSimulator.simulateYieldShocks(
                spec, ScheduleGenerator.generate(spec), issue, yield, 1, null);
        for (ShockRow row : rows) {
            assertTrue(Math.abs(row.durationConvexityError()) <= Math.abs(row.durationError()) + 1e-12);
        }
    }

    @Property(tries = 1000)
    void flatCurveMatchesAnnualYieldPricerForZeroCoupon(
            @ForAll @IntRange(min = 1, max = 25) int years,
            @ForAll @DoubleRange(min = 0.005, max = 0.12) @Scale(3) double rate) throws java.io.IOException {

        LocalDate issue = LocalDate.of(2025, 1, 15);
        LocalDate maturity = issue.plusYears(years);
        String csv = String.format(java.util.Locale.ROOT,
                "# curve_date=2025-01-15%n# compounding=ANNUAL%n# day_count=ACT/365F%ntenor_years,zero_rate_pct%n1.0,%.12f%n10.0,%.12f%n",
                rate * 100.0, rate * 100.0);
        com.bondforge.core.curve.YieldCurve curve = com.bondforge.core.curve.YieldCurve.parseText(csv, null, null);
        ScheduleSpec spec = ScheduleSpec.builder(issue, maturity)
                .frequency(Frequency.ZERO)
                .dayCount(DC.get("ACT/365F"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .build();
        List<CashFlow> sched = ScheduleGenerator.generate(spec);
        PriceResult byYield = YieldPricer.price(spec, sched, issue, rate, 1);
        PriceResult byCurve = com.bondforge.core.curve.CurvePricer.price(spec, sched, issue, curve, 0.0, 0.0);
        assertEquals(byYield.dirtyPer100(), byCurve.dirtyPer100(), 1e-9);
    }
}
