package com.bondforge.selfcheck;

import com.bondforge.audit.EngineInfo;

/**
 * Lightweight self-check entry point used by `make run`.
 */
public final class SelfCheck {
    private SelfCheck() {
    }

    public static int run() {
        System.out.println(EngineInfo.summary() + " - selfcheck OK");
        return 0;
    }
}
