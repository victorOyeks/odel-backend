package com.odel.cbt.service;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SlipCodesTest {
    final SlipCodes codes = new SlipCodes("0123456789abcdef0123456789abcdef".getBytes());

    @Test
    void sixUnambiguousCharactersShownWithADash() {
        String c = codes.code(UUID.randomUUID(), 1);
        assertThat(c).hasSize(6).matches("[23456789ABCDEFGHJKMNPQRSTUVWXYZ]{6}");
        assertThat(c).doesNotContain("0", "O", "1", "I", "L");
        assertThat(SlipCodes.show("K7Q2MX")).isEqualTo("K7Q-2MX");
    }

    @Test
    void sameCandidateAndIssueGiveTheSameCodeAnotherIssueAnother() {
        UUID id = UUID.randomUUID();
        assertThat(codes.code(id, 1)).isEqualTo(codes.code(id, 1));
        assertThat(codes.code(id, 2)).isNotEqualTo(codes.code(id, 1));
        assertThat(new SlipCodes("another-key-another-key-another-k".getBytes()).code(id, 1)).isNotEqualTo(codes.code(id, 1));
    }

    @Test
    void codesAreSpreadOut() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 5000; i++) seen.add(codes.code(UUID.randomUUID(), 1));
        assertThat(seen.size()).isGreaterThan(4990);
    }

    @Test
    void typedCodesAreNormalisedAndCheckedAgainstTheHashOnly() {
        UUID slot = UUID.randomUUID();
        assertThat(SlipCodes.normalise(" k7q-2mx ")).isEqualTo("K7Q2MX");
        assertThat(SlipCodes.normalise("K7Q 2MX")).isEqualTo("K7Q2MX");
        assertThat(SlipCodes.normalise("K7Q-2M")).isNull();
        assertThat(SlipCodes.normalise("K0Q-2MX")).as("0 is not in the alphabet").isNull();
        String h = codes.hash(slot, "K7Q2MX");
        assertThat(h).hasSize(64).doesNotContain("K7Q2MX");
        assertThat(codes.hash(slot, SlipCodes.normalise("k7q-2mx"))).isEqualTo(h);
        assertThat(codes.hash(UUID.randomUUID(), "K7Q2MX")).as("per slot").isNotEqualTo(h);
    }

    @Test
    void shortKeysAreRefused() {
        assertThatThrownBy(() -> new SlipCodes("short".getBytes())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void receiptsLookRight() {
        for (int i = 0; i < 100; i++) assertThat(Receipts.looksRight(Receipts.next())).isTrue();
        assertThat(Receipts.looksRight("CBT-8Q4K-2219")).isTrue();
        assertThat(Receipts.looksRight("CBT-8Q4K-22")).isFalse();
    }
}
