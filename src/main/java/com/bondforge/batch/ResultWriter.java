package com.bondforge.batch;

import com.bondforge.core.pricing.PriceResult;
import com.bondforge.core.risk.RiskMetrics;
import com.bondforge.core.risk.ShockRow;
import com.bondforge.validation.ValidationIssue;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;

import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Writes deterministic batch outputs into {@code --out} with D-016 rounding and CSV-injection protection.
 * Timings and timestamps are strictly excluded from all result files.
 */
public final class ResultWriter implements Closeable {

    private final Path outDir;
    private final BufferedWriter pricedWriter;
    private final CSVPrinter pricedPrinter;
    private final CSVPrinter rejectedPrinter;
    private final CSVPrinter warningsPrinter;

    private final Map<String, Long> errorCodeCounts = new TreeMap<>();
    private final Map<String, Long> warningCodeCounts = new TreeMap<>();
    private long totalRows = 0;
    private long pricedClean = 0;
    private long pricedWithWarnings = 0;
    private long rejected = 0;
    private double totalDirtyCurrency = 0.0;

    public ResultWriter(Path outDir) throws IOException {
        this.outDir = outDir;
        Files.createDirectories(outDir);

        CSVFormat fmt = CSVFormat.DEFAULT.builder().setRecordSeparator("\n").build();
        this.pricedWriter = newWriter(outDir.resolve("priced_bonds.csv"));
        this.pricedPrinter = new CSVPrinter(this.pricedWriter, fmt);
        this.rejectedPrinter = new CSVPrinter(newWriter(outDir.resolve("rejected_records.csv")), fmt);
        this.warningsPrinter = new CSVPrinter(newWriter(outDir.resolve("warnings.csv")), fmt);

        pricedPrinter.printRecord(
                "row_number", "bond_id", "isin", "pricing_mode", "settlement_date",
                "face_value", "coupon_rate_pct", "yield_pct", "solved_ytm_pct",
                "clean_per_100", "accrued_per_100", "dirty_per_100",
                "clean_currency", "accrued_currency", "dirty_currency",
                "macaulay_duration", "modified_duration", "convexity",
                "dv01_per_100", "dv01_currency", "price_yield_elasticity",
                "shock_m100_clean", "shock_m50_clean", "shock_p50_clean", "shock_p100_clean",
                "warnings_count"
        );
        rejectedPrinter.printRecord("row_number", "bond_id", "field", "code", "message", "suggestion", "raw_line");
        warningsPrinter.printRecord("row_number", "bond_id", "field", "code", "message", "suggestion");
    }

    public void writeRow(RowResult row) throws IOException {
        totalRows++;
        for (ValidationIssue w : row.warnings()) {
            warningCodeCounts.merge(w.code(), 1L, Long::sum);
            warningsPrinter.printRecord(
                    row.rowNumber(),
                    guardCsv(row.bondId()),
                    w.field(),
                    w.code(),
                    guardCsv(w.message()),
                    guardCsv(w.suggestion())
            );
        }

        switch (row.status()) {
            case REJECTED -> {
                rejected++;
                for (ValidationIssue err : row.errors()) {
                    errorCodeCounts.merge(err.code(), 1L, Long::sum);
                    rejectedPrinter.printRecord(
                            row.rowNumber(),
                            guardCsv(row.bondId()),
                            err.field(),
                            err.code(),
                            guardCsv(err.message()),
                            guardCsv(err.suggestion()),
                            guardCsv(row.rawLine())
                    );
                }
            }
            case PRICED, PRICED_WITH_WARNINGS -> {
                if (row.status() == RowResult.Status.PRICED) {
                    pricedClean++;
                } else {
                    pricedWithWarnings++;
                }
                PriceResult pr = row.priceResult();
                totalDirtyCurrency += pr.dirtyCurrency();

                if (row.formattedPricedLine() != null) {
                    pricedWriter.write(row.formattedPricedLine());
                    pricedWriter.write('\n');
                } else {
                    pricedPrinter.printRecord((Object[]) buildPricedFields(row));
                }
            }
        }
    }

    public static String formatPricedLine(RowResult row) {
        return CSVFormat.DEFAULT.builder().setRecordSeparator("").build().format((Object[]) buildPricedFields(row));
    }

