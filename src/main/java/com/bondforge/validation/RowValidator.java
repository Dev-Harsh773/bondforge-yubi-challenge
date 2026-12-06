package com.bondforge.validation;

import com.bondforge.core.convention.BusinessDayConvention;
import com.bondforge.core.convention.CalendarRegistry;
import com.bondforge.core.convention.DayCount;
import com.bondforge.core.convention.DayCountRegistry;
import com.bondforge.core.convention.Frequency;
import com.bondforge.core.convention.HolidayCalendar;
import com.bondforge.core.curve.YieldCurve;
import com.bondforge.core.pricing.PricingException;
import com.bondforge.core.pricing.YieldPricer;
import com.bondforge.core.schedule.ScheduleSpec;
import com.bondforge.core.schedule.SettlementResolver;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Validates a single mapped bond row against A5.8 error and warning rules,
 * reusing Section 2 convention parsers and {@link PricingException} codes.
 */
public final class RowValidator {

    public record ValidatedRow(
            long rowNumber,
            String bondId,
            String isin,
            ScheduleSpec spec,
            LocalDate settlementDate,
            PricingMode pricingMode,
            double marketYieldDecimal,
            double cleanPricePer100,
            double spreadBp
    ) {
    }

    public record Outcome(
            ValidatedRow validRow,
            List<ValidationIssue> errors,
            List<ValidationIssue> warnings
    ) {
        public boolean isRejected() {
            return !errors.isEmpty();
        }
    }

    private RowValidator() {
    }

