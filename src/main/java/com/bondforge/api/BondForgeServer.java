package com.bondforge.api;

import com.bondforge.audit.EngineInfo;
import com.bondforge.batch.BatchConfig;
import com.bondforge.batch.BatchResult;
import com.bondforge.batch.BatchRunner;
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
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * Thin, Spring-free HTTP API and single-page UI server using JDK's {@link HttpServer}.
 */
public final class BondForgeServer implements AutoCloseable {

    public static final int MAX_BATCH_BYTES = 20 * 1024 * 1024;
    public static final int MAX_PRICE_BYTES = 1024 * 1024;
    private static final long RUN_RETENTION_MINUTES = 30L;
    private static final Pattern UUID_PATTERN = Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");
    private static final Set<String> ALLOWED_DOWNLOADS = Set.of("priced_bonds.csv", "rejected_records.csv", "warnings.csv");

    private final HttpServer server;
    private final ExecutorService workerPool;
    private final ScheduledExecutorService reaper;
    private final CalendarRegistry calendars = CalendarRegistry.defaultRegistry();
    private final DayCountRegistry dayCounts = DayCountRegistry.defaultRegistry();
    private final Map<String, BatchRunEntry> runs = new ConcurrentHashMap<>();
    private final AtomicReference<String> lastDigest = new AtomicReference<>("");
    private final byte[] indexHtmlBytes;

    private record BatchRunEntry(Path outDir, Path tempRoot, Instant createdAt) {
    }

