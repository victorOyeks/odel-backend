package com.odel.reporting.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * odel.reporting.*: where the services it reads listen, the job switch, the refresh interval, the nightly inactivity run (cron, Africa/Lagos),
 * the shortest gap between two manual refreshes, and the dev-only endpoints.
 */
@ConfigurationProperties("odel.reporting")
public record ReportingProperties(String registrationUrl, String contentUrl, String liveUrl, String resultsUrl, String centreUrl, boolean jobsEnabled,
                                  Duration refreshEvery, String nightlyCron, Duration manualRefreshGap, boolean devEndpoints, String assessmentUrl) {
    public ReportingProperties {
        // B10: where assessment-service (B8) answers the assessment-completion hook.
        if (assessmentUrl == null || assessmentUrl.isBlank()) assessmentUrl = "http://127.0.0.1:9316";
        if (registrationUrl == null || registrationUrl.isBlank()) registrationUrl = "http://127.0.0.1:9307";
        if (contentUrl == null || contentUrl.isBlank()) contentUrl = "http://127.0.0.1:9308";
        if (liveUrl == null || liveUrl.isBlank()) liveUrl = "http://127.0.0.1:9309";
        if (resultsUrl == null || resultsUrl.isBlank()) resultsUrl = "http://127.0.0.1:9312";
        if (centreUrl == null || centreUrl.isBlank()) centreUrl = "http://127.0.0.1:9313";
        if (refreshEvery == null) refreshEvery = Duration.ofMinutes(15);
        if (nightlyCron == null || nightlyCron.isBlank()) nightlyCron = "0 0 2 * * *";
        if (manualRefreshGap == null) manualRefreshGap = Duration.ofMinutes(5);
    }
}
