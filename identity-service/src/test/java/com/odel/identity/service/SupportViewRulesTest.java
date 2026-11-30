package com.odel.identity.service;

import com.odel.common.ApiException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A support view: a reason and a ticket to start, 30 minutes at most, ended by hand or by time, then refused with view_ended. */
class SupportViewRulesTest {
    final Instant start = Instant.parse("2027-02-16T14:14:00Z");

    @Test
    void aViewLastsThirtyMinutesAtMost() {
        assertThat(SupportViewRules.minutes(null)).isEqualTo(30);
        assertThat(SupportViewRules.minutes(10)).isEqualTo(10);
        assertThat(SupportViewRules.minutes(120)).isEqualTo(30);
        assertThat(SupportViewRules.minutes(1)).isEqualTo(5);
    }

    @Test
    void aViewIsActiveUntilItsTimeRunsOut() {
        Instant expires = start.plusSeconds(30 * 60);
        assertThat(SupportViewRules.status(expires, null, start.plusSeconds(60))).isEqualTo("ACTIVE");
        assertThat(SupportViewRules.status(expires, null, expires)).isEqualTo("EXPIRED");
        assertThat(SupportViewRules.status(expires, start.plusSeconds(300), start.plusSeconds(400))).isEqualTo("ENDED");
        assertThat(SupportViewRules.minutesLeft(expires, expires.minusSeconds(20))).isEqualTo(1);
        assertThat(SupportViewRules.minutesLeft(expires, start)).isEqualTo(30);
        assertThat(SupportViewRules.minutesLeft(expires, expires.plusSeconds(5))).isZero();
    }

    @Test
    void aReasonAndATicketAreRequired() {
        assertThat(SupportViewRules.reasonOk(null)).isFalse();
        assertThat(SupportViewRules.reasonOk("  looking ")).isFalse();
        assertThat(SupportViewRules.reasonOk("Student cannot see her CSC 201 results")).isTrue();
        assertThat(SupportViewRules.ticketOk("TK")).isFalse();
        assertThat(SupportViewRules.ticketOk("TK-2047")).isTrue();
    }

    @Test
    void anExpiredOrEndedViewIsRefusedWithWhenItEnded() {
        SupportViewService.Saved expired = new SupportViewService.Saved(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "Adeola Okafor",
                "Student cannot see her results", "TK-2047", "Chuka Obi", start, start.plusSeconds(1800), null);
        assertThatThrownBy(() -> SupportViewService.requireOpen(expired, start.plusSeconds(1801)))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.code()).isEqualTo("view_ended");
                    assertThat(e.status().value()).isEqualTo(410);
                    assertThat(e.getMessage()).isEqualTo("This support view ended at 3:44 pm. Start a new one with a reason if you still need to look.");
                });
        SupportViewService.requireOpen(expired, start.plusSeconds(60));
    }
}
