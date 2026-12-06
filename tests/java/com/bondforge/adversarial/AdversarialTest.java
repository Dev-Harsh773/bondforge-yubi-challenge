package com.bondforge.adversarial;

import com.bondforge.batch.BatchConfig;
import com.bondforge.batch.BatchResult;
import com.bondforge.batch.BatchRunner;
import com.bondforge.batch.DataGenerator;
import com.bondforge.batch.FileValidationException;
import com.bondforge.core.convention.BusinessDayConvention;
import com.bondforge.core.convention.DayCountRegistry;
import com.bondforge.core.convention.Frequency;
import com.bondforge.core.pricing.PriceResult;
import com.bondforge.core.pricing.PricingException;
import com.bondforge.core.pricing.YieldPricer;
import com.bondforge.core.schedule.CashFlow;
import com.bondforge.core.schedule.ScheduleGenerator;
import com.bondforge.core.schedule.ScheduleSpec;
import com.bondforge.core.solver.SolverStatus;
import com.bondforge.core.solver.YtmSolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdversarialTest {

    private static final DayCountRegistry DC = DayCountRegistry.defaultRegistry();

    @TempDir
    Path tempDir;

    @Test
    void garbageAndTruncatedCsvHandledCleanly() throws IOException {
        Path garbage = tempDir.resolve("garbage.csv");
        Files.writeString(garbage, "not,a,valid,bond,header\n\u0000\u0001\u0002garbage\n", StandardCharsets.UTF_8);
        assertThrows(FileValidationException.class, () -> BatchRunner.run(new BatchConfig(
                garbage, null, null, tempDir.resolve("g_out"), null, 1, 100, false, 0.0)));

        Path truncated = tempDir.resolve("truncated.csv");
        Files.writeString(truncated,
                "bond_id,face_value,coupon_rate_pct,issue_date,maturity_date,settlement_date,market_yield_pct\n"
                        + "TRUNC-1,1000,5.0,2022-01-15", StandardCharsets.UTF_8);
        BatchResult res = BatchRunner.run(new BatchConfig(
                truncated, null, null, tempDir.resolve("t_out"), null, 1, 100, false, 0.0));
        assertEquals(1, res.totalRows());
        assertEquals(1, res.rejectedCount());
    }

    @Test
    void bomCrlfLfQuotedCommasQuotesAndEmptyLinesProduceIdenticalResults() throws IOException {
        String header = "bond_id,face_value,coupon_rate_pct,issue_date,maturity_date,settlement_date,market_yield_pct";
        String row1 = "\"BOND, 1\",1000,5.0,2020-01-15,2025-01-15,2020-01-15,5.0";
        String row2 = "\"BOND \"\"Q\"\"\",1000,5.0,2020-01-15,2025-01-15,2020-01-15,5.0";

        Path lf = tempDir.resolve("lf.csv");
        Files.writeString(lf, header + "\n" + row1 + "\n" + row2 + "\n", StandardCharsets.UTF_8);

        Path bomCrlfEmpty = tempDir.resolve("bom_crlf.csv");
        Files.writeString(bomCrlfEmpty,
                "\uFEFF" + header + "\r\n\r\n" + row1 + "\r\n\r\n" + row2 + "\r\n",
                StandardCharsets.UTF_8);

        BatchResult rLf = BatchRunner.run(new BatchConfig(lf, null, null, tempDir.resolve("o_lf"), null, 1, 100, false, 0.0));
        BatchResult rBom = BatchRunner.run(new BatchConfig(bomCrlfEmpty, null, null, tempDir.resolve("o_bom"), null, 1, 100, false, 0.0));
        assertEquals(2, rLf.pricedCleanCount());
        assertEquals(2, rBom.pricedCleanCount());
        assertEquals(rLf.resultsDigest(), rBom.resultsDigest());
    }

    @Test
    void extremelyLongLineAndUnicodeBondId() throws IOException {
        String longId = "BOND-" + "X".repeat(8192);
        String unicodeId = "BOND-€-日本-01";
        Path csv = tempDir.resolve("long_unicode.csv");
        Files.writeString(csv,
                "bond_id,face_value,coupon_rate_pct,issue_date,maturity_date,settlement_date,market_yield_pct\n"
                        + longId + ",1000,5.0,2020-01-15,2025-01-15,2020-01-15,5.0\n"
                        + unicodeId + ",1000,5.0,2020-01-15,2025-01-15,2020-01-15,5.0\n",
                StandardCharsets.UTF_8);
        BatchResult res = BatchRunner.run(new BatchConfig(csv, null, null, tempDir.resolve("lu_out"), null, 2, 100, false, 0.0));
        assertEquals(2, res.pricedCleanCount());
        String priced = Files.readString(tempDir.resolve("lu_out/priced_bonds.csv"), StandardCharsets.UTF_8);
        assertTrue(priced.contains(unicodeId));
    }

    @Test
    void hugeFaceValueAndZeroCouponOnCouponFrequency() {
        ScheduleSpec huge = ScheduleSpec.builder(LocalDate.of(2020, 1, 15), LocalDate.of(2025, 1, 15))
                .frequency(Frequency.SEMI_ANNUAL).dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED)
                .faceValue(1e12).couponRate(0.0).build();
        PriceResult res = YieldPricer.price(huge, ScheduleGenerator.generate(huge), LocalDate.of(2020, 1, 15), 0.04);
        assertTrue(Double.isFinite(res.dirtyCurrency()) && res.dirtyCurrency() > 8e11);
        assertEquals(0.0, res.accruedPer100(), 1e-12);
    }

    @Test
    void dates1900To2200AndHundredYearAndFeb29Bonds() {
        ScheduleSpec s1900 = ScheduleSpec.builder(LocalDate.of(1900, 1, 15), LocalDate.of(2000, 1, 15))
                .frequency(Frequency.ANNUAL).dayCount(DC.get("ACT/ACT ISDA"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED).couponRate(0.04).build();
        PriceResult p1900 = YieldPricer.price(s1900, ScheduleGenerator.generate(s1900), LocalDate.of(1950, 1, 15), 0.04);
        assertEquals(100.0, p1900.cleanPer100(), 1e-3);

        ScheduleSpec s2200 = ScheduleSpec.builder(LocalDate.of(2100, 1, 15), LocalDate.of(2200, 1, 15))
                .frequency(Frequency.ANNUAL).dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED).couponRate(0.05).build();
        PriceResult p2200 = YieldPricer.price(s2200, ScheduleGenerator.generate(s2200), LocalDate.of(2100, 1, 15), 0.05);
        assertEquals(100.0, p2200.cleanPer100(), 1e-8);

        ScheduleSpec leap = ScheduleSpec.builder(LocalDate.of(2020, 2, 29), LocalDate.of(2024, 2, 29))
                .frequency(Frequency.SEMI_ANNUAL).dayCount(DC.get("ACT/ACT ICMA"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED).eom(true).couponRate(0.05).build();
        PriceResult pLeap = YieldPricer.price(leap, ScheduleGenerator.generate(leap), LocalDate.of(2020, 2, 29), 0.05);
        assertEquals(100.0, pLeap.cleanPer100(), 1e-10);
    }

    @Test
    void maturityNextDayAndSettlementOneDayBeforeMaturityAndOnCouponDate() {
        LocalDate issue = LocalDate.of(2025, 1, 15);
        LocalDate mat = LocalDate.of(2025, 1, 16);
        ScheduleSpec nextDay = ScheduleSpec.builder(issue, mat)
                .frequency(Frequency.SEMI_ANNUAL).dayCount(DC.get("ACT/365F"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED).couponRate(0.05).build();
        PriceResult pNext = YieldPricer.price(nextDay, ScheduleGenerator.generate(nextDay), issue, 0.05);
        assertTrue(Double.isFinite(pNext.dirtyPer100()) && pNext.dirtyPer100() > 95.0);

        ScheduleSpec regular = ScheduleSpec.builder(LocalDate.of(2020, 1, 15), LocalDate.of(2025, 1, 15))
                .frequency(Frequency.SEMI_ANNUAL).dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED).couponRate(0.05).build();
        List<CashFlow> sched = ScheduleGenerator.generate(regular);

        PriceResult onCoupon = YieldPricer.price(regular, sched, LocalDate.of(2023, 7, 15), 0.05);
        assertEquals(0.0, onCoupon.accruedPer100(), 1e-12);
        assertEquals(100.0, onCoupon.cleanPer100(), 1e-10);

        PriceResult oneDayBefore = YieldPricer.price(regular, sched, LocalDate.of(2025, 1, 14), 0.05);
        assertTrue(oneDayBefore.accruedPer100() > 2.45);
    }

    @ParameterizedTest
    @ValueSource(strings = {"NaN", "Infinity", "-Infinity", "null", ""})
    void badNumericStringsInCsvRejectedWithoutCrash(String badVal) throws IOException {
        Path csv = tempDir.resolve("badnum.csv");
        Files.writeString(csv,
                "bond_id,face_value,coupon_rate_pct,issue_date,maturity_date,settlement_date,market_yield_pct\n"
                        + "BAD-NUM,1000,5.0,2020-01-15,2025-01-15,2020-01-15," + badVal + "\n",
                StandardCharsets.UTF_8);
        BatchResult res = BatchRunner.run(new BatchConfig(csv, null, null, tempDir.resolve("bn_out"), null, 1, 100, false, 0.0));
        assertEquals(1, res.totalRows());
        assertEquals(1, res.rejectedCount());
    }

    @Test
    void yieldDomainBoundaryExtremePricesAndNegativeZeroCoupon() {
        ScheduleSpec spec = ScheduleSpec.builder(LocalDate.of(2024, 1, 15), LocalDate.of(2025, 7, 15))
                .frequency(Frequency.SEMI_ANNUAL).dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED).couponRate(0.05).build();
        List<CashFlow> sched = ScheduleGenerator.generate(spec);
        LocalDate settle = LocalDate.of(2025, 1, 15);

        PriceResult nearBound = YieldPricer.price(spec, sched, settle, -1.9999);
        assertTrue(Double.isFinite(nearBound.dirtyPer100()));
        PricingException outOfBound = assertThrows(PricingException.class,
                () -> YieldPricer.price(spec, sched, settle, -2.0));
        assertEquals("YIELD_OUT_OF_DOMAIN", outOfBound.errorCode());

        assertEquals(SolverStatus.NO_BRACKET, YtmSolver.solve(spec, sched, settle, 1e25).status());
        assertEquals(SolverStatus.OK, YtmSolver.solve(spec, sched, settle, 1e-6).status());

        ScheduleSpec zero = ScheduleSpec.builder(LocalDate.of(2020, 1, 15), LocalDate.of(2025, 1, 15))
                .frequency(Frequency.ZERO).dayCount(DC.get("ACT/365F"))
                .businessDayConvention(BusinessDayConvention.UNADJUSTED).build();
        PriceResult negZero = YieldPricer.price(zero, ScheduleGenerator.generate(zero), LocalDate.of(2020, 1, 15), -0.02, 1);
        assertTrue(negZero.cleanPer100() > 100.0);
    }

    @Test
    void headerOnlyAndSingleRowAndDuplicateIds() throws IOException {
        Path headerOnly = tempDir.resolve("header_only.csv");
        Files.writeString(headerOnly, "bond_id,issue_date,maturity_date,coupon_rate_pct\n", StandardCharsets.UTF_8);
        assertThrows(FileValidationException.class, () -> BatchRunner.run(new BatchConfig(
                headerOnly, null, null, tempDir.resolve("ho_out"), null, 1, 100, false, 0.0)));

        Path oneRow = tempDir.resolve("one_row.csv");
        Files.writeString(oneRow,
                "bond_id,face_value,coupon_rate_pct,issue_date,maturity_date,settlement_date,market_yield_pct\n"
                        + "ONLY-1,1000,5.0,2020-01-15,2025-01-15,2020-01-15,5.0\n",
                StandardCharsets.UTF_8);
        BatchResult r1 = BatchRunner.run(new BatchConfig(oneRow, null, null, tempDir.resolve("or_out"), null, 1, 100, false, 0.0));
        assertEquals(1, r1.pricedCleanCount());

        Path dups = tempDir.resolve("dups.csv");
        Files.writeString(dups,
                "bond_id,face_value,coupon_rate_pct,issue_date,maturity_date,settlement_date,market_yield_pct\n"
                        + "DUP-1,1000,5.0,2020-01-15,2025-01-15,2020-01-15,5.0\n"
                        + "DUP-1,1000,5.0,2020-01-15,2025-01-15,2020-01-15,5.0\n",
                StandardCharsets.UTF_8);
        BatchResult rDup = BatchRunner.run(new BatchConfig(dups, null, null, tempDir.resolve("dup_out"), null, 2, 100, false, 0.0));
        assertEquals(1, rDup.pricedCleanCount());
        assertEquals(1, rDup.pricedWithWarningsCount());
    }

    @Test
    void seededGeneratedRowsSatisfyCleanPlusAccruedAndMonotonicity() throws IOException {
        Path gen = tempDir.resolve("gen100.csv");
        DataGenerator.generate(gen, 100, 2026L, 0.0);
        Random rng = new Random(2026L);
        String[] dcs = {"30/360 US", "30E/360", "ACT/360", "ACT/365F", "ACT/ACT ISDA", "ACT/ACT ICMA"};
        Frequency[] freqs = {Frequency.ANNUAL, Frequency.SEMI_ANNUAL, Frequency.QUARTERLY, Frequency.MONTHLY};
        for (int i = 0; i < 100; i++) {
            LocalDate issue = LocalDate.of(2020 + rng.nextInt(4), 1 + rng.nextInt(12), 1 + rng.nextInt(28));
            int yrs = 2 + rng.nextInt(20);
            ScheduleSpec spec = ScheduleSpec.builder(issue, issue.plusYears(yrs))
                    .frequency(freqs[rng.nextInt(freqs.length)])
                    .dayCount(DC.get(dcs[rng.nextInt(dcs.length)]))
                    .businessDayConvention(BusinessDayConvention.MODIFIED_FOLLOWING)
                    .couponRate(0.01 + rng.nextDouble() * 0.08)
                    .build();
            List<CashFlow> sched = ScheduleGenerator.generate(spec);
            LocalDate settle = issue.plusDays(30 + rng.nextInt(300));
            double y = -0.01 + rng.nextDouble() * 0.12;
            PriceResult p1 = YieldPricer.price(spec, sched, settle, y);
            PriceResult p2 = YieldPricer.price(spec, sched, settle, y + 0.005);
            assertEquals(p1.dirtyPer100(), p1.cleanPer100() + p1.accruedPer100(), 1e-10);
            assertTrue(p1.dirtyPer100() > p2.dirtyPer100());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"999999999", "-999999999", "0.0", "1e-12", "1e15", "abc", "12.34.56", "1,000.00"})
    void extremeAndMalformedFaceValuesHandledCleanly(String faceStr) throws IOException {
        Path csv = tempDir.resolve("face.csv");
        Files.writeString(csv,
                "bond_id,face_value,coupon_rate_pct,issue_date,maturity_date,settlement_date,market_yield_pct\n"
                        + "FACE-TEST," + faceStr + ",5.0,2020-01-15,2025-01-15,2020-01-15,5.0\n",
                StandardCharsets.UTF_8);
        BatchResult res = BatchRunner.run(new BatchConfig(csv, null, null, tempDir.resolve("f_out"), null, 1, 100, false, 0.0));
        assertEquals(1, res.totalRows());
        assertEquals(1, res.pricedCleanCount() + res.rejectedCount());
    }

    @Test
    void headerOnlyCsvThrowsCodedFileValidationException() throws IOException {
        Path csv = tempDir.resolve("header_only_2.csv");
        Files.writeString(csv,
                "bond_id,face_value,coupon_rate_pct,issue_date,maturity_date,settlement_date,market_yield_pct\n",
                StandardCharsets.UTF_8);
        FileValidationException ex = assertThrows(FileValidationException.class, () ->
                BatchRunner.run(new BatchConfig(csv, null, null, tempDir.resolve("h_out"), null, 2, 100, false, 0.0)));
        assertTrue(ex.getMessage().contains("zero data rows"));
    }

    @Test
    void singleRowCsvPricesCleanlyWithDigest() throws IOException {
        Path csv = tempDir.resolve("one_row_2.csv");
        Files.writeString(csv,
                "bond_id,face_value,coupon_rate_pct,issue_date,maturity_date,settlement_date,market_yield_pct\n"
                        + "ONE-1,1000,5.0,2022-01-15,2027-01-15,2022-01-15,5.0\n",
                StandardCharsets.UTF_8);
        Path outDir = tempDir.resolve("one_out");
        BatchResult res = BatchRunner.run(new BatchConfig(csv, null, null, outDir, null, 2, 100, false, 0.0));
        assertEquals(1, res.totalRows());
        assertEquals(1, res.pricedCleanCount());
        assertTrue(Files.exists(outDir.resolve("results_digest.txt")));
    }

    @Test
    void duplicateHeadersThrowCodedFileValidationException() throws IOException {
        Path csv = tempDir.resolve("dup_headers.csv");
        Files.writeString(csv,
                "bond_id,bond_id,face_value,coupon_rate_pct,issue_date,maturity_date,settlement_date,market_yield_pct\n"
                        + "DUP-H1,DUP-H1,1000,5.0,2022-01-15,2027-01-15,2022-01-15,5.0\n",
                StandardCharsets.UTF_8);
        FileValidationException ex = assertThrows(FileValidationException.class, () ->
                BatchRunner.run(new BatchConfig(csv, null, null, tempDir.resolve("duph_out"), null, 1, 100, false, 0.0)));
        assertTrue(ex.getMessage().contains("Duplicate column header"));
    }

    @Test
    void unicodeAndCsvInjectionPrefixBondIdHandledSafely() throws IOException {
        Path csv = tempDir.resolve("unicode_inj.csv");
        String unicodeId = "=€-日本";
        Files.writeString(csv,
                "bond_id,face_value,coupon_rate_pct,issue_date,maturity_date,settlement_date,market_yield_pct\n"
                        + unicodeId + ",1000,5.0,2022-01-15,2027-01-15,2022-01-15,5.0\n",
                StandardCharsets.UTF_8);
        Path outDir = tempDir.resolve("uni_out");
        BatchResult res = BatchRunner.run(new BatchConfig(csv, null, null, outDir, null, 1, 100, false, 0.0));
        assertEquals(1, res.totalRows());
        assertEquals(1, res.pricedCleanCount());
        String resultsText = Files.readString(outDir.resolve("priced_bonds.csv"), StandardCharsets.UTF_8);
        assertTrue(resultsText.contains(unicodeId));
    }

    @Test
    void mixedLineEndingsParsedCleanly() throws IOException {
        Path csv = tempDir.resolve("mixed_eol.csv");
        Files.writeString(csv,
                "bond_id,face_value,coupon_rate_pct,issue_date,maturity_date,settlement_date,market_yield_pct\r\n"
                        + "EOL-1,1000,5.0,2022-01-15,2027-01-15,2022-01-15,5.0\n"
                        + "EOL-2,1000,4.5,2022-01-15,2027-01-15,2022-01-15,4.5\r\n",
                StandardCharsets.UTF_8);
        BatchResult res = BatchRunner.run(new BatchConfig(csv, null, null, tempDir.resolve("eol_out"), null, 2, 100, false, 0.0));
        assertEquals(2, res.totalRows());
        assertEquals(2, res.pricedCleanCount());
    }

    @Test
    void eomTrueSnapsMidMonthFirstCouponDateToMonthEnd() {
        ScheduleSpec spec = ScheduleSpec.builder(LocalDate.of(2020, 2, 29), LocalDate.of(2025, 2, 28))
                .firstCouponDate(LocalDate.of(2020, 9, 5))
                .frequency(Frequency.QUARTERLY)
                .dayCount(DC.get("ACT/365F"))
                .businessDayConvention(BusinessDayConvention.MODIFIED_FOLLOWING)
                .eom(true)
                .build();
        List<CashFlow> sched = ScheduleGenerator.generate(spec);
        // 2020-09-05 snapped to EOM 2020-09-30 (Wednesday)
        assertEquals(LocalDate.of(2020, 9, 30), sched.get(0).paymentDate());
    }

    @Test
    void firstPeriodAdjustedStartMinusAccruedPreservesAdditivity() {
        // 2020-02-29 is Saturday; PRECEDING adjusts periodStart to 2020-02-28 < settle (2020-02-29).
        // Under 30/360 US: DC(2020-02-28, 2021-02-26) = 358/360, DC(2020-02-28, 2020-02-29) = 1/360 => rem = 357/360.
        ScheduleSpec spec = ScheduleSpec.builder(LocalDate.of(2020, 2, 29), LocalDate.of(2025, 2, 28))
                .frequency(Frequency.ANNUAL)
                .dayCount(DC.get("30/360 US"))
                .businessDayConvention(BusinessDayConvention.PRECEDING)
                .couponRate(0.023505)
                .faceValue(100.0)
                .build();
        List<CashFlow> sched = ScheduleGenerator.generate(spec);
        PriceResult pr = YieldPricer.price(spec, sched, LocalDate.of(2020, 2, 29), 0.008933);
        assertEquals(357.0 / 360.0, pr.cashFlowPvs().get(0).tauPeriods(), 1e-12);
    }

    @Test
    void garbageBinaryBytesThrowsCodedEncodingError() throws IOException {
        Path bin = tempDir.resolve("garbage.bin");
        Files.write(bin, new byte[]{0x00, (byte) 0xff, (byte) 0xfe, (byte) 0xfd, (byte) 0x89, 0x50, 0x4e, 0x47});
        FileValidationException ex = assertThrows(FileValidationException.class, () ->
                BatchRunner.run(new BatchConfig(bin, null, null, tempDir.resolve("bin_out"), null, 1, 100, false, 0.0)));
        assertEquals("UNREADABLE_OR_INVALID_ENCODING", ex.code());
    }

    @Test
    void truncatedCsvThrowsCodedMissingColumnsError() throws IOException {
        Path trunc = tempDir.resolve("truncated.csv");
        Files.writeString(trunc, "bond_id,face_value,coupon_rate_pct,issue_date\nB1,1000", StandardCharsets.UTF_8);
        FileValidationException ex = assertThrows(FileValidationException.class, () ->
                BatchRunner.run(new BatchConfig(trunc, null, null, tempDir.resolve("trunc_out"), null, 1, 100, false, 0.0)));
        assertEquals("MISSING_REQUIRED_COLUMNS", ex.code());
    }
}
