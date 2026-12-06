package com.bondforge.core.solver;

/**
 * Outcome status of the YTM root-finding solver (A5.4).
 */
public enum SolverStatus {
    OK,
    NO_BRACKET,
    NO_CONVERGENCE,
    INVALID_PRICE
}
