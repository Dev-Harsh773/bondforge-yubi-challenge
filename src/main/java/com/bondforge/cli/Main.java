package com.bondforge.cli;

import com.bondforge.audit.EngineInfo;
import com.bondforge.batch.BatchConfig;
import com.bondforge.batch.BatchResult;
import com.bondforge.batch.BatchRunner;
import com.bondforge.batch.DataGenerator;
import com.bondforge.batch.FileValidationException;
import com.bondforge.core.convention.BusinessDayConvention;
import com.bondforge.core.convention.CalendarRegistry;
import com.bondforge.core.convention.DayCount;
import com.bondforge.core.convention.DayCountRegistry;
import com.bondforge.core.convention.Frequency;
import com.bondforge.core.convention.HolidayCalendar;
import com.bondforge.core.curve.CurvePricer;
import com.bondforge.core.curve.Interpolator;
import com.bondforge.core.curve.YieldCurve;
import com.bondforge.core.elasticity.DemandElasticity;
import com.bondforge.core.pricing.CashFlowPv;
import com.bondforge.core.pricing.PriceResult;
import com.bondforge.core.pricing.PricingException;
import com.bondforge.core.pricing.YieldPricer;
import com.bondforge.core.risk.RiskCalculator;
import com.bondforge.core.risk.RiskMetrics;
import com.bondforge.core.risk.ShockRow;
import com.bondforge.core.risk.ShockSimulator;
import com.bondforge.core.schedule.CashFlow;
import com.bondforge.core.schedule.ScheduleGenerator;
import com.bondforge.core.schedule.ScheduleSpec;
import com.bondforge.core.schedule.SettlementResolver;
import com.bondforge.core.solver.SolverStatus;
import com.bondforge.core.solver.YtmResult;
import com.bondforge.core.solver.YtmSolver;
import com.bondforge.selfcheck.GoldenVerifier;
import com.bondforge.selfcheck.SelfCheck;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Dependency-free CLI entry point (never loads Spring).
 */
public final class Main {
    private Main() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        if (args.length == 0) {
            printUsage();
            System.exit(1);
        }
        String cmd = args[0].toLowerCase(Locale.ROOT);
        int exitCode;
        try {
            exitCode = switch (cmd) {
                case "selfcheck" -> SelfCheck.run();
                case "verify" -> runVerify(args);
                case "schedule" -> runSchedule(args);
                case "price" -> runPrice(args);
                case "batch" -> runBatch(args);
                case "gen-data" -> runGenData(args);
                case "elasticity" -> runElasticity(args);
                case "bench" -> runBench(args);
                case "serve" -> runServe(args);
                case "version", "--version", "-v" -> {
                    System.out.println(EngineInfo.summary());
                    yield 0;
                }
                case "help", "--help", "-h" -> {
                    printUsage();
                    yield 0;
                }
                default -> {
                    System.err.println("Unknown command: " + args[0]);
                    printUsage();
                    yield 1;
                }
            };
        } catch (PricingException ex) {
            System.err.printf(Locale.ROOT, "Error [%s] (%s): %s. Suggestion: %s%n",
                    ex.errorCode(), ex.field(), ex.getMessage(), ex.suggestion());
            exitCode = 2;
        } catch (FileValidationException ex) {
            System.err.printf(Locale.ROOT, "File Error [%s]: %s%n", ex.code(), ex.getMessage());
            exitCode = 3;
        } catch (IllegalArgumentException | IOException ex) {
            System.err.println("Error: " + ex.getMessage());
            exitCode = 2;
        }
        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    private static int runVerify(String[] args) throws IOException {
        Map<String, String> opts = parseFlags(args, 1);
        Path golden = Path.of(opts.getOrDefault("golden", "data/golden/golden_prices.csv"));
        GoldenVerifier.GoldenReport rep = GoldenVerifier.verify(golden);
        GoldenVerifier.printReport(rep);
        return rep.allPassed() ? 0 : 1;
    }

    private static int runServe(String[] args) throws IOException {
        Map<String, String> opts = parseFlags(args, 1);
        int port = Integer.parseInt(opts.getOrDefault("port", "8080"));
        com.bondforge.api.BondForgeServer server = new com.bondforge.api.BondForgeServer(port);
        Runtime.getRuntime().addShutdownHook(new Thread(server::close, "bondforge-api-shutdown"));
        server.start();
        System.out.printf(Locale.ROOT, "BondForge API/UI listening on http://localhost:%d (press Ctrl+C to stop)%n",
                server.port());
        try {
            Thread.currentThread().join();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            server.close();
        }
        return 0;
    }