    private static String[] buildPricedFields(RowResult row) {
        PriceResult pr = row.priceResult();
        RiskMetrics rm = row.riskMetrics();
        List<ShockRow> shocks = row.shockRows();

        String yieldPctStr = Double.isNaN(pr.yieldUsed()) ? "" : round(pr.yieldUsed() * 100.0, 10);
        String solvedYtmStr = Double.isNaN(row.solvedYtmDecimal()) ? "" : round(row.solvedYtmDecimal() * 100.0, 10);
        String macStr = Double.isNaN(rm.macaulayDurationYears()) ? "" : round(rm.macaulayDurationYears(), 8);
        String elastStr = rm.priceYieldElasticity().defined()
                ? round(rm.priceYieldElasticity().value(), 8)
                : "";

        return new String[]{
                Long.toString(row.rowNumber()),
                guardCsv(row.bondId()),
                guardCsv(row.isin()),
                row.validatedRow().pricingMode().name(),
                pr.settlementDate().toString(),
                round(row.validatedRow().spec().faceValue(), 2),
                round(row.validatedRow().spec().couponRate() * 100.0, 10),
                yieldPctStr,
                solvedYtmStr,
                round(pr.cleanPer100(), 8),
                round(pr.accruedPer100(), 8),
                round(pr.dirtyPer100(), 8),
                round(pr.cleanCurrency(), 2),
                round(pr.accruedCurrency(), 2),
                round(pr.dirtyCurrency(), 2),
                macStr,
                round(rm.modifiedDurationYears(), 8),
                round(rm.convexityYearsSquared(), 8),
                round(rm.dv01Per100(), 8),
                round(rm.dv01Currency(), 2),
                elastStr,
                round(shocks.get(0).shockedCleanPer100(), 8),
                round(shocks.get(1).shockedCleanPer100(), 8),
                round(shocks.get(2).shockedCleanPer100(), 8),
                round(shocks.get(3).shockedCleanPer100(), 8),
                Integer.toString(row.warnings().size())
        };
    }

    public void writeSummaries() throws IOException {
        pricedPrinter.flush();
        rejectedPrinter.flush();
        warningsPrinter.flush();

        StringBuilder txt = new StringBuilder();
        txt.append("BondForge Batch Summary\n");
        txt.append("=======================\n");
        txt.append(String.format(Locale.ROOT, "Total rows:            %d%n", totalRows));
        txt.append(String.format(Locale.ROOT, "Priced (clean):        %d%n", pricedClean));
        txt.append(String.format(Locale.ROOT, "Priced with warnings:  %d%n", pricedWithWarnings));
        txt.append(String.format(Locale.ROOT, "Rejected:              %d%n", rejected));
        txt.append(String.format(Locale.ROOT, "Total dirty currency:  %s%n", round(totalDirtyCurrency, 2)));
        txt.append("\nError counts:\n");
        if (errorCodeCounts.isEmpty()) {
            txt.append("  (none)\n");
        } else {
            errorCodeCounts.forEach((k, v) -> txt.append(String.format(Locale.ROOT, "  %-32s %d%n", k, v)));
        }
        txt.append("\nWarning counts:\n");
        if (warningCodeCounts.isEmpty()) {
            txt.append("  (none)\n");
        } else {
            warningCodeCounts.forEach((k, v) -> txt.append(String.format(Locale.ROOT, "  %-32s %d%n", k, v)));
        }
        Files.writeString(outDir.resolve("batch_summary.txt"), txt.toString(), StandardCharsets.UTF_8);

        StringBuilder json = new StringBuilder();
        json.append("{\n");
        json.append(String.format(Locale.ROOT, "  \"total\": %d,%n", totalRows));
        json.append(String.format(Locale.ROOT, "  \"priced\": %d,%n", pricedClean));
        json.append(String.format(Locale.ROOT, "  \"priced_with_warnings\": %d,%n", pricedWithWarnings));
        json.append(String.format(Locale.ROOT, "  \"rejected\": %d,%n", rejected));
        json.append(String.format(Locale.ROOT, "  \"total_dirty_currency\": %s,%n", round(totalDirtyCurrency, 2)));
        json.append("  \"error_counts\": ").append(mapToJson(errorCodeCounts)).append(",\n");
        json.append("  \"warning_counts\": ").append(mapToJson(warningCodeCounts)).append("\n");
        json.append("}\n");
        Files.writeString(outDir.resolve("batch_summary.json"), json.toString(), StandardCharsets.UTF_8);
    }

    @Override
    public void close() throws IOException {
        pricedPrinter.close();
        rejectedPrinter.close();
        warningsPrinter.close();
    }

    public long totalRows() {
        return totalRows;
    }

    public long pricedClean() {
        return pricedClean;
    }

    public long pricedWithWarnings() {
        return pricedWithWarnings;
    }

    public long rejected() {
        return rejected;
    }

    public static String round(double value, int scale) {
        if (!Double.isFinite(value)) {
            return "";
        }
        return BigDecimal.valueOf(value).setScale(scale, RoundingMode.HALF_EVEN).toPlainString();
    }

    public static String guardCsv(String cell) {
        if (cell == null || cell.isEmpty()) {
            return "";
        }
        char first = cell.charAt(0);
        if (first == '=' || first == '+' || first == '-' || first == '@') {
            return "'" + cell;
        }
        return cell;
    }

    private static BufferedWriter newWriter(Path p) throws IOException {
        return new BufferedWriter(Files.newBufferedWriter(p, StandardCharsets.UTF_8), 65536);
    }

    private static String mapToJson(Map<String, Long> map) {
        if (map.isEmpty()) {
            return "{}";
        }
        StringBuilder sb = new StringBuilder("{\n");
        int i = 0;
        for (Map.Entry<String, Long> e : map.entrySet()) {
            sb.append(String.format(Locale.ROOT, "    \"%s\": %d", e.getKey(), e.getValue()));
            if (++i < map.size()) {
                sb.append(",");
            }
            sb.append("\n");
        }
        sb.append("  }");
        return sb.toString();
    }
}
