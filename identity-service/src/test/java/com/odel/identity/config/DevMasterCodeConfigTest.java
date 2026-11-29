package com.odel.identity.config;

import com.odel.identity.service.DevMasterCode;
import com.odel.identity.service.DevMasterCodeSwitch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DevMasterCodeConfigTest {
    @AfterEach
    void off() {
        DevMasterCodeSwitch.off();
    }

    @Test
    void refusesToStartOutsideTheDevProfile() {
        MockEnvironment prod = new MockEnvironment();
        prod.setActiveProfiles("prod");
        assertThatThrownBy(() -> new DevMasterCodeConfig("159753", prod)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("refusing to start");
        assertThat(DevMasterCode.enabled()).isFalse();
    }

    @Test
    void onOnlyWithTheDevProfileAndOffWhenUnset() {
        MockEnvironment dev = new MockEnvironment();
        dev.setActiveProfiles("dev");
        new DevMasterCodeConfig("159753", dev);
        assertThat(DevMasterCode.matches("159753")).isTrue();
        new DevMasterCodeConfig("", dev);
        assertThat(DevMasterCode.enabled()).isFalse();
    }
}