    private static int runBatch(String[] args) throws IOException {
        Map<String, String> opts = parseFlags(args, 1);
        String bondsPath = opts.get("bonds");
        String outPath = opts.get("out");
        if (bondsPath == null || bondsPath.isBlank() || outPath == null || outPath.isBlank()) {
            throw new IllegalArgumentException("batch requires --bonds <file> and --out <dir>");
        }
        Path curveFile = opts.containsKey("curve") ? Path.of(opts.get("curve")) : null;
        Path calendarsDir = opts.containsKey("calendars") ? Path.of(opts.get("calendars")) : null;
        Path mappingFile = opts.containsKey("mapping") ? Path.of(opts.get("mapping")) : null;
        int threads = Integer.parseInt(opts.getOrDefault("threads", String.valueOf(BatchConfig.defaultThreads())));
        int chunkSize = Integer.parseInt(opts.getOrDefault("chunk-size", String.valueOf(BatchConfig.DEFAULT_CHUNK_SIZE)));
        String rateUnit = opts.getOrDefault("rate-unit", "percent").toLowerCase(Locale.ROOT);
        boolean rateUnitDecimal = switch (rateUnit) {
            case "percent" -> false;
            case "decimal" -> true;
            default -> throw new IllegalArgumentException("Unsupported rate-unit: " + rateUnit);
        };
        double shiftBp = parseDouble(opts.getOrDefault("shift-bp", "0.0"), "shift_bp");

        BatchResult res = BatchRunner.run(new BatchConfig(
                Path.of(bondsPath), curveFile, calendarsDir, Path.of(outPath), mappingFile,
                threads, chunkSize, rateUnitDecimal, shiftBp));
        double totalMs = res.totalNs() / 1_000_000.0;
        double rps = totalMs > 0 ? res.totalRows() / (totalMs / 1000.0) : 0.0;
        System.out.printf(Locale.ROOT,
                "Batch complete: total=%d priced=%d warned=%d rejected=%d time=%.1f ms (%.0f rows/s) digest=%s%n",
                res.totalRows(), res.pricedCleanCount(), res.pricedWithWarningsCount(),
                res.rejectedCount(), totalMs, rps, res.resultsDigest());
        return 0;
    }

    private static int runGenData(String[] args) throws IOException {
        Map<String, String> opts = parseFlags(args, 1);
        String outPath = opts.get("out");
        if (outPath == null || outPath.isBlank()) {
            throw new IllegalArgumentException("gen-data requires --out <file>");
        }
        int n = Integer.parseInt(opts.getOrDefault("n", "50000"));
        long seed = Long.parseLong(opts.getOrDefault("seed", "42"));
        double invalidRate = Double.parseDouble(opts.getOrDefault("invalid-rate", "0.02"));
        LocalDate curveDate = opts.containsKey("curve-date")
                ? LocalDate.parse(opts.get("curve-date"))
                : LocalDate.of(2025, 1, 15);
        DataGenerator.generate(Path.of(outPath), n, seed, invalidRate, curveDate);
        System.out.printf(Locale.ROOT, "Generated %d rows (seed=%d, invalidRate=%.4f) -> %s%n",
                n, seed, invalidRate, outPath);
        return 0;
    }

