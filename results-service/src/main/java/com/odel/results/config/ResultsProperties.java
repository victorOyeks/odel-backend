package com.odel.results.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** odel.results.*: where registration- and exam-service listen, the portal mode (fake | csv), the job switch and the dev-only endpoints. */
@ConfigurationProperties("odel.results")
public record ResultsProperties(String registrationUrl, String examUrl, String portalMode, boolean jobsEnabled, boolean devEndpoints) {
    public ResultsProperties {
        if (registrationUrl == null || registrationUrl.isBlank()) registrationUrl = "http://127.0.0.1:9307";
        if (examUrl == null || examUrl.isBlank()) examUrl = "http://127.0.0.1:9310";
        if (portalMode == null || portalMode.isBlank()) portalMode = "fake";
    }
}
