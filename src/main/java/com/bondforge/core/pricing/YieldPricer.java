package com.bondforge.core.pricing;

import com.bondforge.core.schedule.CashFlow;
import com.bondforge.core.schedule.ScheduleSpec;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Stateless, thread-safe street-convention bond pricer from yield (A5.2).
 * Uses {@link StrictMath} for platform-independent bit-reproducible results.
 */
public final class YieldPricer {

    public static final int DEFAULT_ZERO_COMPOUNDING_FREQ = 1;

    private YieldPricer() {
    }

    public static PriceResult price(
            ScheduleSpec spec,
            List<CashFlow> schedule,
            LocalDate settlementDate,
            double yieldDecimal) {
        return price(spec, schedule, settlementDate, yieldDecimal, DEFAULT_ZERO_COMPOUNDING_FREQ, true);
    }

    public static PriceResult price(
            ScheduleSpec spec,
            List<CashFlow> schedule,
            LocalDate settlementDate,
            double yieldDecimal,
            int zeroCompoundingFreq) {
        return price(spec, schedule, settlementDate, yieldDecimal, zeroCompoundingFreq, true, false);
    }

    /**
     * Prices a bond from yield. {@code useStrictMath=false} is provided only for benchmarking
     * StrictMath vs Math intrinsics (decision D-005).
     */
    public static PriceResult price(
            ScheduleSpec spec,
            List<CashFlow> schedule,
            LocalDate settlementDate,
            double yieldDecimal,
            int zeroCompoundingFreq,
            boolean useStrictMath) {
        return price(spec, schedule, settlementDate, yieldDecimal, zeroCompoundingFreq, useStrictMath, false);
    }

    /**
     * Prices a bond using either A5.2 street convention ({@code quantLibCompounding=false}, default)
     * or QuantLib sequential day-count compounding ({@code quantLibCompounding=true}) for golden parity.
     */
    public static PriceResult price(
            ScheduleSpec spec,
            List<CashFlow> schedule,
            LocalDate settlementDate,
            double yieldDecimal,
            int zeroCompoundingFreq,
            boolean useStrictMath,
            boolean quantLibCompounding) {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(schedule, "schedule");
        Objects.requireNonNull(settlementDate, "settlementDate");

        validateSettlement(spec, settlementDate);
        if (zeroCompoundingFreq < 1) {
            throw new PricingException("UNSUPPORTED_FREQUENCY", "zero_compounding_freq",
                    "Compounding frequency must be >= 1, got: " + zeroCompoundingFreq,
                    "Use 1 (annual) or 2 (semi-annual)");
        }

        int f = spec.frequency().isZero() ? zeroCompoundingFreq : spec.frequency().periodsPerYear();
        double base = 1.0 + yieldDecimal / f;
        if (!Double.isFinite(yieldDecimal) || !Double.isFinite(base) || base <= 0.0) {
            throw new PricingException("YIELD_OUT_OF_DOMAIN", "market_yield_pct",
                    "Yield " + (yieldDecimal * 100.0) + "% violates domain 1 + y/f > 0 (f=" + f + ")",
                    "Provide a yield greater than -" + (f * 100.0) + "%");
        }

        List<CashFlow> remaining = remainingFlows(schedule, settlementDate);
        if (remaining.isEmpty()) {
            throw new PricingException("SETTLEMENT_NOT_BEFORE_MATURITY", "settlement_date",
                    "No remaining cash flows after settlement date " + settlementDate,
                    "Use a settlement date strictly before maturity");
        }

        CashFlow first = remaining.get(0);
        double accruedCurrency = computeAccruedCurrency(spec, first, settlementDate);
        double w = computeInitialPeriodFraction(spec, first, settlementDate, f);
        double scaleTo100 = 100.0 / spec.faceValue();

        List<CashFlowPv> pvs = new ArrayList<>(remaining.size());
        double dirtyCurrency = 0.0;
        double runningTau = 0.0;
        LocalDate prevDate = settlementDate;
        for (int i = 0; i < remaining.size(); i++) {
            CashFlow cf = remaining.get(i);
            double tau;
            if (quantLibCompounding) {
                LocalDate refS = (spec.frequency().isZero() && isIcma(spec)) ? prevDate : cf.refStart();
                LocalDate refE = (spec.frequency().isZero() && isIcma(spec)) ? prevDate.plusYears(1) : cf.refEnd();
                double dtYears = spec.dayCount().yearFraction(prevDate, cf.paymentDate(), refS, refE);
                runningTau += f * dtYears;
                tau = runningTau;
                prevDate = cf.paymentDate();
            } else {
                tau = w + i;
            }
            double df = 1.0 / pow(base, tau, useStrictMath);
            double pvCurr = cf.totalAmount() * df;
            dirtyCurrency += pvCurr;
            pvs.add(new CashFlowPv(
                    cf.periodIndex(),
                    cf.paymentDate(),
                    cf.totalAmount(),
                    tau,
                    df,
                    pvCurr,
                    pvCurr * scaleTo100
            ));
        }

        double accruedPer100 = accruedCurrency * scaleTo100;
        double dirtyPer100 = dirtyCurrency * scaleTo100;
        double cleanCurrency = dirtyCurrency - accruedCurrency;
        double cleanPer100 = dirtyPer100 - accruedPer100;

        return new PriceResult(
                settlementDate,
                dirtyPer100,
                cleanPer100,
                accruedPer100,
                dirtyCurrency,
                cleanCurrency,
                accruedCurrency,
                yieldDecimal,
                f,
                Collections.unmodifiableList(pvs)
        );
    }

