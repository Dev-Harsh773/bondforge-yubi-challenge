package com.bondforge.golden;

import com.bondforge.selfcheck.GoldenVerifier;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

class GoldenVerificationTest {

    @Test
    void allQuantLibGoldenCasesPassWithinStrictTolerances() throws IOException {
        GoldenVerifier.GoldenReport rep = GoldenVerifier.verify(Path.of("data/golden/golden_prices.csv"));
        GoldenVerifier.printReport(rep);
        assertTrue(rep.totalCases() >= 300, "Expected at least 300 golden cases");
        assertTrue(rep.allPassed(), "Golden mismatches: " + rep.failures());
    }
}
