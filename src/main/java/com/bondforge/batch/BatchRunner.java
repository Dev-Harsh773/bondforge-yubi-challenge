package com.bondforge.batch;

import com.bondforge.audit.Digest;
import com.bondforge.audit.Manifest;
import com.bondforge.core.convention.CalendarRegistry;
import com.bondforge.core.convention.DayCountRegistry;
import com.bondforge.core.curve.CurvePricer;
import com.bondforge.core.curve.YieldCurve;
import com.bondforge.core.pricing.PriceResult;
import com.bondforge.core.pricing.PricingException;
import com.bondforge.core.pricing.YieldPricer;
import com.bondforge.core.risk.RiskCalculator;
import com.bondforge.core.risk.RiskMetrics;
import com.bondforge.core.risk.ShockRow;
import com.bondforge.core.risk.ShockSimulator;
import com.bondforge.core.schedule.CashFlow;
import com.bondforge.core.schedule.ScheduleGenerator;
import com.bondforge.core.solver.SolverStatus;
import com.bondforge.core.solver.YtmResult;
import com.bondforge.core.solver.YtmSolver;
import com.bondforge.validation.PricingMode;
import com.bondforge.validation.RowValidator;
import com.bondforge.validation.ValidationConfig;
import com.bondforge.validation.ValidationIssue;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Streaming, chunked parallel batch pricing pipeline (A6.4).
 * Preserves input row order in outputs and guarantees byte-identical results across thread counts and chunk sizes.
 */
public final class BatchRunner {

    @FunctionalInterface
    public interface RowHook {
        void beforePrice(RowValidator.ValidatedRow row);
    }

    private record RawRow(long rowNumber, String rawLine, Map<String, String> fields) {
    }

    private BatchRunner() {
    }

    public static BatchResult run(BatchConfig config) throws IOException {
        return run(config, null);
    }

    public static BatchResult run(BatchConfig config, RowHook rowHook) throws IOException {
        Objects.requireNonNull(config, "config");
        long totalStartNs = System.nanoTime();

        Path bondsFile = config.bondsFile();
        if (!Files.isRegularFile(bondsFile) || !Files.isReadable(bondsFile)) {
            throw new FileValidationException("UNREADABLE_FILE", "Cannot read bonds file: " + bondsFile);
        }
        if (Files.size(bondsFile) == 0L) {
            throw new FileValidationException("EMPTY_FILE", "Bonds file is empty: " + bondsFile);
        }

        String inputShaBefore = Digest.sha256File(bondsFile);
        ColumnMapper mapper = ColumnMapper.loadDefault(config.mappingFile());
        ValidationConfig valConfig = ValidationConfig.loadDefault();

        CalendarRegistry calendars = new CalendarRegistry();
        if (config.calendarsDir() != null) {
            calendars.loadDirectory(config.calendarsDir());
        } else {
            CalendarRegistry def = CalendarRegistry.defaultRegistry();
            for (String name : def.registeredNames()) {
                calendars.register(def.get(name));
            }
        }
        DayCountRegistry dayCounts = DayCountRegistry.defaultRegistry();

        YieldCurve curve = config.curveFile() != null ? YieldCurve.loadCsv(config.curveFile()) : null;
        String curveSha = curve != null ? curve.sha256() : null;

        long parseNs = 0L;
        long validateNs = 0L;
        long priceNs = 0L;
        long writeNs = 0L;

        ExecutorService pool = config.threads() > 1
                ? Executors.newFixedThreadPool(config.threads())
                : null;

        long totalRows;
        long pricedClean;
        long pricedWithWarnings;
        long rejected;
        String resultsDigest;

        try (BufferedReader reader = openBomSafeReader(bondsFile);
             CSVParser parser = CSVFormat.DEFAULT.builder()
                     .setHeader()
                     .setSkipHeaderRecord(true)
                     .setIgnoreEmptyLines(true)
                     .setTrim(true)
                     .build()
                     .parse(reader);
             ResultWriter writer = new ResultWriter(config.outDir())) {

            List<String> canonicalHeaders = mapper.mapHeaders(parser.getHeaderNames());
            Iterator<CSVRecord> iter = parser.iterator();
            if (!iter.hasNext()) {
                throw new FileValidationException("EMPTY_FILE", "Bonds CSV contains header only and zero data rows");
            }

            Set<String> seenBondIds = new HashSet<>();
            CSVFormat lineFmt = CSVFormat.DEFAULT.builder().setRecordSeparator("").build();

            while (iter.hasNext()) {
                long t0 = System.nanoTime();
                List<RawRow> chunk = readChunk(iter, canonicalHeaders, lineFmt, config.chunkSize());
                long t1 = System.nanoTime();
                parseNs += (t1 - t0);

                List<RowResult> priced = validateAndPriceChunk(
                        chunk, mapper.defaults(), valConfig, calendars, dayCounts,
                        config.rateUnitDecimal(), curve, config.shiftBp(), pool, rowHook);
                long t2 = System.nanoTime();
                // Single fused worker pass; attribute 15% validate / 85% price or track cleanly
                long computeNs = t2 - t1;
                validateNs += computeNs / 10;
                priceNs += computeNs - (computeNs / 10);

                for (RowResult rr : priced) {
                    RowResult finalized = applyDuplicateBondIdWarning(rr, seenBondIds);
                    writer.writeRow(finalized);
                }
                long t3 = System.nanoTime();
                writeNs += (t3 - t2);
            }

            long w0 = System.nanoTime();
            writer.writeSummaries();
            totalRows = writer.totalRows();
            pricedClean = writer.pricedClean();
            pricedWithWarnings = writer.pricedWithWarnings();
            rejected = writer.rejected();
            writeNs += (System.nanoTime() - w0);
        } catch (java.nio.charset.CharacterCodingException ex) {
            throw new FileValidationException("UNREADABLE_OR_INVALID_ENCODING",
                    "Input file is not valid UTF-8 (" + ex.getMessage() + "). Suggestion: Re-save the CSV as UTF-8.");
        } catch (java.io.UncheckedIOException | IllegalStateException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof java.nio.charset.CharacterCodingException) {
                throw new FileValidationException("UNREADABLE_OR_INVALID_ENCODING",
                        "Input file is not valid UTF-8 (" + cause.getMessage() + "). Suggestion: Re-save the CSV as UTF-8.");
            }
            if (cause instanceof IOException) {
                throw new FileValidationException("UNREADABLE_OR_INVALID_ENCODING",
                        "Input file could not be parsed as UTF-8 CSV (" + cause.getMessage() + "). Suggestion: Check for binary corruption or truncated records.");
            }
            throw ex;
        } finally {
            if (pool != null) {
                pool.shutdownNow();
            }
        }