    private static int runPrice(String[] args) throws IOException {
        Map<String, String> opts = parseFlags(args, 1);
        if (opts.containsKey("help") || opts.containsKey("h")) {
            printPriceUsage();
            return 0;
        }

        ScheduleSpec spec = buildSpecFromOpts(opts);
        List<CashFlow> schedule = ScheduleGenerator.generate(spec);
        LocalDate settlement = resolveSettlement(opts, spec.calendar(), spec.issueDate());

        int zeroFreq = Integer.parseInt(opts.getOrDefault("zero-freq",
                String.valueOf(YieldPricer.DEFAULT_ZERO_COMPOUNDING_FREQ)));
        double[] shocks = parseShocks(opts.get("shocks"));

        boolean hasYield = opts.containsKey("yield-pct");
        boolean hasClean = opts.containsKey("clean-price");
        boolean hasCurve = opts.containsKey("curve");
        int modeCount = (hasYield ? 1 : 0) + (hasClean ? 1 : 0) + (hasCurve ? 1 : 0);
        if (modeCount != 1) {
            throw new PricingException("MISSING_PRICING_MODE", "mode",
                    "Specify exactly one of --yield-pct, --clean-price, or --curve",
                    "Pass --yield-pct 5.0, --clean-price 98.5, or --curve data/sample/curve_sample.csv");
        }

        PriceResult priceResult;
        RiskMetrics risk;
        List<ShockRow> shockRows;
        YtmResult ytmResult = null;
        YieldCurve curve = null;
        double shiftBp = 0.0;
        double spreadBp = 0.0;

        if (hasYield) {
            double yieldDec = parseDouble(opts.get("yield-pct"), "market_yield_pct") / 100.0;
            priceResult = YieldPricer.price(spec, schedule, settlement, yieldDec, zeroFreq);
            risk = RiskCalculator.computeAnalytic(spec, priceResult);
            shockRows = ShockSimulator.simulateYieldShocks(spec, schedule, settlement, yieldDec, zeroFreq, shocks);
        } else if (hasClean) {
            double cleanTarget = parseDouble(opts.get("clean-price"), "clean_price");
            ytmResult = YtmSolver.solve(spec, schedule, settlement, cleanTarget, zeroFreq,
                    YtmSolver.DEFAULT_MAX_ITERATIONS);
            if (ytmResult.status() != SolverStatus.OK) {
                throw new PricingException(ytmResult.status().name(), "clean_price",
                        "YTM solver returned status " + ytmResult.status() + " for clean price " + cleanTarget,
                        "Check clean price > 0 and within valid bond price range");
            }
            priceResult = YieldPricer.price(spec, schedule, settlement, ytmResult.yieldDecimal(), zeroFreq);
            risk = RiskCalculator.computeAnalytic(spec, priceResult);
            shockRows = ShockSimulator.simulateYieldShocks(
                    spec, schedule, settlement, ytmResult.yieldDecimal(), zeroFreq, shocks);
        } else {
            Interpolator interp = opts.containsKey("interp") ? Interpolator.parse(opts.get("interp")) : null;
            curve = YieldCurve.loadCsv(Path.of(opts.get("curve")), interp);
            shiftBp = Double.parseDouble(opts.getOrDefault("shift-bp", "0.0"));
            spreadBp = Double.parseDouble(opts.getOrDefault("spread-bp", "0.0"));
            priceResult = CurvePricer.price(spec, schedule, settlement, curve, shiftBp, spreadBp);
            risk = RiskCalculator.computeEffective(spec, schedule, settlement, curve, shiftBp, spreadBp);
            shockRows = ShockSimulator.simulateCurveShocks(
                    spec, schedule, settlement, curve, shiftBp, spreadBp, shocks);
        }

        printPriceReport(spec, priceResult, ytmResult, curve, shiftBp, spreadBp, risk, shockRows);
        return 0;
    }

    private static int runElasticity(String[] args) throws IOException {
        Map<String, String> opts = parseFlags(args, 1);
        String obsFile = opts.get("observations");
        if (obsFile == null || obsFile.isBlank()) {
            throw new IllegalArgumentException("Missing required flag --observations <file>");
        }
        List<DemandElasticity.Observation> obs = DemandElasticity.loadCsv(Path.of(obsFile));
        DemandElasticity.DemandResult res = DemandElasticity.analyze(obs);

        System.out.printf(Locale.ROOT, "Demand Elasticity (%d observations)%n", obs.size());
        System.out.println("--------------------------------------------------------------------");
        System.out.printf(Locale.ROOT, "%-5s %10s %10s %10s %10s %14s%n",
                "Seg", "P1", "Q1", "P2", "Q2", "ArcElasticity");
        System.out.println("--------------------------------------------------------------------");
        for (DemandElasticity.ArcPoint ap : res.arcElasticities()) {
            System.out.printf(Locale.ROOT, "%-5d %10.4f %10.4f %10.4f %10.4f %14.6f%n",
                    ap.index(), ap.p1(), ap.q1(), ap.p2(), ap.q2(), ap.arcElasticity());
        }
        System.out.println("--------------------------------------------------------------------");
        System.out.printf(Locale.ROOT, "Log-Log OLS Slope: %.6f  (Intercept: %.6f, R^2: %.6f)%n",
                res.logLogSlope(), res.logLogIntercept(), res.rSquared());
        return 0;
    }

