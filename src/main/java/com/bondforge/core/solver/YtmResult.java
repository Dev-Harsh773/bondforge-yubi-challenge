package com.bondforge.core.solver;

/**
 * Result of solving yield-to-maturity from a target clean price per 100.
 */
public record YtmResult(
        SolverStatus status,
        double yieldDecimal,
        int iterations,
        double residual
) {
    public boolean isOk() {
        return status == SolverStatus.OK;
    }
}
