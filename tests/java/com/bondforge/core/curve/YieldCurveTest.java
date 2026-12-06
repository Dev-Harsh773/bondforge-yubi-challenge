package com.bondforge.core.curve;

import com.bondforge.core.convention.BusinessDayConvention;
import com.bondforge.core.convention.DayCountRegistry;
import com.bondforge.core.convention.Frequency;
import com.bondforge.core.pricing.PriceResult;
import com.bondforge.core.pricing.PricingException;
import com.bondforge.core.risk.RiskCalculator;
import com.bondforge.core.risk.RiskMetrics;
import com.bondforge.core.risk.ShockRow;
import com.bondforge.core.risk.ShockSimulator;
import com.bondforge.core.schedule.CashFlow;
import com.bondforge.core.schedule.ScheduleGenerator;
import com.bondforge.core.schedule.ScheduleSpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class YieldCurveTest {

    private static final DayCountRegistry DC = DayCountRegistry.defaultRegistry();

    @Test
    void flatCurveMatchesIndependentPvCalculation() throws IOException {
        YieldCurve flat = YieldCurve.loadCsv(Path.of("data/sample/curve_flat.csv"));
        assertEquals(64, flat.sha256().length());

        LocalDate issue = LocalDate.of(2025, 1, 15);
        LocalDate maturity = LocalDate.of(2030, 1, 15);
        ScheduleSpec spec = ScheduleSpec.builder(issue, maturity)
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .couponRate(0.05)
                .build();
        List<CashFlow> schedule = ScheduleGenerator.generate(spec);

        PriceResult res = CurvePricer.price(spec, schedule, issue, flat, 0.0, 0.0);

        double independentDirty = 0.0;
        for (CashFlow cf : schedule) {
            double t = flat.dayCount().yearFraction(flat.curveDate(), cf.paymentDate());
            independentDirty += cf.totalAmount() * Math.pow(1.04, -t);
        }
        assertEquals(independentDirty, res.dirtyPer100(), 1e-10);
        assertEquals(0.0, res.accruedPer100(), 1e-12);
    }

    @Test
    void interpolationExtrapolationShiftAndSpread() throws IOException {
        YieldCurve curve = YieldCurve.loadCsv(Path.of("data/sample/curve_sample.csv"));
        // Extrapolation flat below 0.25y (3.80%) and above 30y (5.50%)
        assertEquals(Math.pow(1.038, -0.1), curve.discountFactor(0.1), 1e-12);
        assertEquals(Math.pow(1.055, -40.0), curve.discountFactor(40.0), 1e-12);

        // Log-linear DF interpolation differs slightly from linear zero between knots
        YieldCurve logLin = YieldCurve.loadCsv(Path.of("data/sample/curve_sample.csv"), Interpolator.LOG_LINEAR_DF);
        double dfLin = curve.discountFactor(1.5);
        double dfLog = logLin.discountFactor(1.5);
        assertTrue(Math.abs(dfLin - dfLog) > 0.0 && Math.abs(dfLin - dfLog) < 1e-3);

        // Parallel shift +50 bp lowers DF
        assertTrue(curve.discountFactor(5.0, 50.0, 0.0) < curve.discountFactor(5.0));
        // Spread +25 bp lowers DF further
        assertTrue(curve.discountFactor(5.0, 50.0, 25.0) < curve.discountFactor(5.0, 50.0, 0.0));
    }

    @Test
    void continuousCompoundingAndDateColumnParsing() throws IOException {
        String csv = """
                # curve_date=2025-01-15
                # compounding=CONTINUOUS
                # day_count=ACT/365F
                date,zero_rate_pct
                2026-01-15,4.0
                2030-01-15,5.0
                """;
        YieldCurve curve = YieldCurve.parseText(csv, null, null);
        assertEquals(Compounding.CONTINUOUS, curve.compounding());
        assertEquals(Math.exp(-0.04 * 1.0), curve.discountFactor(1.0), 1e-12);
        assertEquals(Math.exp(-0.045 * 1.0), curve.discountFactor(1.0, 50.0, 0.0), 1e-12);
    }

    @Test
    void curveDateMismatchRejected() throws IOException {
        YieldCurve curve = YieldCurve.loadCsv(Path.of("data/sample/curve_sample.csv"));
        ScheduleSpec spec = ScheduleSpec.builder(LocalDate.of(2024, 1, 15), LocalDate.of(2029, 1, 15))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("ACT/365F"))
                .couponRate(0.05)
                .build();
        PricingException ex = assertThrows(PricingException.class, () ->
                CurvePricer.price(spec, ScheduleGenerator.generate(spec), LocalDate.of(2025, 1, 14), curve, 0, 0));
        assertEquals("CURVE_DATE_MISMATCH", ex.errorCode());
    }

    @Test
    void effectiveRiskAndCurveShocks() throws IOException {
        YieldCurve curve = YieldCurve.loadCsv(Path.of("data/sample/curve_sample.csv"));
        ScheduleSpec spec = ScheduleSpec.builder(LocalDate.of(2025, 1, 15), LocalDate.of(2030, 1, 15))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("ACT/365F"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .couponRate(0.05)
                .build();
        List<CashFlow> schedule = ScheduleGenerator.generate(spec);
        LocalDate settle = LocalDate.of(2025, 1, 15);

        RiskMetrics eff = RiskCalculator.computeEffective(spec, schedule, settle, curve, 0.0, 0.0);
        assertTrue(eff.effective());
        assertTrue(eff.modifiedDurationYears() > 4.0 && eff.modifiedDurationYears() < 5.0);
        assertTrue(eff.convexityYearsSquared() > 18.0);
        assertTrue(eff.dv01Per100() > 0.04);

        List<ShockRow> shocks = ShockSimulator.simulateCurveShocks(spec, schedule, settle, curve, 0.0, 0.0, null);
        assertEquals(4, shocks.size());
        for (ShockRow row : shocks) {
            assertTrue(Math.abs(row.durationConvexityError()) <= Math.abs(row.durationError()));
        }
    }

    @ParameterizedTest
    @CsvSource({
            "LINEAR_ZERO, ANNUAL, 0.0, 0.0",
            "LINEAR_ZERO, ANNUAL, 50.0, 25.0",
            "LINEAR_ZERO, CONTINUOUS, 0.0, 0.0",
            "LINEAR_ZERO, CONTINUOUS, -25.0, 10.0",
            "LOG_LINEAR_DF, ANNUAL, 0.0, 0.0",
            "LOG_LINEAR_DF, ANNUAL, 100.0, 0.0",
            "LOG_LINEAR_DF, CONTINUOUS, 0.0, 0.0",
            "LOG_LINEAR_DF, CONTINUOUS, 50.0, 50.0"
    })
    void curvePricingAcrossInterpolatorsCompoundingAndShifts(
            Interpolator interp, Compounding comp, double shiftBp, double spreadBp) throws IOException {
        String csv = """
                # curve_date=2025-01-15
                # compounding=%s
                # day_count=ACT/365F
                # interpolation=%s
                tenor_years,zero_rate_pct
                1.0,4.0
                5.0,4.5
                10.0,5.0
                """.formatted(comp.name(), interp.name());
        YieldCurve curve = YieldCurve.parseText(csv, null, null);
        ScheduleSpec spec = ScheduleSpec.builder(LocalDate.of(2025, 1, 15), LocalDate.of(2030, 1, 15))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("ACT/365F"))
                .couponRate(0.05)
                .build();
        PriceResult res = CurvePricer.price(spec, ScheduleGenerator.generate(spec),
                LocalDate.of(2025, 1, 15), curve, shiftBp, spreadBp);
        assertEquals(res.dirtyPer100(), res.cleanPer100() + res.accruedPer100(), 1e-10);
        assertTrue(res.dirtyPer100() > 0.0);
    }
}
