package com.bondforge.audit;

import com.bondforge.batch.BatchConfig;
import com.bondforge.batch.BatchResult;
import com.bondforge.validation.ValidationConfig;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Writes {@code manifest.json} containing provenance, configuration, row counts, and stage timings.
 * Timings live exclusively in {@code manifest.json}, never in result files (D-013).
 */
public final class Manifest {

    private Manifest() {
    }

    public static void write(
            Path outDir,
            BatchConfig config,
            ValidationConfig valConfig,
            BatchResult result,
            String curveSha256) throws IOException {
        String gitSha = resolveGitSha();
        double totalMs = result.totalNs() / 1_000_000.0;
        double throughput = totalMs > 0.0 ? (result.totalRows() / (totalMs / 1000.0)) : 0.0;

        String json = String.format(Locale.ROOT, """
                {
                  "engine_name": "%s",
                  "engine_version": "%s",
                  "git_sha": "%s",
                  "java_version": "%s",
                  "input_file": "%s",
                  "input_sha256": "%s",
                  "curve_file": %s,
                  "curve_sha256": %s,
                  "threads": %d,
                  "chunk_size": %d,
                  "rate_unit": "%s",
                  "shift_bp": %.4f,
                  "results_digest": "%s",
                  "config_snapshot": {
                    "high_coupon_pct": %.4f,
                    "very_long_maturity_years": %d,
                    "yield_far_from_coupon_pct": %.4f
                  },
                  "counts": {
                    "total": %d,
                    "priced": %d,
                    "priced_with_warnings": %d,
                    "rejected": %d
                  },
                  "timings_ms": {
                    "parse_ms": %.3f,
                    "validate_ms": %.3f,
                    "price_ms": %.3f,
                    "write_ms": %.3f,
                    "total_ms": %.3f
                  },
                  "throughput_rows_per_sec": %.2f
                }
                """,
                escape(EngineInfo.NAME),
                escape(EngineInfo.VERSION),
                escape(gitSha),
                escape(System.getProperty("java.version")),
                escape(config.bondsFile().toString().replace('\\', '/')),
                escape(result.inputSha256()),
                config.curveFile() == null ? "null" : "\"" + escape(config.curveFile().toString().replace('\\', '/')) + "\"",
                curveSha256 == null ? "null" : "\"" + escape(curveSha256) + "\"",
                config.threads(),
                config.chunkSize(),
                config.rateUnitDecimal() ? "decimal" : "percent",
                config.shiftBp(),
                escape(result.resultsDigest()),
                valConfig.highCouponPct(),
                valConfig.veryLongMaturityYears(),
                valConfig.yieldFarFromCouponPct(),
                result.totalRows(),
                result.pricedCleanCount(),
                result.pricedWithWarningsCount(),
                result.rejectedCount(),
                result.parseNs() / 1_000_000.0,
                result.validateNs() / 1_000_000.0,
                result.priceNs() / 1_000_000.0,
                result.writeNs() / 1_000_000.0,
                totalMs,
                throughput
        );

        Files.writeString(outDir.resolve("manifest.json"), json, StandardCharsets.UTF_8);
    }

    private static String resolveGitSha() {
        try {
            Path head = Path.of(".git", "HEAD");
            if (!Files.isRegularFile(head)) {
                return "unknown";
            }
            String content = Files.readString(head, StandardCharsets.UTF_8).trim();
            if (content.startsWith("ref: ")) {
                Path refPath = Path.of(".git", content.substring(5).trim());
                if (Files.isRegularFile(refPath)) {
                    return Files.readString(refPath, StandardCharsets.UTF_8).trim();
                }
            }
            return content;
        } catch (IOException ex) {
            return "unknown";
        }
    }

    private static String escape(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
