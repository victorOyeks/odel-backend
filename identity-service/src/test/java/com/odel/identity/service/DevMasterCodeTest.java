package com.odel.identity.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class DevMasterCodeTest {
    final Instant now = Instant.parse("2026-11-29T10:00:00Z");
    final CodePolicy.Stored live = new CodePolicy.Stored("realhash", now, now.plus(Duration.ofMinutes(15)), 0);

    @AfterEach
    void off() {
        DevMasterCodeSwitch.off();
    }

    @Test
    void offByDefaultSoTheDevCodeIsJustAWrongCode() {
        assertThat(DevMasterCode.matches("159753")).isFalse();
        assertThat(CodePolicy.check(live, "otherhash", "159753", now).verdict()).isEqualTo(CodePolicy.CheckVerdict.WRONG);
    }

    @Test
    void whenOnTheDevCodeAndTheRealCodeBothWork() {
        DevMasterCodeSwitch.on("159753");
        assertThat(CodePolicy.check(live, "otherhash", "159753", now).verdict()).isEqualTo(CodePolicy.CheckVerdict.OK);
        assertThat(CodePolicy.check(live, "realhash", "482913", now).verdict()).isEqualTo(CodePolicy.CheckVerdict.OK);
        assertThat(CodePolicy.check(live, "otherhash", "111111", now).verdict()).isEqualTo(CodePolicy.CheckVerdict.WRONG);
        assertThat(CodePolicy.check(null, "x", "159 753", now).verdict()).isEqualTo(CodePolicy.CheckVerdict.OK);
    }
}
