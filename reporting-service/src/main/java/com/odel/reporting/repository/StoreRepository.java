package com.odel.reporting.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.odel.common.tenancy.TenantContext;
import com.odel.reporting.entity.Snapshot;
import com.odel.reporting.entity.Snapshot.*;
import com.odel.reporting.entity.StudentRow;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.*;

/**
 * The reporting store (schema reporting). Plain JDBC: a refresh replaces thousands of rows at once. Every statement names the
 * university from {@link TenantContext} (tenant_id = ?), so nothing of another university is ever read or replaced.
 */
@Repository
public class StoreRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public StoreRepository(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    static UUID tenant() {
        return TenantContext.require();
    }

    static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }

    static Instant inst(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    String write(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    <T> T read(String s, Class<T> type) {
        try {
            return json.readValue(s, type);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------ replace (one refresh)

    @Transactional
    public void replace(Snapshot s, Instant computedAt, Instant nightlyAt) {
        UUID t = tenant();
        UUID semester = s.university().semester() == null ? null : s.university().semester().id();
        jdbc.update("delete from university_snapshot where tenant_id = ?", t);
        jdbc.update("insert into university_snapshot (tenant_id, semester_id, computed_at, nightly_at, data) values (?,?,?,?,?)",
                t, semester, ts(computedAt), ts(nightlyAt), write(s.university()));
        jdbc.update("delete from student_snapshot where tenant_id = ?", t);
        jdbc.batchUpdate("insert into student_snapshot (tenant_id, student_id, user_id, matric_number, full_name, programme_id, programme_code, programme_name, level, "
                        + "centre_id, centre_name, status, registered, course_count, total_units, fee_paid, last_active_at, active_week, inactive, days_inactive, "
                        + "attendance_percent) values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", s.students(), 1000, (ps, r) -> {
                    ps.setObject(1, t);
                    ps.setObject(2, r.studentId());
                    ps.setObject(3, r.userId());
                    ps.setString(4, r.matricNumber());
                    ps.setString(5, r.fullName());
                    ps.setObject(6, r.programmeId());
                    ps.setString(7, r.programmeCode());
                    ps.setString(8, r.programmeName());
                    if (r.level() == null) ps.setNull(9, Types.INTEGER); else ps.setInt(9, r.level());
                    ps.setObject(10, r.centreId());
                    ps.setString(11, r.centreName());
                    ps.setString(12, r.status());
                    ps.setBoolean(13, r.registered());
                    ps.setInt(14, r.courseCount());
                    ps.setInt(15, r.totalUnits());
                    ps.setBoolean(16, r.feePaid());
                    ps.setTimestamp(17, ts(r.lastActiveAt()));
                    ps.setBoolean(18, r.activeWeek());
                    ps.setBoolean(19, r.inactive());
                    ps.setInt(20, r.daysInactive());
                    if (r.attendancePercent() == null) ps.setNull(21, Types.INTEGER); else ps.setInt(21, r.attendancePercent());
                });
        replaceJson("centre_snapshot", "centre_id", t, s.centres().stream().map(c -> Map.entry(c.id(), write(c))).toList());
        replaceJson("programme_snapshot", "programme_id", t, s.programmes().stream().map(c -> Map.entry(c.id(), write(c))).toList());
        replaceJson("course_snapshot", "course_id", t, s.courses().stream().map(c -> Map.entry(c.id(), write(c))).toList());
        if (semester != null) {
            int week = s.university().semester().week();
            for (Map.Entry<UUID, Integer> e : s.weeklyActive().entrySet()) {
                jdbc.update("insert into weekly_active (tenant_id, semester_id, week, scope_id, percent, updated_at) values (?,?,?,?,?,?) "
                        + "on conflict (tenant_id, semester_id, week, scope_id) do update set percent = excluded.percent, updated_at = excluded.updated_at",
                        t, semester, week, e.getKey(), e.getValue(), ts(computedAt));
            }
            University u = s.university();
            for (Map.Entry<UUID, Integer> e : s.studentsByScope().entrySet()) {
                boolean all = Snapshot.ALL.equals(e.getKey());
                Integer pass = all ? (u.results() == null ? null : u.results().passRate())
                        : s.centres().stream().filter(c -> c.id().equals(e.getKey())).findFirst().map(Centre::passRate).orElse(null);
                jdbc.update("insert into term_totals (tenant_id, semester_id, scope_id, session_id, students, lecturers, full_content_percent, pass_rate, "
                                + "results_published, results_total, updated_at) values (?,?,?,?,?,?,?,?,?,?,?) on conflict (tenant_id, semester_id, scope_id) do update set "
                                + "students = excluded.students, lecturers = excluded.lecturers, full_content_percent = excluded.full_content_percent, "
                                + "pass_rate = excluded.pass_rate, results_published = excluded.results_published, results_total = excluded.results_total, updated_at = excluded.updated_at",
                        t, semester, e.getKey(), u.semester().sessionId(), e.getValue(), all ? u.lecturers() : null, all ? u.fullContentPercent() : null, pass,
                        all && u.results() != null ? u.results().published() : null, all && u.results() != null ? u.results().sheets() : null, ts(computedAt));
            }
        }
    }

    private void replaceJson(String table, String idColumn, UUID t, List<Map.Entry<UUID, String>> rows) {
        jdbc.update("delete from " + table + " where tenant_id = ?", t);
        jdbc.batchUpdate("insert into " + table + " (tenant_id, " + idColumn + ", data) values (?,?,?)", rows, 500, (ps, e) -> {
            ps.setObject(1, t);
            ps.setObject(2, e.getKey());
            ps.setString(3, e.getValue());
        });
    }

    // ------------------------------------------------------------------ reads

    public record Stored(University university, Instant computedAt, Instant nightlyAt) {}

    public Optional<Stored> university() {
        return jdbc.query("select data, computed_at, nightly_at from university_snapshot where tenant_id = ?",
                (rs, i) -> new Stored(read(rs.getString(1), University.class), inst(rs.getTimestamp(2)), inst(rs.getTimestamp(3))), tenant()).stream().findFirst();
    }

    public Map<UUID, Boolean> inactiveFlags() {
        Map<UUID, Boolean> m = new HashMap<>();
        jdbc.query("select student_id, inactive from student_snapshot where tenant_id = ?", rs -> {
            m.put(rs.getObject(1, UUID.class), rs.getBoolean(2));
        }, tenant());
        return m;
    }

    public List<Centre> centres() {
        return jdbc.query("select data from centre_snapshot where tenant_id = ?", (rs, i) -> read(rs.getString(1), Centre.class), tenant());
    }

    public Optional<Centre> centre(UUID id) {
        return jdbc.query("select data from centre_snapshot where tenant_id = ? and centre_id = ?", (rs, i) -> read(rs.getString(1), Centre.class), tenant(), id)
                .stream().findFirst();
    }

    public List<Programme> programmes() {
        return jdbc.query("select data from programme_snapshot where tenant_id = ?", (rs, i) -> read(rs.getString(1), Programme.class), tenant());
    }

    public List<Course> courses() {
        return jdbc.query("select data from course_snapshot where tenant_id = ?", (rs, i) -> read(rs.getString(1), Course.class), tenant());
    }

    public Optional<Course> course(UUID id) {
        return jdbc.query("select data from course_snapshot where tenant_id = ? and course_id = ?", (rs, i) -> read(rs.getString(1), Course.class), tenant(), id)
                .stream().findFirst();
    }

    public record Point(int week, Integer percent) {}

    public List<Point> weekly(UUID semesterId, UUID scope) {
        if (semesterId == null) return List.of();
        return jdbc.query("select week, percent from weekly_active where tenant_id = ? and semester_id = ? and scope_id = ? order by week",
                (rs, i) -> new Point(rs.getInt(1), (Integer) rs.getObject(2)), tenant(), semesterId, scope);
    }

    public record Totals(UUID semesterId, UUID sessionId, int students, Integer lecturers, Integer fullContentPercent, Integer passRate, Integer resultsPublished,
                         Integer resultsTotal) {}

    public Optional<Totals> totals(UUID semesterId, UUID scope) {
        if (semesterId == null) return Optional.empty();
        return jdbc.query("select semester_id, session_id, students, lecturers, full_content_percent, pass_rate, results_published, results_total from term_totals "
                        + "where tenant_id = ? and semester_id = ? and scope_id = ?",
                (rs, i) -> new Totals(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getInt(3), (Integer) rs.getObject(4), (Integer) rs.getObject(5),
                        (Integer) rs.getObject(6), (Integer) rs.getObject(7), (Integer) rs.getObject(8)), tenant(), semesterId, scope).stream().findFirst();
    }

    // ------------------------------------------------------------------ students list

    public record StudentQuery(Collection<UUID> centreIds, UUID programmeId, Integer level, Boolean feePaid, Boolean registered, Boolean active,
                               Boolean inactive, String q, Collection<UUID> ids, String sort, int page, int size) {}

    static final RowMapper<StudentRow> STUDENT = (rs, i) -> new StudentRow(rs.getObject("student_id", UUID.class), rs.getObject("user_id", UUID.class),
            rs.getString("matric_number"), rs.getString("full_name"), rs.getObject("programme_id", UUID.class), rs.getString("programme_code"),
            rs.getString("programme_name"), (Integer) rs.getObject("level"), rs.getObject("centre_id", UUID.class), rs.getString("centre_name"),
            rs.getString("status"), rs.getBoolean("registered"), rs.getInt("course_count"), rs.getInt("total_units"), rs.getBoolean("fee_paid"),
            inst(rs.getTimestamp("last_active_at")), rs.getBoolean("active_week"), rs.getBoolean("inactive"), rs.getInt("days_inactive"),
            (Integer) rs.getObject("attendance_percent"));

    public record Page(List<StudentRow> items, long total) {}

    public Page students(StudentQuery f) {
        List<Object> args = new ArrayList<>();
        String where = where(f, args, true);
        String order = switch (f.sort() == null ? "name" : f.sort()) {
            case "lastActive" -> "last_active_at asc nulls first, full_name";
            case "attendance" -> "attendance_percent asc nulls first, full_name";
            case "daysInactive" -> "days_inactive desc, full_name";
            case "matric" -> "matric_number";
            default -> "lower(full_name), matric_number";
        };
        Long total = jdbc.queryForObject("select count(*) from student_snapshot where " + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(f.size());
        pageArgs.add((long) f.page() * f.size());
        List<StudentRow> items = jdbc.query("select * from student_snapshot where " + where + " order by " + order + " limit ? offset ?", STUDENT, pageArgs.toArray());
        return new Page(items, total == null ? 0 : total);
    }

    /** Every student matching (no paging), for the downloads and the activity interface. */
    public List<StudentRow> allStudents(StudentQuery f) {
        List<Object> args = new ArrayList<>();
        String where = where(f, args, true);
        return jdbc.query("select * from student_snapshot where " + where + " order by lower(full_name), matric_number", STUDENT, args.toArray());
    }

    public record Counts(long all, long inactive, long notPaid, long notRegistered) {}

    /** The chips' counts for the list's place (centres, programme, level, search), before the status filters. */
    public Counts counts(StudentQuery f) {
        List<Object> args = new ArrayList<>();
        String where = where(f, args, false);
        return jdbc.queryForObject("select count(*), count(*) filter (where inactive), count(*) filter (where not fee_paid), count(*) filter (where not registered) "
                + "from student_snapshot where " + where, (rs, i) -> new Counts(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4)), args.toArray());
    }

    private static String where(StudentQuery f, List<Object> args, boolean statusFilters) {
        StringBuilder w = new StringBuilder("tenant_id = ?");
        args.add(tenant());
        if (f.centreIds() != null) {
            if (f.centreIds().isEmpty()) return "false";
            w.append(" and centre_id in (").append(String.join(",", Collections.nCopies(f.centreIds().size(), "?"))).append(")");
            args.addAll(f.centreIds());
        }
        if (f.ids() != null) {
            if (f.ids().isEmpty()) return "false";
            w.append(" and student_id in (").append(String.join(",", Collections.nCopies(f.ids().size(), "?"))).append(")");
            args.addAll(f.ids());
        }
        if (f.programmeId() != null) {
            w.append(" and programme_id = ?");
            args.add(f.programmeId());
        }
        if (f.level() != null) {
            w.append(" and level = ?");
            args.add(f.level());
        }
        if (f.q() != null && !f.q().isBlank()) {
            w.append(" and (lower(full_name) like ? or lower(matric_number) like ?)");
            String like = "%" + f.q().trim().toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            args.add(like);
            args.add(like);
        }
        if (statusFilters) {
            if (f.feePaid() != null) {
                w.append(" and fee_paid = ?");
                args.add(f.feePaid());
            }
            if (f.registered() != null) {
                w.append(" and registered = ?");
                args.add(f.registered());
            }
            if (f.active() != null) {
                w.append(" and active_week = ?");
                args.add(f.active());
            }
            if (f.inactive() != null) {
                w.append(" and inactive = ?");
                args.add(f.inactive());
            }
        }
        return w.toString();
    }

    public List<Integer> levels() {
        return jdbc.queryForList("select distinct level from student_snapshot where tenant_id = ? and level is not null order by level", Integer.class, tenant());
    }

    // ------------------------------------------------------------------ settings

    public record SettingsRow(int inactiveDays, int weeklyActiveTarget) {}

    public SettingsRow settings() {
        return jdbc.query("select inactive_days, weekly_active_target from settings where tenant_id = ?", (rs, i) -> new SettingsRow(rs.getInt(1), rs.getInt(2)), tenant())
                .stream().findFirst().orElse(new SettingsRow(14, 65));
    }

    public void saveSettings(SettingsRow s, String byName, Instant at) {
        jdbc.update("insert into settings (tenant_id, inactive_days, weekly_active_target, updated_at, updated_by_name) values (?,?,?,?,?) on conflict (tenant_id) do update "
                + "set inactive_days = excluded.inactive_days, weekly_active_target = excluded.weekly_active_target, updated_at = excluded.updated_at, "
                + "updated_by_name = excluded.updated_by_name", tenant(), s.inactiveDays(), s.weeklyActiveTarget(), ts(at), byName);
    }

    // ------------------------------------------------------------------ runs

    public record Run(UUID id, String trigger, String status, Instant startedAt, Instant finishedAt, Long durationMs, Integer students, String message, String byName) {}

    static final RowMapper<Run> RUN = (rs, i) -> new Run(rs.getObject("id", UUID.class), rs.getString("trigger"), rs.getString("status"), inst(rs.getTimestamp("started_at")),
            inst(rs.getTimestamp("finished_at")), (Long) rs.getObject("duration_ms"), (Integer) rs.getObject("students"), rs.getString("message"), rs.getString("by_name"));

    public UUID startRun(String trigger, String byName, Instant at) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into refresh_runs (id, tenant_id, trigger, status, started_at, by_name) values (?,?,?,?,?,?)", id, tenant(), trigger, "RUNNING", ts(at), byName);
        return id;
    }

    public void finishRun(UUID id, String status, Instant at, long ms, Integer students, String message) {
        jdbc.update("update refresh_runs set status = ?, finished_at = ?, duration_ms = ?, students = ?, message = ? where id = ? and tenant_id = ?",
                status, ts(at), ms, students, message == null ? null : message.length() > 500 ? message.substring(0, 500) : message, id, tenant());
    }

    public Optional<Run> lastRun() {
        return jdbc.query("select * from refresh_runs where tenant_id = ? order by started_at desc limit 1", RUN, tenant()).stream().findFirst();
    }

    public Optional<Run> lastManual() {
        return jdbc.query("select * from refresh_runs where tenant_id = ? and trigger = 'MANUAL' order by started_at desc limit 1", RUN, tenant()).stream().findFirst();
    }

    /** A run left RUNNING by a restart is closed after 10 minutes so it never blocks the next one. */
    public boolean running(Instant now) {
        jdbc.update("update refresh_runs set status = 'FAILED', message = 'Stopped by a restart' where tenant_id = ? and status = 'RUNNING' and started_at < ?",
                tenant(), ts(now.minusSeconds(600)));
        Long n = jdbc.queryForObject("select count(*) from refresh_runs where tenant_id = ? and status = 'RUNNING'", Long.class, tenant());
        return n != null && n > 0;
    }

    /** Universities with a store (the nightly run also covers those, besides the ones tenant-service lists). */
    public List<UUID> storedUniversities() {
        return jdbc.queryForList("select tenant_id from university_snapshot", UUID.class);
    }

    /** Keeps refresh_runs short: a university's last 500 runs. */
    public void trimRuns() {
        jdbc.update("delete from refresh_runs where tenant_id = ? and id not in (select id from refresh_runs where tenant_id = ? order by started_at desc limit 500)",
                tenant(), tenant());
    }
}
