package com.odel.cbt.service;

import com.odel.cbt.config.CbtClock;
import com.odel.cbt.config.CbtProperties;
import com.odel.cbt.dto.CbtDtos.ClockView;
import com.odel.cbt.entity.*;
import com.odel.cbt.repository.*;
import com.odel.common.tenancy.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Every 10 seconds: candidates whose time is up (submitted if their computer is online and every answer is in, otherwise waiting for it),
 * rooms whose time is over (+10 minutes: ended by themselves, no-shows absent), late syncs past the grace window (handed over with what
 * arrived). Every 5 seconds: the hand-over outbox to exam-service. Each sitting is handled in its own university.
 */
@Service
public class CbtJobs {
    private static final Logger log = LoggerFactory.getLogger(CbtJobs.class);
    static final int TIME_UP_GRACE_SECONDS = 120;
    static final Duration AUTO_END_AFTER = Duration.ofMinutes(10);

    private final JdbcTemplate jdbc;
    private final SittingRepository sittings;
    private final SlotRepository slots;
    private final CandidateRepository candidates;
    private final AttemptRepository attempts;
    private final HallService hall;
    private final ConsoleService console;
    private final Submitter submitter;
    private final TransactionTemplate tx;
    private final CbtClock clock;
    private final CbtProperties props;

    public CbtJobs(JdbcTemplate jdbc, SittingRepository sittings, SlotRepository slots, CandidateRepository candidates, AttemptRepository attempts,
                   HallService hall, ConsoleService console, Submitter submitter, TransactionTemplate tx, CbtClock clock, CbtProperties props) {
        this.jdbc = jdbc;
        this.sittings = sittings;
        this.slots = slots;
        this.candidates = candidates;
        this.attempts = attempts;
        this.hall = hall;
        this.console = console;
        this.submitter = submitter;
        this.tx = tx;
        this.clock = clock;
        this.props = props;
    }

    record Ref(UUID id, UUID tenantId) {}

    public record RunResult(int timeUp, int ended, int expired, int handedOver) {}

    @Scheduled(fixedDelayString = "PT10S", initialDelayString = "PT20S")
    public void tick() {
        if (!props.jobsEnabled()) return;
        try {
            clocks();
            expire();
        } catch (Exception e) {
            log.warn("CBT clock job failed: {}", e.getMessage(), e);
        }
    }

    @Scheduled(fixedDelayString = "PT5S", initialDelayString = "PT15S")
    public void handOverTick() {
        if (!props.jobsEnabled()) return;
        try {
            submitter.handOver();
        } catch (Exception e) {
            log.warn("CBT hand-over job failed: {}", e.getMessage(), e);
        }
    }

    public RunResult runOnce() {
        int[] c = clocks();
        int e = expire();
        int h = submitter.handOver();
        return new RunResult(c[0], c[1], e, h);
    }

    /** Time-up per candidate and the end of rooms whose time is over. Returns {timeUp, ended}. */
    public synchronized int[] clocks() {
        List<Ref> live = jdbc.query("select id, tenant_id from sittings where status in ('RUNNING', 'PAUSED')",
                (rs, n) -> new Ref(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)));
        int timeUp = 0, ended = 0;
        for (Ref r : live) {
            int[] x = TenantContext.runAs(r.tenantId(), () -> tx.execute(s -> sitting(r.id())));
            if (x != null) {
                timeUp += x[0];
                ended += x[1];
            }
        }
        return new int[]{timeUp, ended};
    }

    int[] sitting(UUID id) {
        Sitting st = sittings.lock(id).orElse(null);
        if (st == null || st.ended() || !st.started()) return new int[]{0, 0};
        ExamSlot s = slots.findInTenant(st.getSlotId()).orElseThrow();
        Instant now = clock.now();
        int timeUp = 0;
        Instant last = null;
        boolean anyLive = false;
        for (Candidate c : candidates.forSitting(st.getId())) {
            if (!c.booked() || !c.seated()) continue;
            Attempt a = attempts.lockForCandidate(c.getId()).orElse(null);
            ClockView k = hall.clock(st, c, a, now);
            if (k.endsAt() != null && (last == null || k.endsAt().isAfter(last))) last = k.endsAt();
            if (a == null || a.getStatus() != Attempt.Status.IN_PROGRESS) continue;
            anyLive = true;
            if (k.endsAt() == null || now.isBefore(k.endsAt().plusSeconds(TIME_UP_GRACE_SECONDS))) continue;
            if (console.online(a, now)) submitter.submit(a, Attempt.SubmitKind.TIME_UP, now, "The platform (time up)");
            else submitter.awaitSync(a, k.endsAt(), now);
            timeUp++;
        }
        boolean over = st.getPausedAt() == null && (last == null || !now.isBefore(last.plus(AUTO_END_AFTER)));
        if (over) {
            console.close(st, s, now, null, "Time over", true);
            return new int[]{timeUp, 1};
        }
        return new int[]{timeUp, 0};
    }

    /** Late syncs past the grace window: handed over with what arrived (INCOMPLETE_SYNC). */
    public synchronized int expire() {
        Instant cutoff = clock.now().minus(Duration.ofHours(props.syncGraceHours()));
        List<Ref> due = jdbc.query("select id, tenant_id from attempts where status = 'AWAITING_SYNC' and ended_at < ? limit 500",
                (rs, n) -> new Ref(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)), Timestamp.from(cutoff));
        int n = 0;
        for (Ref r : due) {
            Boolean ok = TenantContext.runAs(r.tenantId(), () -> tx.execute(s -> {
                Attempt a = attempts.lock(r.id()).orElse(null);
                if (a == null || a.getStatus() != Attempt.Status.AWAITING_SYNC) return false;
                submitter.submit(a, Attempt.SubmitKind.INCOMPLETE_SYNC, clock.now(), "The platform (sync window closed)");
                return true;
            }));
            if (Boolean.TRUE.equals(ok)) n++;
        }
        return n;
    }
}
