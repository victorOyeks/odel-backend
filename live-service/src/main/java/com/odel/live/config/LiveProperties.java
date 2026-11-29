package com.odel.live.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * odel.live.*: the meeting provider (fake or google) and the Google OAuth client (environment only), the refresh-token key, the
 * attendance rule, where content- and registration-service listen, the fake's recording delay, the jobs and the dev-only endpoints.
 */
@ConfigurationProperties("odel.live")
public record LiveProperties(String mode, Google google, String tokenKey, int presentMinutes, String contentUrl, String registrationUrl,
                             int fakeRecordingAfterMinutes, boolean jobsEnabled, boolean devEndpoints) {
    public LiveProperties {
        if (mode == null || mode.isBlank()) mode = "fake";
        if (google == null) google = new Google(null, null, null);
        if (presentMinutes <= 0) presentMinutes = 30;
        if (contentUrl == null || contentUrl.isBlank()) contentUrl = "http://127.0.0.1:9308";
        if (registrationUrl == null || registrationUrl.isBlank()) registrationUrl = "http://127.0.0.1:9307";
    }

    public boolean fake() {
        return !"google".equalsIgnoreCase(mode);
    }

    public record Google(String clientId, String clientSecret, String redirectUri) {
        public Google {
            if (redirectUri == null || redirectUri.isBlank()) redirectUri = "http://localhost:9300/api/v1/live/google/callback";
        }
    }
}
