package com.odel.tenant.service;

import com.odel.common.ApiException;
import com.odel.tenant.config.HealthProperties;
import com.odel.tenant.dto.OperationsDtos.FeatureView;
import com.odel.tenant.dto.OperationsDtos.ServiceHealth;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Feature switch views (on until switched off, not-yet features locked) and uptime from the hourly health rows. */
class OperationsRulesTest {
    @Test
    void aFeatureIsOnUntilSwitchedOff() {
        FeatureSwitchService.Feature proctored = FeatureSwitchService.feature("proctored_exams");
        assertThat(FeatureSwitchService.view(proctored, null).enabled()).isTrue();
        FeatureSwitchService.Saved off = new FeatureSwitchService.Saved(false, "Not ready this session", "Chuka Obi", Instant.now());
        FeatureView view = FeatureSwitchService.view(proctored, off);
        assertThat(view.enabled()).isFalse();
        assertThat(view.reason()).isEqualTo("Not ready this session");
        assertThat(view.changedBy()).isEqualTo("Chuka Obi");
    }

    @Test
    void aFeatureNotAvailableYetIsShownLockedAndOff() {
        FeatureView view = FeatureSwitchService.view(FeatureSwitchService.feature("OWN_CLASSROOM"), null);
        assertThat(view.available()).isFalse();
        assertThat(view.enabled()).isFalse();
        assertThat(view.availabilityLabel()).isEqualTo("Not available yet");
    }

    @Test
    void anUnknownFeatureIsNotFound() {
        assertThatThrownBy(() -> FeatureSwitchService.feature("SMS")).isInstanceOf(ApiException.class);
    }

    @Test
    void uptimeIsTheShareOfChecksThatWereUp() {
        assertThat(PlatformHealthService.uptime(1440, 1440)).isEqualTo(100.0);
        assertThat(PlatformHealthService.uptime(1440, 1438)).isEqualTo(99.9);
        assertThat(PlatformHealthService.uptime(3, 2)).isEqualTo(66.7);
        assertThat(PlatformHealthService.uptime(0, 0)).isNull();
    }

    @Test
    void aServiceNeverCheckedIsDownWithNoUptime() {
        HealthProperties.Target exams = new HealthProperties.Target("exam-service", "Exams", "http://127.0.0.1:9310");
        ServiceHealth never = PlatformHealthService.serviceHealth(exams, null, null);
        assertThat(never.up()).isFalse();
        assertThat(never.uptime24h()).isNull();
        Instant at = Instant.parse("2027-07-05T14:30:00Z");
        ServiceHealth up = PlatformHealthService.serviceHealth(exams, new PlatformHealthService.Totals(60, 60, 600, 597),
                new PlatformHealthService.Last(true, 12, at));
        assertThat(up.up()).isTrue();
        assertThat(up.uptime24h()).isEqualTo(100.0);
        assertThat(up.uptime30d()).isEqualTo(99.5);
        assertThat(PlatformHealthService.label(at, at)).isEqualTo("Mon 5 Jul, 3:30 pm");
    }
}