    private static int runBench(String[] args) {
        String target = (args.length > 1 && !args[1].startsWith("--"))
                ? args[1].toLowerCase(Locale.ROOT)
                : "schedule";
        int flagStart = (args.length > 1 && !args[1].startsWith("--")) ? 2 : 1;
        Map<String, String> opts = parseFlags(args, flagStart);

        if ("schedule".equals(target)) {
            int warmup = Integer.parseInt(opts.getOrDefault("warmup", "20000"));
            int iterations = Integer.parseInt(opts.getOrDefault("iterations", "200000"));
            HolidayCalendar cal = CalendarRegistry.defaultRegistry().get("US_SAMPLE");
            ScheduleSpec spec = ScheduleSpec.builder(LocalDate.of(2020, 1, 15), LocalDate.of(2030, 1, 15))
                    .frequency(Frequency.SEMI_ANNUAL)
                    .dayCount(DayCountRegistry.defaultRegistry().get("ACT/ACT ICMA"))
                    .businessDayConvention(BusinessDayConvention.MODIFIED_FOLLOWING)
                    .calendar(cal)
                    .eom(true)
                    .faceValue(1000.0)
                    .couponRate(0.05)
                    .build();

            long sink = 0;
            for (int i = 0; i < warmup; i++) {
                sink += ScheduleGenerator.generate(spec).size();
            }
            long startNs = System.nanoTime();
            for (int i = 0; i < iterations; i++) {
                sink += ScheduleGenerator.generate(spec).size();
            }
            long elapsedNs = System.nanoTime() - startNs;
            double perSec = iterations / (elapsedNs / 1_000_000_000.0);
            System.out.printf(Locale.ROOT,
                    "Benchmark[schedule]: warmup=%d iterations=%d elapsed_ms=%.2f schedules_per_sec=%.1f (checksum=%d)%n",
                    warmup, iterations, elapsedNs / 1_000_000.0, perSec, sink);
            return 0;
        }

        if ("price".equals(target)) {
            int warmup = Integer.parseInt(opts.getOrDefault("warmup", "50000"));
            int iterations = Integer.parseInt(opts.getOrDefault("iterations", "200000"));
            ScheduleSpec spec = ScheduleSpec.builder(LocalDate.of(2020, 1, 15), LocalDate.of(2030, 1, 15))
                    .frequency(Frequency.SEMI_ANNUAL)
                    .dayCount(DayCountRegistry.defaultRegistry().get("30/360 US"))
                    .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                    .faceValue(1000.0)
                    .couponRate(0.05)
                    .build();
            List<CashFlow> schedule = ScheduleGenerator.generate(spec);
            LocalDate settle = LocalDate.of(2020, 4, 15);

            double sinkStrict = 0.0;
            for (int i = 0; i < warmup; i++) {
                sinkStrict += YieldPricer.price(spec, schedule, settle, 0.055, 1, true).cleanPer100();
            }
            long startStrict = System.nanoTime();
            for (int i = 0; i < iterations; i++) {
                sinkStrict += YieldPricer.price(spec, schedule, settle, 0.055, 1, true).cleanPer100();
            }
            long strictNs = System.nanoTime() - startStrict;

            double sinkFast = 0.0;
            for (int i = 0; i < warmup; i++) {
                sinkFast += YieldPricer.price(spec, schedule, settle, 0.055, 1, false).cleanPer100();
            }
            long startFast = System.nanoTime();
            for (int i = 0; i < iterations; i++) {
                sinkFast += YieldPricer.price(spec, schedule, settle, 0.055, 1, false).cleanPer100();
            }
            long fastNs = System.nanoTime() - startFast;

            double meanStrictUs = (strictNs / 1_000.0) / iterations;
            double meanFastUs = (fastNs / 1_000.0) / iterations;
            double overheadPct = ((meanStrictUs - meanFastUs) / meanFastUs) * 100.0;
            System.out.printf(Locale.ROOT,
                    "Benchmark[price]: warmup=%d iterations=%d strict_mean_us=%.4f math_mean_us=%.4f strict_overhead_pct=%.2f%% (checksum=%.4f/%.4f)%n",
                    warmup, iterations, meanStrictUs, meanFastUs, overheadPct, sinkStrict, sinkFast);
            return 0;
        }

        if ("all".equals(target)) {
            runBenchLatency();
            runBenchThreadsAndScaling();
            return 0;
        }
        throw new IllegalArgumentException("Unknown bench target: " + target + " (expected schedule, price, or all)");
    }

