package com.odel.identity.service;

/**
 * Dev only: one fixed 6-digit code that every code box also accepts (the authenticator's two-step, set-up, and every emailed
 * code), next to the real code, so testers need not open an authenticator app or an inbox each time (owner, 29 Nov 2026).
 * Switched on only by {@link com.odel.identity.config.DevMasterCodeConfig} when ODEL_DEV_MASTER_CODE is set AND the dev
 * profile is active; anywhere else the service refuses to start. Off by default, so production never accepts it.
 */
public final class DevMasterCode {
    private static volatile String code;

    private DevMasterCode() {}

    static void enable(String sixDigits) {
        code = sixDigits;
    }

    static void disable() {
        code = null;
    }

    public static boolean enabled() {
        return code != null;
    }

    /** True when the dev code is on and the typed value is it (spaces ignored). */
    public static boolean matches(String typed) {
        String c = code;
        if (c == null || typed == null) return false;
        return java.security.MessageDigest.isEqual(c.getBytes(), typed.replace(" ", "").getBytes());
    }
}
