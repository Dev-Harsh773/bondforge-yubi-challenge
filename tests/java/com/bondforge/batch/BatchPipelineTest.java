package com.bondforge.batch;

import com.bondforge.audit.Digest;
import com.bondforge.core.convention.BusinessDayConvention;
import com.bondforge.core.convention.DayCountRegistry;
import com.bondforge.core.convention.Frequency;
import com.bondforge.core.curve.CurvePricer;
import com.bondforge.core.curve.YieldCurve;
import com.bondforge.core.pricing.YieldPricer;
import com.bondforge.core.schedule.ScheduleGenerator;
import com.bondforge.core.schedule.ScheduleSpec;
import com.bondforge.core.solver.YtmSolver;
import com.bondforge.selfcheck.SelfCheck;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BatchPipelineTest {

    @TempDir
    Path tempDir;

    @Test
    void fileLevelErrorsThrowFileValidationException() throws IOException {
        // Missing required column
        assertThrows(FileValidationException.class, () -> BatchRunner.run(new BatchConfig(
                Path.of("data/sample/broken_missing_column.csv"), null, null, tempDir.resolve("o1"),
                null, 1, 100, false, 0.0)));

        // Unreadable / non-existent file
        assertThrows(FileValidationException.class, () -> BatchRunner.run(new BatchConfig(
                tempDir.resolve("does_not_exist.csv"), null, null, tempDir.resolve("o2"),
                null, 1, 100, false, 0.0)));

        // Empty 0-byte file
        Path empty = tempDir.resolve("empty.csv");
        Files.writeString(empty, "", StandardCharsets.UTF_8);
        assertThrows(FileValidationException.class, () -> BatchRunner.run(new BatchConfig(
                empty, null, null, tempDir.resolve("o3"), null, 1, 100, false, 0.0)));

        // Header-only file
        Path headerOnly = tempDir.resolve("header_only.csv");
        Files.writeString(headerOnly, "bond_id,issue_date,maturity_date,coupon_rate_pct\n", StandardCharsets.UTF_8);
        assertThrows(FileValidationException.class, () -> BatchRunner.run(new BatchConfig(
                headerOnly, null, null, tempDir.resolve("o4"), null, 1, 100, false, 0.0)));

        // Duplicate headers (via alias collision)
        Path dupHeader = tempDir.resolve("dup_header.csv");
        Files.writeString(dupHeader,
                "bond_id,id,issue_date,maturity_date,coupon_rate_pct\nB1,B1,2022-01-15,2027-01-15,5.0\n",
                StandardCharsets.UTF_8);
        assertThrows(FileValidationException.class, () -> BatchRunner.run(new BatchConfig(
                dupHeader, null, null, tempDir.resolve("o5"), null, 1, 100, false, 0.0)));
    }

    @Test
    void sampleBondsExercisesAllCodesAndPreservesInputOrder() throws IOException {
        Path out = tempDir.resolve("sample_out");
        Path sample = Path.of("data/sample/bonds_sample.csv");
        String shaBefore = Digest.sha256File(sample);

        BatchResult res = BatchRunner.run(new BatchConfig(
                sample, Path.of("data/sample/curve_sample.csv"), null, out,
                null, 4, 8, false, 0.0));

        assertEquals(shaBefore, Digest.sha256File(sample));
        assertEquals(res.totalRows(), res.pricedCleanCount() + res.pricedWithWarningsCount() + res.rejectedCount());
        assertTrue(res.pricedCleanCount() > 0);
        assertTrue(res.pricedWithWarningsCount() > 0);
        assertTrue(res.rejectedCount() > 0);

        String rejected = Files.readString(out.resolve("rejected_records.csv"), StandardCharsets.UTF_8);
        String warnings = Files.readString(out.resolve("warnings.csv"), StandardCharsets.UTF_8);
        String priced = Files.readString(out.resolve("priced_bonds.csv"), StandardCharsets.UTF_8);

        // Verify CSV-injection guard on =CMD_INJECT
        assertTrue(priced.contains("'=CMD_INJECT"));
        // Verify duplicate bond_id warning and zero-yield elasticity warning
        assertTrue(warnings.contains("DUPLICATE_BOND_ID"));
        assertTrue(warnings.contains("ELASTICITY_UNDEFINED_AT_ZERO_YIELD"));
        // Verify rejected contains row number and raw line
        assertTrue(rejected.contains("NON_POSITIVE_FACE"));
        assertTrue(rejected.contains("BOND-ERR-FACE"));

        // Verify timings live only in manifest.json, not in batch_summary.txt
        String summaryTxt = Files.readString(out.resolve("batch_summary.txt"), StandardCharsets.UTF_8);
        String manifest = Files.readString(out.resolve("manifest.json"), StandardCharsets.UTF_8);
        assertFalse(summaryTxt.contains("parse_ms"));
        assertTrue(manifest.contains("parse_ms"));
        assertTrue(manifest.contains("validate_ms"));
        assertTrue(manifest.contains("price_ms"));
        assertTrue(manifest.contains("write_ms"));
    }

    @Test
    void determinismAcrossThreadsChunkSizesAndRepeatedRuns() throws IOException {
        Path genCsv = tempDir.resolve("gen.csv");
        DataGenerator.generate(genCsv, 300, 99L, 0.05);

        Path out1 = tempDir.resolve("out1");
        Path outN = tempDir.resolve("outN");
        Path outChunk = tempDir.resolve("outChunk");
        Path outRepeat = tempDir.resolve("outRepeat");

        Path curve = Path.of("data/sample/curve_sample.csv");
        BatchResult r1 = BatchRunner.run(new BatchConfig(genCsv, curve, null, out1, null, 1, 100, false, 0.0));
        BatchResult rN = BatchRunner.run(new BatchConfig(genCsv, curve, null, outN, null, 4, 100, false, 0.0));
        BatchResult rChunk = BatchRunner.run(new BatchConfig(genCsv, curve, null, outChunk, null, 4, 37, false, 0.0));
        BatchResult rRepeat = BatchRunner.run(new BatchConfig(genCsv, curve, null, outRepeat, null, 4, 100, false, 0.0));

        assertEquals(r1.resultsDigest(), rN.resultsDigest());
        assertEquals(r1.resultsDigest(), rChunk.resultsDigest());
        assertEquals(r1.resultsDigest(), rRepeat.resultsDigest());

        for (String f : Digest.RESULT_FILES) {
            assertArrayEquals(Files.readAllBytes(out1.resolve(f)), Files.readAllBytes(outN.resolve(f)), f);
            assertArrayEquals(Files.readAllBytes(out1.resolve(f)), Files.readAllBytes(outChunk.resolve(f)), f);
        }
    }

    @Test
    void dataGeneratorSameSeedIsByteIdentical() throws IOException {
        Path g1 = tempDir.resolve("g1.csv");
        Path g2 = tempDir.resolve("g2.csv");
        DataGenerator.generate(g1, 200, 12345L, 0.03);
        DataGenerator.generate(g2, 200, 12345L, 0.03);
        assertArrayEquals(Files.readAllBytes(g1), Files.readAllBytes(g2));
    }

    @Test
    void headerAliasesCustomMappingAndDecimalRateUnit() throws IOException {
        Path canonical = tempDir.resolve("canon.csv");
        Files.writeString(canonical, """
                bond_id,face_value,coupon_rate_pct,issue_date,maturity_date,settlement_date,frequency,day_count,business_day_convention,calendar,eom,pricing_mode,market_yield_pct
                B1,1000,5.0,2020-01-15,2025-01-15,2020-01-15,SEMI_ANNUAL,30/360 US,UNADJUSTED,WEEKENDS,false,YIELD,5.0
                """, StandardCharsets.UTF_8);

        Path aliased = tempDir.resolve("aliased.csv");
        // Includes UTF-8 BOM, CRLF, and aliased headers
        Files.writeString(aliased,
                "\uFEFFBOND ID,Par,Coupon,Issue,Maturity,Settle,Freq,DCC,BDC,Cal,End Of Month,Mode,YTM\r\n"
                        + "B1,1000,5.0,2020-01-15,2025-01-15,2020-01-15,SEMI_ANNUAL,30/360 US,UNADJUSTED,WEEKENDS,false,YIELD,5.0\r\n",
                StandardCharsets.UTF_8);

        Path decimalFile = tempDir.resolve("decimal.csv");
        Files.writeString(decimalFile, """
                custom_id,face_value,coupon_rate_pct,issue_date,maturity_date,settlement_date,business_day_convention,market_yield_pct
                B1,1000,0.05,2020-01-15,2025-01-15,2020-01-15,UNADJUSTED,0.05
                """, StandardCharsets.UTF_8);
        Path mapping = tempDir.resolve("map.properties");
        Files.writeString(mapping, "customid=bond_id\n", StandardCharsets.UTF_8);

        BatchResult rCanon = BatchRunner.run(new BatchConfig(canonical, null, null, tempDir.resolve("oCanon"), null, 1, 100, false, 0.0));
        BatchResult rAlias = BatchRunner.run(new BatchConfig(aliased, null, null, tempDir.resolve("oAlias"), null, 1, 100, false, 0.0));
        BatchResult rDec = BatchRunner.run(new BatchConfig(decimalFile, null, null, tempDir.resolve("oDec"), mapping, 1, 100, true, 0.0));

        assertEquals(rCanon.resultsDigest(), rAlias.resultsDigest());
        assertEquals(rCanon.resultsDigest(), rDec.resultsDigest());
    }

    @Test
    void mixedModeSpotCheckMatchesSection2SingleBondApi() throws IOException {
        Path mixed = tempDir.resolve("mixed.csv");
        Files.writeString(mixed, """
                bond_id,face_value,coupon_rate_pct,issue_date,maturity_date,settlement_date,frequency,day_count,business_day_convention,calendar,eom,pricing_mode,market_yield_pct,clean_price,spread_bps
                M-YIELD,1000,5.0,2020-01-15,2025-01-15,2020-01-15,SEMI_ANNUAL,30/360 US,UNADJUSTED,WEEKENDS,false,YIELD,5.0,,
                M-P2Y,1000,5.0,2020-01-15,2025-01-15,2020-01-15,SEMI_ANNUAL,30/360 US,UNADJUSTED,WEEKENDS,false,PRICE_TO_YIELD,,95.5,
                M-CURVE,1000,5.0,2025-01-15,2030-01-15,2025-01-15,SEMI_ANNUAL,ACT/365F,UNADJUSTED,WEEKENDS,false,CURVE,,,25.0
                """, StandardCharsets.UTF_8);

        Path curvePath = Path.of("data/sample/curve_sample.csv");
        Path out = tempDir.resolve("mixed_out");
        BatchResult res = BatchRunner.run(new BatchConfig(mixed, curvePath, null, out, null, 2, 10, false, 0.0));
        assertEquals(3, res.pricedCleanCount());

        List<String> lines = Files.readAllLines(out.resolve("priced_bonds.csv"), StandardCharsets.UTF_8);
        assertEquals(4, lines.size());
        assertTrue(lines.get(1).contains("M-YIELD") && lines.get(1).contains("100.00000000"));

        ScheduleSpec p2ySpec = ScheduleSpec.builder(LocalDate.of(2020, 1, 15), LocalDate.of(2025, 1, 15))
                .frequency(Frequency.SEMI_ANNUAL).dayCount(DayCountRegistry.defaultRegistry().get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED).couponRate(0.05).build();
        double expectedYtmPct = YtmSolver.solve(p2ySpec, ScheduleGenerator.generate(p2ySpec),
                LocalDate.of(2020, 1, 15), 95.5).yieldDecimal() * 100.0;
        assertTrue(lines.get(2).contains(ResultWriter.round(expectedYtmPct, 10)));

        YieldCurve curve = YieldCurve.loadCsv(curvePath);
        ScheduleSpec curveSpec = ScheduleSpec.builder(LocalDate.of(2025, 1, 15), LocalDate.of(2030, 1, 15))
                .frequency(Frequency.SEMI_ANNUAL).dayCount(DayCountRegistry.defaultRegistry().get("ACT/365F"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED).couponRate(0.05).build();
        double expectedCurveClean = CurvePricer.price(curveSpec, ScheduleGenerator.generate(curveSpec),
                LocalDate.of(2025, 1, 15), curve, 0.0, 25.0).cleanPer100();
        assertTrue(lines.get(3).contains(ResultWriter.round(expectedCurveClean, 8)));
    }

    @Test
    void chunkBoundarySizesProduceIdenticalDigest() throws IOException {
        Path csv = tempDir.resolve("boundary.csv");
        DataGenerator.generate(csv, 17, 77L, 0.0);
        // Test chunk sizes 16 (n-1), 17 (n), 18 (n+1)
        String d16 = BatchRunner.run(new BatchConfig(csv, Path.of("data/sample/curve_sample.csv"), null,
                tempDir.resolve("c16"), null, 2, 16, false, 0.0)).resultsDigest();
        String d17 = BatchRunner.run(new BatchConfig(csv, Path.of("data/sample/curve_sample.csv"), null,
                tempDir.resolve("c17"), null, 2, 17, false, 0.0)).resultsDigest();
        String d18 = BatchRunner.run(new BatchConfig(csv, Path.of("data/sample/curve_sample.csv"), null,
                tempDir.resolve("c18"), null, 2, 18, false, 0.0)).resultsDigest();
        assertEquals(d16, d17);
        assertEquals(d17, d18);
    }

    @Test
    void internalErrorHookBecomesRejectedRowWithoutCrashingBatch() throws IOException {
        Path csv = tempDir.resolve("hook.csv");
        Files.writeString(csv, """
                bond_id,face_value,coupon_rate_pct,issue_date,maturity_date,settlement_date,market_yield_pct
                OK-1,1000,5.0,2020-01-15,2025-01-15,2020-01-15,5.0
                BOOM-2,1000,5.0,2020-01-15,2025-01-15,2020-01-15,5.0
                OK-3,1000,5.0,2020-01-15,2025-01-15,2020-01-15,5.0
                """, StandardCharsets.UTF_8);

        Path out = tempDir.resolve("hook_out");
        BatchResult res = BatchRunner.run(
                new BatchConfig(csv, null, null, out, null, 2, 10, false, 0.0),
                vr -> {
                    if ("BOOM-2".equals(vr.bondId())) {
                        throw new RuntimeException("Simulated unexpected failure");
                    }
                });
        assertEquals(3, res.totalRows());
        assertEquals(2, res.pricedCleanCount());
        assertEquals(1, res.rejectedCount());
        String rejected = Files.readString(out.resolve("rejected_records.csv"), StandardCharsets.UTF_8);
        assertTrue(rejected.contains("INTERNAL_ERROR"));
        assertTrue(rejected.contains("BOOM-2"));
    }

    @Test
    void csvInjectionGuardPrefixesLeadingOperators() {
        assertEquals("'=CMD()", ResultWriter.guardCsv("=CMD()"));
        assertEquals("'+1+1", ResultWriter.guardCsv("+1+1"));
        assertEquals("'-100", ResultWriter.guardCsv("-100"));
        assertEquals("'@SUM(A1)", ResultWriter.guardCsv("@SUM(A1)"));
        assertEquals("NORMAL-ID", ResultWriter.guardCsv("NORMAL-ID"));
    }

    @Test
    void selfCheckReturnsFalseWhenInvariantBroken() {
        BatchResult badCounts = new BatchResult(10, 5, 2, 1, "a", "d1", 1, 1, 1, 1, 4);
        BatchResult ok1 = new BatchResult(10, 5, 2, 3, "a", "d1", 1, 1, 1, 1, 4);
        BatchResult okN = new BatchResult(10, 5, 2, 3, "a", "d2", 1, 1, 1, 1, 4); // digest mismatch
        assertFalse(SelfCheck.verifyInvariants(badCounts, ok1, okN, ok1, 42L));
    }
}
