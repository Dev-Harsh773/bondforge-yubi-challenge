package com.bondforge.batch;

import java.nio.file.Path;

/**
 * Configuration for a batch pricing run.
 */
public record BatchConfig(
        Path bondsFile,
        Path curveFile,
        Path calendarsDir,
        Path outDir,
        Path mappingFile,
        int threads,
        int chunkSize,
        boolean rateUnitDecimal,
        double shiftBp
) {
    public static final int DEFAULT_CHUNK_SIZE = 8192;

    public static int defaultThreads() {
        return Math.max(1, Runtime.getRuntime().availableProcessors());
    }
}