    public static void validateSettlement(ScheduleSpec spec, LocalDate settlementDate) {
        if (settlementDate.isBefore(spec.issueDate())) {
            throw new PricingException("SETTLEMENT_BEFORE_ISSUE", "settlement_date",
                    "Settlement date " + settlementDate + " is before issue date " + spec.issueDate(),
                    "Use a settlement date on or after issue date");
        }
        if (!settlementDate.isBefore(spec.maturityDate())) {
            throw new PricingException("SETTLEMENT_NOT_BEFORE_MATURITY", "settlement_date",
                    "Settlement date " + settlementDate + " must be before maturity date " + spec.maturityDate(),
                    "Use a settlement date strictly before maturity");
        }
    }

    public static List<CashFlow> remainingFlows(List<CashFlow> schedule, LocalDate settlementDate) {
        List<CashFlow> remaining = new ArrayList<>(schedule.size());
        for (CashFlow cf : schedule) {
            if (cf.paymentDate().isAfter(settlementDate)) {
                remaining.add(cf);
            }
        }
        return remaining;
    }

    public static double computeAccruedCurrency(ScheduleSpec spec, CashFlow firstRemaining, LocalDate settlementDate) {
        if (spec.frequency().isZero() || spec.couponRate() == 0.0) {
            return 0.0;
        }
        LocalDate prevCoupon = firstRemaining.accrualStart();
        if (!settlementDate.isAfter(prevCoupon)) {
            return 0.0;
        }
        double dcfAccrued = spec.dayCount().yearFraction(
                prevCoupon, settlementDate, firstRemaining.refStart(), firstRemaining.refEnd());
        return spec.faceValue() * spec.couponRate() * dcfAccrued;
    }

    private static double computeInitialPeriodFraction(
            ScheduleSpec spec,
            CashFlow firstRemaining,
            LocalDate settlementDate,
            int compoundingFreq) {
        if (spec.frequency().isZero()) {
            double yearsToMat = spec.dayCount().yearFraction(
                    settlementDate, firstRemaining.accrualEnd(), firstRemaining.refStart(), firstRemaining.refEnd());
            return compoundingFreq * yearsToMat;
        }
        LocalDate prevCoupon = firstRemaining.accrualStart();
        LocalDate nextCoupon = firstRemaining.accrualEnd();
        double periodDcf = spec.dayCount().yearFraction(
                prevCoupon, nextCoupon, firstRemaining.refStart(), firstRemaining.refEnd());
        if (periodDcf <= 0.0) {
            return 0.0;
        }
        if (!settlementDate.isAfter(prevCoupon)) {
            return 1.0;
        }
        double remDcf = spec.dayCount().yearFraction(
                settlementDate, nextCoupon, firstRemaining.refStart(), firstRemaining.refEnd());
        return remDcf / periodDcf;
    }

    private static boolean isIcma(ScheduleSpec spec) {
        return "ACT/ACT ICMA".equals(spec.dayCount().name());
    }

    private static double pow(double a, double b, boolean useStrictMath) {
        return useStrictMath ? StrictMath.pow(a, b) : Math.pow(a, b);
    }
}
