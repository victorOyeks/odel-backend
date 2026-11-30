package com.odel.live.service;

import com.odel.live.entity.Attendance;
import com.odel.live.entity.LiveClass;
import com.odel.live.repository.AttendanceRepository;
import com.odel.live.repository.ClassRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * reporting-service (B7), read only: a semester's classes (course readiness: held, this week) and attendance per student per course
 * (activity and attendance %). Attendance counts only classes whose attendance is READY.
 */
@Service
public class ReportingFeed {
    private final ClassRepository classes;
    private final AttendanceRepository attendance;

    public ReportingFeed(ClassRepository classes, AttendanceRepository attendance) {
        this.classes = classes;
        this.attendance = attendance;
    }

    public record ClassRow(UUID classId, UUID courseId, Instant startsAt, Instant endsAt, boolean cancelled, boolean attendanceTaken) {}

    public record Classes(List<ClassRow> items) {}

    public record StudentCourse(UUID studentId, UUID courseId, int present, int total, Instant lastAttendedAt) {}

    public record Attendances(List<StudentCourse> items) {}

    @Transactional(readOnly = true)
    public Classes classes(UUID semesterId) {
        return new Classes(classes.forSemester(semesterId).stream().map(c -> new ClassRow(c.getId(), c.getCourseId(), c.getStartsAt(), c.getEndsAt(),
                c.getStatus() == LiveClass.Status.CANCELLED, taken(c))).toList());
    }

    @Transactional(readOnly = true)
    public Attendances attendance(UUID semesterId) {
        Map<UUID, LiveClass> ready = new HashMap<>();
        for (LiveClass c : classes.forSemester(semesterId)) if (taken(c)) ready.put(c.getId(), c);
        if (ready.isEmpty()) return new Attendances(List.of());
        return new Attendances(summarise(ready, attendance.forClasses(ready.keySet())));
    }

    static boolean taken(LiveClass c) {
        return c.getStatus() != LiveClass.Status.CANCELLED && c.getAttendanceStatus() == LiveClass.AttendanceStatus.READY;
    }

    /** One row per student per course: classes present, classes with her on the list, and when she last left a class she attended. */
    static List<StudentCourse> summarise(Map<UUID, LiveClass> byId, List<Attendance> rows) {
        record Key(UUID student, UUID course) {}
        Map<Key, int[]> counts = new LinkedHashMap<>();
        Map<Key, Instant> last = new HashMap<>();
        for (Attendance a : rows) {
            LiveClass c = byId.get(a.getClassId());
            if (c == null || a.getStudentId() == null) continue;
            Key k = new Key(a.getStudentId(), c.getCourseId());
            int[] n = counts.computeIfAbsent(k, x -> new int[2]);
            n[1]++;
            if (a.getStatus() == Attendance.Status.PRESENT) {
                n[0]++;
                Instant at = a.getLastLeftAt() != null ? a.getLastLeftAt() : c.getEndsAt();
                last.merge(k, at, (x, y) -> x.isAfter(y) ? x : y);
            }
        }
        List<StudentCourse> out = new ArrayList<>();
        counts.forEach((k, n) -> out.add(new StudentCourse(k.student(), k.course(), n[0], n[1], last.get(k))));
        return out;
    }
}