    private static void runBenchLatency() {
        ScheduleSpec spec = ScheduleSpec.builder(LocalDate.of(2020, 1, 15), LocalDate.of(2030, 1, 15))
                .frequency(Frequency.SEMI_ANNUAL)
                .dayCount(DayCountRegistry.defaultRegistry().get("ACT/ACT ICMA"))
                .businessDayConvention(BusinessDayConvention.MODIFIED_FOLLOWING)
                .calendar(CalendarRegistry.defaultRegistry().get("US_SAMPLE"))
                .eom(true)
                .faceValue(1000.0)
                .couponRate(0.05)
                .build();
        List<CashFlow> sched = ScheduleGenerator.generate(spec);
        LocalDate settle = LocalDate.of(2020, 4, 15);
        double cleanTarget = YieldPricer.price(spec, sched, settle, 0.055).cleanPer100();

        int warmup = 10_000;
        int samples = 20_000;
        long[] schedNs = new long[samples];
        long[] priceNs = new long[samples];
        long[] ytmNs = new long[samples];
        double sink = 0;

        for (int i = 0; i < warmup; i++) {
            sink += ScheduleGenerator.generate(spec).size();
            sink += YieldPricer.price(spec, sched, settle, 0.055).cleanPer100();
            sink += YtmSolver.solve(spec, sched, settle, cleanTarget).yieldDecimal();
        }
        for (int i = 0; i < samples; i++) {
            long t0 = System.nanoTime();
            sink += ScheduleGenerator.generate(spec).size();
            long t1 = System.nanoTime();
            sink += YieldPricer.price(spec, sched, settle, 0.055).cleanPer100();
            long t2 = System.nanoTime();
            sink += YtmSolver.solve(spec, sched, settle, cleanTarget).yieldDecimal();
            long t3 = System.nanoTime();
            schedNs[i] = t1 - t0;
            priceNs[i] = t2 - t1;
            ytmNs[i] = t3 - t2;
        }
        printPercentiles("schedule", schedNs);
        printPercentiles("price", priceNs);
        printPercentiles("ytm", ytmNs);
        if (sink == Double.NEGATIVE_INFINITY) {
            System.out.println(sink);
        }
    }

    private static void printPercentiles(String name, long[] ns) {
        java.util.Arrays.sort(ns);
        int n = ns.length;
        System.out.printf(Locale.ROOT, "Latency[%s] (us): p50=%.3f p95=%.3f p99=%.3f%n",
                name, ns[n / 2] / 1000.0, ns[(int) (n * 0.95)] / 1000.0, ns[(int) (n * 0.99)] / 1000.0);
    }

    private static void runBenchThreadsAndScaling() {
        try {
            Path tmp = Files.createTempDirectory("bf_bench_");
            Path f50 = tmp.resolve("s50k.csv");
            Path curve = Path.of("data/sample/curve_sample.csv");
            DataGenerator.generate(f50, 50_000, 42L, 0.02);

            String baseDigest = null;
            for (int t : new int[]{1, 2, 4, 8}) {
                BatchResult r = BatchRunner.run(new BatchConfig(
                        f50, curve, null, tmp.resolve("t" + t), null, t, 8192, false, 0.0));
                if (baseDigest == null) {
                    baseDigest = r.resultsDigest();
                } else if (!baseDigest.equals(r.resultsDigest())) {
                    throw new IllegalStateException("Digest mismatch at threads=" + t);
                }
                double ms = r.totalNs() / 1_000_000.0;
                System.out.printf(Locale.ROOT, "Threads[%d] 50k: total_ms=%.1f rows_per_sec=%.0f price_ms=%.1f write_ms=%.1f%n",
                        t, ms, 50_000.0 / (ms / 1000.0), r.priceNs() / 1e6, r.writeNs() / 1e6);
            }

            int maxT = BatchConfig.defaultThreads();
            Path f100 = tmp.resolve("s100k.csv");
            DataGenerator.generate(f100, 100_000, 42L, 0.02);
            BatchResult r100 = BatchRunner.run(new BatchConfig(
                    f100, curve, null, tmp.resolve("out100"), null, maxT, 8192, false, 0.0));
            System.out.printf(Locale.ROOT,
                    "Scale[100k, T=%d]: total_ms=%.1f (%.0f rows/s) parse=%.1f validate=%.1f price=%.1f write=%.1f heap_mb=%.1f%n",
                    maxT, r100.totalNs() / 1e6, 100_000.0 / (r100.totalNs() / 1e9),
                    r100.parseNs() / 1e6, r100.validateNs() / 1e6, r100.priceNs() / 1e6, r100.writeNs() / 1e6,
                    peakHeapMb());

            Path f1m = tmp.resolve("s1m.csv");
            DataGenerator.generate(f1m, 1_000_000, 42L, 0.02);
            BatchResult r1m = BatchRunner.run(new BatchConfig(
                    f1m, curve, null, tmp.resolve("out1m"), null, maxT, 8192, false, 0.0));
            System.out.printf(Locale.ROOT,
                    "Scale[1M,   T=%d]: total_ms=%.1f (%.0f rows/s) parse=%.1f validate=%.1f price=%.1f write=%.1f heap_mb=%.1f%n",
                    maxT, r1m.totalNs() / 1e6, 1_000_000.0 / (r1m.totalNs() / 1e9),
                    r1m.parseNs() / 1e6, r1m.validateNs() / 1e6, r1m.priceNs() / 1e6, r1m.writeNs() / 1e6,
                    peakHeapMb());
        } catch (IOException ex) {
            throw new IllegalStateException("Benchmark failed", ex);
        }
    }

