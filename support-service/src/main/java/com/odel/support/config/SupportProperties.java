package com.odel.support.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * odel.support.*: where registration-, reporting- and centre-service listen; the hours each support level has; the reminder before
 * the end; the reopen window (also how long an unanswered question or an unconfirmed fix waits before the ticket closes on its own).
 */
@ConfigurationProperties("odel.support")
public record SupportProperties(
        String registrationUrl,
        String reportingUrl,
        String centreUrl,
        int slaHours,
        int remindHours,
        int reopenDays,
        boolean devEndpoints) {

    public SupportProperties {
        if (registrationUrl == null || registrationUrl.isBlank()) {
            registrationUrl = "http://127.0.0.1:9307";
        }
        if (reportingUrl == null || reportingUrl.isBlank()) {
            reportingUrl = "http://127.0.0.1:9314";
        }
        if (centreUrl == null || centreUrl.isBlank()) {
            centreUrl = "http://127.0.0.1:9313";
        }
        if (slaHours <= 0) {
            slaHours = 48;
        }
        if (remindHours <= 0) {
            remindHours = 6;
        }
        if (reopenDays <= 0) {
            reopenDays = 7;
        }
    }
}
