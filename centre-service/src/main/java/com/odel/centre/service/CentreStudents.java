package com.odel.centre.service;

import com.odel.centre.client.PeerClient;
import com.odel.centre.client.ReportingClient;
import com.odel.centre.dto.PeerDtos.*;
import com.odel.centre.service.StudentRows.Query;
import com.odel.centre.service.StudentRows.Row;
import com.odel.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.*;

/**
 * A centre's students (CD-02, CD-02c, DR-02c): the roster's students of the centre joined to registration (registered or not, one
 * call), the semester fee (one bulk call, never the split) and activity (reporting-service, one call per centre). A service that cannot
 * be reached leaves its columns empty rather than failing the page, except the roster itself.
 */
@Service
public class CentreStudents {
    public record Loaded(List<Row> rows, SemesterItem semester, boolean activityAvailable, Instant computedAt) {}

    private final PeerClient peers;
    private final ReportingClient reporting;
    private final Directory directory;
    private final Clock clock;

    public CentreStudents(PeerClient peers, ReportingClient reporting, Directory directory, Clock clock) {
        this.peers = peers;
        this.reporting = reporting;
        this.directory = directory;
        this.clock = clock;
    }

    public Loaded load(UUID centreId, UUID semesterId) {
        SemesterItem sem = directory.pick(semesterId);
        List<StudentRef> mine = peers.roster().stream().filter(s -> centreId.equals(s.centreId())).toList();
        List<UUID> ids = mine.stream().map(StudentRef::id).toList();
        Map<UUID, RegStatus> reg = Map.of();
        Map<UUID, FeeStatus> fee = Map.of();
        if (sem != null && !ids.isEmpty()) {
            try {
                reg = peers.registration(sem.id(), ids);
            } catch (RuntimeException e) {
                reg = Map.of();
            }
            try {
                fee = peers.fees(sem.id(), ids);
            } catch (RuntimeException e) {
                fee = Map.of();
            }
        }
        Optional<Activity> act = mine.isEmpty() ? Optional.empty() : reporting.activity(centreId);
        Map<UUID, ActivityItem> byStudent = new HashMap<>();
        act.ifPresent(a -> {
            if (a.items() != null) for (ActivityItem i : a.items()) if (i.studentId() != null) byStudent.put(i.studentId(), i);
        });
        List<Row> rows = new ArrayList<>(mine.size());
        for (StudentRef s : mine) {
            RegStatus r = reg.get(s.id());
            FeeStatus f = fee.get(s.id());
            ActivityItem a = byStudent.get(s.id());
            rows.add(new Row(s.id(), s.userId(), s.fullName(), s.firstName(), s.matricNumber(), s.email(), s.programmeId(), s.programmeCode(),
                    s.programmeName(), s.level(), s.status(), r != null && r.registered(), r == null ? 0 : r.courseCount(), r == null ? 0 : r.totalUnits(),
                    f == null ? "NOT_PAID" : f.status(), a == null ? null : a.lastActiveAt(), a == null ? null : a.inactive(),
                    a == null ? null : a.daysInactive(), a == null ? null : a.attendancePercent()));
        }
        return new Loaded(rows, sem, act.isPresent(), act.map(Activity::computedAt).orElse(null));
    }

    public Map<String, Object> list(UUID centreId, UUID semesterId, Query q, int page, int size) {
        if (size < 1 || size > 200) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Check the page size.", Map.of("size", "Ask for 1 to 200 rows."));
        Loaded l = load(centreId, semesterId);
        List<Row> hits = StudentRows.filter(l.rows(), q);
        StudentRows.Counts c = StudentRows.counts(l.rows());
        Instant now = clock.instant();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", StudentRows.page(hits, page, size).stream().map(r -> row(r, now)).toList());
        out.put("page", page);
        out.put("size", size);
        out.put("total", hits.size());
        out.put("showing", StudentRows.showing(page, size, hits.size()));
        out.put("counts", Map.of("all", c.all(), "inactive", c.inactive(), "notPaid", c.notPaid(), "notRegistered", c.notRegistered()));
        Set<UUID> progIds = new HashSet<>();
        SortedSet<Integer> levels = new TreeSet<>();
        for (Row r : l.rows()) {
            if (r.programmeId() != null) progIds.add(r.programmeId());
            levels.add(r.level());
        }
        out.put("filters", Map.of("programmes", directory.programmes().stream().filter(p -> progIds.contains(p.id()))
                .map(p -> Map.of("id", p.id(), "code", p.code(), "name", p.name())).toList(), "levels", List.copyOf(levels)));
        out.put("activity", activity(l));
        if (l.semester() != null) out.put("semester", Map.of("id", l.semester().id(), "label", Directory.label(l.semester())));
        if (hits.isEmpty()) out.put("empty", l.rows().isEmpty() ? "No students at this centre yet. The ODeL office imports them."
                : "No students match. Clear the search or a filter.");
        return out;
    }

    static Map<String, Object> activity(Loaded l) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("available", l.activityAvailable());
        if (l.computedAt() != null) m.put("computedAt", l.computedAt());
        if (!l.activityAvailable()) m.put("message", "Activity is being worked out. Try again soon.");
        return m;
    }

    public static Map<String, Object> row(Row r, Instant now) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("studentId", r.studentId());
        m.put("fullName", r.fullName());
        m.put("matricNumber", r.matricNumber());
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", r.programmeId());
        p.put("code", r.programmeCode());
        p.put("name", r.programmeName());
        m.put("programme", p);
        m.put("level", r.level());
        m.put("levelLabel", Labels.level(r.level()));
        m.put("status", r.status());
        m.put("registration", Map.of("registered", r.registered(), "courses", r.courses(), "units", r.units(),
                "label", r.registered() ? "Registered · " + r.courses() + (r.courses() == 1 ? " course" : " courses") : "Not registered"));
        m.put("fee", Map.of("status", r.fee(), "label", feeLabel(r.fee())));
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("lastActiveAt", r.lastActiveAt());
        a.put("lastActiveLabel", r.inactive() == null && r.lastActiveAt() == null ? null : Labels.lastActive(r.lastActiveAt(), now));
        a.put("inactive", r.inactive());
        a.put("daysInactive", r.daysInactive());
        a.put("attendancePercent", r.attendancePercent());
        m.put("activity", a);
        return m;
    }

    public static String feeLabel(String status) {
        return switch (status == null ? "" : status) {
            case "PAID" -> "Paid";
            case "CONFIRMING" -> "Confirming";
            default -> "Not paid";
        };
    }

    /** One student of this centre; another centre's student → 403 not_your_centre; not a student here at all → 404. */
    public StudentRef student(UUID centreId, String centreName, UUID studentId) {
        StudentRef s = peers.roster().stream().filter(x -> x.id().equals(studentId)).findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that student."));
        if (!centreId.equals(s.centreId())) throw notHere(s, centreName);
        return s;
    }

    public static ApiException notHere(StudentRef s, String centreName) {
        return new ApiException(HttpStatus.FORBIDDEN, "not_your_centre", s.fullName() + " is a student at "
                + (s.centreName() == null ? "another centre" : s.centreName()) + ", not " + centreName + ".");
    }
}
