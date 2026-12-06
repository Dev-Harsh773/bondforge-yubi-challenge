package com.bondforge.core.elasticity;

/**
 * Price-yield elasticity: {@code -ModifiedDuration * y}, where {@code y} is decimal yield (A5.5).
 * Returns an explicit undefined result tagged {@code ELASTICITY_UNDEFINED_AT_ZERO_YIELD} when {@code y == 0}.
 */
public final class PriceYieldElasticity {

    public static final String ZERO_YIELD_WARNING = "ELASTICITY_UNDEFINED_AT_ZERO_YIELD";

    public record Result(boolean defined, Double value, String warningCode) {
    }

    private PriceYieldElasticity() {
    }

    public static Result compute(double modifiedDurationYears, double yieldDecimal) {
        if (yieldDecimal == 0.0) {
            return new Result(false, null, ZERO_YIELD_WARNING);
        }
        return new Result(true, -modifiedDurationYears * yieldDecimal, null);
    }
}
