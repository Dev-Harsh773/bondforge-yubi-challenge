package com.bondforge.core.convention;

import java.time.LocalDate;
import java.util.Objects;

/**
 * 30E/360 (Eurobond basis) day-count convention, corresponding to QuantLib {@code Thirty360(Thirty360::EurobondBasis)}.
 */
public final class Thirty360EuroDayCount implements DayCount {

    @Override
    public String name() {
        return "30E/360";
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

        int d1 = start.getDayOfMonth() == 31 ? 30 : start.getDayOfMonth();
        int m1 = start.getMonthValue();
        int y1 = start.getYear();

        int d2 = end.getDayOfMonth() == 31 ? 30 : end.getDayOfMonth();
        int m2 = end.getMonthValue();
        int y2 = end.getYear();

        long days = 360L * (y2 - y1) + 30L * (m2 - m1) + (d2 - d1);
        return days / 360.0;
    }
}
