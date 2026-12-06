package com.bondforge.core.convention;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Objects;

/**
 * Holiday calendar defining weekends, holidays, and business-day advancement.
 */
public interface HolidayCalendar {

    /**
     * Canonical calendar identifier (e.g. "WEEKENDS", "US_SAMPLE", "TARGET").
     */
    String name();

    /**
     * Returns true if {@code date} is a market holiday (excluding regular weekends).
     */
    boolean isHoliday(LocalDate date);

    /**
     * Returns true if {@code date} falls on Saturday or Sunday.
     */
    default boolean isWeekend(LocalDate date) {
        Objects.requireNonNull(date, "date");
        DayOfWeek dow = date.getDayOfWeek();
        return dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY;
    }

    /**
     * Returns true if {@code date} is neither a weekend nor a holiday.
     */
    default boolean isBusinessDay(LocalDate date) {
        Objects.requireNonNull(date, "date");
        return !isWeekend(date) && !isHoliday(date);
    }

    /**
     * Advances {@code start} by {@code businessDays} business days on this calendar.
     * For {@code businessDays == 0}, returns {@code start} if it is a business day,
     * otherwise the next business day.
     */
    default LocalDate advanceBusinessDays(LocalDate start, int businessDays) {
        Objects.requireNonNull(start, "start");
        if (businessDays < 0) {
            throw new IllegalArgumentException("businessDays must be >= 0, got: " + businessDays);
        }
        LocalDate d = start;
        if (businessDays == 0) {
            while (!isBusinessDay(d)) {
                d = d.plusDays(1);
            }
            return d;
        }
        for (int i = 0; i < businessDays; i++) {
            d = d.plusDays(1);
            while (!isBusinessDay(d)) {
                d = d.plusDays(1);
            }
        }
        return d;
    }
}
