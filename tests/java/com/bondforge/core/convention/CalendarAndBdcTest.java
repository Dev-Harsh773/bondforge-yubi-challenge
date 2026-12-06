package com.bondforge.core.convention;

import com.bondforge.core.schedule.SettlementResolver;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CalendarAndBdcTest {

    @Test
    void weekendAdjustmentAllFourConventions() {
        HolidayCalendar weekends = WeekendsCalendar.INSTANCE;
        // 2025-05-10 is Saturday
        LocalDate sat = LocalDate.of(2025, 5, 10);
        assertEquals(sat, BusinessDayConvention.UNADJUSTED.adjust(sat, weekends));
        assertEquals(LocalDate.of(2025, 5, 12), BusinessDayConvention.FOLLOWING.adjust(sat, weekends));
        assertEquals(LocalDate.of(2025, 5, 12), BusinessDayConvention.MODIFIED_FOLLOWING.adjust(sat, weekends));
        assertEquals(LocalDate.of(2025, 5, 9), BusinessDayConvention.PRECEDING.adjust(sat, weekends));
    }

    @Test
    void modifiedFollowingCrossesMonthBoundaryRevertsToPreceding() {
        HolidayCalendar weekends = WeekendsCalendar.INSTANCE;
        // 2025-05-31 is Saturday; FOLLOWING would be 2025-06-02 (June), so MF picks Friday 2025-05-30
        LocalDate may31 = LocalDate.of(2025, 5, 31);
        assertEquals(LocalDate.of(2025, 6, 2), BusinessDayConvention.FOLLOWING.adjust(may31, weekends));
        assertEquals(LocalDate.of(2025, 5, 30), BusinessDayConvention.MODIFIED_FOLLOWING.adjust(may31, weekends));

        // 2024-11-30 is Saturday -> Friday 2024-11-29
        LocalDate nov30 = LocalDate.of(2024, 11, 30);
        assertEquals(LocalDate.of(2024, 11, 29), BusinessDayConvention.MODIFIED_FOLLOWING.adjust(nov30, weekends));
    }

    @Test
    void holidayPlusWeekendChainAdjustedCorrectly() {
        HolidayCalendar custom = new CsvHolidayCalendar("TEST", Set.of(
                LocalDate.of(2025, 5, 30), // Friday before Saturday May 31
                LocalDate.of(2025, 6, 2)   // Monday after Saturday May 31
        ));
        LocalDate satMay31 = LocalDate.of(2025, 5, 31);
        assertEquals(LocalDate.of(2025, 6, 3), BusinessDayConvention.FOLLOWING.adjust(satMay31, custom));
        // MF crosses into June, so falls back to PRECEDING which skips Fri May 30 -> Thu May 29
        assertEquals(LocalDate.of(2025, 5, 29), BusinessDayConvention.MODIFIED_FOLLOWING.adjust(satMay31, custom));
        assertEquals(LocalDate.of(2025, 5, 29), BusinessDayConvention.PRECEDING.adjust(satMay31, custom));
    }

    @Test
    void usSampleCalendarLoadedAndChecksHolidays() throws IOException {
        HolidayCalendar usSample = CsvHolidayCalendar.fromCsv("US_SAMPLE", Path.of("data/calendars/US_SAMPLE.csv"));
        assertTrue(usSample.isHoliday(LocalDate.of(2025, 1, 1)));
        assertTrue(usSample.isHoliday(LocalDate.of(2025, 7, 4)));
        assertFalse(usSample.isBusinessDay(LocalDate.of(2025, 1, 1)));
        assertTrue(usSample.isBusinessDay(LocalDate.of(2025, 1, 2)));

        CalendarRegistry reg = CalendarRegistry.defaultRegistry();
        assertTrue(reg.contains("WEEKENDS"));
        assertTrue(reg.contains("US_SAMPLE"));
    }

    @Test
    void invalidHolidayCsvRejectedCleanly() {
        assertThrows(IllegalArgumentException.class, () ->
                CsvHolidayCalendar.fromCsv("BAD", new StringReader("wrong_col\n2025-01-01\n")));
        assertThrows(IllegalArgumentException.class, () ->
                CsvHolidayCalendar.fromCsv("BAD_DATE", new StringReader("date\nnot-a-date\n")));
    }

    @Test
    void settlementResolverExplicitAndLagAcrossHoliday() {
        HolidayCalendar usSample = CalendarRegistry.defaultRegistry().get("US_SAMPLE");

        // Explicit overrides trade date
        LocalDate explicit = LocalDate.of(2025, 1, 10);
        assertEquals(explicit, SettlementResolver.resolve(explicit, LocalDate.of(2025, 1, 2), 2, usSample));

        // Trade Tue 2024-12-31, T+1 skips Wed 2025-01-01 (holiday) -> Thu 2025-01-02
        assertEquals(LocalDate.of(2025, 1, 2),
                SettlementResolver.resolveFromTradeDate(LocalDate.of(2024, 12, 31), 1, usSample));

        // Trade Fri 2025-01-17, T+1 skips weekend + Mon 2025-01-20 (MLK Day) -> Tue 2025-01-21
        assertEquals(LocalDate.of(2025, 1, 21),
                SettlementResolver.resolveFromTradeDate(LocalDate.of(2025, 1, 17), 1, usSample));

        // T+0 on a holiday advances to next business day
        assertEquals(LocalDate.of(2025, 1, 2),
                SettlementResolver.resolveFromTradeDate(LocalDate.of(2025, 1, 1), 0, usSample));

        assertThrows(IllegalArgumentException.class, () ->
                SettlementResolver.resolve(null, LocalDate.of(2025, 1, 2), -1, usSample));
    }

    @Test
    void frequencyAndBdcParsing() {
        assertEquals(Frequency.ANNUAL, Frequency.parse("annual"));
        assertEquals(Frequency.SEMI_ANNUAL, Frequency.parse("semi-annual"));
        assertEquals(Frequency.QUARTERLY, Frequency.parse("Q"));
        assertEquals(Frequency.MONTHLY, Frequency.parse("12"));
        assertEquals(Frequency.ZERO, Frequency.parse("zero_coupon"));
        assertThrows(IllegalArgumentException.class, () -> Frequency.parse("BIWEEKLY"));

        assertEquals(BusinessDayConvention.MODIFIED_FOLLOWING, BusinessDayConvention.parse("mod-following"));
        assertThrows(IllegalArgumentException.class, () -> BusinessDayConvention.parse("BOGUS"));
    }

    @Test
    void weekendsCalendarIdentifiesWeekdaysAndWeekends() {
        HolidayCalendar w = WeekendsCalendar.INSTANCE;
        assertTrue(w.isBusinessDay(LocalDate.of(2025, 5, 9)));  // Fri
        assertFalse(w.isBusinessDay(LocalDate.of(2025, 5, 10))); // Sat
        assertFalse(w.isBusinessDay(LocalDate.of(2025, 5, 11))); // Sun
        assertTrue(w.isBusinessDay(LocalDate.of(2025, 5, 12)));  // Mon
    }

    @Test
    void settlementResolverMultiDayLagAndMissingTradeDate() {
        HolidayCalendar usSample = CalendarRegistry.defaultRegistry().get("US_SAMPLE");
        // Fri 2025-01-17, T+2 skips Sat/Sun + Mon 2025-01-20 (MLK) -> Tue (1) -> Wed 2025-01-22 (2)
        assertEquals(LocalDate.of(2025, 1, 22),
                SettlementResolver.resolveFromTradeDate(LocalDate.of(2025, 1, 17), 2, usSample));
        assertThrows(IllegalArgumentException.class, () ->
                SettlementResolver.resolve(null, null, 2, usSample));
    }

    @Test
    void calendarRegistryUnknownThrowsAndCustomRegisters() {
        CalendarRegistry reg = new CalendarRegistry();
        assertThrows(IllegalArgumentException.class, () -> reg.get("NON_EXISTENT"));
        HolidayCalendar custom = new CsvHolidayCalendar("MY_CAL", Set.of(LocalDate.of(2025, 3, 17)));
        reg.register(custom, "MYCAL");
        assertTrue(reg.get("mycal").isHoliday(LocalDate.of(2025, 3, 17)));
    }
}
