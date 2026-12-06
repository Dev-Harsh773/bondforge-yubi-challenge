package com.bondforge.core.curve;

import com.bondforge.core.pricing.CashFlowPv;
import com.bondforge.core.pricing.PriceResult;
import com.bondforge.core.pricing.PricingException;
import com.bondforge.core.pricing.YieldPricer;
import com.bondforge.core.schedule.CashFlow;
import com.bondforge.core.schedule.ScheduleSpec;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Stateless, thread-safe bond pricer discounting cash flows on a {@link YieldCurve} (A5.3).
 */
public final class CurvePricer {

    private CurvePricer() {
    }

    public static PriceResult price(
            ScheduleSpec spec,
            List<CashFlow> schedule,
            LocalDate settlementDate,
            YieldCurve curve,
            double shiftBp,
            double spreadBp) {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(schedule, "schedule");
        Objects.requireNonNull(settlementDate, "settlementDate");
        Objects.requireNonNull(curve, "curve");

        YieldPricer.validateSettlement(spec, settlementDate);
        if (settlementDate.isBefore(curve.curveDate())) {
            throw new PricingException("CURVE_DATE_MISMATCH", "curve_date",
                    "Curve date " + curve.curveDate() + " is after settlement date " + settlementDate,
                    "Provide a curve whose curve_date is on or before settlement date");
        }

        List<CashFlow> remaining = YieldPricer.remainingFlows(schedule, settlementDate);
        if (remaining.isEmpty()) {
            throw new PricingException("SETTLEMENT_NOT_BEFORE_MATURITY", "settlement_date",
                    "No remaining cash flows after settlement date " + settlementDate,
                    "Use a settlement date strictly before maturity");
        }

        double tSettle = curve.dayCount().yearFraction(curve.curveDate(), settlementDate);
        double dfSettle = curve.discountFactor(tSettle, shiftBp, spreadBp);
        double accruedCurrency = YieldPricer.computeAccruedCurrency(spec, remaining.get(0), settlementDate);
        double scaleTo100 = 100.0 / spec.faceValue();

        List<CashFlowPv> pvs = new ArrayList<>(remaining.size());
        double dirtyCurrency = 0.0;
        for (CashFlow cf : remaining) {
            double tCf = curve.dayCount().yearFraction(curve.curveDate(), cf.paymentDate());
            double df = curve.discountFactor(tCf, shiftBp, spreadBp) / dfSettle;
            double pvCurr = cf.totalAmount() * df;
            dirtyCurrency += pvCurr;
            double tFromSettle = tCf - tSettle;
            pvs.add(new CashFlowPv(
                    cf.periodIndex(),
                    cf.paymentDate(),
                    cf.totalAmount(),
                    tFromSettle,
                    df,
                    pvCurr,
                    pvCurr * scaleTo100
            ));
        }

        double accruedPer100 = accruedCurrency * scaleTo100;
        double dirtyPer100 = dirtyCurrency * scaleTo100;
        double cleanCurrency = dirtyCurrency - accruedCurrency;
        double cleanPer100 = dirtyPer100 - accruedPer100;

        int f = spec.frequency().isZero()
                ? YieldPricer.DEFAULT_ZERO_COMPOUNDING_FREQ
                : spec.frequency().periodsPerYear();

        return new PriceResult(
                settlementDate,
                dirtyPer100,
                cleanPer100,
                accruedPer100,
                dirtyCurrency,
                cleanCurrency,
                accruedCurrency,
                Double.NaN,
                f,
                Collections.unmodifiableList(pvs)
        );
    }
}
