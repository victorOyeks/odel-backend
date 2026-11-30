package com.odel.tenant.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * odel.health.*: the services whose /actuator/health the provider console checks every minute (SA-06), where content-service listens
 * (video), and the job switch.
 */
@ConfigurationProperties("odel.health")
public record HealthProperties(boolean jobsEnabled, List<Target> services, String contentUrl) {
    /** One service: its name, the label people see and its base URL. */
    public record Target(String name, String label, String url) {}

    public HealthProperties {
        if (services == null) {
            services = List.of();
        }
        if (contentUrl == null || contentUrl.isBlank()) {
            contentUrl = "http://127.0.0.1:9308";
        }
    }
}
