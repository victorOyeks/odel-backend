package com.odel.cbt.service;

import com.odel.cbt.entity.Attempt;
import com.odel.cbt.entity.Candidate;
import com.odel.cbt.entity.Sitting;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The console's seat states (CO-05): not eligible, seat to follow, seated, signed in, writing, offline after 60 s, paused, submitted, absent. */
class ViewsTest {
    final Instant now = Instant.parse("2027-04-12T08:30:00Z");

    Candidate cand(Candidate.Eligibility e, boolean seated) {
        Candidate c = new Candidate();
        c.setStatus(Candidate.Status.BOOKED);
        c.setEligibility(e);
        c.setAttendance(Candidate.Attendance.NONE);
        if (seated) {
            c.setSittingId(UUID.randomUUID());
            c.setSeat("A-14");
        }
        return c;
    }

    @Test
    void states() {
        Sitting st = new Sitting();
        assertThat(Views.state(cand(Candidate.Eligibility.NOT_PAID, false), null, st, now, 60)).isEqualTo("NOT_ELIGIBLE");
        assertThat(Views.state(cand(Candidate.Eligibility.ELIGIBLE, false), null, st, now, 60)).isEqualTo("SEAT_TO_FOLLOW");
        assertThat(Views.state(cand(Candidate.Eligibility.ELIGIBLE, true), null, st, now, 60)).isEqualTo("SEATED");
        Attempt a = new Attempt();
        a.setStatus(Attempt.Status.IN_PROGRESS);
        a.setLastContactAt(now.minusSeconds(5));
        Candidate c = cand(Candidate.Eligibility.ELIGIBLE, true);
        assertThat(Views.state(c, a, st, now, 60)).isEqualTo("SIGNED_IN");
        st.setStartedAt(now.minusSeconds(1800));
        assertThat(Views.state(c, a, st, now, 60)).isEqualTo("WRITING");
        a.setLastContactAt(now.minusSeconds(61));
        assertThat(Views.state(c, a, st, now, 60)).isEqualTo("OFFLINE");
        st.setPausedAt(now.minusSeconds(10));
        a.setLastContactAt(now);
        assertThat(Views.state(c, a, st, now, 60)).isEqualTo("PAUSED");
        a.setStatus(Attempt.Status.AWAITING_SYNC);
        assertThat(Views.state(c, a, st, now, 60)).isEqualTo("AWAITING_SYNC");
        a.setStatus(Attempt.Status.SUBMITTED);
        assertThat(Views.state(c, a, st, now, 60)).isEqualTo("SUBMITTED");
        Candidate absent = cand(Candidate.Eligibility.ELIGIBLE, true);
        absent.setAttendance(Candidate.Attendance.ABSENT);
        assertThat(Views.state(absent, null, st, now, 60)).isEqualTo("ABSENT");
    }
}
