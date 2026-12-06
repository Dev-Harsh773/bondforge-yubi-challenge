package com.bondforge.audit;

/**
 * Provides static metadata about the BondForge engine build.
 */
public final class EngineInfo {
    public static final String NAME = "BondForge";
    public static final String VERSION = "1.0.0";

    private EngineInfo() {
    }

    public static String summary() {
        return NAME + " v" + VERSION + " (Java " + System.getProperty("java.version") + ")";
    }
}