    private static double peakHeapMb() {
        long max = 0;
        for (java.lang.management.MemoryPoolMXBean pool : java.lang.management.ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() == java.lang.management.MemoryType.HEAP && pool.getPeakUsage() != null) {
                max += pool.getPeakUsage().getUsed();
            }
        }
        return max / (1024.0 * 1024.0);
    }

    private static int runSchedule(String[] args) {
        Map<String, String> opts = parseFlags(args, 1);
        if (opts.containsKey("help") || opts.containsKey("h")) {
            printScheduleUsage();
            return 0;
        }

        ScheduleSpec spec = buildSpecFromOpts(opts);
        List<CashFlow> flows = ScheduleGenerator.generate(spec);
        LocalDate settlementDate = (opts.containsKey("settlement") || opts.containsKey("settle")
                || opts.containsKey("trade-date"))
                ? resolveSettlement(opts, spec.calendar(), spec.issueDate())
                : null;

        printScheduleTable(spec, flows, settlementDate);
        return 0;
    }

    private static ScheduleSpec buildSpecFromOpts(Map<String, String> opts) {
        LocalDate issueDate = parseRequiredDate(opts, "issue");
        LocalDate maturityDate = parseRequiredDate(opts, "maturity");
        LocalDate firstCouponDate = opts.containsKey("first-coupon")
                ? LocalDate.parse(opts.get("first-coupon"))
                : null;

        Frequency freq = Frequency.parse(opts.getOrDefault("freq", "SEMI_ANNUAL"));
        DayCount dayCount = DayCountRegistry.defaultRegistry().get(opts.getOrDefault("day-count", "30/360 US"));
        BusinessDayConvention bdc = BusinessDayConvention.parse(opts.getOrDefault("bdc", "MODIFIED_FOLLOWING"));
        HolidayCalendar calendar = CalendarRegistry.defaultRegistry().get(opts.getOrDefault("calendar", "WEEKENDS"));
        boolean eom = parseBoolean(opts.getOrDefault("eom", "false"));
        boolean adjustedAccrual = parseBoolean(opts.getOrDefault("adjusted-accrual", "true"));
        double face = parseDouble(opts.getOrDefault("face", "100.0"), "face_value");
        String couponStr = opts.getOrDefault("coupon-pct", opts.getOrDefault("coupon", "5.0"));
        double couponPct = parseDouble(couponStr, "coupon_rate_pct");
        String rateUnit = opts.getOrDefault("rate-unit", "percent").toLowerCase(Locale.ROOT);
        double couponRate = switch (rateUnit) {
            case "percent" -> couponPct / 100.0;
            case "decimal" -> couponPct;
            default -> throw new IllegalArgumentException("Unsupported rate-unit: " + rateUnit);
        };

        return ScheduleSpec.builder(issueDate, maturityDate)
                .firstCouponDate(firstCouponDate)
                .frequency(freq)
                .dayCount(dayCount)
                .businessDayConvention(bdc)
                .calendar(calendar)
                .eom(eom)
                .faceValue(face)
                .couponRate(couponRate)
                .adjustedAccrual(adjustedAccrual)
                .build();
    }

    private static LocalDate resolveSettlement(Map<String, String> opts, HolidayCalendar calendar, LocalDate fallback) {
        String explicitStr = opts.getOrDefault("settlement", opts.get("settle"));
        LocalDate explicit = explicitStr != null ? LocalDate.parse(explicitStr) : null;
        LocalDate tradeDate = opts.containsKey("trade-date") ? LocalDate.parse(opts.get("trade-date")) : null;
        if (explicit == null && tradeDate == null) {
            return fallback;
        }
        int lag = Integer.parseInt(opts.getOrDefault("lag", "0"));
        return SettlementResolver.resolve(explicit, tradeDate, lag, calendar);
    }

    private static double[] parseShocks(String raw) {
        if (raw == null || raw.isBlank()) {
            return ShockSimulator.DEFAULT_SHOCKS_BP;
        }
        String[] parts = raw.split(",");
        double[] out = new double[parts.length];
        for (int i = 0; i < parts.length; i++) {
            out[i] = parseDouble(parts[i].trim(), "shocks");
        }
        return out;
    }

    private static double parseDouble(String raw, String field) {
        try {
            double v = Double.parseDouble(raw);
            if (!Double.isFinite(v)) {
                throw new PricingException("NON_NUMERIC", field, "Non-finite value: " + raw, "Provide a finite number");
            }
            return v;
        } catch (NumberFormatException ex) {
            throw new PricingException("NON_NUMERIC", field, "Invalid number '" + raw + "'", "Use '.' decimal format");
        }
    }

    private static void printPriceReport(
            ScheduleSpec spec,
            PriceResult res,
            YtmResult ytmResult,
            YieldCurve curve,
            double shiftBp,
            double spreadBp,
            RiskMetrics risk,
            List<ShockRow> shocks) {
        System.out.printf(Locale.ROOT,
                "Bond: issue=%s maturity=%s settle=%s freq=%s dayCount=%s face=%.2f coupon=%.4f%%%n",
                spec.issueDate(), spec.maturityDate(), res.settlementDate(), spec.frequency(),
                spec.dayCount().name(), spec.faceValue(), spec.couponRate() * 100.0);
        if (curve != null) {
            System.out.printf(Locale.ROOT,
                    "Curve: date=%s compounding=%s interp=%s shift=%.2fbp spread=%.2fbp sha256=%s%n",
                    curve.curveDate(), curve.compounding(), curve.interpolator(), shiftBp, spreadBp,
                    curve.sha256().substring(0, 12) + "...");
        } else if (ytmResult != null) {
            System.out.printf(Locale.ROOT,
                    "YTM Solved: %.10f%% (iterations=%d, status=%s, residual=%.3e)%n",
                    ytmResult.yieldDecimal() * 100.0, ytmResult.iterations(), ytmResult.status(), ytmResult.residual());
        } else {
            System.out.printf(Locale.ROOT, "Yield: %.8f%% (f=%d)%n",
                    res.yieldUsed() * 100.0, res.compoundingFrequency());
        }
        System.out.printf(Locale.ROOT,
                "Prices (per 100): Clean=%.8f  Accrued=%.8f  Dirty=%.8f%n",
                res.cleanPer100(), res.accruedPer100(), res.dirtyPer100());
        System.out.printf(Locale.ROOT,
                "Prices (currency): Clean=%.2f  Accrued=%.2f  Dirty=%.2f%n",
                res.cleanCurrency(), res.accruedCurrency(), res.dirtyCurrency());

        String label = risk.effective() ? "Effective " : "";
        String macStr = Double.isNaN(risk.macaulayDurationYears())
                ? "N/A"
                : String.format(Locale.ROOT, "%.6f yr", risk.macaulayDurationYears());
        String elastStr = risk.priceYieldElasticity().defined()
                ? String.format(Locale.ROOT, "%.6f", risk.priceYieldElasticity().value())
                : (risk.priceYieldElasticity().warningCode() != null
                    ? risk.priceYieldElasticity().warningCode()
                    : "N/A");
        System.out.printf(Locale.ROOT,
                "Risk: Macaulay=%s  %sModDur=%.6f yr  %sConvexity=%.6f yr^2  %sDV01(100)=%.6f  %sDV01(curr)=%.4f  Elasticity=%s%n",
                macStr, label, risk.modifiedDurationYears(), label, risk.convexityYearsSquared(),
                label, risk.dv01Per100(), label, risk.dv01Currency(), elastStr);

        System.out.println("\nCash-Flow Table:");
        System.out.println("--------------------------------------------------------------------------------");
        System.out.printf(Locale.ROOT, "%-6s %-12s %12s %10s %12s %12s %12s%n",
                "Period", "PayDate", "CashFlow", "Tau", "DF", "PV(curr)", "PV(100)");
        System.out.println("--------------------------------------------------------------------------------");
        for (CashFlowPv pv : res.cashFlowPvs()) {
            System.out.printf(Locale.ROOT, "%-6d %-12s %12.4f %10.6f %12.8f %12.4f %12.6f%n",
                    pv.periodIndex(), pv.paymentDate(), pv.cashFlowAmount(), pv.tauPeriods(),
                    pv.discountFactor(), pv.pvCurrency(), pv.pvPer100());
        }

        System.out.println("\nYield Shock Table (per 100):");
        System.out.println("----------------------------------------------------------------------------------------------------");
        System.out.printf(Locale.ROOT, "%8s %12s %12s %10s %9s %12s %12s %10s %10s%n",
                "ShockBp", "BaseClean", "FullReprice", "AbsChg", "PctChg%", "DurEst", "DurConvEst", "DurErr", "D+CErr");
        System.out.println("----------------------------------------------------------------------------------------------------");
        for (ShockRow sr : shocks) {
            System.out.printf(Locale.ROOT, "%8.1f %12.6f %12.6f %10.6f %9.4f %12.6f %12.6f %10.6f %10.6f%n",
                    sr.shockBp(), sr.baseCleanPer100(), sr.shockedCleanPer100(), sr.absChangePer100(),
                    sr.pctChange(), sr.durationEstCleanPer100(), sr.durationConvexityEstCleanPer100(),
                    sr.durationError(), sr.durationConvexityError());
        }
    }

    private static void printScheduleTable(ScheduleSpec spec, List<CashFlow> flows, LocalDate settlementDate) {
        System.out.printf(Locale.ROOT,
                "Schedule: issue=%s maturity=%s freq=%s dayCount=%s bdc=%s cal=%s eom=%s adjAccrual=%s face=%.2f coupon=%.4f%%%n",
                spec.issueDate(), spec.maturityDate(), spec.frequency(), spec.dayCount().name(),
                spec.businessDayConvention(), spec.calendar().name(), spec.eom(), spec.adjustedAccrual(),
                spec.faceValue(), spec.couponRate() * 100.0);
        if (settlementDate != null) {
            System.out.printf(Locale.ROOT, "Settlement: %s%n", settlementDate);
        }
        System.out.println("-----------------------------------------------------------------------------------------------");
        System.out.printf(Locale.ROOT, "%-6s %-12s %-12s %-12s %10s %12s %12s %12s%n",
                "Period", "AccStart", "AccEnd", "PayDate", "DCF", "Coupon", "Principal", "Total");
        System.out.println("-----------------------------------------------------------------------------------------------");
        for (CashFlow cf : flows) {
            System.out.printf(Locale.ROOT, "%-6d %-12s %-12s %-12s %10.6f %12.4f %12.2f %12.4f%n",
                    cf.periodIndex(), cf.accrualStart(), cf.accrualEnd(), cf.paymentDate(),
                    cf.accrualFraction(), cf.couponAmount(), cf.principalAmount(), cf.totalAmount());
        }
        System.out.println("-----------------------------------------------------------------------------------------------");
        System.out.printf(Locale.ROOT, "Total periods: %d%n", flows.size());
    }

    private static Map<String, String> parseFlags(String[] args, int startIdx) {
        Map<String, String> map = new HashMap<>();
        for (int i = startIdx; i < args.length; i++) {
            String arg = args[i];
            if (!arg.startsWith("--")) {
                throw new IllegalArgumentException("Unexpected argument: " + arg);
            }
            String body = arg.substring(2);
            int eq = body.indexOf('=');
            if (eq >= 0) {
                map.put(body.substring(0, eq).toLowerCase(Locale.ROOT), body.substring(eq + 1));
            } else if (i + 1 < args.length && !args[i + 1].startsWith("--")) {
                map.put(body.toLowerCase(Locale.ROOT), args[++i]);
            } else {
                map.put(body.toLowerCase(Locale.ROOT), "true");
            }
        }
        return map;
    }

    private static LocalDate parseRequiredDate(Map<String, String> opts, String key) {
        String val = opts.get(key);
        if (val == null || val.isBlank()) {
            throw new IllegalArgumentException("Missing required flag --" + key);
        }
        return LocalDate.parse(val.trim());
    }

    private static boolean parseBoolean(String val) {
        return switch (val.trim().toLowerCase(Locale.ROOT)) {
            case "true", "1", "yes", "y" -> true;
            case "false", "0", "no", "n" -> false;
            default -> throw new IllegalArgumentException("Invalid boolean value: " + val);
        };
    }

    private static void printUsage() {
        System.out.println("Usage: bondforge <command> [options]");
        System.out.println("Commands: selfcheck, schedule, price, elasticity, bench, version, help");
    }

    private static void printScheduleUsage() {
        System.out.println("Usage: bondforge schedule --issue yyyy-MM-dd --maturity yyyy-MM-dd [options]");
    }

    private static void printPriceUsage() {
        System.out.println("Usage: bondforge price --issue yyyy-MM-dd --maturity yyyy-MM-dd [--settle yyyy-MM-dd] (--yield-pct Y | --clean-price P | --curve FILE) [options]");
    }
}
