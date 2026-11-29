package com.odel.live.service;

import com.odel.common.tenancy.TenantContext;
import com.odel.live.config.LiveClock;
import com.odel.live.config.LiveProperties;
import com.odel.live.entity.LiveClass;
import com.odel.live.entity.Series;
import com.odel.live.repository.ClassRepository;
import com.odel.live.repository.SeriesRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Every minute: the reminders that are due (24 hours and 30 minutes before), attendance from Meet (every 10 minutes for 24 hours after a
 * class) and recordings (every 30 minutes for 24 hours, then the copy and publishing). Recordings run on their own schedule so a long copy
 * never holds up a reminder. Each class is handled in its own university.
 */
@Service
public class LiveJobs {
    private static final Logger log = LoggerFactory.getLogger(LiveJobs.class);
    private final JdbcTemplate jdbc;
    private final ClassRepository classes;
    private final SeriesRepository series;
    private final Notifier notifier;
    private final AttendanceService attendance;
    private final RecordingService recordings;
    private final LiveProperties props;
    private final LiveClock clock;
    private final TransactionTemplate tx;

    public LiveJobs(JdbcTemplate jdbc, ClassRepository classes, SeriesRepository series, Notifier notifier, AttendanceService attendance,
                    RecordingService recordings, LiveProperties props, LiveClock clock, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.classes = classes;
        this.series = series;
        this.notifier = notifier;
        this.attendance = attendance;
        this.recordings = recordings;
        this.props = props;
        this.clock = clock;
        this.tx = tx;
    }

    record Ref(UUID id, UUID tenantId) {}

    public record RunResult(int reminders, int attendance, int recordings) {}

    List<Ref> refs(String sql, Object... args) {
        return jdbc.query(sql, (rs, n) -> new Ref(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)), args);
    }

    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT30S")
    public void tick() {
        if (!props.jobsEnabled()) return;
        try {
            reminders();
            attendance();
        } catch (Exception e) {
            log.warn("Live jobs failed: {}", e.getMessage(), e);
        }
    }

    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT45S")
    public void recordingTick() {
        if (!props.jobsEnabled()) return;
        try {
            recordings();
        } catch (Exception e) {
            log.warn("Recording job failed: {}", e.getMessage(), e);
        }
    }

    public RunResult runOnce() {
        return new RunResult(reminders(), attendance(), recordings());
    }

    // ---- reminders

    public synchronized int reminders() {
        Instant now = clock.now();
        List<Ref> due = refs("""
                select id, tenant_id from classes where status = 'SCHEDULED' and starts_at > ? and starts_at <= ?
                  and (reminder_day_at is null or reminder_soon_at is null) order by starts_at limit 500""",
                Timestamp.from(now), Timestamp.from(now.plus(Reminders.DAY)));
        int sent = 0;
        for (Ref r : due) {
            Integer n = TenantContext.runAs(r.tenantId(), () -> remind(r.id(), now));
            sent += n == null ? 0 : n;
        }
        return sent;
    }

    int remind(UUID classId, Instant now) {
        LiveClass c = tx.execute(s -> classes.findInTenant(classId).orElse(null));
        if (c == null || c.cancelled()) return 0;
        Series s = tx.execute(st -> series.findInTenant(c.getSeriesId()).orElse(null));
        if (s == null || !s.ready()) return 0;
        String template = null;
        if (Reminders.soonDue(now, c.getStartsAt(), c.getReminderSoonAt(), c.isReminderSoonSkipped())) template = "live.reminder_soon";
        else if (Reminders.dayDue(now, c.getStartsAt(), c.getReminderDayAt(), c.isReminderDaySkipped())) template = "live.reminder_day";
        if (template == null) return 0;
        String t = template;
        // Mark first: a reminder is better missed than sent twice.
        Boolean claimed = tx.execute(st -> classes.findInTenant(classId).map(x -> {
            if (t.equals("live.reminder_soon")) {
                if (x.getReminderSoonAt() != null) return false;
                x.setReminderSoonAt(now);
                if (x.getReminderDayAt() == null) x.setReminderDaySkipped(true);
            } else {
                if (x.getReminderDayAt() != null) return false;
                x.setReminderDayAt(now);
            }
            return true;
        }).orElse(false));
        if (!Boolean.TRUE.equals(claimed)) return 0;
        Map<String, Object> extra = Map.of("minutes", Duration.between(now, c.getStartsAt()).toMinutes(), "joinOpens", Labels.time(Reminders.joinOpensAt(c.getStartsAt())));
        notifier.toStudents(c, t, extra);
        return 1;
    }

    // ---- attendance

    public synchronized int attendance() {
        Instant now = clock.now();
        List<Ref> due = refs("""
                select id, tenant_id from classes where status = 'SCHEDULED' and ends_at <= ? and ends_at >= ?
                  and attendance_status in ('NONE', 'COLLECTING') and (attendance_checked_at is null or attendance_checked_at <= ?)
                  order by ends_at limit 100""",
                Timestamp.from(now.minus(Duration.ofMinutes(10))), Timestamp.from(now.minus(Duration.ofHours(26))), Timestamp.from(now.minus(Duration.ofMinutes(10))));
        int done = 0;
        for (Ref r : due) {
            Boolean ok = TenantContext.runAs(r.tenantId(), () -> attendance.collect(r.id()));
            if (Boolean.TRUE.equals(ok)) done++;
        }
        return done;
    }

    // ---- recordings

    public synchronized int recordings() {
        Instant now = clock.now();
        List<Ref> due = refs("""
                select id, tenant_id from classes where status = 'SCHEDULED' and ends_at <= ? and ends_at >= ?
                  and recording_status in ('NONE', 'WAITING', 'COPYING', 'PREPARING') order by ends_at limit 100""",
                Timestamp.from(now), Timestamp.from(now.minus(Duration.ofDays(3))));
        int moved = 0;
        for (Ref r : due) {
            try {
                Boolean ok = TenantContext.runAs(r.tenantId(), () -> recordings.step(r.id()));
                if (Boolean.TRUE.equals(ok)) moved++;
            } catch (RuntimeException e) {
                log.warn("Recording step for {} failed: {}", r.id(), e.getMessage());
            }
        }
        return moved;
    }
}
