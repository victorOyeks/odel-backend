package com.odel.student.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.odel.student.repository.WelcomeRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A deleted university's waiting welcome emails are closed for good instead of being retried every round. */
class WelcomeWorkerGoneTest {

    @Test
    void aDeletedUniversitysDeliveriesEndAsFailedWithAPlainReason() {
        UUID tenant = UUID.randomUUID();
        UUID send = UUID.randomUUID();
        WelcomeRepository.Open first = new WelcomeRepository.Open(UUID.randomUUID(), tenant, send, UUID.randomUUID(), "a@uni.test", null);
        WelcomeRepository.Open second = new WelcomeRepository.Open(UUID.randomUUID(), tenant, send, UUID.randomUUID(), "b@uni.test", null);
        Instant now = Instant.parse("2026-12-01T09:00:00Z");

        List<Object[]> updates = WelcomeWorker.closedForGone(List.of(first, second), now);

        assertThat(updates).hasSize(2);
        for (int i = 0; i < updates.size(); i++) {
            Object[] row = updates.get(i);
            assertThat(row[0]).isEqualTo("FAILED");
            assertThat(row[1]).isNull();
            assertThat(row[2]).isEqualTo("University no longer exists");
            assertThat(row[3]).isEqualTo(Timestamp.from(now));
        }
        assertThat(updates.get(0)[4]).isEqualTo(first.id());
        assertThat(updates.get(1)[4]).isEqualTo(second.id());
    }
}
