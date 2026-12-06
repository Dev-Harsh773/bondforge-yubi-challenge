package com.bondforge.selfcheck;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class SelfCheckTest {
    @Test
    void selfCheckReturnsZero() {
        assertEquals(0, SelfCheck.run());
    }
}