    public static Outcome validate(
            long rowNumber,
            String rawLine,
            Map<String, String> row,
            Map<String, String> defaults,
            ValidationConfig config,
            CalendarRegistry calendars,
            DayCountRegistry dayCounts,
            boolean rateUnitDecimal,
            YieldCurve curve) {

        List<ValidationIssue> errors = new ArrayList<>();
        List<ValidationIssue> warnings = new ArrayList<>();

        String bondId = trimOrEmpty(row.get("bond_id"));
        String isin = trimOrEmpty(row.get("isin"));
        if (!isin.isEmpty() && !isValidIsin(isin)) {
            warnings.add(issue(rowNumber, bondId, "isin", "ISIN_CHECKSUM_FAIL",
                    "ISIN '" + isin + "' failed ISO 6166 format/checksum validation",
                    "Verify the 12-character ISIN check digit", rawLine));
        }

        double faceValue = parsePositiveDouble(
                row, defaults, "face_value", rowNumber, bondId, rawLine, errors,
                "NON_POSITIVE_FACE", "face_value must be > 0", "Provide a positive face value such as 100 or 1000");

        double couponPct = parseCouponPct(
                row, rowNumber, bondId, rawLine, rateUnitDecimal, errors);

        LocalDate issueDate = parseIsoDate(row.get("issue_date"), "issue_date", rowNumber, bondId, rawLine, errors);
        LocalDate maturityDate = parseIsoDate(row.get("maturity_date"), "maturity_date", rowNumber, bondId, rawLine, errors);
        if (issueDate != null && maturityDate != null && !maturityDate.isAfter(issueDate)) {
            errors.add(issue(rowNumber, bondId, "maturity_date", "MATURITY_NOT_AFTER_ISSUE",
                    "maturity_date (" + maturityDate + ") must be after issue_date (" + issueDate + ")",
                    "Ensure maturity_date is strictly later than issue_date", rawLine));
        }

        Frequency freq = parseFrequency(
                valueOrDefault(row, defaults, "frequency"), rowNumber, bondId, rawLine, errors);

        LocalDate firstCouponDate = null;
        String rawFirstCoupon = trimOrEmpty(row.get("first_coupon_date"));
        if (!rawFirstCoupon.isEmpty()) {
            firstCouponDate = parseIsoDate(rawFirstCoupon, "first_coupon_date", rowNumber, bondId, rawLine, errors);
            if (firstCouponDate != null && issueDate != null && maturityDate != null) {
                if (!firstCouponDate.isAfter(issueDate) || firstCouponDate.isAfter(maturityDate)
                        || (freq != null && freq.isZero())) {
                    errors.add(issue(rowNumber, bondId, "first_coupon_date", "FIRST_COUPON_INVALID",
                            "first_coupon_date (" + firstCouponDate + ") must lie in (issue_date, maturity_date] for coupon bonds",
                            "Use a valid first coupon date after issue and on or before maturity, or leave blank", rawLine));
                }
            }
        }

        DayCount dayCount = parseDayCount(
                valueOrDefault(row, defaults, "day_count"), dayCounts, rowNumber, bondId, rawLine, errors);
        BusinessDayConvention bdc = parseBdc(
                valueOrDefault(row, defaults, "business_day_convention"), rowNumber, bondId, rawLine, errors);
        HolidayCalendar calendar = parseCalendar(
                valueOrDefault(row, defaults, "calendar"), calendars, rowNumber, bondId, rawLine, errors);
        boolean eom = parseBoolean(
                valueOrDefault(row, defaults, "eom"), "eom", rowNumber, bondId, rawLine, errors);

        LocalDate settlementDate = resolveSettlement(row, defaults, calendar, rowNumber, bondId, rawLine, errors);
        if (settlementDate != null && issueDate != null && settlementDate.isBefore(issueDate)) {
            errors.add(issue(rowNumber, bondId, "settlement_date", "SETTLEMENT_BEFORE_ISSUE",
                    "Settlement date (" + settlementDate + ") is before issue_date (" + issueDate + ")",
                    "Use a settlement date on or after issue_date", rawLine));
        }
        if (settlementDate != null && maturityDate != null && !settlementDate.isBefore(maturityDate)) {
            errors.add(issue(rowNumber, bondId, "settlement_date", "SETTLEMENT_NOT_BEFORE_MATURITY",
                    "Settlement date (" + settlementDate + ") must be strictly before maturity_date (" + maturityDate + ")",
                    "Use a settlement date before maturity_date", rawLine));
        }

        double spreadBp = parseOptionalDouble(
                valueOrDefault(row, defaults, "spread_bps"), "spread_bps", 0.0, rowNumber, bondId, rawLine, errors);

        PricingMode mode = resolvePricingMode(row, curve, rowNumber, bondId, rawLine, errors);
        double yieldDecimal = Double.NaN;
        double cleanPrice = Double.NaN;

        if (mode == PricingMode.YIELD) {
            String rawY = trimOrEmpty(row.get("market_yield_pct"));
            if (rawY.isEmpty()) {
                errors.add(issue(rowNumber, bondId, "market_yield_pct", "MISSING_YIELD",
                        "market_yield_pct is required in YIELD pricing mode",
                        "Provide market_yield_pct or switch pricing_mode", rawLine));
            } else {
                double yPct = parseNumeric(rawY, "market_yield_pct", rowNumber, bondId, rawLine, errors);
                if (Double.isFinite(yPct)) {
                    double yDec = rateUnitDecimal ? yPct : (yPct / 100.0);
                    double yPctNorm = yDec * 100.0;
                    int f = (freq == null || freq.isZero()) ? YieldPricer.DEFAULT_ZERO_COMPOUNDING_FREQ : freq.periodsPerYear();
                    if (1.0 + yDec / f <= 0.0) {
                        errors.add(issue(rowNumber, bondId, "market_yield_pct", "YIELD_OUT_OF_DOMAIN",
                                "Yield " + yPctNorm + "% violates domain 1 + y/f > 0 (f=" + f + ")",
                                "Provide a yield strictly greater than -" + (f * 100.0) + "%", rawLine));
                    } else {
                        yieldDecimal = yDec;
                        if (yPctNorm < 0.0) {
                            warnings.add(issue(rowNumber, bondId, "market_yield_pct", "NEGATIVE_YIELD",
                                    "Negative yield (" + yPctNorm + "%)",
                                    "Confirm negative yield is intentional", rawLine));
                        }
                        if (Double.isFinite(couponPct) && Math.abs(yPctNorm - couponPct) > config.yieldFarFromCouponPct()) {
                            warnings.add(issue(rowNumber, bondId, "market_yield_pct", "YIELD_FAR_FROM_COUPON",
                                    "Yield (" + yPctNorm + "%) differs from coupon (" + couponPct + "%) by > "
                                            + config.yieldFarFromCouponPct() + "%",
                                    "Verify yield and coupon rate units", rawLine));
                        }
                    }
                }
            }
        } else if (mode == PricingMode.PRICE_TO_YIELD) {
            String rawP = trimOrEmpty(row.get("clean_price"));
            if (rawP.isEmpty()) {
                errors.add(issue(rowNumber, bondId, "clean_price", "MISSING_PRICE",
                        "clean_price is required in PRICE_TO_YIELD pricing mode",
                        "Provide clean_price or switch pricing_mode", rawLine));
            } else {
                double p = parseNumeric(rawP, "clean_price", rowNumber, bondId, rawLine, errors);
                if (Double.isFinite(p)) {
                    if (p <= 0.0) {
                        errors.add(issue(rowNumber, bondId, "clean_price", "INVALID_PRICE",
                                "clean_price (" + p + ") must be > 0",
                                "Provide a positive clean price per 100 face", rawLine));
                    } else {
                        cleanPrice = p;
                    }
                }
            }
        } else if (mode == PricingMode.CURVE) {
            if (curve == null) {
                errors.add(issue(rowNumber, bondId, "pricing_mode", "CURVE_DATE_MISMATCH",
                        "Row requests CURVE pricing mode but no --curve file was supplied",
                        "Pass --curve <file> on the CLI", rawLine));
            } else if (settlementDate != null && (settlementDate.isBefore(curve.curveDate())
                    || settlementDate.isAfter(curve.curveDate().plusDays(config.curveMaxAgeDays())))) {
                errors.add(issue(rowNumber, bondId, "curve_date", "CURVE_DATE_MISMATCH",
                        "Settlement date (" + settlementDate + ") is outside curve window ["
                                + curve.curveDate() + ", " + curve.curveDate().plusDays(config.curveMaxAgeDays()) + "]",
                        "Provide a curve within " + config.curveMaxAgeDays() + " days on or before settlement date", rawLine));
            }
        }

        if (Double.isFinite(couponPct) && couponPct > config.highCouponPct()) {
            warnings.add(issue(rowNumber, bondId, "coupon_rate_pct", "HIGH_COUPON",
                    "Coupon rate (" + couponPct + "%) exceeds threshold " + config.highCouponPct() + "%",
                    "Confirm percent vs decimal units", rawLine));
        }
        if (issueDate != null && maturityDate != null && maturityDate.isAfter(issueDate)) {
            double approxYears = ChronoUnit.DAYS.between(issueDate, maturityDate) / 365.25;
            if (approxYears > config.veryLongMaturityYears()) {
                warnings.add(issue(rowNumber, bondId, "maturity_date", "VERY_LONG_MATURITY",
                        "Maturity exceeds " + config.veryLongMaturityYears() + " years",
                        "Verify maturity_date year", rawLine));
            }
        }

        if (!errors.isEmpty()) {
            return new Outcome(null, errors, warnings);
        }

        ScheduleSpec spec = ScheduleSpec.builder(issueDate, maturityDate)
                .firstCouponDate(firstCouponDate)
                .frequency(freq)
                .dayCount(dayCount)
                .businessDayConvention(bdc)
                .calendar(calendar)
                .eom(eom)
                .faceValue(faceValue)
                .couponRate(couponPct / 100.0)
                .build();

        return new Outcome(new ValidatedRow(
                rowNumber, bondId, isin, spec, settlementDate, mode, yieldDecimal, cleanPrice, spreadBp),
                errors, warnings);
    }

