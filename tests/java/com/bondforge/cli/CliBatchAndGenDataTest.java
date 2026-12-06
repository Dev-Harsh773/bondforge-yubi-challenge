package com.bondforge.cli;

import com.bondforge.batch.FileValidationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CliBatchAndGenDataTest {

    @TempDir
    Path tempDir;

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
    void cliGenDataAndBatchEndToEnd() {
        Path genCsv = tempDir.resolve("gen50.csv");
        String genOut = captureStdout(() -> Main.main(new String[]{
                "gen-data", "--n", "50", "--seed", "7", "--invalid-rate", "0.10", "--out", genCsv.toString()
        }));
        assertTrue(genOut.contains("Generated 50 rows"));
        assertTrue(Files.isRegularFile(genCsv));

        Path outDir = tempDir.resolve("batch_out");
        String batchOut = captureStdout(() -> Main.main(new String[]{
                "batch", "--bonds", genCsv.toString(),
                "--curve", "data/sample/curve_sample.csv",
                "--out", outDir.toString(), "--threads", "2"
        }));
        assertTrue(batchOut.contains("Batch complete: total=50"));
        assertTrue(Files.isRegularFile(outDir.resolve("manifest.json")));
        assertTrue(Files.isRegularFile(outDir.resolve("results_digest.txt")));
    }

    @Test
    void cliBatchBrokenCsvThrowsFileValidationBeforeExit() {
        assertThrows(FileValidationException.class, () ->
                com.bondforge.batch.BatchRunner.run(new com.bondforge.batch.BatchConfig(
                        Path.of("data/sample/broken_missing_column.csv"),
                        null, null, tempDir.resolve("broken_out"), null, 1, 100, false, 0.0)));
    }
}
