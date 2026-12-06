package com.bondforge.cli;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ScheduleCliTest {

    private static String captureStdout(Runnable action) {
        PrintStream oldOut = System.out;
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (PrintStream ps = new PrintStream(baos, true, StandardCharsets.UTF_8)) {
            System.setOut(ps);
            action.run();
        } finally {
            System.setOut(oldOut);
        }
        return baos.toString(StandardCharsets.UTF_8);
    }

    @Test
    void cliScheduleFiveYearSemiAnnual() {
        String out = captureStdout(() -> Main.main(new String[]{
                "schedule", "--issue", "2020-01-15", "--maturity", "2025-01-15",
                "--freq", "SEMI_ANNUAL", "--day-count", "30/360 US", "--bdc", "UNADJUSTED"
        }));
        assertTrue(out.contains("Total periods: 10"));
        assertTrue(out.contains("2025-01-15"));
    }

    @Test
    void cliScheduleEomMonthEnd() {
        String out = captureStdout(() -> Main.main(new String[]{
                "schedule", "--issue", "2023-08-31", "--maturity", "2025-02-28",
                "--freq", "SEMI_ANNUAL", "--day-count", "ACT/ACT ICMA", "--bdc", "UNADJUSTED", "--eom", "true"
        }));
        assertTrue(out.contains("2024-02-29"));
        assertTrue(out.contains("2024-08-31"));
        assertTrue(out.contains("Total periods: 3"));
    }

    @Test
    void cliScheduleWeekendAdjustedWithSettlementLag() {
        String out = captureStdout(() -> Main.main(new String[]{
                "schedule", "--issue", "2024-05-31", "--maturity", "2025-05-31",
                "--freq", "SEMI_ANNUAL", "--bdc", "MODIFIED_FOLLOWING",
                "--calendar", "WEEKENDS", "--trade-date", "2024-12-31", "--lag", "2"
        }));
        // 2025-05-31 is Saturday -> MF moves to 2025-05-30
        assertTrue(out.contains("2025-05-30"));
        assertTrue(out.contains("Settlement: 2025-01-02"));
    }

    @Test
    void cliScheduleZeroCoupon() {
        String out = captureStdout(() -> Main.main(new String[]{
                "schedule", "--issue", "2024-01-15", "--maturity", "2029-01-15",
                "--freq", "ZERO", "--day-count", "ACT/365F"
        }));
        assertTrue(out.contains("Total periods: 1"));
        assertTrue(out.contains("100.00"));
    }
}
