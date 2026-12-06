package com.bondforge.cli;

import com.bondforge.audit.EngineInfo;
import com.bondforge.core.convention.BusinessDayConvention;
import com.bondforge.core.convention.CalendarRegistry;
import com.bondforge.core.convention.DayCount;
import com.bondforge.core.convention.DayCountRegistry;
import com.bondforge.core.convention.Frequency;
import com.bondforge.core.convention.HolidayCalendar;
import com.bondforge.core.schedule.CashFlow;
import com.bondforge.core.schedule.ScheduleGenerator;
import com.bondforge.core.schedule.ScheduleSpec;
import com.bondforge.core.schedule.SettlementResolver;
import com.bondforge.selfcheck.SelfCheck;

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
                case "schedule" -> runSchedule(args);
                case "bench" -> runBench(args);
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
        } catch (IllegalArgumentException ex) {
            System.err.println("Error: " + ex.getMessage());
            exitCode = 2;
        }
        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    private static int runBench(String[] args) {
        int flagStart = (args.length > 1 && !args[1].startsWith("--")) ? 2 : 1;
        Map<String, String> opts = parseFlags(args, flagStart);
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
        double seconds = elapsedNs / 1_000_000_000.0;
        double perSec = iterations / seconds;
        System.out.printf(Locale.ROOT,
                "Benchmark[schedule]: warmup=%d iterations=%d elapsed_ms=%.2f schedules_per_sec=%.1f (checksum=%d)%n",
                warmup, iterations, elapsedNs / 1_000_000.0, perSec, sink);
        return 0;
    }

    private static int runSchedule(String[] args) {
        Map<String, String> opts = parseFlags(args, 1);
        if (opts.containsKey("help") || opts.containsKey("h")) {
            printScheduleUsage();
            return 0;
        }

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
        double face = Double.parseDouble(opts.getOrDefault("face", "100.0"));
        double couponPct = Double.parseDouble(opts.getOrDefault("coupon", "5.0"));
        String rateUnit = opts.getOrDefault("rate-unit", "percent").toLowerCase(Locale.ROOT);
        double couponRate = switch (rateUnit) {
            case "percent" -> couponPct / 100.0;
            case "decimal" -> couponPct;
            default -> throw new IllegalArgumentException("Unsupported rate-unit: " + rateUnit);
        };

        ScheduleSpec spec = ScheduleSpec.builder(issueDate, maturityDate)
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

        List<CashFlow> flows = ScheduleGenerator.generate(spec);

        LocalDate settlementDate = null;
        if (opts.containsKey("settlement") || opts.containsKey("trade-date")) {
            LocalDate explicitSettle = opts.containsKey("settlement") ? LocalDate.parse(opts.get("settlement")) : null;
            LocalDate tradeDate = opts.containsKey("trade-date") ? LocalDate.parse(opts.get("trade-date")) : null;
            int lag = Integer.parseInt(opts.getOrDefault("lag", "0"));
            settlementDate = SettlementResolver.resolve(explicitSettle, tradeDate, lag, calendar);
        }

        printScheduleTable(spec, flows, settlementDate);
        return 0;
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
                    cf.periodIndex(),
                    cf.accrualStart(),
                    cf.accrualEnd(),
                    cf.paymentDate(),
                    cf.accrualFraction(),
                    cf.couponAmount(),
                    cf.principalAmount(),
                    cf.totalAmount());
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
        System.out.println("Commands: selfcheck, schedule, bench, version, help");
    }

    private static void printScheduleUsage() {
        System.out.println("Usage: bondforge schedule --issue yyyy-MM-dd --maturity yyyy-MM-dd [options]");
        System.out.println("Options:");
        System.out.println("  --first-coupon yyyy-MM-dd     Optional first coupon date (short/long stub)");
        System.out.println("  --freq NAME                   ANNUAL | SEMI_ANNUAL | QUARTERLY | MONTHLY | ZERO");
        System.out.println("  --day-count NAME              30/360 US | 30E/360 | ACT/360 | ACT/365F | ACT/ACT ISDA | ACT/ACT ICMA");
        System.out.println("  --bdc NAME                    UNADJUSTED | FOLLOWING | MODIFIED_FOLLOWING | PRECEDING");
        System.out.println("  --calendar NAME               WEEKENDS | US_SAMPLE | <csv stem>");
        System.out.println("  --eom true|false              End-of-month rule (default false)");
        System.out.println("  --adjusted-accrual true|false Use adjusted dates for accrual bounds (default true)");
        System.out.println("  --face AMOUNT                 Face value (default 100.0)");
        System.out.println("  --coupon PCT                  Annual coupon rate in percent (default 5.0)");
        System.out.println("  --trade-date yyyy-MM-dd       Trade date for settlement resolution");
        System.out.println("  --lag N                       Settlement lag in business days (default 0)");
        System.out.println("  --settlement yyyy-MM-dd       Explicit settlement date");
    }
}
