package com.bondforge;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Enforces decision D-018: core and batch packages never import org.springframework.
 */
class ArchitectureBoundaryTest {

    @Test
    void coreAndBatchMustNotImportSpring() throws IOException {
        Path base = Path.of("src/main/java/com/bondforge");
        assertTrue(Files.isDirectory(base), "Expected source root to exist");

        for (String pkg : List.of("core", "batch")) {
            Path dir = base.resolve(pkg);
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(dir)) {
                List<Path> javaFiles = walk.filter(p -> p.toString().endsWith(".java")).toList();
                for (Path file : javaFiles) {
                    String content = Files.readString(file, StandardCharsets.UTF_8);
                    assertFalse(content.contains("org.springframework"),
                            "Forbidden Spring reference in " + file);
                }
            }
        }
    }
}
