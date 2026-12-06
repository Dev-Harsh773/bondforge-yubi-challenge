package com.bondforge.selfcheck;

import com.bondforge.audit.EngineInfo;
import com.bondforge.batch.BatchConfig;
import com.bondforge.batch.BatchResult;
import com.bondforge.batch.BatchRunner;
import com.bondforge.batch.DataGenerator;
import com.bondforge.core.convention.BusinessDayConvention;
import com.bondforge.core.convention.DayCountRegistry;
import com.bondforge.core.convention.Frequency;
import com.bondforge.core.pricing.PriceResult;
import com.bondforge.core.pricing.YieldPricer;
import com.bondforge.core.schedule.CashFlow;
import com.bondforge.core.schedule.ScheduleGenerator;
import com.bondforge.core.schedule.ScheduleSpec;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * End-to-end self-check pipeline executed by {@code make run} (A6.2).
 */
public final class SelfCheck {

    private SelfCheck() {
    }

    public static int run() {
        return run(Path.of("out"), 50_000, 42L, 0.02);
    }

    public static int run(Path outRoot, int stressRows, long seed, double invalidRate) {
        System.out.println(EngineInfo.summary() + " - starting end-to-end selfcheck");
        try {
            Files.createDirectories(outRoot);
            Path stressCsv = outRoot.resolve("stress_" + stressRows + ".csv");
            DataGenerator.generate(stressCsv, stressRows, seed, invalidRate);
            System.out.printf(Locale.ROOT, "Generated %d stress rows -> %s%n", stressRows, stressCsv);

            Path sampleCsv = Path.of("data", "sample", "bonds_sample.csv");
            Path curveCsv = Path.of("data", "sample", "curve_sample.csv");
            Path sampleOut = outRoot.resolve("sample");
            BatchResult sampleRes = BatchRunner.run(new BatchConfig(
                    sampleCsv, curveCsv, null, sampleOut, null,
                    BatchConfig.defaultThreads(), BatchConfig.DEFAULT_CHUNK_SIZE, false, 0.0));
            printSummary("Sample", sampleRes);

            int nThreads = BatchConfig.defaultThreads();
            Path stressNOut = outRoot.resolve("stress_N");
            BatchResult stressN = BatchRunner.run(new BatchConfig(
                    stressCsv, curveCsv, null, stressNOut, null,
                    nThreads, BatchConfig.DEFAULT_CHUNK_SIZE, false, 0.0));
            printSummary("Stress (" + nThreads + " threads)", stressN);

            Path stress1Out = outRoot.resolve("stress_1");
            BatchResult stress1 = BatchRunner.run(new BatchConfig(
                    stressCsv, curveCsv, null, stress1Out, null,
                    1, BatchConfig.DEFAULT_CHUNK_SIZE, false, 0.0));
            printSummary("Stress (1 thread)", stress1);

            Path stressChunkOut = outRoot.resolve("stress_chunk2048");
            BatchResult stressChunk = BatchRunner.run(new BatchConfig(
                    stressCsv, curveCsv, null, stressChunkOut, null,
                    nThreads, 2048, false, 0.0));

            boolean ok = verifyInvariants(sampleRes, stress1, stressN, stressChunk, seed);
            Path goldenPath = Path.of("data", "golden", "golden_prices.csv");
            if (Files.isRegularFile(goldenPath)) {
                GoldenVerifier.GoldenReport golden = GoldenVerifier.verify(goldenPath);
                GoldenVerifier.printReport(golden);
                ok &= golden.allPassed();
            }
            System.out.println(ok ? "SELFCHECK PASS" : "SELFCHECK FAIL");
            return ok ? 0 : 1;
        } catch (Exception ex) {
            System.err.println("SELFCHECK FAIL: " + ex.getMessage());
            return 1;
        }
    }

    public static boolean verifyInvariants(
            BatchResult sampleRes,
            BatchResult stress1,
            BatchResult stressN,
            BatchResult stressChunk,
            long seed) {
        boolean ok = true;

        ok &= check("Sample count invariant",
                sampleRes.totalRows() == sampleRes.pricedCleanCount()
                        + sampleRes.pricedWithWarningsCount() + sampleRes.rejectedCount());
        ok &= check("Stress count invariant",
                stressN.totalRows() == stressN.pricedCleanCount()
                        + stressN.pricedWithWarningsCount() + stressN.rejectedCount());
        ok &= check("Digest equality (1 thread vs N threads)",
                stress1.resultsDigest().equals(stressN.resultsDigest()));
        ok &= check("Digest equality (chunk 8192 vs chunk 2048)",
                stressN.resultsDigest().equals(stressChunk.resultsDigest()));

        Random rng = new Random(seed);
        DayCountRegistry dc = DayCountRegistry.defaultRegistry();
        for (int i = 0; i < 20; i++) {
            LocalDate issue = LocalDate.of(2020 + rng.nextInt(4), 1 + rng.nextInt(12), 1 + rng.nextInt(28));
            int years = 2 + rng.nextInt(15);
            ScheduleSpec spec = ScheduleSpec.builder(issue, issue.plusYears(years))
                    .frequency(Frequency.SEMI_ANNUAL)
                    .dayCount(dc.get("ACT/ACT ICMA"))
                    .businessDayConvention(BusinessDayConvention.MODIFIED_FOLLOWING)
                    .couponRate(0.04)
                    .build();
            List<CashFlow> sched = ScheduleGenerator.generate(spec);
            LocalDate settle = issue.plusDays(45 + rng.nextInt(300));
            double y1 = 0.01 + rng.nextDouble() * 0.05;
            double y2 = y1 + 0.01;
            PriceResult p1 = YieldPricer.price(spec, sched, settle, y1);
            PriceResult p2 = YieldPricer.price(spec, sched, settle, y2);
            ok &= check("clean + accrued == dirty (sample " + i + ")",
                    Math.abs(p1.dirtyPer100() - (p1.cleanPer100() + p1.accruedPer100())) < 1e-10);
            ok &= check("price decreasing in yield (sample " + i + ")",
                    p1.dirtyPer100() > p2.dirtyPer100());
        }
        return ok;
    }

    private static boolean check(String label, boolean condition) {
        if (!condition) {
            System.err.println("Invariant FAILED: " + label);
        }
        return condition;
    }

    private static void printSummary(String label, BatchResult res) throws IOException {
        double ms = res.totalNs() / 1_000_000.0;
        double rps = ms > 0 ? res.totalRows() / (ms / 1000.0) : 0.0;
        System.out.printf(Locale.ROOT,
                "[%s] total=%d priced=%d warned=%d rejected=%d time=%.1f ms (%.0f rows/s) digest=%s%n",
                label, res.totalRows(), res.pricedCleanCount(), res.pricedWithWarningsCount(),
                res.rejectedCount(), ms, rps, res.resultsDigest().substring(0, 16) + "...");
    }
}
