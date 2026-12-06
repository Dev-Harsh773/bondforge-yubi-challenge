package com.bondforge.selfcheck;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SelfCheckTest {
    @Test
    void selfCheckReturnsZero(@TempDir Path tempDir) {
        assertEquals(0, SelfCheck.run(tempDir, 200, 42L, 0.05));
    }
}
