package com.bondforge.core.convention;

import java.time.LocalDate;

/**
 * Day-count convention calculating year fractions between accrual dates.
 */
public interface DayCount {

    /**
     * Canonical name of this day-count convention (e.g. "30/360 US", "ACT/ACT ISDA").
     */
    String name();

    /**
     * Computes the year fraction between {@code start} and {@code end}, using
     * optional notional reference period bounds {@code refStart} and {@code refEnd}
     * (required for period-dependent conventions such as ACT/ACT ICMA).
     */
    double yearFraction(LocalDate start, LocalDate end, LocalDate refStart, LocalDate refEnd);

    /**
     * Convenience overload when no separate reference period is needed.
     */
    default double yearFraction(LocalDate start, LocalDate end) {
        return yearFraction(start, end, start, end);
    }
}
