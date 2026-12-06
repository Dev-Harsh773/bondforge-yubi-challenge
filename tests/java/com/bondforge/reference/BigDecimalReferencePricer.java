package com.bondforge.reference;

import com.bondforge.core.pricing.YieldPricer;
import com.bondforge.core.schedule.CashFlow;
import com.bondforge.core.schedule.ScheduleSpec;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;

/**
 * High-precision BigDecimal (DECIMAL128, 34 digits) reference pricer for test parity checks (D-006).
 */
public final class BigDecimalReferencePricer {

    private static final MathContext MC = new MathContext(34, RoundingMode.HALF_EVEN);
    private static final BigDecimal TWO = BigDecimal.valueOf(2);
    private static final BigDecimal LN2 = computeLn2();

    private BigDecimalReferencePricer() {
    }

    public static BigDecimal dirtyPer100(
            ScheduleSpec spec,
            List<CashFlow> schedule,
            LocalDate settlementDate,
            double yieldDecimal,
            int zeroFreq) {
        int f = spec.frequency().isZero() ? zeroFreq : spec.frequency().periodsPerYear();
        List<CashFlow> remaining = YieldPricer.remainingFlows(schedule, settlementDate);
        CashFlow first = remaining.get(0);

        BigDecimal y = BigDecimal.valueOf(yieldDecimal);
        BigDecimal freq = BigDecimal.valueOf(f);
        BigDecimal base = BigDecimal.ONE.add(y.divide(freq, MC), MC);

        BigDecimal scale = BigDecimal.valueOf(100.0).divide(BigDecimal.valueOf(spec.faceValue()), MC);
        BigDecimal dirty = BigDecimal.ZERO;
        BigDecimal runningTau = BigDecimal.ZERO;
        LocalDate prevDate = settlementDate;
        boolean isIcmaZero = spec.frequency().isZero() && "ACT/ACT ICMA".equals(spec.dayCount().name());
        for (int i = 0; i < remaining.size(); i++) {
            CashFlow cf = remaining.get(i);
            BigDecimal dtBd;
            if (i == 0 && !spec.frequency().isZero() && settlementDate.isAfter(cf.accrualStart())) {
                double fullPeriod = spec.dayCount().yearFraction(
                        cf.accrualStart(), cf.paymentDate(), cf.refStart(), cf.refEnd());
                double accruedPeriod = spec.dayCount().yearFraction(
                        cf.accrualStart(), settlementDate, cf.refStart(), cf.refEnd());
                dtBd = BigDecimal.valueOf(fullPeriod).subtract(BigDecimal.valueOf(accruedPeriod), MC);
            } else {
                LocalDate refS = isIcmaZero ? prevDate : cf.refStart();
                LocalDate refE = isIcmaZero ? prevDate.plusYears(1) : cf.refEnd();
                double dtYears = spec.dayCount().yearFraction(prevDate, cf.paymentDate(), refS, refE);
                dtBd = BigDecimal.valueOf(dtYears);
            }
            runningTau = runningTau.add(freq.multiply(dtBd, MC), MC);
            prevDate = cf.paymentDate();
            BigDecimal cf100 = BigDecimal.valueOf(cf.totalAmount()).multiply(scale, MC);
            BigDecimal denom = pow(base, runningTau);
            dirty = dirty.add(cf100.divide(denom, MC), MC);
        }
        return dirty;
    }

    private static BigDecimal pow(BigDecimal base, BigDecimal exponent) {
        if (exponent.compareTo(BigDecimal.ZERO) == 0) {
            return BigDecimal.ONE;
        }
        return exp(exponent.multiply(ln(base), MC));
    }

    private static BigDecimal ln(BigDecimal x) {
        int k = 0;
        BigDecimal half = new BigDecimal("0.5");
        BigDecimal oneHalf = new BigDecimal("1.5");
        while (x.compareTo(oneHalf) > 0) {
            x = x.divide(TWO, MC);
            k++;
        }
        while (x.compareTo(half) < 0) {
            x = x.multiply(TWO, MC);
            k--;
        }
        BigDecimal u = x.subtract(BigDecimal.ONE, MC).divide(x.add(BigDecimal.ONE, MC), MC);
        BigDecimal u2 = u.multiply(u, MC);
        BigDecimal term = u;
        BigDecimal sum = u;
        for (int n = 3; n <= 95; n += 2) {
            term = term.multiply(u2, MC);
            BigDecimal add = term.divide(BigDecimal.valueOf(n), MC);
            sum = sum.add(add, MC);
            if (add.abs().compareTo(new BigDecimal("1e-35")) < 0) {
                break;
            }
        }
        BigDecimal lnReduced = sum.multiply(TWO, MC);
        return lnReduced.add(LN2.multiply(BigDecimal.valueOf(k), MC), MC);
    }

    private static BigDecimal exp(BigDecimal x) {
        BigDecimal kBd = x.divide(LN2, MC).setScale(0, RoundingMode.HALF_EVEN);
        int k = kBd.intValueExact();
        BigDecimal r = x.subtract(LN2.multiply(kBd, MC), MC);
        BigDecimal sum = BigDecimal.ONE;
        BigDecimal term = BigDecimal.ONE;
        for (int n = 1; n <= 60; n++) {
            term = term.multiply(r, MC).divide(BigDecimal.valueOf(n), MC);
            sum = sum.add(term, MC);
            if (term.abs().compareTo(new BigDecimal("1e-35")) < 0) {
                break;
            }
        }
        if (k >= 0) {
            return sum.multiply(TWO.pow(k, MC), MC);
        }
        return sum.divide(TWO.pow(-k, MC), MC);
    }

    private static BigDecimal computeLn2() {
        BigDecimal u = new BigDecimal("2").subtract(BigDecimal.ONE, MC)
                .divide(new BigDecimal("2").add(BigDecimal.ONE, MC), MC);
        BigDecimal u2 = u.multiply(u, MC);
        BigDecimal term = u;
        BigDecimal sum = u;
        for (int n = 3; n <= 95; n += 2) {
            term = term.multiply(u2, MC);
            sum = sum.add(term.divide(BigDecimal.valueOf(n), MC), MC);
        }
        return sum.multiply(TWO, MC);
    }
}
