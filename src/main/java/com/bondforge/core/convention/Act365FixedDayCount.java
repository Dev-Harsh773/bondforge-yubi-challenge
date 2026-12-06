package com.bondforge.core.convention;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * ACT/365 Fixed day-count convention, corresponding to QuantLib {@code Actual365Fixed}.
 */
public final class Act365FixedDayCount implements DayCount {

    @Override
    public String name() {
        return "ACT/365F";
    }

    @Override
    public double yearFraction(LocalDate start, LocalDate end, LocalDate refStart, LocalDate refEnd) {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (start.equals(end)) {
            return 0.0;
        }
        return ChronoUnit.DAYS.between(start, end) / 365.0;
    }
}