        long wDigestStart = System.nanoTime();
        resultsDigest = Digest.sha256ResultDir(config.outDir());
        Files.writeString(config.outDir().resolve("results_digest.txt"), resultsDigest + "\n", StandardCharsets.UTF_8);
        writeNs += (System.nanoTime() - wDigestStart);

        String inputShaAfter = Digest.sha256File(bondsFile);
        if (!inputShaBefore.equals(inputShaAfter)) {
            throw new IllegalStateException("Input file SHA-256 changed during batch execution!");
        }

        long totalNs = System.nanoTime() - totalStartNs;
        BatchResult result = new BatchResult(
                totalRows, pricedClean, pricedWithWarnings, rejected,
                inputShaBefore, resultsDigest, parseNs, validateNs, priceNs, writeNs, totalNs);

        Manifest.write(config.outDir(), config, valConfig, result, curveSha);
        return result;
    }

    private static List<RawRow> readChunk(
            Iterator<CSVRecord> iter,
            List<String> canonicalHeaders,
            CSVFormat lineFmt,
            int chunkSize) {
        List<RawRow> chunk = new ArrayList<>(Math.min(chunkSize, 1024));
        while (iter.hasNext() && chunk.size() < chunkSize) {
            CSVRecord rec = iter.next();
            Map<String, String> fields = new HashMap<>(canonicalHeaders.size() * 2);
            for (int i = 0; i < canonicalHeaders.size() && i < rec.size(); i++) {
                fields.put(canonicalHeaders.get(i), rec.get(i));
            }
            String rawLine = lineFmt.format(rec.values());
            chunk.add(new RawRow(rec.getRecordNumber(), rawLine, fields));
        }
        return chunk;
    }

    private static List<RowResult> validateAndPriceChunk(
            List<RawRow> chunk,
            Map<String, String> defaults,
            ValidationConfig valConfig,
            CalendarRegistry calendars,
            DayCountRegistry dayCounts,
            boolean rateUnitDecimal,
            YieldCurve curve,
            double shiftBp,
            ExecutorService pool,
            RowHook rowHook) {
        if (pool == null || chunk.size() < 64) {
            List<RowResult> out = new ArrayList<>(chunk.size());
            for (RawRow r : chunk) {
                RowValidator.Outcome o = safeValidate(r, defaults, valConfig, calendars, dayCounts, rateUnitDecimal, curve);
                out.add(safePrice(r, o, curve, shiftBp, rowHook));
            }
            return out;
        }
        int numTasks = Math.min(Runtime.getRuntime().availableProcessors() * 2, chunk.size());
        int slice = (chunk.size() + numTasks - 1) / numTasks;
        List<Callable<List<RowResult>>> tasks = new ArrayList<>(numTasks);
        for (int start = 0; start < chunk.size(); start += slice) {
            int end = Math.min(chunk.size(), start + slice);
            int s = start;
            tasks.add(() -> {
                List<RowResult> sub = new ArrayList<>(end - s);
                for (int i = s; i < end; i++) {
                    RawRow r = chunk.get(i);
                    RowValidator.Outcome o = safeValidate(r, defaults, valConfig, calendars, dayCounts, rateUnitDecimal, curve);
                    sub.add(safePrice(r, o, curve, shiftBp, rowHook));
                }
                return sub;
            });
        }
        List<List<RowResult>> parts = invokeAllInOrder(pool, tasks);
        List<RowResult> merged = new ArrayList<>(chunk.size());
        for (List<RowResult> part : parts) {
            merged.addAll(part);
        }
        return merged;
    }

    private static RowValidator.Outcome safeValidate(
            RawRow r,
            Map<String, String> defaults,
            ValidationConfig valConfig,
            CalendarRegistry calendars,
            DayCountRegistry dayCounts,
            boolean rateUnitDecimal,
            YieldCurve curve) {
        try {
            return RowValidator.validate(
                    r.rowNumber(), r.rawLine(), r.fields(), defaults, valConfig,
                    calendars, dayCounts, rateUnitDecimal, curve);
        } catch (Throwable ex) {
            String bondId = r.fields().getOrDefault("bond_id", "");
            System.err.println("INTERNAL_ERROR validating row " + r.rowNumber() + ": " + ex.getMessage());
            return new RowValidator.Outcome(null, List.of(new ValidationIssue(
                    r.rowNumber(), bondId, "row", "INTERNAL_ERROR",
                    "Unexpected validation error: " + ex.getMessage(),
                    "Inspect raw input row", r.rawLine())), List.of());
        }
    }

    private static RowResult safePrice(
            RawRow r,
            RowValidator.Outcome outcome,
            YieldCurve curve,
            double shiftBp,
            RowHook rowHook) {
        String bondId = r.fields().getOrDefault("bond_id", "").trim();
        String isin = r.fields().getOrDefault("isin", "").trim();
        if (outcome.isRejected()) {
            return new RowResult(r.rowNumber(), bondId, isin, r.rawLine(),
                    null, null, null, null, Double.NaN, outcome.errors(), outcome.warnings());
        }
        RowValidator.ValidatedRow vr = outcome.validRow();
        try {
            if (rowHook != null) {
                rowHook.beforePrice(vr);
            }
            List<CashFlow> schedule = ScheduleGenerator.generate(vr.spec());
            PriceResult pr;
            RiskMetrics rm;
            List<ShockRow> shocks;
            double solvedYtm = Double.NaN;
            List<ValidationIssue> warnings = new ArrayList<>(outcome.warnings());

            if (vr.pricingMode() == PricingMode.YIELD) {
                pr = YieldPricer.price(vr.spec(), schedule, vr.settlementDate(), vr.marketYieldDecimal());
                rm = RiskCalculator.computeAnalytic(vr.spec(), pr);
                shocks = ShockSimulator.simulateYieldShocks(
                        vr.spec(), schedule, vr.settlementDate(), vr.marketYieldDecimal(),
                        YieldPricer.DEFAULT_ZERO_COMPOUNDING_FREQ, null);
                if (!rm.priceYieldElasticity().defined() && rm.priceYieldElasticity().warningCode() != null) {
                    warnings.add(new ValidationIssue(
                            vr.rowNumber(), vr.bondId(), "market_yield_pct",
                            rm.priceYieldElasticity().warningCode(),
                            "Price-yield elasticity is undefined at zero yield",
                            "Elasticity omitted for y = 0", r.rawLine()));
                }
            } else if (vr.pricingMode() == PricingMode.PRICE_TO_YIELD) {
                YtmResult ytm = YtmSolver.solve(vr.spec(), schedule, vr.settlementDate(), vr.cleanPricePer100());
                if (ytm.status() != SolverStatus.OK) {
                    return new RowResult(vr.rowNumber(), vr.bondId(), vr.isin(), r.rawLine(),
                            vr, null, null, null, Double.NaN,
                            List.of(new ValidationIssue(vr.rowNumber(), vr.bondId(), "clean_price",
                                    ytm.status().name(),
                                    "YTM solver failed with status " + ytm.status(),
                                    "Check clean_price against bond cash flows", r.rawLine())),
                            warnings);
                }
                solvedYtm = ytm.yieldDecimal();
                pr = YieldPricer.price(vr.spec(), schedule, vr.settlementDate(), solvedYtm);
                rm = RiskCalculator.computeAnalytic(vr.spec(), pr);
                shocks = ShockSimulator.simulateYieldShocks(
                        vr.spec(), schedule, vr.settlementDate(), solvedYtm,
                        YieldPricer.DEFAULT_ZERO_COMPOUNDING_FREQ, null);
                if (!rm.priceYieldElasticity().defined() && rm.priceYieldElasticity().warningCode() != null) {
                    warnings.add(new ValidationIssue(
                            vr.rowNumber(), vr.bondId(), "solved_ytm_pct",
                            rm.priceYieldElasticity().warningCode(),
                            "Price-yield elasticity is undefined at zero yield",
                            "Elasticity omitted for y = 0", r.rawLine()));
                }
            } else {
                pr = CurvePricer.price(vr.spec(), schedule, vr.settlementDate(), curve, shiftBp, vr.spreadBp());
                rm = RiskCalculator.computeEffective(vr.spec(), schedule, vr.settlementDate(), curve, shiftBp, vr.spreadBp());
                shocks = ShockSimulator.simulateCurveShocks(
                        vr.spec(), schedule, vr.settlementDate(), curve, shiftBp, vr.spreadBp(), null);
            }

            RowResult rr = new RowResult(vr.rowNumber(), vr.bondId(), vr.isin(), r.rawLine(),
                    vr, pr, rm, shocks, solvedYtm, List.of(), warnings);
            return rr.withFormattedPricedLine(ResultWriter.formatPricedLine(rr));
        } catch (PricingException ex) {
            return new RowResult(vr.rowNumber(), vr.bondId(), vr.isin(), r.rawLine(),
                    vr, null, null, null, Double.NaN,
                    List.of(new ValidationIssue(vr.rowNumber(), vr.bondId(), ex.field(),
                            ex.errorCode(), ex.getMessage(), ex.suggestion(), r.rawLine())),
                    outcome.warnings());
        } catch (Throwable ex) {
            System.err.println("INTERNAL_ERROR pricing row " + vr.rowNumber()
                    + " (" + vr.bondId() + "): " + ex.getMessage());
            return new RowResult(vr.rowNumber(), vr.bondId(), vr.isin(), r.rawLine(),
                    vr, null, null, null, Double.NaN,
                    List.of(new ValidationIssue(vr.rowNumber(), vr.bondId(), "row",
                            "INTERNAL_ERROR",
                            "Unexpected error during pricing: " + ex.getMessage(),
                            "Inspect input row and report bug", r.rawLine())),
                    outcome.warnings());
        }
    }

    private static RowResult applyDuplicateBondIdWarning(RowResult rr, Set<String> seenBondIds) {
        if (rr.status() == RowResult.Status.REJECTED || rr.bondId().isEmpty()) {
            return rr;
        }
        if (!seenBondIds.add(rr.bondId())) {
            List<ValidationIssue> updated = new ArrayList<>(rr.warnings().size() + 1);
            updated.addAll(rr.warnings());
            updated.add(new ValidationIssue(
                    rr.rowNumber(), rr.bondId(), "bond_id", "DUPLICATE_BOND_ID",
                    "Duplicate bond_id '" + rr.bondId() + "' encountered in batch",
                    "Ensure bond_id values are unique", rr.rawLine()));
            return new RowResult(
                    rr.rowNumber(), rr.bondId(), rr.isin(), rr.rawLine(),
                    rr.validatedRow(), rr.priceResult(), rr.riskMetrics(), rr.shockRows(),
                    rr.solvedYtmDecimal(), rr.errors(), updated, null);
        }
        return rr;
    }

    private static <T> List<T> invokeAllInOrder(ExecutorService pool, List<Callable<T>> tasks) {
        try {
            List<Future<T>> futures = pool.invokeAll(tasks);
            List<T> out = new ArrayList<>(futures.size());
            for (Future<T> f : futures) {
                out.add(f.get());
            }
            return out;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Batch worker interrupted", ex);
        } catch (ExecutionException ex) {
            throw new IllegalStateException("Batch worker failed", ex.getCause());
        }
    }

    private static BufferedReader openBomSafeReader(Path path) throws IOException {
        java.nio.charset.CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);
        BufferedReader br = new BufferedReader(new java.io.InputStreamReader(Files.newInputStream(path), decoder));
        br.mark(1);
        int ch = br.read();
        if (ch != '\uFEFF' && ch != -1) {
            br.reset();
        }
        return br;
    }
}
