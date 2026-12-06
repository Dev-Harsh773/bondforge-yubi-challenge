package com.bondforge.core.pricing;

import com.bondforge.core.convention.BusinessDayConvention;
import com.bondforge.core.convention.DayCountRegistry;
import com.bondforge.core.convention.Frequency;
import com.bondforge.core.convention.WeekendsCalendar;
import com.bondforge.core.risk.RiskCalculator;
import com.bondforge.core.risk.RiskMetrics;
import com.bondforge.core.risk.ShockRow;
import com.bondforge.core.risk.ShockSimulator;
import com.bondforge.core.schedule.CashFlow;
import com.bondforge.core.schedule.ScheduleGenerator;
import com.bondforge.core.schedule.ScheduleSpec;
import com.bondforge.reference.BigDecimalReferencePricer;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PricingAndRiskTest {

    private static final DayCountRegistry DC = DayCountRegistry.defaultRegistry();

    @Test
    void parBondAnchorMatchesClosedFormAndRiskMetrics() {
        LocalDate issue = LocalDate.of(2020, 1, 15);
        LocalDate maturity = LocalDate.of(2025, 1, 15);
        ScheduleSpec spec = ScheduleSpec.builder(issue, maturity)
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .faceValue(1000.0)
                .couponRate(0.05)
                .build();
        List<CashFlow> schedule = ScheduleGenerator.generate(spec);

        PriceResult res = YieldPricer.price(spec, schedule, issue, 0.05);
        assertEquals(100.0, res.cleanPer100(), 1e-10);
        assertEquals(0.0, res.accruedPer100(), 1e-10);
        assertEquals(100.0, res.dirtyPer100(), 1e-10);
        assertEquals(1000.0, res.cleanCurrency(), 1e-8);

        RiskMetrics risk = RiskCalculator.computeAnalytic(spec, res);
        assertFalse(risk.effective());
        assertEquals(4.4854, risk.macaulayDurationYears(), 1e-4);
        assertEquals(4.3760, risk.modifiedDurationYears(), 1e-4);
        assertEquals(0.04376, risk.dv01Per100(), 1e-4);
        assertEquals(-0.2188, risk.priceYieldElasticity().value(), 1e-4);
    }

    @Test
    void zeroCouponBondAnchorMatchesClosedForm() {
        LocalDate issue = LocalDate.of(2020, 1, 15);
        LocalDate maturity = LocalDate.of(2025, 1, 15);
        ScheduleSpec spec = ScheduleSpec.builder(issue, maturity)
                .frequency(Frequency.ZERO)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .faceValue(100.0)
                .couponRate(0.0)
                .build();
        List<CashFlow> schedule = ScheduleGenerator.generate(spec);

        PriceResult res = YieldPricer.price(spec, schedule, issue, 0.04, 1);
        double expectedPrice = 100.0 / Math.pow(1.04, 5.0);
        assertEquals(expectedPrice, res.cleanPer100(), 1e-10);
        assertEquals(82.1927, res.cleanPer100(), 1e-4);
        assertEquals(0.0, res.accruedPer100(), 1e-12);

        RiskMetrics risk = RiskCalculator.computeAnalytic(spec, res);
        assertEquals(5.0, risk.macaulayDurationYears(), 1e-10);
        assertEquals(5.0 / 1.04, risk.modifiedDurationYears(), 1e-10);
        assertEquals(30.0 / (1.04 * 1.04), risk.convexityYearsSquared(), 1e-10);
    }

    @Test
    void independentAnnuityClosedFormMatchesYieldPricer() {
        LocalDate issue = LocalDate.of(2020, 1, 15);
        LocalDate maturity = LocalDate.of(2027, 1, 15);
        ScheduleSpec spec = ScheduleSpec.builder(issue, maturity)
                .frequency(Frequency.QUARTERLY)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .faceValue(100.0)
                .couponRate(0.06)
                .build();
        List<CashFlow> schedule = ScheduleGenerator.generate(spec);

        double y = 0.048;
        int f = 4;
        int n = 28;
        double r = y / f;
        double c = 100.0 * 0.06 / f;
        double closedForm = c * (1.0 - Math.pow(1.0 + r, -n)) / r + 100.0 * Math.pow(1.0 + r, -n);

        PriceResult res = YieldPricer.price(spec, schedule, issue, y);
        assertEquals(closedForm, res.cleanPer100(), 1e-10);
    }

    @Test
    void midPeriodCleanPlusAccruedEqualsDirty() {
        LocalDate issue = LocalDate.of(2022, 1, 15);
        LocalDate settle = LocalDate.of(2023, 4, 10);
        LocalDate maturity = LocalDate.of(2027, 1, 15);
        ScheduleSpec spec = ScheduleSpec.builder(issue, maturity)
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("ACT/ACT ICMA"))
                .businessDayConvention(BusinessDayConvention.MODIFIED_FOLLOWING)
                .faceValue(1000.0)
                .couponRate(0.055)
                .build();
        List<CashFlow> schedule = ScheduleGenerator.generate(spec);

        PriceResult res = YieldPricer.price(spec, schedule, settle, 0.042);
        assertEquals(res.dirtyPer100(), res.cleanPer100() + res.accruedPer100(), 1e-10);
        assertTrue(res.accruedPer100() > 0.0);
    }

    @Test
    void negativeZeroExtremeAndBoundaryYields() {
        ScheduleSpec spec = ScheduleSpec.builder(LocalDate.of(2022, 1, 15), LocalDate.of(2027, 1, 15))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .couponRate(0.04)
                .build();
        List<CashFlow> schedule = ScheduleGenerator.generate(spec);
        LocalDate settle = LocalDate.of(2022, 1, 15);

        // Zero yield: dirty == sum of all cash flows, elasticity undefined
        PriceResult zeroY = YieldPricer.price(spec, schedule, settle, 0.0);
        assertEquals(120.0, zeroY.dirtyPer100(), 1e-10);
        RiskMetrics zeroRisk = RiskCalculator.computeAnalytic(spec, zeroY);
        assertFalse(zeroRisk.priceYieldElasticity().defined());
        assertEquals("ELASTICITY_UNDEFINED_AT_ZERO_YIELD", zeroRisk.priceYieldElasticity().warningCode());

        // Negative yield: dirty > undiscounted sum
        PriceResult negY = YieldPricer.price(spec, schedule, settle, -0.02);
        assertTrue(negY.dirtyPer100() > 120.0);

        // Extreme high yield
        PriceResult highY = YieldPricer.price(spec, schedule, settle, 0.80);
        assertTrue(highY.dirtyPer100() < 20.0);

        // Domain boundary (1 + y/f close to 0)
        PriceResult boundaryY = YieldPricer.price(spec, schedule, settle, -1.99);
        assertTrue(Double.isFinite(boundaryY.dirtyPer100()) && boundaryY.dirtyPer100() > 1e6);

        // Below domain -> PricingException(YIELD_OUT_OF_DOMAIN)
        PricingException ex = assertThrows(PricingException.class,
                () -> YieldPricer.price(spec, schedule, settle, -2.0));
        assertEquals("YIELD_OUT_OF_DOMAIN", ex.errorCode());
    }

    @Test
    void settlementEdgeCasesAndValidationCodes() {
        ScheduleSpec spec = ScheduleSpec.builder(LocalDate.of(2022, 1, 15), LocalDate.of(2025, 1, 15))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("ACT/365F"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .couponRate(0.05)
                .build();
        List<CashFlow> schedule = ScheduleGenerator.generate(spec);

        // Settlement on coupon date -> accrued == 0
        PriceResult onCoupon = YieldPricer.price(spec, schedule, LocalDate.of(2023, 7, 15), 0.05);
        assertEquals(0.0, onCoupon.accruedPer100(), 1e-12);
        assertEquals(3, onCoupon.cashFlowPvs().size());

        // Settlement one day before maturity
        PriceResult dayBefore = YieldPricer.price(spec, schedule, LocalDate.of(2025, 1, 14), 0.05);
        assertEquals(1, dayBefore.cashFlowPvs().size());
        assertTrue(dayBefore.accruedPer100() > 2.4);

        // Before issue
        PricingException beforeIssue = assertThrows(PricingException.class,
                () -> YieldPricer.price(spec, schedule, LocalDate.of(2022, 1, 14), 0.05));
        assertEquals("SETTLEMENT_BEFORE_ISSUE", beforeIssue.errorCode());

        // On maturity
        PricingException onMat = assertThrows(PricingException.class,
                () -> YieldPricer.price(spec, schedule, LocalDate.of(2025, 1, 15), 0.05));
        assertEquals("SETTLEMENT_NOT_BEFORE_MATURITY", onMat.errorCode());
    }

    @Test
    void hundredYearMonthlyAndStubBonds() {
        // 100-year annual bond
        ScheduleSpec century = ScheduleSpec.builder(LocalDate.of(2020, 1, 15), LocalDate.of(2120, 1, 15))
                .frequency(Frequency.ANNUAL)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .couponRate(0.04)
                .build();
        PriceResult centuryRes = YieldPricer.price(century, ScheduleGenerator.generate(century),
                LocalDate.of(2020, 1, 15), 0.04);
        assertEquals(100.0, centuryRes.cleanPer100(), 1e-9);

        // Monthly 3-year bond
        ScheduleSpec monthly = ScheduleSpec.builder(LocalDate.of(2022, 1, 15), LocalDate.of(2025, 1, 15))
                .frequency(Frequency.MONTHLY)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .couponRate(0.06)
                .build();
        PriceResult monthlyRes = YieldPricer.price(monthly, ScheduleGenerator.generate(monthly),
                LocalDate.of(2022, 1, 15), 0.06);
        assertEquals(36, monthlyRes.cashFlowPvs().size());
        assertEquals(100.0, monthlyRes.cleanPer100(), 1e-10);

        // Short stub first period
        ScheduleSpec stub = ScheduleSpec.builder(LocalDate.of(2024, 3, 1), LocalDate.of(2026, 1, 15))
                .firstCouponDate(LocalDate.of(2024, 7, 15))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("ACT/ACT ICMA"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .couponRate(0.05)
                .build();
        PriceResult stubRes = YieldPricer.price(stub, ScheduleGenerator.generate(stub),
                LocalDate.of(2024, 3, 1), 0.05);
        assertEquals(4, stubRes.cashFlowPvs().size());
        assertEquals(0.0, stubRes.accruedPer100(), 1e-12);
    }

    @Test
    void analyticVsBumpRiskAndShockSimulator() {
        ScheduleSpec spec = ScheduleSpec.builder(LocalDate.of(2020, 1, 15), LocalDate.of(2030, 1, 15))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .couponRate(0.05)
                .build();
        List<CashFlow> schedule = ScheduleGenerator.generate(spec);
        LocalDate settle = LocalDate.of(2020, 4, 15);
        double y = 0.048;

        PriceResult base = YieldPricer.price(spec, schedule, settle, y);
        RiskMetrics analytic = RiskCalculator.computeAnalytic(spec, base);

        double h = 1e-5;
        double pUp = YieldPricer.price(spec, schedule, settle, y + h).dirtyPer100();
        double pDown = YieldPricer.price(spec, schedule, settle, y - h).dirtyPer100();
        double p0 = base.dirtyPer100();

        double bumpModDur = (pDown - pUp) / (2.0 * p0 * h);
        double bumpConv = (pUp + pDown - 2.0 * p0) / (p0 * h * h);
        double bumpDv01 = bumpModDur * p0 * 0.0001;

        assertEquals(analytic.modifiedDurationYears(), bumpModDur, 1e-6);
        assertEquals(analytic.convexityYearsSquared(), bumpConv, 1e-3);
        assertEquals(analytic.dv01Per100(), bumpDv01, 1e-7);

        double relDur = Math.abs(analytic.modifiedDurationYears() - bumpModDur) / Math.abs(analytic.modifiedDurationYears());
        double relConv = Math.abs(analytic.convexityYearsSquared() - bumpConv) / Math.abs(analytic.convexityYearsSquared());
        double relDv01 = Math.abs(analytic.dv01Per100() - bumpDv01) / Math.abs(analytic.dv01Per100());
        System.out.printf(java.util.Locale.ROOT,
                "AnalyticVsBumpRelErr: dv01=%.3e modDur=%.3e conv=%.3e%n", relDv01, relDur, relConv);

        List<ShockRow> shocks = ShockSimulator.simulateYieldShocks(spec, schedule, settle, y, 1, null);
        assertEquals(4, shocks.size());
        for (ShockRow row : shocks) {
            assertTrue(Math.abs(row.durationConvexityError()) <= Math.abs(row.durationError()),
                    "D+C error should be <= Dur-only error for shock " + row.shockBp());
        }
    }

    @Test
    void determinismBitIdenticalAndParallelParity() {
        ScheduleSpec spec = ScheduleSpec.builder(LocalDate.of(2021, 5, 31), LocalDate.of(2031, 5, 31))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("ACT/ACT ICMA"))
                .businessDayConvention(BusinessDayConvention.MODIFIED_FOLLOWING)
                .calendar(WeekendsCalendar.INSTANCE)
                .eom(true)
                .couponRate(0.0525)
                .build();
        List<CashFlow> schedule = ScheduleGenerator.generate(spec);
        LocalDate settle = LocalDate.of(2023, 8, 10);

        PriceResult ref = YieldPricer.price(spec, schedule, settle, 0.0475);
        long refCleanBits = Double.doubleToLongBits(ref.cleanPer100());
        long refDirtyBits = Double.doubleToLongBits(ref.dirtyPer100());

        List<Long> parallelBits = IntStream.range(0, 200).parallel()
                .mapToObj(i -> Double.doubleToLongBits(
                        YieldPricer.price(spec, schedule, settle, 0.0475).cleanPer100()))
                .toList();
        for (long bits : parallelBits) {
            assertEquals(refCleanBits, bits);
        }
        assertEquals(refDirtyBits, Double.doubleToLongBits(
                YieldPricer.price(spec, schedule, settle, 0.0475).dirtyPer100()));
    }

    @Test
    void bigDecimalParityOver250Cases() {
        Random rng = new Random(42L);
        String[] dcNames = {"30/360 US", "30E/360", "ACT/360", "ACT/365F", "ACT/ACT ISDA", "ACT/ACT ICMA"};
        Frequency[] freqs = {Frequency.ANNUAL, Frequency.SEMI_ANNUAL, Frequency.QUARTERLY, Frequency.MONTHLY, Frequency.ZERO};

        double maxAbsErr = 0.0;
        long fastNs = 0L;
        long bdNs = 0L;
        for (int i = 0; i < 250; i++) {
            LocalDate issue = LocalDate.of(2018 + rng.nextInt(5), 1 + rng.nextInt(12), 1 + rng.nextInt(28));
            int years = 1 + rng.nextInt(20);
            Frequency freq = freqs[rng.nextInt(freqs.length)];
            String dc = dcNames[rng.nextInt(dcNames.length)];
            double coupon = freq.isZero() ? 0.0 : (rng.nextInt(10) * 0.01);
            double y = -0.01 + rng.nextDouble() * 0.14;

            ScheduleSpec spec = ScheduleSpec.builder(issue, issue.plusYears(years))
                    .frequency(freq)
                    .dayCount(DC.get(dc))
                    .businessDayConvention(BusinessDayConvention.MODIFIED_FOLLOWING)
                    .faceValue(1000.0)
                    .couponRate(coupon)
                    .build();
            List<CashFlow> schedule = ScheduleGenerator.generate(spec);
            LocalDate settle = issue.plusDays(rng.nextInt(years * 180));

            long t0 = System.nanoTime();
            PriceResult fast = YieldPricer.price(spec, schedule, settle, y);
            long t1 = System.nanoTime();
            BigDecimal ref = BigDecimalReferencePricer.dirtyPer100(spec, schedule, settle, y, 1);
            long t2 = System.nanoTime();
            fastNs += (t1 - t0);
            bdNs += (t2 - t1);

            double err = Math.abs(fast.dirtyPer100() - ref.doubleValue());
            if (err > maxAbsErr) {
                maxAbsErr = err;
            }
            assertTrue(err < 1e-10, "Case " + i + " err=" + err);
        }
        System.out.printf(java.util.Locale.ROOT,
                "BigDecimalParity[250 cases]: max_abs_err=%.3e fast_ms=%.2f bd_ms=%.2f speedup=%.1fx%n",
                maxAbsErr, fastNs / 1e6, bdNs / 1e6, (double) bdNs / Math.max(1L, fastNs));
    }

    @ParameterizedTest
    @ValueSource(strings = {"30/360 US", "30E/360", "ACT/360", "ACT/365F", "ACT/ACT ISDA", "ACT/ACT ICMA"})
    void cleanPlusAccruedEqualsDirtyAcrossAllDayCounts(String dcName) {
        LocalDate issue = LocalDate.of(2022, 2, 15);
        LocalDate settle = LocalDate.of(2023, 5, 22);
        ScheduleSpec spec = ScheduleSpec.builder(issue, LocalDate.of(2027, 2, 15))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get(dcName))
                .businessDayConvention(BusinessDayConvention.MODIFIED_FOLLOWING)
                .couponRate(0.0525)
                .build();
        PriceResult res = YieldPricer.price(spec, ScheduleGenerator.generate(spec), settle, 0.0475);
        assertEquals(res.dirtyPer100(), res.cleanPer100() + res.accruedPer100(), 1e-10);
    }

    @ParameterizedTest
    @EnumSource(Frequency.class)
    void priceStrictlyDecreasesInYieldForAllFrequencies(Frequency freq) {
        LocalDate issue = LocalDate.of(2022, 1, 15);
        double coupon = freq.isZero() ? 0.0 : 0.05;
        ScheduleSpec spec = ScheduleSpec.builder(issue, LocalDate.of(2027, 1, 15))
                .frequency(freq)
                .dayCount(DC.get("ACT/365F"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .couponRate(coupon)
                .build();
        List<CashFlow> sched = ScheduleGenerator.generate(spec);
        double pLow = YieldPricer.price(spec, sched, issue, 0.02).dirtyPer100();
        double pMid = YieldPricer.price(spec, sched, issue, 0.05).dirtyPer100();
        double pHigh = YieldPricer.price(spec, sched, issue, 0.09).dirtyPer100();
        assertTrue(pLow > pMid && pMid > pHigh);
    }

    @ParameterizedTest
    @CsvSource({
            "5.0, -50.0",
            "5.0, 50.0",
            "5.0, 100.0",
            "2.5, -100.0",
            "8.0, 25.0"
    })
    void durationConvexityBeatsDurationAcrossShocks(double yieldPct, double shockBp) {
        ScheduleSpec spec = ScheduleSpec.builder(LocalDate.of(2020, 1, 15), LocalDate.of(2030, 1, 15))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .couponRate(0.05)
                .build();
        List<ShockRow> rows = ShockSimulator.simulateYieldShocks(
                spec, ScheduleGenerator.generate(spec), LocalDate.of(2020, 1, 15),
                yieldPct / 100.0, 1, new double[]{shockBp});
        ShockRow row = rows.get(0);
        assertTrue(Math.abs(row.durationConvexityError()) <= Math.abs(row.durationError()));
    }
}
