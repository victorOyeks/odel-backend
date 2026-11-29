package com.odel.identity.service;

/** The only way in from outside the package to switch {@link DevMasterCode}; used by the dev-profile configuration. */
public final class DevMasterCodeSwitch {
    private DevMasterCodeSwitch() {}

    public static void on(String sixDigits) {
        DevMasterCode.enable(sixDigits);
    }

    public static void off() {
        DevMasterCode.disable();
    }
}
