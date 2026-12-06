package com.bondforge.core.schedule;

import com.bondforge.core.convention.BusinessDayConvention;
import com.bondforge.core.convention.CalendarRegistry;
import com.bondforge.core.convention.DayCountRegistry;
import com.bondforge.core.convention.Frequency;
import com.bondforge.core.convention.WeekendsCalendar;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScheduleGeneratorTest {

    private static final DayCountRegistry DC = DayCountRegistry.defaultRegistry();

    @Test
    void fiveYearSemiAnnualHasTenPeriods() {
        ScheduleSpec spec = ScheduleSpec.builder(LocalDate.of(2020, 1, 15), LocalDate.of(2025, 1, 15))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .calendar(WeekendsCalendar.INSTANCE)
                .faceValue(1000.0)
                .couponRate(0.05)
                .build();

        List<CashFlow> flows = ScheduleGenerator.generate(spec);
        assertEquals(10, flows.size());
        assertEquals(LocalDate.of(2020, 7, 15), flows.get(0).paymentDate());
        assertEquals(LocalDate.of(2025, 1, 15), flows.get(9).paymentDate());
        assertEquals(25.0, flows.get(0).couponAmount(), 1e-12);
        assertEquals(0.0, flows.get(0).principalAmount(), 1e-12);
        assertEquals(1025.0, flows.get(9).totalAmount(), 1e-12);
    }

    @Test
    void zeroCouponScheduleSingleRedemptionFlow() {
        ScheduleSpec spec = ScheduleSpec.builder(LocalDate.of(2024, 1, 15), LocalDate.of(2029, 1, 14)) // Sunday
                .frequency(Frequency.ZERO)
                .dayCount(DC.get("ACT/365F"))
                .businessDayConvention(BusinessDayConvention.FOLLOWING)
                .calendar(WeekendsCalendar.INSTANCE)
                .faceValue(1000.0)
                .couponRate(0.0)
                .build();

        List<CashFlow> flows = ScheduleGenerator.generate(spec);
        assertEquals(1, flows.size());
        assertEquals(LocalDate.of(2029, 1, 15), flows.get(0).paymentDate());
        assertEquals(0.0, flows.get(0).couponAmount(), 1e-12);
        assertEquals(1000.0, flows.get(0).principalAmount(), 1e-12);
        assertEquals(1000.0, flows.get(0).totalAmount(), 1e-12);
    }

    @Test
    void monthlyScheduleCountAndDates() {
        ScheduleSpec spec = ScheduleSpec.builder(LocalDate.of(2024, 1, 15), LocalDate.of(2025, 1, 15))
                .frequency(Frequency.MONTHLY)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .calendar(WeekendsCalendar.INSTANCE)
                .faceValue(100.0)
                .couponRate(0.06)
                .build();

        List<CashFlow> flows = ScheduleGenerator.generate(spec);
        assertEquals(12, flows.size());
        for (CashFlow cf : flows) {
            assertEquals(1.0 / 12.0, cf.accrualFraction(), 1e-12);
            assertEquals(0.5, cf.couponAmount(), 1e-12);
        }
    }

    @Test
    void eomRuleSnapsMonthEndsAcrossFeb28AndFeb29() {
        // Maturity 2025-02-28 (last day of Feb). With eom=true, semi-annual backward hits Aug 31, Feb 29, Aug 31...
        ScheduleSpec specEom = ScheduleSpec.builder(LocalDate.of(2023, 8, 31), LocalDate.of(2025, 2, 28))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("ACT/ACT ICMA"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .calendar(WeekendsCalendar.INSTANCE)
                .eom(true)
                .build();

        List<CashFlow> flowsEom = ScheduleGenerator.generate(specEom);
        assertEquals(3, flowsEom.size());
        assertEquals(LocalDate.of(2024, 2, 29), flowsEom.get(0).paymentDate());
        assertEquals(LocalDate.of(2024, 8, 31), flowsEom.get(1).paymentDate());
        assertEquals(LocalDate.of(2025, 2, 28), flowsEom.get(2).paymentDate());

        // Without EOM, stepping back from Feb 28 gives 28th of August
        ScheduleSpec specNoEom = ScheduleSpec.builder(LocalDate.of(2023, 8, 28), LocalDate.of(2025, 2, 28))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("ACT/ACT ICMA"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .calendar(WeekendsCalendar.INSTANCE)
                .eom(false)
                .build();

        List<CashFlow> flowsNoEom = ScheduleGenerator.generate(specNoEom);
        assertEquals(3, flowsNoEom.size());
        assertEquals(LocalDate.of(2024, 2, 28), flowsNoEom.get(0).paymentDate());
        assertEquals(LocalDate.of(2024, 8, 28), flowsNoEom.get(1).paymentDate());
    }

    @Test
    void shortAndLongFirstStubsWithIcma() {
        // Short first stub: issue 2024-03-01, first coupon 2024-07-15, maturity 2026-01-15
        ScheduleSpec shortSpec = ScheduleSpec.builder(LocalDate.of(2024, 3, 1), LocalDate.of(2026, 1, 15))
                .firstCouponDate(LocalDate.of(2024, 7, 15))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("ACT/ACT ICMA"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .calendar(WeekendsCalendar.INSTANCE)
                .build();

        List<CashFlow> shortFlows = ScheduleGenerator.generate(shortSpec);
        assertEquals(4, shortFlows.size());
        assertEquals(LocalDate.of(2024, 3, 1), shortFlows.get(0).accrualStart());
        assertEquals(LocalDate.of(2024, 7, 15), shortFlows.get(0).accrualEnd());
        assertTrue(shortFlows.get(0).accrualFraction() < 0.5);
        assertEquals(136.0 / (2.0 * 182.0), shortFlows.get(0).accrualFraction(), 1e-12);
        assertEquals(0.5, shortFlows.get(1).accrualFraction(), 1e-12);

        // Long first stub: issue 2023-11-01, first coupon 2024-07-15, maturity 2026-01-15
        ScheduleSpec longSpec = ScheduleSpec.builder(LocalDate.of(2023, 11, 1), LocalDate.of(2026, 1, 15))
                .firstCouponDate(LocalDate.of(2024, 7, 15))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("ACT/ACT ICMA"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .calendar(WeekendsCalendar.INSTANCE)
                .build();

        List<CashFlow> longFlows = ScheduleGenerator.generate(longSpec);
        assertEquals(4, longFlows.size());
        assertEquals(LocalDate.of(2023, 11, 1), longFlows.get(0).accrualStart());
        assertEquals(LocalDate.of(2024, 7, 15), longFlows.get(0).accrualEnd());
        assertTrue(longFlows.get(0).accrualFraction() > 0.5);
        assertEquals(75.0 / (2.0 * 184.0) + 0.5, longFlows.get(0).accrualFraction(), 1e-12);
    }

    @Test
    void adjustedVsUnadjustedAccrualFlagAndUsHolidays() {
        // 2025-01-01 is a US_SAMPLE holiday (Wednesday)
        ScheduleSpec adjSpec = ScheduleSpec.builder(LocalDate.of(2024, 7, 1), LocalDate.of(2025, 7, 1))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("ACT/365F"))
                .businessDayConvention(BusinessDayConvention.FOLLOWING)
                .calendar(CalendarRegistry.defaultRegistry().get("US_SAMPLE"))
                .adjustedAccrual(true)
                .build();

        List<CashFlow> adjFlows = ScheduleGenerator.generate(adjSpec);
        assertEquals(2, adjFlows.size());
        assertEquals(LocalDate.of(2025, 1, 2), adjFlows.get(0).paymentDate());
        assertEquals(LocalDate.of(2025, 1, 2), adjFlows.get(0).accrualEnd());
        assertEquals(LocalDate.of(2025, 1, 2), adjFlows.get(1).accrualStart());

        ScheduleSpec unadjSpec = ScheduleSpec.builder(LocalDate.of(2024, 7, 1), LocalDate.of(2025, 7, 1))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("ACT/365F"))
                .businessDayConvention(BusinessDayConvention.FOLLOWING)
                .calendar(CalendarRegistry.defaultRegistry().get("US_SAMPLE"))
                .adjustedAccrual(false)
                .build();

        List<CashFlow> unadjFlows = ScheduleGenerator.generate(unadjSpec);
        assertEquals(LocalDate.of(2025, 1, 2), unadjFlows.get(0).paymentDate());
        assertEquals(LocalDate.of(2025, 1, 1), unadjFlows.get(0).accrualEnd());
        assertEquals(LocalDate.of(2025, 1, 1), unadjFlows.get(1).accrualStart());
    }

    @Test
    void invalidScheduleSpecsRejected() {
        assertThrows(IllegalArgumentException.class, () ->
                ScheduleSpec.builder(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 1))
                        .dayCount(DC.get("ACT/365F")).build());
        assertThrows(IllegalArgumentException.class, () ->
                ScheduleSpec.builder(LocalDate.of(2025, 1, 1), LocalDate.of(2026, 1, 1))
                        .firstCouponDate(LocalDate.of(2024, 12, 1))
                        .dayCount(DC.get("ACT/365F")).build());
        assertThrows(IllegalArgumentException.class, () ->
                ScheduleSpec.builder(LocalDate.of(2025, 1, 1), LocalDate.of(2026, 1, 1))
                        .frequency(Frequency.ZERO)
                        .firstCouponDate(LocalDate.of(2025, 7, 1))
                        .dayCount(DC.get("ACT/365F")).build());
    }

    @Test
    void annualAndQuarterlySchedulesMatchPeriodCounts() {
        ScheduleSpec annual = ScheduleSpec.builder(LocalDate.of(2020, 6, 15), LocalDate.of(2030, 6, 15))
                .frequency(Frequency.ANNUAL)
                .dayCount(DC.get("ACT/ACT ICMA"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .build();
        assertEquals(10, ScheduleGenerator.generate(annual).size());

        ScheduleSpec quarterly = ScheduleSpec.builder(LocalDate.of(2022, 3, 15), LocalDate.of(2025, 3, 15))
                .frequency(Frequency.QUARTERLY)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .build();
        assertEquals(12, ScheduleGenerator.generate(quarterly).size());
    }

    @Test
    void feb29IssuanceWithAndWithoutEom() {
        ScheduleSpec eomSpec = ScheduleSpec.builder(LocalDate.of(2020, 2, 29), LocalDate.of(2025, 2, 28))
                .frequency(Frequency.ANNUAL)
                .dayCount(DC.get("ACT/ACT ICMA"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .eom(true)
                .build();
        List<CashFlow> eomFlows = ScheduleGenerator.generate(eomSpec);
        assertEquals(5, eomFlows.size());
        assertEquals(LocalDate.of(2024, 2, 29), eomFlows.get(3).paymentDate());

        ScheduleSpec noEomSpec = ScheduleSpec.builder(LocalDate.of(2020, 2, 29), LocalDate.of(2025, 2, 28))
                .frequency(Frequency.ANNUAL)
                .dayCount(DC.get("ACT/ACT ICMA"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .eom(false)
                .build();
        List<CashFlow> noEomFlows = ScheduleGenerator.generate(noEomSpec);
        assertEquals(5, noEomFlows.size());
        assertEquals(LocalDate.of(2024, 2, 28), noEomFlows.get(3).paymentDate());
    }

    @Test
    void eomFlagDoesNotAffectNonMonthEndMaturity() {
        ScheduleSpec spec = ScheduleSpec.builder(LocalDate.of(2023, 2, 15), LocalDate.of(2025, 2, 15))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .eom(true)
                .build();
        List<CashFlow> flows = ScheduleGenerator.generate(spec);
        assertEquals(4, flows.size());
        assertEquals(LocalDate.of(2023, 8, 15), flows.get(0).paymentDate());
        assertEquals(LocalDate.of(2024, 2, 15), flows.get(1).paymentDate());
    }

    @Test
    void implicitShortFirstStubWithoutFirstCouponDate() {
        ScheduleSpec spec = ScheduleSpec.builder(LocalDate.of(2024, 3, 1), LocalDate.of(2025, 7, 15))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("ACT/ACT ICMA"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .build();
        List<CashFlow> flows = ScheduleGenerator.generate(spec);
        assertEquals(3, flows.size());
        assertEquals(LocalDate.of(2024, 7, 15), flows.get(0).paymentDate());
        assertTrue(flows.get(0).accrualFraction() < 0.5);
    }

    @Test
    void modifiedFollowingAcrossMonthEndInSchedule() {
        ScheduleSpec spec = ScheduleSpec.builder(LocalDate.of(2024, 11, 30), LocalDate.of(2025, 5, 31))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DC.get("ACT/365F"))
                .businessDayConvention(BusinessDayConvention.MODIFIED_FOLLOWING)
                .calendar(WeekendsCalendar.INSTANCE)
                .eom(true)
                .build();
        List<CashFlow> flows = ScheduleGenerator.generate(spec);
        assertEquals(1, flows.size());
        // 2025-05-31 is Saturday -> MF adjusts to Friday 2025-05-30
        assertEquals(LocalDate.of(2025, 5, 30), flows.get(0).paymentDate());
    }
}