    public BondForgeServer(int port) throws IOException {
        this.indexHtmlBytes = loadIndexHtml();
        this.server = HttpServer.create(new InetSocketAddress(port), 0);
        this.workerPool = Executors.newFixedThreadPool(Math.max(4, Runtime.getRuntime().availableProcessors()));
        this.reaper = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "bondforge-api-reaper");
            t.setDaemon(true);
            return t;
        });
        this.server.setExecutor(workerPool);
        this.server.createContext("/", this::handleRequest);
        this.reaper.scheduleAtFixedRate(this::cleanupExpiredRuns, 5, 5, TimeUnit.MINUTES);
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public void start() {
        server.start();
    }

    @Override
    public void close() {
        server.stop(0);
        workerPool.shutdownNow();
        reaper.shutdownNow();
        for (BatchRunEntry entry : runs.values()) {
            deleteRecursively(entry.tempRoot());
        }
        runs.clear();
    }

    private void handleRequest(HttpExchange ex) throws IOException {
        String method = ex.getRequestMethod().toUpperCase(Locale.ROOT);
        String path = ex.getRequestURI().getPath();
        try {
            if ("GET".equals(method) && "/".equals(path)) {
                sendBytes(ex, 200, "text/html; charset=utf-8", indexHtmlBytes);
            } else if ("GET".equals(method) && "/api/health".equals(path)) {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("status", "UP");
                body.put("version", EngineInfo.VERSION);
                sendJson(ex, 200, body);
            } else if ("GET".equals(method) && "/api/about".equals(path)) {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("version", EngineInfo.VERSION);
                body.put("summary", EngineInfo.summary());
                body.put("last_digest", lastDigest.get());
                sendJson(ex, 200, body);
            } else if ("GET".equals(method) && "/api/curves".equals(path)) {
                List<String> names = listAllowedCurves();
                List<Map<String, Object>> details = new ArrayList<>(names.size());
                for (String name : names) {
                    YieldCurve yc = YieldCurve.loadCsv(resolveSampleCurve(name));
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("name", name);
                    item.put("curve_date", yc.curveDate().toString());
                    details.add(item);
                }
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("curves", names);
                body.put("curve_details", details);
                sendJson(ex, 200, body);
            } else if ("POST".equals(method) && "/api/price".equals(path)) {
                handlePrice(ex);
            } else if ("POST".equals(method) && "/api/batch".equals(path)) {
                handleBatch(ex);
            } else if ("GET".equals(method) && path.startsWith("/api/batch/")) {
                handleBatchDownload(ex, path);
            } else {
                sendError(ex, 404, "NOT_FOUND", "path", "Route not found: " + path,
                        "Use /, /api/health, /api/price, or /api/batch");
            }
        } catch (PricingException pex) {
            sendError(ex, 400, pex.errorCode(), pex.field(), pex.getMessage(), pex.suggestion());
        } catch (FileValidationException fex) {
            sendError(ex, 400, fex.code(), "file", fex.getMessage(), "Verify CSV headers, encoding, and data rows");
        } catch (IllegalArgumentException | DateTimeParseException bad) {
            sendError(ex, 400, "INVALID_REQUEST", "request", bad.getMessage(),
                    "Check JSON syntax, field names, and ISO-8601 date formats (YYYY-MM-DD)");
        } catch (PayloadTooLargeException big) {
            sendError(ex, 413, "PAYLOAD_TOO_LARGE", "body", big.getMessage(), "Reduce request body below 20 MB");
        } catch (Throwable unexpected) {
            sendError(ex, 500, "INTERNAL_ERROR", "", "Unexpected internal server error", "Retry or inspect server logs");
        }
    }

    private void handlePrice(HttpExchange ex) throws IOException {
        byte[] raw = readBodyBounded(ex, MAX_PRICE_BYTES);
        String json = new String(raw, StandardCharsets.UTF_8);
        Map<String, Object> req = JsonCodec.parseObject(json);

        LocalDate issue = requireDate(req, "issue", "issue_date");
        LocalDate maturity = requireDate(req, "maturity", "maturity_date");
        LocalDate firstCpn = optionalDate(req, "first_coupon", "first_coupon_date");
        Frequency freq = Frequency.parse(strOpt(req, "freq", "frequency", "SEMI_ANNUAL"));
        DayCount dc = dayCounts.get(strOpt(req, "day_count", "dc", "30/360 US"));
        BusinessDayConvention bdc = BusinessDayConvention.parse(strOpt(req, "bdc", "business_day_convention", "MODIFIED_FOLLOWING"));
        HolidayCalendar cal = calendars.get(strOpt(req, "calendar", "cal", "WEEKENDS"));
        boolean eom = boolOpt(req, "eom", false);
        double face = doubleOpt(req, "face", "face_value", 100.0);
        double couponPct = doubleOpt(req, "coupon_pct", "coupon_rate_pct", 5.0);
        int zeroFreq = (int) doubleOpt(req, "zero_freq", "zero_compounding_freq", YieldPricer.DEFAULT_ZERO_COMPOUNDING_FREQ);

        ScheduleSpec spec = ScheduleSpec.builder(issue, maturity)
                .firstCouponDate(firstCpn)
                .frequency(freq)
                .dayCount(dc)
                .businessDayConvention(bdc)
                .calendar(cal)
                .eom(eom)
                .faceValue(face)
                .couponRate(couponPct / 100.0)
                .build();
        List<CashFlow> schedule = ScheduleGenerator.generate(spec);
        LocalDate settlement = resolveSettlement(req, cal, issue);
        double[] shocks = parseShocks(req.get("shocks"));

        boolean hasYield = req.containsKey("yield_pct") && req.get("yield_pct") != null;
        boolean hasClean = req.containsKey("clean_price") && req.get("clean_price") != null;
        boolean hasCurve = req.containsKey("curve_file") && req.get("curve_file") != null && !String.valueOf(req.get("curve_file")).isBlank();
        int modeCount = (hasYield ? 1 : 0) + (hasClean ? 1 : 0) + (hasCurve ? 1 : 0);
        if (modeCount != 1) {
            throw new PricingException("MISSING_PRICING_MODE", "mode",
                    "Specify exactly one of yield_pct, clean_price, or curve_file",
                    "Provide yield_pct, clean_price, or a curve file name from data/sample");
        }

        PriceResult priceResult;
        RiskMetrics risk;
        List<ShockRow> shockRows;
        YtmResult ytmResult = null;
        YieldCurve curve = null;
        double shiftBp = 0.0;
        double spreadBp = 0.0;

        if (hasYield) {
            double yieldDec = asDouble(req.get("yield_pct"), "yield_pct") / 100.0;
            priceResult = YieldPricer.price(spec, schedule, settlement, yieldDec, zeroFreq);
            risk = RiskCalculator.computeAnalytic(spec, priceResult);
            shockRows = ShockSimulator.simulateYieldShocks(spec, schedule, settlement, yieldDec, zeroFreq, shocks);
        } else if (hasClean) {
            double cleanTarget = asDouble(req.get("clean_price"), "clean_price");
            ytmResult = YtmSolver.solve(spec, schedule, settlement, cleanTarget, zeroFreq, YtmSolver.DEFAULT_MAX_ITERATIONS);
            if (ytmResult.status() != SolverStatus.OK) {
                throw new PricingException(ytmResult.status().name(), "clean_price",
                        "YTM solver returned status " + ytmResult.status() + " for clean price " + cleanTarget,
                        "Check clean price > 0 and within valid bond price range");
            }
            priceResult = YieldPricer.price(spec, schedule, settlement, ytmResult.yieldDecimal(), zeroFreq);
            risk = RiskCalculator.computeAnalytic(spec, priceResult);
            shockRows = ShockSimulator.simulateYieldShocks(spec, schedule, settlement, ytmResult.yieldDecimal(), zeroFreq, shocks);
        } else {
            Path curvePath = resolveSampleCurve(String.valueOf(req.get("curve_file")));
            Interpolator interp = req.get("interp") != null ? Interpolator.parse(String.valueOf(req.get("interp"))) : null;
            curve = YieldCurve.loadCsv(curvePath, interp);
            shiftBp = doubleOpt(req, "shift_bp", "shiftBp", 0.0);
            spreadBp = doubleOpt(req, "spread_bp", "spreadBp", 0.0);
            priceResult = CurvePricer.price(spec, schedule, settlement, curve, shiftBp, spreadBp);
            risk = RiskCalculator.computeEffective(spec, schedule, settlement, curve, shiftBp, spreadBp);
            shockRows = ShockSimulator.simulateCurveShocks(spec, schedule, settlement, curve, shiftBp, spreadBp, shocks);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("settlement_date", settlement.toString());
        out.put("clean_per_100", priceResult.cleanPer100());
        out.put("dirty_per_100", priceResult.dirtyPer100());
        out.put("accrued_per_100", priceResult.accruedPer100());
        out.put("clean_currency", priceResult.cleanCurrency());
        out.put("dirty_currency", priceResult.dirtyCurrency());
        out.put("accrued_currency", priceResult.accruedCurrency());
        out.put("yield_pct", Double.isFinite(priceResult.yieldUsed()) ? priceResult.yieldUsed() * 100.0 : null);
        if (ytmResult != null) {
            Map<String, Object> ytmMap = new LinkedHashMap<>();
            ytmMap.put("yield_pct", ytmResult.yieldDecimal() * 100.0);
            ytmMap.put("iterations", ytmResult.iterations());
            ytmMap.put("status", ytmResult.status().name());
            out.put("ytm", ytmMap);
        }
        if (curve != null) {
            Map<String, Object> curveMap = new LinkedHashMap<>();
            curveMap.put("curve_date", curve.curveDate().toString());
            curveMap.put("interpolator", curve.interpolator().name());
            curveMap.put("sha256", curve.sha256());
            curveMap.put("shift_bp", shiftBp);
            curveMap.put("spread_bp", spreadBp);
            out.put("curve", curveMap);
        }

        Map<String, Object> riskMap = new LinkedHashMap<>();
        riskMap.put("effective", risk.effective());
        riskMap.put("macaulay_duration_years", risk.macaulayDurationYears());
        riskMap.put("modified_duration_years", risk.modifiedDurationYears());
        riskMap.put("convexity_years_squared", risk.convexityYearsSquared());
        riskMap.put("dv01_per_100", risk.dv01Per100());
        riskMap.put("dv01_currency", risk.dv01Currency());
        riskMap.put("elasticity_defined", risk.priceYieldElasticity().defined());
        riskMap.put("price_yield_elasticity", risk.priceYieldElasticity().defined()
                ? risk.priceYieldElasticity().value() : null);
        out.put("risk", riskMap);

        List<Map<String, Object>> cfList = new ArrayList<>(priceResult.cashFlowPvs().size());
        for (CashFlowPv pv : priceResult.cashFlowPvs()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("period", pv.periodIndex());
            m.put("payment_date", pv.paymentDate().toString());
            m.put("cash_flow", pv.cashFlowAmount());
            m.put("tau", pv.tauPeriods());
            m.put("df", pv.discountFactor());
            m.put("pv_currency", pv.pvCurrency());
            m.put("pv_per_100", pv.pvPer100());
            cfList.add(m);
        }
        out.put("cash_flows", cfList);

        List<Map<String, Object>> shockList = new ArrayList<>(shockRows.size());
        for (ShockRow sr : shockRows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("shock_bp", sr.shockBp());
            m.put("base_clean", sr.baseCleanPer100());
            m.put("shocked_clean", sr.shockedCleanPer100());
            m.put("abs_change", sr.absChangePer100());
            m.put("pct_change", sr.pctChange());
            m.put("dur_est", sr.durationEstCleanPer100());
            m.put("dur_conv_est", sr.durationConvexityEstCleanPer100());
            m.put("dur_error", sr.durationError());
            m.put("dur_conv_error", sr.durationConvexityError());
            shockList.add(m);
        }
        out.put("shocks", shockList);
        sendJson(ex, 200, out);
    }

    private void handleBatch(HttpExchange ex) throws IOException {
        byte[] raw = readBodyBounded(ex, MAX_BATCH_BYTES);
        if (raw.length == 0) {
            throw new FileValidationException("EMPTY_FILE", "Request body is empty");
        }
        Map<String, String> query = parseQuery(ex.getRequestURI().getRawQuery());
        Path curvePath = null;
        if (query.containsKey("curve") && !query.get("curve").isBlank()) {
            curvePath = resolveSampleCurve(query.get("curve"));
        } else if (Files.exists(Path.of("data/sample/curve_sample.csv"))) {
            curvePath = Path.of("data/sample/curve_sample.csv");
        }
        double shiftBp = query.containsKey("shift_bp") ? Double.parseDouble(query.get("shift_bp")) : 0.0;

        Path tempRoot = Files.createTempDirectory("bondforge-api-");
        Path inputCsv = tempRoot.resolve("input.csv");
        Path outDir = tempRoot.resolve("out");
        Files.write(inputCsv, raw);

        BatchResult res;
        try {
            BatchConfig cfg = new BatchConfig(
                    inputCsv, curvePath, null, outDir, null,
                    BatchConfig.defaultThreads(), BatchConfig.DEFAULT_CHUNK_SIZE, false, shiftBp);
            res = BatchRunner.run(cfg);
        } catch (Throwable t) {
            deleteRecursively(tempRoot);
            throw t;
        }

        String runId = UUID.randomUUID().toString();
        runs.put(runId, new BatchRunEntry(outDir, tempRoot, Instant.now()));
        lastDigest.set(res.resultsDigest());

        Map<String, Long> rejCounts = new LinkedHashMap<>();
        List<Map<String, Object>> firstRejected = readRejectedAndHistogram(outDir.resolve("rejected_records.csv"), 25, rejCounts);
        List<Map<String, Object>> histogram = rejCounts.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                .map(e -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("code", e.getKey());
                    m.put("count", e.getValue());
                    return m;
                })
                .toList();

        Map<String, Object> timings = new LinkedHashMap<>();
        timings.put("parse_ms", res.parseNs() / 1e6);
        timings.put("validate_ms", res.validateNs() / 1e6);
        timings.put("price_ms", res.priceNs() / 1e6);
        timings.put("write_ms", res.writeNs() / 1e6);
        timings.put("total_ms", res.totalNs() / 1e6);

        Map<String, Object> downloads = new LinkedHashMap<>();
        downloads.put("priced", "/api/batch/" + runId + "/priced_bonds.csv");
        downloads.put("rejected", "/api/batch/" + runId + "/rejected_records.csv");
        downloads.put("warnings", "/api/batch/" + runId + "/warnings.csv");

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("run_id", runId);
        out.put("total_rows", res.totalRows());
        out.put("priced_clean", res.pricedCleanCount());
        out.put("priced_with_warnings", res.pricedWithWarningsCount());
        out.put("rejected", res.rejectedCount());
        out.put("results_digest", res.resultsDigest());
        out.put("timings_ms", timings);
        out.put("first_rejected", firstRejected);
        out.put("rejection_histogram", histogram);
        out.put("downloads", downloads);
        sendJson(ex, 200, out);
    }

    private void handleBatchDownload(HttpExchange ex, String path) throws IOException {
        String rest = path.substring("/api/batch/".length());
        String[] parts = rest.split("/", -1);
        if (parts.length != 2) {
            sendError(ex, 404, "NOT_FOUND", "path", "Invalid download path", "Use /api/batch/<run_id>/<filename>");
            return;
        }
        String runId = parts[0];
        String filename = parts[1];
        if (!UUID_PATTERN.matcher(runId).matches() || !ALLOWED_DOWNLOADS.contains(filename)) {
            sendError(ex, 404, "NOT_FOUND", "path", "File not found", "Check run_id and filename");
            return;
        }
        BatchRunEntry entry = runs.get(runId);
        if (entry == null) {
            sendError(ex, 404, "NOT_FOUND", "run_id", "Batch run expired or not found", "Re-run the batch");
            return;
        }
        Path target = entry.outDir().resolve(filename).normalize();
        if (!target.startsWith(entry.outDir().normalize()) || !Files.isRegularFile(target)) {
            sendError(ex, 404, "NOT_FOUND", "file", "File not available", "Check batch run status");
            return;
        }
        byte[] bytes = Files.readAllBytes(target);
        ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + filename + "\"");
        sendBytes(ex, 200, "text/csv; charset=utf-8", bytes);
    }

    private static List<Map<String, Object>> readRejectedAndHistogram(
            Path rejCsv, int limit, Map<String, Long> histogram) throws IOException {
        List<Map<String, Object>> rows = new ArrayList<>();
        if (!Files.isRegularFile(rejCsv)) {
            return rows;
        }
        CSVFormat fmt = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).build();
        try (Reader r = Files.newBufferedReader(rejCsv, StandardCharsets.UTF_8);
             CSVParser p = fmt.parse(r)) {
            for (CSVRecord rec : p) {
                String code = rec.get("code");
                histogram.merge(code, 1L, Long::sum);
                if (rows.size() < limit) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("row_number", rec.get("row_number"));
                    m.put("bond_id", rec.get("bond_id"));
                    m.put("error_code", code);
                    m.put("field", rec.get("field"));
                    m.put("message", rec.get("message"));
                    m.put("suggestion", rec.get("suggestion"));
                    rows.add(m);
                }
            }
        }
        return rows;
    }

    private static List<String> listAllowedCurves() throws IOException {
        Path base = Path.of("data/sample").toAbsolutePath().normalize();
        if (!Files.isDirectory(base)) {
            return List.of();
        }
        try (var stream = Files.list(base)) {
            return stream
                    .filter(Files::isRegularFile)
                    .map(p -> p.getFileName().toString())
                    .filter(name -> name.toLowerCase(Locale.ROOT).contains("curve") && name.endsWith(".csv"))
                    .sorted()
                    .toList();
        }
    }

    private static Path resolveSampleCurve(String rawName) throws IOException {
        String name = rawName.trim();
        if (name.contains("/") || name.contains("\\") || name.contains("..")) {
            throw new PricingException("INVALID_CURVE_FILE", "curve_file",
                    "Curve file must be a file name inside data/sample, got: " + name,
                    "Use an allowlisted curve file such as curve_sample.csv");
        }
        if (!listAllowedCurves().contains(name)) {
            throw new PricingException("CURVE_FILE_NOT_FOUND", "curve_file",
                    "Curve file not in data/sample allowlist: " + name,
                    "Choose a curve returned by /api/curves");
        }
        return Path.of("data/sample").toAbsolutePath().normalize().resolve(name).normalize();
    }

    private static LocalDate resolveSettlement(Map<String, Object> req, HolidayCalendar cal, LocalDate issue) {
        LocalDate settle = optionalDate(req, "settle", "settlement_date");
        LocalDate trade = optionalDate(req, "trade_date", "tradeDate");
        Integer lag = req.containsKey("lag") || req.containsKey("settlement_lag")
                ? (int) doubleOpt(req, "lag", "settlement_lag", 0.0)
                : null;
        if (settle == null && trade == null) {
            return issue;
        }
        return SettlementResolver.resolve(settle, trade, lag, cal);
    }

    private static double[] parseShocks(Object raw) {
        if (raw == null) {
            return ShockSimulator.DEFAULT_SHOCKS_BP;
        }
        if (raw instanceof List<?> list && !list.isEmpty()) {
            double[] out = new double[list.size()];
            for (int i = 0; i < list.size(); i++) {
                out[i] = asDouble(list.get(i), "shocks");
            }
            return out;
        }
        String s = String.valueOf(raw).trim();
        if (s.isEmpty()) {
            return ShockSimulator.DEFAULT_SHOCKS_BP;
        }
        String[] parts = s.split(",");
        double[] out = new double[parts.length];
        for (int i = 0; i < parts.length; i++) {
            out[i] = Double.parseDouble(parts[i].trim());
        }
        return out;
    }

    private static LocalDate requireDate(Map<String, Object> req, String k1, String k2) {
        LocalDate d = optionalDate(req, k1, k2);
        if (d == null) {
            throw new PricingException("MISSING_FIELD", k1, "Missing required date field: " + k1,
                    "Provide " + k1 + " in YYYY-MM-DD format");
        }
        return d;
    }

    private static LocalDate optionalDate(Map<String, Object> req, String k1, String k2) {
        Object v = req.containsKey(k1) ? req.get(k1) : req.get(k2);
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : LocalDate.parse(s);
    }

    private static String strOpt(Map<String, Object> req, String k1, String k2, String def) {
        Object v = req.containsKey(k1) ? req.get(k1) : req.get(k2);
        if (v == null) {
            return def;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? def : s;
    }

    private static boolean boolOpt(Map<String, Object> req, String k, boolean def) {
        Object v = req.get(k);
        if (v == null) {
            return def;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        return Boolean.parseBoolean(String.valueOf(v).trim());
    }

    private static double doubleOpt(Map<String, Object> req, String k1, String k2, double def) {
        Object v = req.containsKey(k1) ? req.get(k1) : req.get(k2);
        if (v == null || String.valueOf(v).trim().isEmpty()) {
            return def;
        }
        return asDouble(v, k1);
    }

    private static double asDouble(Object v, String field) {
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(v).trim());
        } catch (NumberFormatException ex) {
            throw new PricingException("INVALID_NUMBER", field, "Invalid numeric value for " + field + ": " + v,
                    "Provide a finite decimal number");
        }
    }

    private static byte[] readBodyBounded(HttpExchange ex, int maxBytes) throws IOException {
        try (InputStream is = ex.getRequestBody();
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int total = 0;
            boolean tooBig = false;
            int n;
            while ((n = is.read(buf)) != -1) {
                total += n;
                if (total > maxBytes) {
                    tooBig = true;
                } else {
                    baos.write(buf, 0, n);
                }
            }
            if (tooBig) {
                throw new PayloadTooLargeException("Request body exceeds limit of " + maxBytes + " bytes");
            }
            return baos.toByteArray();
        }
    }

    private static Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> map = new LinkedHashMap<>();
        if (rawQuery == null || rawQuery.isBlank()) {
            return map;
        }
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                map.put(pair.substring(0, eq), pair.substring(eq + 1));
            }
        }
        return map;
    }

    private void cleanupExpiredRuns() {
        Instant cutoff = Instant.now().minusSeconds(RUN_RETENTION_MINUTES * 60);
        for (Map.Entry<String, BatchRunEntry> e : runs.entrySet()) {
            if (e.getValue().createdAt().isBefore(cutoff)) {
                BatchRunEntry removed = runs.remove(e.getKey());
                if (removed != null) {
                    deleteRecursively(removed.tempRoot());
                }
            }
        }
    }

    private static void deleteRecursively(Path root) {
        try {
            if (Files.exists(root)) {
                try (var walk = Files.walk(root)) {
                    walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                        try {
                            Files.deleteIfExists(p);
                        } catch (IOException ignored) {
                        }
                    });
                }
            }
        } catch (IOException ignored) {
        }
    }

    private static byte[] loadIndexHtml() throws IOException {
        try (InputStream is = BondForgeServer.class.getResourceAsStream("/ui/index.html")) {
            if (is == null) {
                throw new IllegalStateException("Missing embedded resource /ui/index.html");
            }
            return is.readAllBytes();
        }
    }

    private static void sendJson(HttpExchange ex, int status, Map<String, Object> body) throws IOException {
        sendBytes(ex, status, "application/json; charset=utf-8", JsonCodec.stringify(body).getBytes(StandardCharsets.UTF_8));
    }

    private static void sendError(HttpExchange ex, int status, String code, String field, String msg, String suggestion)
            throws IOException {
        Map<String, Object> err = new LinkedHashMap<>();
        err.put("code", code);
        err.put("field", field == null ? "" : field);
        err.put("message", msg == null ? "" : msg);
        err.put("suggestion", suggestion == null ? "" : suggestion);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", err);
        sendJson(ex, status, body);
    }

    private static void sendBytes(HttpExchange ex, int status, String contentType, byte[] bytes) throws IOException {
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static final class PayloadTooLargeException extends RuntimeException {
        PayloadTooLargeException(String msg) {
            super(msg);
        }
    }
}
