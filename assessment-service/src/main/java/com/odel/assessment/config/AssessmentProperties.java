package com.odel.assessment.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** odel.assessment.*: where registration- and results-service listen, the similarity that flags an upload, jobs and dev endpoints. */
@ConfigurationProperties("odel.assessment")
public record AssessmentProperties(
        String registrationUrl,
        String resultsUrl,
        int flagPercent,
        boolean jobsEnabled,
        boolean devEndpoints
) {
    public AssessmentProperties {
        if (registrationUrl == null || registrationUrl.isBlank()) {
            registrationUrl = "http://127.0.0.1:9307";
        }
        if (resultsUrl == null || resultsUrl.isBlank()) {
            resultsUrl = "http://127.0.0.1:9312";
        }
        if (flagPercent <= 0) {
            flagPercent = 30;
        }
    }
}
