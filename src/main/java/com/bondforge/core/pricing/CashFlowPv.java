package com.bondforge.core.pricing;

import java.time.LocalDate;

/**
 * Present value breakdown for a single future cash flow.
 */
public record CashFlowPv(
        int periodIndex,
        LocalDate paymentDate,
        double cashFlowAmount,
        double tauPeriods,
        double discountFactor,
        double pvCurrency,
        double pvPer100
) {
}
