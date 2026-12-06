package com.bondforge.core.convention;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DayCountTest {

    private static final double EPS = 1e-12;
    private final DayCountRegistry registry = DayCountRegistry.defaultRegistry();

    @Test
    void actActIsdaKnownValueAnchor() {
        DayCount isda = registry.get("ACT/ACT ISDA");
        LocalDate start = LocalDate.of(2003, 11, 1);
        LocalDate end = LocalDate.of(2004, 5, 1);
        double expected = 61.0 / 365.0 + 121.0 / 366.0;
        assertEquals(expected, isda.yearFraction(start, end), EPS);
        assertEquals(0.49772438, isda.yearFraction(start, end), 1e-8);
    }

    @Test
    void thirty360UsKnownValueAnchor() {
        DayCount us30 = registry.get("30/360 US");
        LocalDate start = LocalDate.of(2020, 1, 31);
        LocalDate end = LocalDate.of(2020, 3, 31);
        assertEquals(60.0 / 360.0, us30.yearFraction(start, end), EPS);
    }

    @Test
    void thirty360UsVsEuroOn31stOfMonth() {
        DayCount us30 = registry.get("30/360 US");
        DayCount euro30 = registry.get("30E/360");

        LocalDate d1 = LocalDate.of(2020, 1, 15);
        LocalDate d2 = LocalDate.of(2020, 3, 31);
        assertEquals(76.0 / 360.0, us30.yearFraction(d1, d2), EPS);
        assertEquals(75.0 / 360.0, euro30.yearFraction(d1, d2), EPS);
    }

    @Test
    void thirty360UsVsEuroOnFebruaryMonthEnd() {
        DayCount us30 = registry.get("30/360 US");
        DayCount euro30 = registry.get("30E/360");

        // Feb 29 (leap) to Feb 28 (non-leap): US treats both Feb EOM as 30 -> 360/360
        LocalDate leapFeb = LocalDate.of(2020, 2, 29);
        LocalDate nextFeb = LocalDate.of(2021, 2, 28);
        assertEquals(1.0, us30.yearFraction(leapFeb, nextFeb), EPS);
        assertEquals(359.0 / 360.0, euro30.yearFraction(leapFeb, nextFeb), EPS);

        // Feb 29 to Mar 31: US adjusts d1=30 then d2=30 -> 30/360; Euro adjusts d2=30 -> 31/360
        LocalDate mar31 = LocalDate.of(2020, 3, 31);
        assertEquals(30.0 / 360.0, us30.yearFraction(leapFeb, mar31), EPS);
        assertEquals(31.0 / 360.0, euro30.yearFraction(leapFeb, mar31), EPS);

        // Jan 31 to Feb 29: US keeps d2=29 -> 29/360; Euro adjusts d1=30 -> 29/360
        LocalDate jan31 = LocalDate.of(2020, 1, 31);
        assertEquals(29.0 / 360.0, us30.yearFraction(jan31, leapFeb), EPS);
        assertEquals(29.0 / 360.0, euro30.yearFraction(jan31, leapFeb), EPS);
    }

    @Test
    void act360AndAct365FLeapYearHandling() {
        DayCount act360 = registry.get("ACT/360");
        DayCount act365f = registry.get("ACT/365F");

        LocalDate start = LocalDate.of(2024, 1, 1);
        LocalDate end = LocalDate.of(2025, 1, 1);
        assertEquals(366.0 / 360.0, act360.yearFraction(start, end), EPS);
        assertEquals(366.0 / 365.0, act365f.yearFraction(start, end), EPS);
    }

    @Test
    void actActIsdaMultiYearAndSameYear() {
        DayCount isda = registry.get("ACT/ACT ISDA");
        assertEquals(1.0, isda.yearFraction(LocalDate.of(2020, 1, 1), LocalDate.of(2021, 1, 1)), EPS);
        assertEquals(1.0, isda.yearFraction(LocalDate.of(2021, 1, 1), LocalDate.of(2022, 1, 1)), EPS);

        // Spans 2023 (non-leap), full 2024 (leap = 1.0), and 2025 (non-leap)
        double expected = 61.0 / 365.0 + 1.0 + 120.0 / 365.0;
        assertEquals(expected, isda.yearFraction(LocalDate.of(2023, 11, 1), LocalDate.of(2025, 5, 1)), EPS);
    }

    @Test
    void actActIcmaRegularShortAndLongStubs() {
        DayCount icma = registry.get("ACT/ACT ICMA");

        // Regular semi-annual period
        LocalDate s = LocalDate.of(2024, 1, 15);
        LocalDate e = LocalDate.of(2024, 7, 15);
        assertEquals(0.5, icma.yearFraction(s, e, s, e), EPS);

        // Accrued inside regular period
        LocalDate mid = LocalDate.of(2024, 4, 15);
        assertEquals(91.0 / (2.0 * 182.0), icma.yearFraction(s, mid, s, e), EPS);

        // Short first stub: issue 2024-03-01, firstCoupon 2024-07-15, ref [2024-01-15, 2024-07-15]
        LocalDate shortStart = LocalDate.of(2024, 3, 1);
        assertEquals(136.0 / (2.0 * 182.0), icma.yearFraction(shortStart, e, s, e), EPS);

        // Long first stub: issue 2023-11-01, firstCoupon 2024-07-15, notional ref [2024-01-15, 2024-07-15]
        LocalDate longStart = LocalDate.of(2023, 11, 1);
        double expectedLong = 75.0 / (2.0 * 184.0) + 0.5;
        assertEquals(expectedLong, icma.yearFraction(longStart, e, s, e), EPS);
    }

    @Test
    void zeroLengthAndReversedDates() {
        for (String name : registry.supportedNames()) {
            DayCount dc = registry.get(name);
            LocalDate d = LocalDate.of(2024, 6, 15);
            assertEquals(0.0, dc.yearFraction(d, d), EPS, name);
            double fwd = dc.yearFraction(d, d.plusMonths(6));
            double rev = dc.yearFraction(d.plusMonths(6), d);
            assertEquals(-fwd, rev, EPS, name);
        }
    }

    @Test
    void registryResolvesAliasesAndSupportsCustomExtension() {
        assertEquals("30/360 US", registry.get("30/360").name());
        assertEquals("ACT/365F", registry.get("actual/365f").name());
        assertEquals("ACT/ACT ICMA", registry.get("isma").name());
        assertEquals(6, registry.supportedNames().size());
        assertThrows(IllegalArgumentException.class, () -> registry.get("UNKNOWN_DC"));

        DayCountRegistry local = new DayCountRegistry();
        local.register(new DayCount() {
            @Override
            public String name() {
                return "ACT/365L";
            }

            @Override
            public double yearFraction(LocalDate s, LocalDate e, LocalDate rs, LocalDate re) {
                return 0.5;
            }
        });
        assertTrue(local.contains("ACT/365L"));
    }

    @Test
    void thirty360Us31stOfMonthMatrix() {
        DayCount us30 = registry.get("30/360 US");
        // m1=1 (Jan) -> Feb EOM rule does not fire, so d2 stays 28 -> 28/360
        assertEquals(28.0 / 360.0, us30.yearFraction(LocalDate.of(2023, 1, 31), LocalDate.of(2023, 2, 28)), EPS);
        assertEquals(30.0 / 360.0, us30.yearFraction(LocalDate.of(2023, 3, 31), LocalDate.of(2023, 4, 30)), EPS);
        assertEquals(30.0 / 360.0, us30.yearFraction(LocalDate.of(2023, 3, 30), LocalDate.of(2023, 4, 30)), EPS);
        assertEquals(15.0 / 360.0, us30.yearFraction(LocalDate.of(2023, 1, 31), LocalDate.of(2023, 2, 15)), EPS);
        assertEquals(30.0 / 360.0, us30.yearFraction(LocalDate.of(2023, 7, 31), LocalDate.of(2023, 8, 31)), EPS);
    }

    @Test
    void thirty360Euro31stOfMonthMatrix() {
        DayCount euro30 = registry.get("30E/360");
        assertEquals(28.0 / 360.0, euro30.yearFraction(LocalDate.of(2023, 1, 31), LocalDate.of(2023, 2, 28)), EPS);
        assertEquals(30.0 / 360.0, euro30.yearFraction(LocalDate.of(2023, 3, 31), LocalDate.of(2023, 4, 30)), EPS);
        assertEquals(15.0 / 360.0, euro30.yearFraction(LocalDate.of(2023, 3, 15), LocalDate.of(2023, 3, 31)), EPS);
        assertEquals(360.0 / 360.0, euro30.yearFraction(LocalDate.of(2023, 2, 28), LocalDate.of(2024, 2, 28)), EPS);
    }

    @Test
    void actActIsdaLeapVsNonLeapSameYear() {
        DayCount isda = registry.get("ACT/ACT ISDA");
        assertEquals(182.0 / 366.0, isda.yearFraction(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 7, 1)), EPS);
        assertEquals(181.0 / 365.0, isda.yearFraction(LocalDate.of(2023, 1, 1), LocalDate.of(2023, 7, 1)), EPS);
    }

    @Test
    void actActIcmaQuarterlyMonthlyAnnualRegular() {
        DayCount icma = registry.get("ACT/ACT ICMA");
        assertEquals(1.0, icma.yearFraction(LocalDate.of(2024, 1, 15), LocalDate.of(2025, 1, 15),
                LocalDate.of(2024, 1, 15), LocalDate.of(2025, 1, 15)), EPS);
        assertEquals(0.25, icma.yearFraction(LocalDate.of(2024, 1, 15), LocalDate.of(2024, 4, 15),
                LocalDate.of(2024, 1, 15), LocalDate.of(2024, 4, 15)), EPS);
        assertEquals(1.0 / 12.0, icma.yearFraction(LocalDate.of(2024, 2, 1), LocalDate.of(2024, 3, 1),
                LocalDate.of(2024, 2, 1), LocalDate.of(2024, 3, 1)), EPS);
    }

    @Test
    void act360AndAct365FExactFractions() {
        DayCount act360 = registry.get("ACT/360");
        DayCount act365f = registry.get("ACT/365F");
        assertEquals(180.0 / 360.0, act360.yearFraction(LocalDate.of(2023, 1, 1), LocalDate.of(2023, 6, 30)), EPS);
        assertEquals(365.0 / 365.0, act365f.yearFraction(LocalDate.of(2023, 1, 1), LocalDate.of(2024, 1, 1)), EPS);
    }
}
