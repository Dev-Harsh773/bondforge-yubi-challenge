package com.bondforge.validation;

import com.bondforge.core.convention.CalendarRegistry;
import com.bondforge.core.convention.DayCountRegistry;
import com.bondforge.core.curve.YieldCurve;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ValidationTest {

    private static final ValidationConfig CFG = ValidationConfig.loadDefault();
    private static final CalendarRegistry CAL = CalendarRegistry.defaultRegistry();
    private static final DayCountRegistry DC = DayCountRegistry.defaultRegistry();

    private static Map<String, String> validRow() {
        Map<String, String> m = new HashMap<>();
        m.put("bond_id", "B-01");
        m.put("isin", "US0378331005");
        m.put("face_value", "1000");
        m.put("coupon_rate_pct", "5.0");
        m.put("issue_date", "2022-01-15");
        m.put("maturity_date", "2027-01-15");
        m.put("settlement_date", "2025-01-15");
        m.put("frequency", "SEMI_ANNUAL");
        m.put("day_count", "30/360 US");
        m.put("business_day_convention", "MODIFIED_FOLLOWING");
        m.put("calendar", "WEEKENDS");
        m.put("eom", "false");
        m.put("pricing_mode", "YIELD");
        m.put("market_yield_pct", "5.0");
        return m;
    }

    @ParameterizedTest
    @CsvSource({
            "face_value, 0, NON_POSITIVE_FACE",
            "face_value, -100, NON_POSITIVE_FACE",
            "coupon_rate_pct, -1.0, NEGATIVE_COUPON",
            "issue_date, bad-date, BAD_DATE",
            "maturity_date, 2021-01-15, MATURITY_NOT_AFTER_ISSUE",
            "settlement_date, 2021-01-15, SETTLEMENT_BEFORE_ISSUE",
            "settlement_date, 2027-01-15, SETTLEMENT_NOT_BEFORE_MATURITY",
            "frequency, BIWEEKLY, UNSUPPORTED_FREQUENCY",
            "day_count, ACT/999, UNSUPPORTED_DAY_COUNT",
            "business_day_convention, TELEPORT, UNSUPPORTED_BDC",
            "calendar, MARS, UNKNOWN_CALENDAR",
            "market_yield_pct, '', MISSING_YIELD",
            "coupon_rate_pct, abc, NON_NUMERIC",
            "coupon_rate_pct, '1,234', NON_NUMERIC",
            "market_yield_pct, -200.0, YIELD_OUT_OF_DOMAIN",
            "first_coupon_date, 2021-01-15, FIRST_COUPON_INVALID"
    })
    void allErrorCodesTriggeredWithFieldAndSuggestion(String field, String value, String expectedCode) {
        Map<String, String> row = validRow();
        row.put(field, value);
        RowValidator.Outcome outcome = RowValidator.validate(
                1L, "raw", row, Map.of(), CFG, CAL, DC, false, null);
        assertTrue(outcome.isRejected(), "Expected rejection for " + field + "=" + value);
        assertTrue(outcome.errors().stream().anyMatch(e -> e.code().equals(expectedCode)),
                "Expected " + expectedCode + " in " + outcome.errors());
        for (ValidationIssue err : outcome.errors()) {
            assertFalse(err.field().isBlank());
            assertFalse(err.message().isBlank());
            assertFalse(err.suggestion().isBlank());
        }
    }

    @Test
    void missingPriceAndInvalidPriceAndCurveDateMismatch() throws IOException {
        Map<String, String> missPrice = validRow();
        missPrice.put("pricing_mode", "PRICE_TO_YIELD");
        missPrice.remove("market_yield_pct");
        RowValidator.Outcome r1 = RowValidator.validate(1L, "raw", missPrice, Map.of(), CFG, CAL, DC, false, null);
        assertEquals("MISSING_PRICE", r1.errors().get(0).code());

        Map<String, String> invPrice = validRow();
        invPrice.put("pricing_mode", "PRICE_TO_YIELD");
        invPrice.put("clean_price", "-5");
        RowValidator.Outcome r2 = RowValidator.validate(1L, "raw", invPrice, Map.of(), CFG, CAL, DC, false, null);
        assertEquals("INVALID_PRICE", r2.errors().get(0).code());

        YieldCurve curve = YieldCurve.loadCsv(Path.of("data/sample/curve_sample.csv"));
        Map<String, String> curveMismatchBefore = validRow();
        curveMismatchBefore.put("pricing_mode", "CURVE");
        curveMismatchBefore.put("settlement_date", "2024-06-15");
        RowValidator.Outcome r3 = RowValidator.validate(1L, "raw", curveMismatchBefore, Map.of(), CFG, CAL, DC, false, curve);
        assertEquals("CURVE_DATE_MISMATCH", r3.errors().get(0).code());

        Map<String, String> curveMismatchStale = validRow();
        curveMismatchStale.put("pricing_mode", "CURVE");
        curveMismatchStale.put("settlement_date", "2025-02-01");
        RowValidator.Outcome r4 = RowValidator.validate(1L, "raw", curveMismatchStale, Map.of(), CFG, CAL, DC, false, curve);
        assertEquals("CURVE_DATE_MISMATCH", r4.errors().get(0).code());

        Map<String, String> curveWithinWindow = validRow();
        curveWithinWindow.put("pricing_mode", "CURVE");
        curveWithinWindow.put("settlement_date", "2025-01-20");
        RowValidator.Outcome r5 = RowValidator.validate(1L, "raw", curveWithinWindow, Map.of(), CFG, CAL, DC, false, curve);
        assertFalse(r5.isRejected());
    }

    @Test
    void curveDateWindowBoundaries() throws IOException {
        YieldCurve curve = YieldCurve.loadCsv(Path.of("data/sample/curve_sample.csv"));
        var curveDate = curve.curveDate();

        // Exact curve_date -> accepted
        Map<String, String> atCurveDate = validRow();
        atCurveDate.put("issue_date", curveDate.minusYears(1).toString());
        atCurveDate.put("pricing_mode", "CURVE");
        atCurveDate.put("settlement_date", curveDate.toString());
        assertFalse(RowValidator.validate(1L, "raw", atCurveDate, Map.of(), CFG, CAL, DC, false, curve).isRejected());

        // curve_date + 10 (max age boundary) -> accepted
        Map<String, String> atPlus10 = validRow();
        atPlus10.put("issue_date", curveDate.minusYears(1).toString());
        atPlus10.put("pricing_mode", "CURVE");
        atPlus10.put("settlement_date", curveDate.plusDays(10).toString());
        assertFalse(RowValidator.validate(2L, "raw", atPlus10, Map.of(), CFG, CAL, DC, false, curve).isRejected());

        // curve_date + 11 (exceeds max age) -> rejected CURVE_DATE_MISMATCH
        Map<String, String> atPlus11 = validRow();
        atPlus11.put("issue_date", curveDate.minusYears(1).toString());
        atPlus11.put("pricing_mode", "CURVE");
        atPlus11.put("settlement_date", curveDate.plusDays(11).toString());
        assertEquals("CURVE_DATE_MISMATCH",
                RowValidator.validate(3L, "raw", atPlus11, Map.of(), CFG, CAL, DC, false, curve).errors().get(0).code());

        // curve_date - 1 (before curve date) -> rejected CURVE_DATE_MISMATCH
        Map<String, String> atMinus1 = validRow();
        atMinus1.put("issue_date", curveDate.minusYears(1).toString());
        atMinus1.put("pricing_mode", "CURVE");
        atMinus1.put("settlement_date", curveDate.minusDays(1).toString());
        assertEquals("CURVE_DATE_MISMATCH",
                RowValidator.validate(4L, "raw", atMinus1, Map.of(), CFG, CAL, DC, false, curve).errors().get(0).code());
    }

    @Test
    void warningCodesTriggeredWithFieldAndSuggestion() {
        Map<String, String> row = validRow();
        row.put("isin", "US0378331000"); // bad check digit -> ISIN_CHECKSUM_FAIL
        row.put("coupon_rate_pct", "25.0"); // HIGH_COUPON
        row.put("maturity_date", "2085-01-15"); // VERY_LONG_MATURITY
        row.put("market_yield_pct", "-0.5"); // NEGATIVE_YIELD + YIELD_FAR_FROM_COUPON

        RowValidator.Outcome outcome = RowValidator.validate(
                1L, "raw", row, Map.of(), CFG, CAL, DC, false, null);
        assertFalse(outcome.isRejected());
        var codes = outcome.warnings().stream().map(ValidationIssue::code).toList();
        assertTrue(codes.contains("ISIN_CHECKSUM_FAIL"));
        assertTrue(codes.contains("HIGH_COUPON"));
        assertTrue(codes.contains("VERY_LONG_MATURITY"));
        assertTrue(codes.contains("NEGATIVE_YIELD"));
        assertTrue(codes.contains("YIELD_FAR_FROM_COUPON"));
        for (ValidationIssue w : outcome.warnings()) {
            assertFalse(w.field().isBlank());
            assertFalse(w.message().isBlank());
            assertFalse(w.suggestion().isBlank());
        }
    }

    @Test
    void isinChecksumValidation() {
        assertTrue(RowValidator.isValidIsin("US0378331005")); // Apple
        assertTrue(RowValidator.isValidIsin("US5949181045")); // Microsoft
        assertFalse(RowValidator.isValidIsin("US0378331000"));
        assertFalse(RowValidator.isValidIsin("BAD"));
    }
}
