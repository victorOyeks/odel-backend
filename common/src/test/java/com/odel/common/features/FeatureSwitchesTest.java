package com.odel.common.features;

import com.odel.common.ApiException;
import com.odel.common.internal.InternalClient;
import com.odel.common.tenancy.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Feature switches: on unless switched off, 403 feature_off with a plain message, kept 30 seconds, on when tenant-service cannot answer. */
class FeatureSwitchesTest {
    final UUID wesley = UUID.randomUUID();
    final InternalClient internal = mock(InternalClient.class);
    final FeatureSwitches switches = new FeatureSwitches(internal);

    @BeforeEach
    void setUp() {
        TenantContext.set(wesley);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    void answer(Map<String, Boolean> features) {
        when(internal.get(eq(InternalClient.Service.TENANT), eq("/internal/tenants/" + wesley + "/features"), eq(FeatureSwitches.Switches.class)))
                .thenReturn(new FeatureSwitches.Switches(features));
    }

    @Test
    void aFeatureWithNoSwitchIsOn() {
        answer(Map.of("FORUMS", false));
        assertThat(switches.isOn(FeatureSwitches.PROCTORED_EXAMS)).isTrue();
        assertThat(switches.isOn(FeatureSwitches.FORUMS)).isFalse();
    }

    @Test
    void aFeatureSwitchedOffIsRefusedWithAPlainMessage() {
        answer(Map.of("PROCTORED_EXAMS", false));
        assertThatThrownBy(() -> switches.require(FeatureSwitches.PROCTORED_EXAMS, "Online proctored exams"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(e.code()).isEqualTo("feature_off");
                    assertThat(e.getMessage()).isEqualTo("Online proctored exams are switched off for your university. Ask the ODeL office if you need them.");
                });
    }

    @Test
    void theAnswerIsKeptSoServicesAskOnce() {
        answer(Map.of("PROCTORED_EXAMS", true));
        switches.isOn(FeatureSwitches.PROCTORED_EXAMS);
        switches.isOn(FeatureSwitches.TRANSCRIPTS);
        switches.require(FeatureSwitches.PROCTORED_EXAMS, "Online proctored exams");
        verify(internal, times(1)).get(any(), any(String.class), eq(FeatureSwitches.Switches.class));
        switches.forget(wesley);
        switches.isOn(FeatureSwitches.PROCTORED_EXAMS);
        verify(internal, times(2)).get(any(), any(String.class), eq(FeatureSwitches.Switches.class));
    }

    @Test
    void whenTenantServiceCannotAnswerTheFeatureStaysOn() {
        when(internal.get(any(), any(String.class), eq(FeatureSwitches.Switches.class)))
                .thenThrow(new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "service_unavailable", "restarting"));
        assertThat(switches.isOn(FeatureSwitches.PROCTORED_EXAMS)).isTrue();
    }

    @Test
    void theProviderConsoleHasNoSwitches() {
        TenantContext.set(TenantContext.PLATFORM_TENANT_ID);
        assertThat(switches.isOn(FeatureSwitches.PROCTORED_EXAMS)).isTrue();
        verify(internal, times(0)).get(any(), any(String.class), eq(FeatureSwitches.Switches.class));
    }
}
