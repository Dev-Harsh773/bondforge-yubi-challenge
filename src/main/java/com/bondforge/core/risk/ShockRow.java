package com.bondforge.core.risk;

/**
 * Single row in a yield-shock simulation table (A5.6).
 */
public record ShockRow(
        double shockBp,
        double baseCleanPer100,
        double shockedCleanPer100,
        double absChangePer100,
        double pctChange,
        double durationEstCleanPer100,
        double durationConvexityEstCleanPer100,
        double durationError,
        double durationConvexityError
) {
}
