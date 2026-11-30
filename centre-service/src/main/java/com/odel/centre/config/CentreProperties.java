package com.odel.centre.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** odel.centre.*: where registration-, cbt- and reporting-service listen, how often the check-in code changes, the default late minute. */
@ConfigurationProperties("odel.centre")
public record CentreProperties(String registrationUrl, String cbtUrl, String reportingUrl, int qrSeconds, int lateMinutes, boolean devEndpoints) {
    public CentreProperties {
        if (registrationUrl == null || registrationUrl.isBlank()) registrationUrl = "http://127.0.0.1:9307";
        if (cbtUrl == null || cbtUrl.isBlank()) cbtUrl = "http://127.0.0.1:9311";
        if (reportingUrl == null || reportingUrl.isBlank()) reportingUrl = "http://127.0.0.1:9314";
        if (qrSeconds <= 0) qrSeconds = 20;
        if (lateMinutes <= 0) lateMinutes = 15;
    }
}