    private static PricingMode resolvePricingMode(
            Map<String, String> row,
            YieldCurve curve,
            long rowNumber,
            String bondId,
            String rawLine,
            List<ValidationIssue> errors) {
        String raw = trimOrEmpty(row.get("pricing_mode"));
        if (!raw.isEmpty()) {
            try {
                return PricingMode.parse(raw);
            } catch (IllegalArgumentException ex) {
                errors.add(issue(rowNumber, bondId, "pricing_mode", "UNSUPPORTED_PRICING_MODE",
                        ex.getMessage(), "Use YIELD, CURVE, or PRICE_TO_YIELD", rawLine));
                return null;
            }
        }
        if (!trimOrEmpty(row.get("clean_price")).isEmpty()) {
            return PricingMode.PRICE_TO_YIELD;
        }
        if (!trimOrEmpty(row.get("market_yield_pct")).isEmpty()) {
            return PricingMode.YIELD;
        }
        if (curve != null) {
            return PricingMode.CURVE;
        }
        return PricingMode.YIELD;
    }

    private static LocalDate resolveSettlement(
            Map<String, String> row,
            Map<String, String> defaults,
            HolidayCalendar calendar,
            long rowNumber,
            String bondId,
            String rawLine,
            List<ValidationIssue> errors) {
        String rawSettle = trimOrEmpty(row.get("settlement_date"));
        if (!rawSettle.isEmpty()) {
            return parseIsoDate(rawSettle, "settlement_date", rowNumber, bondId, rawLine, errors);
        }
        String rawTrade = trimOrEmpty(row.get("trade_date"));
        if (!rawTrade.isEmpty()) {
            LocalDate trade = parseIsoDate(rawTrade, "trade_date", rowNumber, bondId, rawLine, errors);
            double lagD = parseOptionalDouble(
                    valueOrDefault(row, defaults, "settlement_lag"), "settlement_lag", 0.0,
                    rowNumber, bondId, rawLine, errors);
            int lag = (int) lagD;
            if (lag < 0 || lag != lagD) {
                errors.add(issue(rowNumber, bondId, "settlement_lag", "NON_NUMERIC",
                        "settlement_lag must be a non-negative integer", "Use 0, 1, 2, ...", rawLine));
                return null;
            }
            if (trade != null && calendar != null) {
                return SettlementResolver.resolveFromTradeDate(trade, lag, calendar);
            }
            return null;
        }
        errors.add(issue(rowNumber, bondId, "settlement_date", "BAD_DATE",
                "Either settlement_date or trade_date must be provided",
                "Provide ISO yyyy-MM-dd settlement_date or trade_date", rawLine));
        return null;
    }

