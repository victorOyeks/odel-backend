package com.odel.cbt.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * odel.cbt.*: where exam-service and registration-service listen, the fee check, the slip key (environment only), the exam-hall rules
 * (sign-in window, late sign-in, offline after, automatic pause credit, late-sync grace), hall computers (how long a set-up computer
 * stays set up, how long a setup code works), the jobs and the dev-only endpoints.
 */
@ConfigurationProperties("odel.cbt")
public record CbtProperties(String examMode, String examUrl, String registrationUrl, String feeCheck, String slipKey, int lateMinutes,
                            int signInOpensMinutes, int offlineSeconds, int maxAutoPauseMinutes, int syncGraceHours, boolean jobsEnabled,
                            boolean devEndpoints, int computerDays, int setupCodeMinutes) {
    public CbtProperties {
        if (examMode == null || examMode.isBlank()) examMode = "http";
        if (examUrl == null || examUrl.isBlank()) examUrl = "http://127.0.0.1:9310";
        if (registrationUrl == null || registrationUrl.isBlank()) registrationUrl = "http://127.0.0.1:9307";
        if (feeCheck == null || feeCheck.isBlank()) feeCheck = "http";
        if (lateMinutes <= 0) lateMinutes = 30;
        if (signInOpensMinutes <= 0) signInOpensMinutes = 60;
        if (offlineSeconds <= 0) offlineSeconds = 60;
        if (maxAutoPauseMinutes < 0) maxAutoPauseMinutes = 30;
        if (syncGraceHours <= 0) syncGraceHours = 48;
        if (computerDays <= 0) computerDays = 30;
        if (setupCodeMinutes <= 0) setupCodeMinutes = 10;
    }

    public boolean examFake() {
        return "fake".equalsIgnoreCase(examMode);
    }

    public boolean feeStub() {
        return "stub".equalsIgnoreCase(feeCheck);
    }
}
