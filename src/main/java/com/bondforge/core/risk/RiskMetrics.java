package com.bondforge.core.risk;

import com.bondforge.core.elasticity.PriceYieldElasticity;

/**
 * Bond risk metrics (analytic in yield mode; effective via central-difference bump in curve mode).
 */
public record RiskMetrics(
        boolean effective,
        double macaulayDurationYears,
        double modifiedDurationYears,
        double convexityYearsSquared,
        double dv01Per100,
        double dv01Currency,
        PriceYieldElasticity.Result priceYieldElasticity
) {
}
