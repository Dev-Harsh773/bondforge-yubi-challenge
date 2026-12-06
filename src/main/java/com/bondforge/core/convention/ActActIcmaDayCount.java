package com.bondforge.core.convention;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * ACT/ACT ICMA (ISMA) day-count convention, corresponding to QuantLib {@code ActualActual(ActualActual::ISMA)}.
 */
public final class ActActIcmaDayCount implements DayCount {

    @Override
    public String name() {
        return "ACT/ACT ICMA";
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

        LocalDate rStart = (refStart != null) ? refStart : start;
        LocalDate rEnd = (refEnd != null) ? refEnd : end;
        if (!rEnd.isAfter(rStart)) {
            rStart = start;
            rEnd = end;
        }

        long refDays = ChronoUnit.DAYS.between(rStart, rEnd);
        long months = Math.round(12.0 * refDays / 365.0);
        if (months == 0) {
            rStart = start;
            rEnd = start.plusYears(1);
            refDays = ChronoUnit.DAYS.between(rStart, rEnd);
            months = 12;
        }

        double periodsPerYear = 12.0 / months;
        boolean preserveEom = isEndOfMonth(rStart) && isEndOfMonth(rEnd);

        double sum = 0.0;

        if (start.isBefore(rStart)) {
            LocalDate curEnd = rStart;
            int k = 1;
            while (true) {
                LocalDate curStart = shiftMonths(rStart, -k * months, preserveEom);
                long pDays = ChronoUnit.DAYS.between(curStart, curEnd);
                if (!curStart.isAfter(start)) {
                    LocalDate segEnd = end.isBefore(curEnd) ? end : curEnd;
                    sum += ChronoUnit.DAYS.between(start, segEnd) / (periodsPerYear * pDays);
                    break;
                }
                if (!end.isBefore(curEnd)) {
                    sum += 1.0 / periodsPerYear;
                } else if (end.isAfter(curStart)) {
                    sum += ChronoUnit.DAYS.between(curStart, end) / (periodsPerYear * pDays);
                }
                curEnd = curStart;
                k++;
            }
        }

        LocalDate midStart = start.isAfter(rStart) ? start : rStart;
        LocalDate midEnd = end.isBefore(rEnd) ? end : rEnd;
        if (midEnd.isAfter(midStart)) {
            sum += ChronoUnit.DAYS.between(midStart, midEnd) / (periodsPerYear * refDays);
        }

        if (end.isAfter(rEnd)) {
            LocalDate curStart = rEnd;
            int k = 1;
            while (true) {
                LocalDate curEnd = shiftMonths(rEnd, k * months, preserveEom);
                long pDays = ChronoUnit.DAYS.between(curStart, curEnd);
                if (!curEnd.isBefore(end)) {
                    LocalDate segStart = start.isAfter(curStart) ? start : curStart;
                    sum += ChronoUnit.DAYS.between(segStart, end) / (periodsPerYear * pDays);
                    break;
                }
                if (!start.isAfter(curStart)) {
                    sum += 1.0 / periodsPerYear;
                } else if (start.isBefore(curEnd)) {
                    sum += ChronoUnit.DAYS.between(start, curEnd) / (periodsPerYear * pDays);
                }
                curStart = curEnd;
                k++;
            }
        }

        return sum;
    }

    private static boolean isEndOfMonth(LocalDate d) {
        return d.getDayOfMonth() == d.lengthOfMonth();
    }

    private static LocalDate shiftMonths(LocalDate anchor, long months, boolean preserveEom) {
        LocalDate shifted = anchor.plusMonths(months);
        return preserveEom ? shifted.withDayOfMonth(shifted.lengthOfMonth()) : shifted;
    }
}
