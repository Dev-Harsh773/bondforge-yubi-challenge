package com.bondforge.core.solver;

import com.bondforge.core.convention.BusinessDayConvention;
import com.bondforge.core.convention.DayCountRegistry;
import com.bondforge.core.convention.Frequency;
import com.bondforge.core.pricing.PriceResult;
import com.bondforge.core.pricing.YieldPricer;
import com.bondforge.core.schedule.CashFlow;
import com.bondforge.core.schedule.ScheduleGenerator;
import com.bondforge.core.schedule.ScheduleSpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class YtmSolverTest {

    private static final DayCountRegistry DC = DayCountRegistry.defaultRegistry();

    @Test
    void discountParPremiumAndZeroCouponYtmRoundTrip() {
        ScheduleSpec spec = ScheduleSpec.builder(LocalDate.of(2020, 1, 15), LocalDate.of(2025, 1, 15))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .couponRate(0.05)
                .build();
        List<CashFlow> schedule = ScheduleGenerator.generate(spec);
        LocalDate settle = LocalDate.of(2021, 4, 10);

        for (double targetYield : new double[]{-0.015, 0.0, 0.03, 0.05, 0.09, 0.25}) {
            PriceResult p = YieldPricer.price(spec, schedule, settle, targetYield);
            YtmResult solved = YtmSolver.solve(spec, schedule, settle, p.cleanPer100());
            assertEquals(SolverStatus.OK, solved.status());
            assertEquals(targetYield, solved.yieldDecimal(), 1e-11);
        }

        // Zero-coupon
        ScheduleSpec zeroSpec = ScheduleSpec.builder(LocalDate.of(2020, 1, 15), LocalDate.of(2025, 1, 15))
                .frequency(Frequency.ZERO)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .build();
        List<CashFlow> zeroSched = ScheduleGenerator.generate(zeroSpec);
        YtmResult zeroYtm = YtmSolver.solve(zeroSpec, zeroSched, LocalDate.of(2020, 1, 15), 82.1927106759);
        assertEquals(SolverStatus.OK, zeroYtm.status());
        assertEquals(0.04, zeroYtm.yieldDecimal(), 1e-10);
    }

    @Test
    void invalidPriceAndForcedNoConvergenceReturnExplicitStatus() {
        ScheduleSpec spec = ScheduleSpec.builder(LocalDate.of(2020, 1, 15), LocalDate.of(2030, 1, 15))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .couponRate(0.05)
                .build();
        List<CashFlow> schedule = ScheduleGenerator.generate(spec);
        LocalDate settle = LocalDate.of(2020, 1, 15);

        assertEquals(SolverStatus.INVALID_PRICE, YtmSolver.solve(spec, schedule, settle, 0.0).status());
        assertEquals(SolverStatus.INVALID_PRICE, YtmSolver.solve(spec, schedule, settle, -10.0).status());
        assertEquals(SolverStatus.INVALID_PRICE, YtmSolver.solve(spec, schedule, settle, Double.NaN).status());

        // Forced non-convergence with 1 iteration far from coupon guess
        YtmResult noConv = YtmSolver.solve(spec, schedule, settle, 45.0, 1, 1);
        assertEquals(SolverStatus.NO_CONVERGENCE, noConv.status());
    }

    @Test
    void randomSampleSolverStatsAndRoundTrip() {
        Random rng = new Random(123L);
        int totalIter = 0;
        int maxIter = 0;
        double maxErr = 0.0;
        int n = 200;

        for (int i = 0; i < n; i++) {
            LocalDate issue = LocalDate.of(2020, 1, 15);
            int years = 2 + rng.nextInt(25);
            double coupon = 0.01 + rng.nextDouble() * 0.09;
            double trueY = -0.02 + rng.nextDouble() * 0.22;

            ScheduleSpec spec = ScheduleSpec.builder(issue, issue.plusYears(years))
                    .frequency(Frequency.SEMI_ANNUAL)
                    .dayCount(DC.get("ACT/ACT ICMA"))
                    .businessDayConvention(BusinessDayConvention.MODIFIED_FOLLOWING)
                    .couponRate(coupon)
                    .build();
            List<CashFlow> schedule = ScheduleGenerator.generate(spec);
            LocalDate settle = issue.plusDays(rng.nextInt(years * 180));

            PriceResult p = YieldPricer.price(spec, schedule, settle, trueY);
            YtmResult res = YtmSolver.solve(spec, schedule, settle, p.cleanPer100());
            assertEquals(SolverStatus.OK, res.status());
            totalIter += res.iterations();
            maxIter = Math.max(maxIter, res.iterations());

            PriceResult roundTrip = YieldPricer.price(spec, schedule, settle, res.yieldDecimal());
            double err = Math.abs(roundTrip.cleanPer100() - p.cleanPer100());
            maxErr = Math.max(maxErr, err);
            assertTrue(err <= 1e-11 * Math.max(1.0, p.dirtyPer100()), "err=" + err + " dirty=" + p.dirtyPer100());
        }
        System.out.printf(Locale.ROOT,
                "YtmSolver[%d cases]: avg_iter=%.2f max_iter=%d max_roundtrip_err=%.3e%n",
                n, (double) totalIter / n, maxIter, maxErr);
        assertTrue(maxIter <= 30);
    }

    @ParameterizedTest
    @CsvSource({
            "30/360 US, 0.025",
            "30/360 US, 0.075",
            "30E/360, 0.030",
            "30E/360, 0.080",
            "ACT/360, 0.040",
            "ACT/360, 0.065",
            "ACT/365F, 0.015",
            "ACT/365F, 0.090",
            "ACT/ACT ISDA, 0.035",
            "ACT/ACT ISDA, 0.070",
            "ACT/ACT ICMA, 0.020",
            "ACT/ACT ICMA, 0.085"
    })
    void roundTripAcrossAllDayCounts(String dcName, double yield) {
        LocalDate issue = LocalDate.of(2021, 1, 15);
        LocalDate settle = LocalDate.of(2022, 4, 20);
        ScheduleSpec spec = ScheduleSpec.builder(issue, LocalDate.of(2028, 1, 15))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get(dcName))
                .businessDayConvention(BusinessDayConvention.MODIFIED_FOLLOWING)
                .couponRate(0.05)
                .build();
        List<CashFlow> sched = ScheduleGenerator.generate(spec);
        PriceResult orig = YieldPricer.price(spec, sched, settle, yield);
        YtmResult solved = YtmSolver.solve(spec, sched, settle, orig.cleanPer100());
        assertEquals(SolverStatus.OK, solved.status());
        assertEquals(yield, solved.yieldDecimal(), 1e-10);
    }
}
