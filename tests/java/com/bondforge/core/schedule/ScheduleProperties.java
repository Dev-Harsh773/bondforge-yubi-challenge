package com.bondforge.core.schedule;

import com.bondforge.core.convention.BusinessDayConvention;
import com.bondforge.core.convention.CalendarRegistry;
import com.bondforge.core.convention.DayCountRegistry;
import com.bondforge.core.convention.Frequency;
import com.bondforge.core.convention.HolidayCalendar;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScheduleProperties {

    private static final DayCountRegistry DC = DayCountRegistry.defaultRegistry();

    @Provide
    Arbitrary<LocalDate> issueDates() {
        return Arbitraries.integers().between(2000, 2035)
                .flatMap(year -> Arbitraries.integers().between(1, 12)
                        .flatMap(month -> Arbitraries.integers().between(1, 28)
                                .map(day -> LocalDate.of(year, month, day))));
    }

    @Provide
    Arbitrary<Frequency> couponFrequencies() {
        return Arbitraries.of(
                Frequency.ANNUAL,
                Frequency.SEMI_ANNUAL,
                Frequency.QUARTERLY,
                Frequency.MONTHLY
        );
    }

    @Provide
    Arbitrary<Frequency> allFrequencies() {
        return Arbitraries.of(Frequency.values());
    }

    @Provide
    Arbitrary<BusinessDayConvention> bdcs() {
        return Arbitraries.of(BusinessDayConvention.values());
    }

    @Provide
    Arbitrary<HolidayCalendar> calendars() {
        CalendarRegistry reg = CalendarRegistry.defaultRegistry();
        return Arbitraries.of(reg.get("WEEKENDS"), reg.get("US_SAMPLE"));
    }

    @Property(tries = 1000)
    void paymentDatesStrictlyIncreasing(
            @ForAll("issueDates") LocalDate issue,
            @ForAll @IntRange(min = 1, max = 30) int years,
            @ForAll("allFrequencies") Frequency freq,
            @ForAll("bdcs") BusinessDayConvention bdc,
            @ForAll("calendars") HolidayCalendar cal,
            @ForAll boolean eom) {

        LocalDate maturity = issue.plusYears(years);
        ScheduleSpec spec = ScheduleSpec.builder(issue, maturity)
                .frequency(freq)
                .dayCount(DC.get("ACT/ACT ISDA"))
                .businessDayConvention(bdc)
                .calendar(cal)
                .eom(eom)
                .build();

        List<CashFlow> flows = ScheduleGenerator.generate(spec);
        for (int i = 1; i < flows.size(); i++) {
            assertTrue(flows.get(i).paymentDate().isAfter(flows.get(i - 1).paymentDate()),
                    "Payment dates must strictly increase");
        }
    }

    @Property(tries = 1000)
    void lastPaymentEqualsAdjustedMaturity(
            @ForAll("issueDates") LocalDate issue,
            @ForAll @IntRange(min = 1, max = 30) int years,
            @ForAll("allFrequencies") Frequency freq,
            @ForAll("bdcs") BusinessDayConvention bdc,
            @ForAll("calendars") HolidayCalendar cal,
            @ForAll boolean eom) {

        LocalDate maturity = issue.plusYears(years);
        ScheduleSpec spec = ScheduleSpec.builder(issue, maturity)
                .frequency(freq)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(bdc)
                .calendar(cal)
                .eom(eom)
                .build();

        List<CashFlow> flows = ScheduleGenerator.generate(spec);
        LocalDate expectedMaturity = bdc.adjust(maturity, cal);
        assertEquals(expectedMaturity, flows.get(flows.size() - 1).paymentDate());
    }

    @Property(tries = 1000)
    void couponCountMatchesFormula(
            @ForAll("issueDates") LocalDate rawIssue,
            @ForAll @IntRange(min = 1, max = 30) int years,
            @ForAll("couponFrequencies") Frequency freq,
            @ForAll("bdcs") BusinessDayConvention bdc,
            @ForAll boolean eom) {

        LocalDate issue = eom ? rawIssue.withDayOfMonth(rawIssue.lengthOfMonth()) : rawIssue;
        LocalDate maturity = issue.plusYears(years);
        if (eom) {
            maturity = maturity.withDayOfMonth(maturity.lengthOfMonth());
        }
        ScheduleSpec spec = ScheduleSpec.builder(issue, maturity)
                .frequency(freq)
                .dayCount(DC.get("ACT/365F"))
                .businessDayConvention(bdc)
                .eom(eom)
                .build();

        List<CashFlow> flows = ScheduleGenerator.generate(spec);
        assertEquals(years * freq.periodsPerYear(), flows.size());
    }

    @Property(tries = 1000)
    void sumOfIcmaRegularAccrualFractionsEqualsPeriodsOverF(
            @ForAll("issueDates") LocalDate rawIssue,
            @ForAll @IntRange(min = 1, max = 25) int years,
            @ForAll("couponFrequencies") Frequency freq,
            @ForAll("bdcs") BusinessDayConvention bdc,
            @ForAll("calendars") HolidayCalendar cal,
            @ForAll boolean eom) {

        LocalDate issue = eom ? rawIssue.withDayOfMonth(rawIssue.lengthOfMonth()) : rawIssue;
        LocalDate maturity = issue.plusYears(years);
        if (eom) {
            maturity = maturity.withDayOfMonth(maturity.lengthOfMonth());
        }
        ScheduleSpec spec = ScheduleSpec.builder(issue, maturity)
                .frequency(freq)
                .dayCount(DC.get("ACT/ACT ICMA"))
                .businessDayConvention(bdc)
                .calendar(cal)
                .eom(eom)
                .build();

        List<CashFlow> flows = ScheduleGenerator.generate(spec);
        double sum = flows.stream().mapToDouble(CashFlow::accrualFraction).sum();
        double expected = (double) flows.size() / freq.periodsPerYear();
        assertEquals(expected, sum, 1e-12);
    }
}