    private static double parsePositiveDouble(
            Map<String, String> row,
            Map<String, String> defaults,
            String field,
            long rowNumber,
            String bondId,
            String rawLine,
            List<ValidationIssue> errors,
            String nonPosCode,
            String nonPosMsg,
            String suggestion) {
        String raw = valueOrDefault(row, defaults, field);
        double v = parseNumeric(raw, field, rowNumber, bondId, rawLine, errors);
        if (Double.isFinite(v) && v <= 0.0) {
            errors.add(issue(rowNumber, bondId, field, nonPosCode, nonPosMsg + " (got " + v + ")", suggestion, rawLine));
            return Double.NaN;
        }
        return v;
    }

    private static double parseCouponPct(
            Map<String, String> row,
            long rowNumber,
            String bondId,
            String rawLine,
            boolean rateUnitDecimal,
            List<ValidationIssue> errors) {
        String raw = trimOrEmpty(row.get("coupon_rate_pct"));
        double v = parseNumeric(raw, "coupon_rate_pct", rowNumber, bondId, rawLine, errors);
        if (!Double.isFinite(v)) {
            return Double.NaN;
        }
        double pct = rateUnitDecimal ? (v * 100.0) : v;
        if (pct < 0.0) {
            errors.add(issue(rowNumber, bondId, "coupon_rate_pct", "NEGATIVE_COUPON",
                    "coupon_rate_pct (" + pct + "%) cannot be negative",
                    "Use 0 for zero-coupon bonds or a positive coupon rate", rawLine));
            return Double.NaN;
        }
        return pct;
    }

