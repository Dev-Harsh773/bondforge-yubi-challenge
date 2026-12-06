package com.bondforge.batch;

/**
 * Summary statistics and stage timings returned by {@link BatchRunner}.
 */
public record BatchResult(
        long totalRows,
        long pricedCleanCount,
        long pricedWithWarningsCount,
        long rejectedCount,
        String inputSha256,
        String resultsDigest,
        long parseNs,
        long validateNs,
        long priceNs,
        long writeNs,
        long totalNs
) {
}
