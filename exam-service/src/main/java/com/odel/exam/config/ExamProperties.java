package com.odel.exam.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** odel.exam.*: where registration-service listens, the quiet time before "scripts ready", the job switch and the dev-only endpoints. */
@ConfigurationProperties("odel.exam")
public record ExamProperties(String registrationUrl, int scriptsReadyAfterMinutes, boolean jobsEnabled, boolean devEndpoints) {
    public ExamProperties {
        if (registrationUrl == null || registrationUrl.isBlank()) registrationUrl = "http://127.0.0.1:9307";
        if (scriptsReadyAfterMinutes < 0) scriptsReadyAfterMinutes = 60;
    }
}