    private static double parseOptionalDouble(
            String raw,
            String field,
            double fallback,
            long rowNumber,
            String bondId,
            String rawLine,
            List<ValidationIssue> errors) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        return parseNumeric(raw, field, rowNumber, bondId, rawLine, errors);
    }

    private static double parseNumeric(
            String raw,
            String field,
            long rowNumber,
            String bondId,
            String rawLine,
            List<ValidationIssue> errors) {
        if (raw == null || raw.isBlank()) {
            errors.add(issue(rowNumber, bondId, field, "NON_NUMERIC",
                    "Missing numeric value for " + field, "Provide a valid decimal using '.'", rawLine));
            return Double.NaN;
        }
        String trimmed = raw.trim();
        if (trimmed.indexOf(',') >= 0) {
            errors.add(issue(rowNumber, bondId, field, "NON_NUMERIC",
                    "Locale-specific comma in number '" + trimmed + "' for " + field,
                    "Use '.' as decimal separator with no grouping commas", rawLine));
            return Double.NaN;
        }
        try {
            double v = Double.parseDouble(trimmed);
            if (!Double.isFinite(v)) {
                errors.add(issue(rowNumber, bondId, field, "NON_NUMERIC",
                        "Non-finite value '" + trimmed + "' for " + field,
                        "Provide a finite decimal number", rawLine));
                return Double.NaN;
            }
            return v;
        } catch (NumberFormatException ex) {
            errors.add(issue(rowNumber, bondId, field, "NON_NUMERIC",
                    "Invalid number '" + trimmed + "' for " + field,
                    "Provide a valid decimal using '.'", rawLine));
            return Double.NaN;
        }
    }

    private static LocalDate parseIsoDate(
            String raw,
            String field,
            long rowNumber,
            String bondId,
            String rawLine,
            List<ValidationIssue> errors) {
        if (raw == null || raw.isBlank()) {
            errors.add(issue(rowNumber, bondId, field, "BAD_DATE",
                    "Missing date for " + field, "Use ISO yyyy-MM-dd format", rawLine));
            return null;
        }
        try {
            return LocalDate.parse(raw.trim());
        } catch (DateTimeParseException ex) {
            errors.add(issue(rowNumber, bondId, field, "BAD_DATE",
                    "Invalid date '" + raw.trim() + "' for " + field,
                    "Use ISO yyyy-MM-dd format", rawLine));
            return null;
        }
    }

    private static Frequency parseFrequency(
            String raw, long rowNumber, String bondId, String rawLine, List<ValidationIssue> errors) {
        try {
            return Frequency.parse(raw);
        } catch (IllegalArgumentException ex) {
            errors.add(issue(rowNumber, bondId, "frequency", "UNSUPPORTED_FREQUENCY",
                    ex.getMessage(), "Use ANNUAL, SEMI_ANNUAL, QUARTERLY, MONTHLY, or ZERO", rawLine));
            return null;
        }
    }

    private static DayCount parseDayCount(
            String raw, DayCountRegistry reg, long rowNumber, String bondId, String rawLine, List<ValidationIssue> errors) {
        try {
            return reg.get(raw);
        } catch (IllegalArgumentException ex) {
            errors.add(issue(rowNumber, bondId, "day_count", "UNSUPPORTED_DAY_COUNT",
                    ex.getMessage(), "Use 30/360 US, 30E/360, ACT/360, ACT/365F, ACT/ACT ISDA, or ACT/ACT ICMA", rawLine));
            return null;
        }
    }

    private static BusinessDayConvention parseBdc(
            String raw, long rowNumber, String bondId, String rawLine, List<ValidationIssue> errors) {
        try {
            return BusinessDayConvention.parse(raw);
        } catch (IllegalArgumentException ex) {
            errors.add(issue(rowNumber, bondId, "business_day_convention", "UNSUPPORTED_BDC",
                    ex.getMessage(), "Use UNADJUSTED, FOLLOWING, MODIFIED_FOLLOWING, or PRECEDING", rawLine));
            return null;
        }
    }

    private static HolidayCalendar parseCalendar(
            String raw, CalendarRegistry reg, long rowNumber, String bondId, String rawLine, List<ValidationIssue> errors) {
        try {
            return reg.get(raw);
        } catch (IllegalArgumentException ex) {
            errors.add(issue(rowNumber, bondId, "calendar", "UNKNOWN_CALENDAR",
                    ex.getMessage(), "Use WEEKENDS or a calendar CSV loaded from data/calendars", rawLine));
            return null;
        }
    }

    private static boolean parseBoolean(
            String raw, String field, long rowNumber, String bondId, String rawLine, List<ValidationIssue> errors) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "true", "1", "yes", "y" -> true;
            case "false", "0", "no", "n" -> false;
            default -> {
                errors.add(issue(rowNumber, bondId, field, "NON_NUMERIC",
                        "Invalid boolean '" + raw + "' for " + field, "Use true or false", rawLine));
                yield false;
            }
        };
    }

    public static boolean isValidIsin(String isin) {
        if (isin == null || isin.length() != 12) {
            return false;
        }
        if (!Character.isLetter(isin.charAt(0)) || !Character.isLetter(isin.charAt(1))) {
            return false;
        }
        StringBuilder digits = new StringBuilder(24);
        for (int i = 0; i < 11; i++) {
            char c = Character.toUpperCase(isin.charAt(i));
            if (c >= '0' && c <= '9') {
                digits.append(c);
            } else if (c >= 'A' && c <= 'Z') {
                digits.append(10 + (c - 'A'));
            } else {
                return false;
            }
        }
        char checkChar = isin.charAt(11);
        if (checkChar < '0' || checkChar > '9') {
            return false;
        }
        digits.append(checkChar);

        int sum = 0;
        boolean dbl = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int d = digits.charAt(i) - '0';
            if (dbl) {
                d *= 2;
                if (d > 9) {
                    d = d / 10 + d % 10;
                }
            }
            sum += d;
            dbl = !dbl;
        }
        return sum % 10 == 0;
    }

    private static String valueOrDefault(Map<String, String> row, Map<String, String> defaults, String key) {
        String v = row.get(key);
        if (v != null && !v.isBlank()) {
            return v.trim();
        }
        return defaults.getOrDefault(key, "");
    }

    private static String trimOrEmpty(String s) {
        return s == null ? "" : s.trim();
    }

    private static ValidationIssue issue(
            long rowNumber, String bondId, String field, String code, String message, String suggestion, String rawLine) {
        return new ValidationIssue(rowNumber, bondId, field, code, message, suggestion, rawLine);
    }
}
