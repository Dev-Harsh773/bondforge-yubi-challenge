package com.bondforge.core.convention;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * ACT/360 day-count convention, corresponding to QuantLib {@code Actual360}.
 */
public final class Act360DayCount implements DayCount {

    @Override
    public String name() {
        return "ACT/360";
    }

    @Override
    public double yearFraction(LocalDate start, LocalDate end, LocalDate refStart, LocalDate refEnd) {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (start.equals(end)) {
            return 0.0;
        }
        return ChronoUnit.DAYS.between(start, end) / 360.0;
    }
}
