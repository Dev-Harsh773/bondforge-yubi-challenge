package com.bondforge.api;

import com.bondforge.batch.BatchConfig;
import com.bondforge.batch.BatchResult;
import com.bondforge.batch.BatchRunner;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApiServerTest {

    private static BondForgeServer server;
    private static HttpClient client;
    private static String baseUrl;

    @TempDir
    Path tempDir;

    @BeforeAll
    static void startServer() throws IOException {
        server = new BondForgeServer(0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.port();
        client = HttpClient.newHttpClient();
    }

    @AfterAll
    static void stopServer() {
        if (server != null) {
            server.close();
        }
    }

    private static HttpResponse<String> get(String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + path)).GET().build();
        return client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static HttpResponse<String> postJson(String path, String body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        return client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static HttpResponse<String> postCsv(String path, byte[] body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Content-Type", "text/csv")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        return client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    @Test
    void healthEndpointReturnsUpAndVersion() throws Exception {
        HttpResponse<String> res = get("/api/health");
        assertEquals(200, res.statusCode());
        Map<String, Object> m = JsonCodec.parseObject(res.body());
        assertEquals("UP", m.get("status"));
        assertEquals("1.0.0", m.get("version"));
    }

    @Test
    void rootServesStaticHtmlPage() throws Exception {
        HttpResponse<String> res = get("/");
        assertEquals(200, res.statusCode());
        assertTrue(res.headers().firstValue("Content-Type").orElse("").contains("text/html"));
        assertTrue(res.body().contains("BondForge — Fixed-Income Analytics"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void priceParBondMatchesCliValues() throws Exception {
        String body = """
                {"issue":"2020-01-15","maturity":"2025-01-15","settle":"2020-01-15",
                 "face":100,"coupon_pct":5.0,"freq":"SEMI_ANNUAL","day_count":"ACT/ACT ICMA",
                 "bdc":"UNADJUSTED","calendar":"WEEKENDS","eom":false,"yield_pct":5.0}
                """;
        HttpResponse<String> res = postJson("/api/price", body);
        assertEquals(200, res.statusCode());
        Map<String, Object> m = JsonCodec.parseObject(res.body());
        assertEquals(100.0, ((Number) m.get("clean_per_100")).doubleValue(), 1e-8);
        Map<String, Object> risk = (Map<String, Object>) m.get("risk");
        assertEquals(4.376032, ((Number) risk.get("modified_duration_years")).doubleValue(), 1e-5);
        assertFalse((Boolean) risk.get("effective"));
    }

    @Test
    void priceZeroCouponMatchesClosedForm() throws Exception {
        String body = """
                {"issue":"2020-01-15","maturity":"2025-01-15","settle":"2020-01-15",
                 "face":100,"coupon_pct":0.0,"freq":"ZERO","day_count":"30/360 US",
                 "bdc":"UNADJUSTED","calendar":"WEEKENDS","eom":false,"yield_pct":4.0}
                """;
        HttpResponse<String> res = postJson("/api/price", body);
        assertEquals(200, res.statusCode());
        Map<String, Object> m = JsonCodec.parseObject(res.body());
        assertEquals(82.19271068, ((Number) m.get("clean_per_100")).doubleValue(), 1e-8);
    }

    @Test
    @SuppressWarnings("unchecked")
    void cleanPriceToYtmRoundTrip() throws Exception {
        String body1 = """
                {"issue":"2020-01-15","maturity":"2025-01-15","settle":"2020-01-15",
                 "face":100,"coupon_pct":5.0,"freq":"SEMI_ANNUAL","day_count":"ACT/ACT ICMA",
                 "bdc":"UNADJUSTED","calendar":"WEEKENDS","clean_price":95.0}
                """;
        HttpResponse<String> res1 = postJson("/api/price", body1);
        assertEquals(200, res1.statusCode());
        Map<String, Object> m1 = JsonCodec.parseObject(res1.body());
        Map<String, Object> ytm = (Map<String, Object>) m1.get("ytm");
        assertEquals("OK", ytm.get("status"));
        double solvedYieldPct = ((Number) ytm.get("yield_pct")).doubleValue();

        String body2 = String.format(Locale.ROOT, """
                {"issue":"2020-01-15","maturity":"2025-01-15","settle":"2020-01-15",
                 "face":100,"coupon_pct":5.0,"freq":"SEMI_ANNUAL","day_count":"ACT/ACT ICMA",
                 "bdc":"UNADJUSTED","calendar":"WEEKENDS","yield_pct":%.12f}
                """, solvedYieldPct);
        HttpResponse<String> res2 = postJson("/api/price", body2);
        assertEquals(200, res2.statusCode());
        Map<String, Object> m2 = JsonCodec.parseObject(res2.body());
        assertEquals(95.0, ((Number) m2.get("clean_per_100")).doubleValue(), 1e-8);
    }

    @Test
    @SuppressWarnings("unchecked")
    void curvePricingReturnsEffectiveRiskAndCurveMetadata() throws Exception {
        String body = """
                {"issue":"2024-01-15","maturity":"2029-01-15","settle":"2025-01-15",
                 "face":100,"coupon_pct":5.0,"freq":"SEMI_ANNUAL","day_count":"ACT/365F",
                 "bdc":"MODIFIED_FOLLOWING","calendar":"WEEKENDS","curve_file":"curve_sample.csv",
                 "shift_bp":10.0,"spread_bp":25.0}
                """;
        HttpResponse<String> res = postJson("/api/price", body);
        assertEquals(200, res.statusCode());
        Map<String, Object> m = JsonCodec.parseObject(res.body());
        Map<String, Object> risk = (Map<String, Object>) m.get("risk");
        assertTrue((Boolean) risk.get("effective"));
        Map<String, Object> curve = (Map<String, Object>) m.get("curve");
        assertNotNull(curve.get("sha256"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void badInputsReturn400CodedErrorsWithNoStackTrace() throws Exception {
        List<String> badBodies = List.of(
                """
                {"issue":"2020-01-15","maturity":"2025-01-15","settle":"2026-01-15",
                 "face":100,"coupon_pct":5.0,"yield_pct":5.0}
                """,
                """
                {"issue":"2020-01-15","maturity":"2025-01-15","settle":"2020-01-15",
                 "face":100,"coupon_pct":5.0,"clean_price":0.0}
                """,
                "{not valid json",
                """
                {"maturity":"2025-01-15","yield_pct":5.0}
                """
        );
        for (String b : badBodies) {
            HttpResponse<String> res = postJson("/api/price", b);
            assertEquals(400, res.statusCode());
            assertFalse(res.body().contains("at com.bondforge"), "Must never leak stack trace");
            Map<String, Object> err = (Map<String, Object>) JsonCodec.parseObject(res.body()).get("error");
            assertNotNull(err.get("code"));
            assertFalse(String.valueOf(err.get("message")).isBlank());
        }
    }

    @Test
    void oversizedBatchBodyRejectedWith413() throws Exception {
        byte[] tooBig = new byte[BondForgeServer.MAX_BATCH_BYTES + 1024];
        Arrays.fill(tooBig, (byte) 'a');
        HttpResponse<String> res = postCsv("/api/batch", tooBig);
        assertEquals(413, res.statusCode());
    }

    @Test
    void batchViaApiMatchesCliDigest() throws Exception {
        Path sample = Path.of("data/sample/bonds_sample.csv");
        byte[] csvBytes = Files.readAllBytes(sample);
        HttpResponse<String> res = postCsv("/api/batch", csvBytes);
        assertEquals(200, res.statusCode());
        Map<String, Object> m = JsonCodec.parseObject(res.body());
        assertEquals(47L, ((Number) m.get("total_rows")).longValue());
        assertEquals(22L, ((Number) m.get("priced_clean")).longValue());
        assertEquals(7L, ((Number) m.get("priced_with_warnings")).longValue());
        assertEquals(18L, ((Number) m.get("rejected")).longValue());

        BatchResult cliRes = BatchRunner.run(new BatchConfig(
                sample, Path.of("data/sample/curve_sample.csv"), null, tempDir.resolve("cli_out"),
                null, BatchConfig.defaultThreads(), BatchConfig.DEFAULT_CHUNK_SIZE, false, 0.0));
        assertEquals(cliRes.resultsDigest(), m.get("results_digest"));
    }

    @Test
    void concurrentBatchRequestsBothSucceedWithSameDigest() throws Exception {
        byte[] csvBytes = Files.readAllBytes(Path.of("data/sample/bonds_sample.csv"));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<HttpResponse<String>> call = () -> postCsv("/api/batch", csvBytes);
            List<Future<HttpResponse<String>>> futs = pool.invokeAll(List.of(call, call));
            HttpResponse<String> r1 = futs.get(0).get();
            HttpResponse<String> r2 = futs.get(1).get();
            assertEquals(200, r1.statusCode());
            assertEquals(200, r2.statusCode());
            assertEquals(JsonCodec.parseObject(r1.body()).get("results_digest"),
                    JsonCodec.parseObject(r2.body()).get("results_digest"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void pathTraversalAndUnknownRoutesReturn404() throws Exception {
        assertEquals(404, get("/api/batch/../pom.xml").statusCode());
        assertEquals(404, get("/api/batch/00000000-0000-0000-0000-000000000000/priced_bonds.csv").statusCode());
        assertEquals(404, get("/api/batch/not-a-uuid/priced_bonds.csv").statusCode());
        HttpResponse<String> unk = get("/api/does-not-exist");
        assertEquals(404, unk.statusCode());
        assertTrue(unk.body().contains("NOT_FOUND"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void xssAndCsvInjectionPayloadsInBondIdHandledSafely() throws Exception {
        String csv = "bond_id,face_value,coupon_rate_pct,issue_date,maturity_date,settlement_date,market_yield_pct\n"
                + "\"<script>alert(1)</script>\",100,5.0,2020-01-15,2025-01-15,2020-01-15,5.0\n"
                + "=1+1,100,5.0,2020-01-15,2025-01-15,2020-01-15,5.0\n";
        HttpResponse<String> res = postCsv("/api/batch", csv.getBytes(StandardCharsets.UTF_8));
        assertEquals(200, res.statusCode());
        Map<String, Object> m = JsonCodec.parseObject(res.body());
        Map<String, Object> dl = (Map<String, Object>) m.get("downloads");
        HttpResponse<String> csvOut = get(String.valueOf(dl.get("priced")));
        assertEquals(200, csvOut.statusCode());
        assertTrue(csvOut.body().contains("'=1+1"), "CSV-injection guard must prefix =1+1");
        // Verify static UI uses textContent and never innerHTML
        HttpResponse<String> ui = get("/");
        assertFalse(ui.body().contains("innerHTML"));
        assertTrue(ui.body().contains("Demo front end for the BondForge engine. The CLI and batch pipeline are the primary interface."));
        assertTrue(ui.body().contains("Load example"));
        assertTrue(ui.body().contains("Run in CLI"));
        assertTrue(ui.body().contains("Fit dates to curve"));
        assertTrue(ui.body().contains("Reset shift"));
        assertTrue(ui.body().contains("Download all rejected"));
        assertNotNull(m.get("rejection_histogram"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void curvesEndpointReturnsAllowlistAndRejectsTraversal() throws Exception {
        HttpResponse<String> res = get("/api/curves");
        assertEquals(200, res.statusCode());
        Map<String, Object> m = JsonCodec.parseObject(res.body());
        List<String> curves = (List<String>) m.get("curves");
        assertTrue(curves.contains("curve_sample.csv"));
        assertFalse(curves.contains("bonds_sample.csv"));
        List<Map<String, Object>> details = (List<Map<String, Object>>) m.get("curve_details");
        assertNotNull(details);
        assertTrue(details.stream().anyMatch(d ->
                "curve_sample.csv".equals(d.get("name")) && "2025-01-15".equals(d.get("curve_date"))));

        assertEquals(404, get("/api/curves/../pom.xml").statusCode());
        assertEquals(404, get("/api/curves/curve_sample.csv").statusCode());
    }

    @Test
    void nonAllowlistedCurveFileRejectedWith400() throws Exception {
        String nonCurve = """
                {"issue":"2024-01-15","maturity":"2029-01-15","settle":"2025-01-15",
                 "face":100,"coupon_pct":5.0,"curve_file":"bonds_sample.csv"}
                """;
        HttpResponse<String> r1 = postJson("/api/price", nonCurve);
        assertEquals(400, r1.statusCode());
        assertTrue(r1.body().contains("CURVE_FILE_NOT_FOUND"));

        String traversal = """
                {"issue":"2024-01-15","maturity":"2029-01-15","settle":"2025-01-15",
                 "face":100,"coupon_pct":5.0,"curve_file":"../pom.xml"}
                """;
        HttpResponse<String> r2 = postJson("/api/price", traversal);
        assertEquals(400, r2.statusCode());
        assertTrue(r2.body().contains("INVALID_CURVE_FILE"));
    }

    @Test
    void measurePriceApiLatencyMedianOver200Requests() throws Exception {
        String body = """
                {"issue":"2020-01-15","maturity":"2025-01-15","settle":"2020-01-15",
                 "face":100,"coupon_pct":5.0,"freq":"SEMI_ANNUAL","day_count":"ACT/ACT ICMA",
                 "bdc":"UNADJUSTED","calendar":"WEEKENDS","yield_pct":5.0}
                """;
        for (int i = 0; i < 20; i++) {
            assertEquals(200, postJson("/api/price", body).statusCode());
        }
        double[] ms = new double[200];
        for (int i = 0; i < 200; i++) {
            long t0 = System.nanoTime();
            HttpResponse<String> res = postJson("/api/price", body);
            ms[i] = (System.nanoTime() - t0) / 1e6;
            assertEquals(200, res.statusCode());
        }
        Arrays.sort(ms);
        System.out.printf(Locale.ROOT, "API POST /api/price (200 reqs): median=%.3f ms p95=%.3f ms%n",
                ms[100], ms[190]);
        assertTrue(ms[100] < 100.0);
    }
}
