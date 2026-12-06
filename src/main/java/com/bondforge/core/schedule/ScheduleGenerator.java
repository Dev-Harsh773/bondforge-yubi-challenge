package com.bondforge.core.schedule;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Generates deterministic cash-flow schedules backward from maturity.
 */
public final class ScheduleGenerator {

    private ScheduleGenerator() {
    }

    /**
     * Generates the ordered list of cash flows for the given {@link ScheduleSpec}.
     */
    public static List<CashFlow> generate(ScheduleSpec spec) {
        Objects.requireNonNull(spec, "spec");

        if (spec.frequency().isZero()) {
            return generateZeroCoupon(spec);
        }

        int stepMonths = spec.frequency().monthsPerPeriod();
        boolean applyEom = spec.eom() && isEndOfMonth(spec.maturityDate());
        LocalDate effectiveFirstCoupon = spec.firstCouponDate();
        if (effectiveFirstCoupon != null && applyEom) {
            effectiveFirstCoupon = effectiveFirstCoupon.withDayOfMonth(effectiveFirstCoupon.lengthOfMonth());
        }
        LocalDate stopBoundary = effectiveFirstCoupon != null ? effectiveFirstCoupon : spec.issueDate();

        List<LocalDate> backward = new ArrayList<>();
        backward.add(spec.maturityDate());

        int k = 1;
        while (true) {
            LocalDate candidate = stepBackward(spec.maturityDate(), (long) k * stepMonths, applyEom);
            if (!candidate.isAfter(stopBoundary)) {
                break;
            }
            backward.add(candidate);
            k++;
        }

        if (effectiveFirstCoupon != null && !effectiveFirstCoupon.equals(spec.maturityDate())) {
            backward.add(effectiveFirstCoupon);
        }
        backward.add(spec.issueDate());

        Collections.reverse(backward);
        List<LocalDate> unadjustedDates = backward;
        int n = unadjustedDates.size() - 1;

        LocalDate[] paymentDates = new LocalDate[n + 1];
        LocalDate[] accrualDates = new LocalDate[n + 1];
        paymentDates[0] = spec.issueDate();
        LocalDate adjIssue = spec.adjustedAccrual()
                ? spec.businessDayConvention().adjust(spec.issueDate(), spec.calendar())
                : spec.issueDate();

        for (int i = 1; i <= n; i++) {
            LocalDate unadj = unadjustedDates.get(i);
            LocalDate adj = spec.businessDayConvention().adjust(unadj, spec.calendar());
            paymentDates[i] = adj;
            accrualDates[i] = spec.adjustedAccrual() ? adj : unadj;
        }
        accrualDates[0] = adjIssue.isBefore(accrualDates[1]) ? adjIssue : spec.issueDate();

        List<CashFlow> flows = new ArrayList<>(n);
        for (int i = 1; i <= n; i++) {
            LocalDate accStart = accrualDates[i - 1];
            LocalDate accEnd = accrualDates[i];
            LocalDate payDate = paymentDates[i];

            LocalDate refStart;
            LocalDate refEnd;
            if (i == 1) {
                LocalDate notionalPrev = stepBackward(unadjustedDates.get(1), stepMonths, applyEom);
                if (notionalPrev.equals(spec.issueDate())) {
                    refStart = accStart;
                    refEnd = accEnd;
                } else {
                    refStart = spec.adjustedAccrual()
                            ? spec.businessDayConvention().adjust(notionalPrev, spec.calendar())
                            : notionalPrev;
                    refEnd = accEnd;
                }
            } else {
                refStart = accStart;
                refEnd = accEnd;
            }

            double dcf = spec.dayCount().yearFraction(accStart, accEnd, refStart, refEnd);
            double coupon = spec.faceValue() * spec.couponRate() * dcf;
            double principal = (i == n) ? spec.faceValue() : 0.0;
            double total = coupon + principal;

            flows.add(new CashFlow(i, accStart, accEnd, payDate, refStart, refEnd, dcf, coupon, principal, total));
        }

        return Collections.unmodifiableList(flows);
    }

    private static List<CashFlow> generateZeroCoupon(ScheduleSpec spec) {
        LocalDate payDate = spec.businessDayConvention().adjust(spec.maturityDate(), spec.calendar());
        LocalDate accStart = spec.issueDate();
        LocalDate accEnd = spec.adjustedAccrual() ? payDate : spec.maturityDate();
        if (accEnd.isBefore(accStart)) {
            accEnd = spec.maturityDate();
        }
        double dcf = spec.dayCount().yearFraction(accStart, accEnd, accStart, accEnd);
        return List.of(new CashFlow(
                1, accStart, accEnd, payDate, accStart, accEnd, dcf, 0.0, spec.faceValue(), spec.faceValue()));
    }

    private static boolean isEndOfMonth(LocalDate date) {
        return date.getDayOfMonth() == date.lengthOfMonth();
    }

    private static LocalDate stepBackward(LocalDate anchor, long months, boolean applyEom) {
        LocalDate shifted = anchor.minusMonths(months);
        return applyEom ? shifted.withDayOfMonth(shifted.lengthOfMonth()) : shifted;
    }
}
