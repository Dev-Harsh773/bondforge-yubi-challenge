package com.bondforge.core.convention;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * ACT/ACT ISDA day-count convention, corresponding to QuantLib {@code ActualActual(ActualActual::ISDA)}.
 */
public final class ActActIsdaDayCount implements DayCount {

    @Override
    public String name() {
        return "ACT/ACT ISDA";
    }

    @Override
    public double yearFraction(LocalDate start, LocalDate end, LocalDate refStart, LocalDate refEnd) {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (start.equals(end)) {
            return 0.0;
        }
        if (end.isBefore(start)) {
            return -yearFraction(end, start, refStart, refEnd);
        }

        int y1 = start.getYear();
        int y2 = end.getYear();
        double dib1 = start.lengthOfYear();

        if (y1 == y2) {
            return ChronoUnit.DAYS.between(start, end) / dib1;
        }

        double dib2 = end.lengthOfYear();
        long daysInFirstYear = ChronoUnit.DAYS.between(start, LocalDate.of(y1 + 1, 1, 1));
        long daysInLastYear = ChronoUnit.DAYS.between(LocalDate.of(y2, 1, 1), end);
        long fullYears = (long) y2 - y1 - 1;

        return (daysInFirstYear / dib1) + fullYears + (daysInLastYear / dib2);
    }
}
