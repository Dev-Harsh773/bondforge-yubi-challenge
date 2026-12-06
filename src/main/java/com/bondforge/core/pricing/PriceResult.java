package com.bondforge.core.pricing;

import java.time.LocalDate;
import java.util.List;

/**
 * Immutable pricing output for a bond in yield or curve mode.
 */
public record PriceResult(
        LocalDate settlementDate,
        double dirtyPer100,
        double cleanPer100,
        double accruedPer100,
        double dirtyCurrency,
        double cleanCurrency,
        double accruedCurrency,
        double yieldUsed,
        int compoundingFrequency,
        List<CashFlowPv> cashFlowPvs
) {
}
