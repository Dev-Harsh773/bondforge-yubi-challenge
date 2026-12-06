package com.bondforge.core.convention;

import java.time.LocalDate;
import java.util.Objects;

/**
 * 30/360 US (NASD) day-count convention, corresponding to QuantLib {@code Thirty360(Thirty360::USA)}.
 */
public final class Thirty360UsDayCount implements DayCount {

    @Override
    public String name() {
        return "30/360 US";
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

        int d1 = start.getDayOfMonth();
        int m1 = start.getMonthValue();
        int y1 = start.getYear();

        int d2 = end.getDayOfMonth();
        int m2 = end.getMonthValue();
        int y2 = end.getYear();

        if (m1 == 2 && d1 == start.lengthOfMonth() && m2 == 2 && d2 == end.lengthOfMonth()) {
            d2 = 30;
        }
        if (m1 == 2 && d1 == start.lengthOfMonth()) {
            d1 = 30;
        }
        if (d2 == 31 && (d1 == 30 || d1 == 31)) {
            d2 = 30;
        }
        if (d1 == 31) {
            d1 = 30;
        }

        long days = 360L * (y2 - y1) + 30L * (m2 - m1) + (d2 - d1);
        return days / 360.0;
    }
}
