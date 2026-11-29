package com.odel.live.service;

import com.odel.common.ApiException;
import com.odel.common.security.CurrentUser;
import com.odel.live.config.LiveClock;
import com.odel.live.dto.LiveDtos.*;
import com.odel.live.dto.PeerDtos.SemesterItem;
import com.odel.live.dto.PeerDtos.StudentRef;
import com.odel.live.entity.Attendance;
import com.odel.live.entity.LiveClass;
import com.odel.live.entity.LiveClass.RecordingStatus;
import com.odel.live.entity.Series;
import com.odel.live.repository.AttendanceRepository;
import com.odel.live.repository.ClassRepository;
import com.odel.live.repository.SeriesRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The student's side (C-01 … C-07, E-17 … E-21): this week's classes, a class with Join (on from 10 minutes before the start until the
 * end), the name to join with, recordings, and Home's "live now", next class and missed class. Only courses she is registered for.
 */
@Service
public class StudentLiveService {
    private final AccessService access;
    private final Directory directory;
    private final ClassRepository classes;
    private final SeriesRepository series;
    private final AttendanceRepository attendance;
    private final Views views;
    private final LiveClock clock;

    public StudentLiveService(AccessService access, Directory directory, ClassRepository classes, SeriesRepository series,
                              AttendanceRepository attendance, Views views, LiveClock clock) {
        this.access = access;
        this.directory = directory;
        this.classes = classes;
        this.series = series;
        this.attendance = attendance;
        this.views = views;
        this.clock = clock;
    }

    record Mine(StudentRef student, SemesterItem sem, Set<UUID> courses) {}

    Mine mine(CurrentUser cu) {
        StudentRef s = access.student(cu);
        SemesterItem sem = directory.pick(null);
        if (sem == null) return new Mine(s, null, Set.of());
        return new Mine(s, sem, access.registered(s, sem.id()));
    }

    List<LiveClass> myClasses(Mine m, UUID courseId) {
        if (m.sem() == null || m.courses().isEmpty()) return List.of();
        Set<UUID> ids = courseId == null ? m.courses() : m.courses().contains(courseId) ? Set.of(courseId) : Set.of();
        if (ids.isEmpty()) return List.of();
        return classes.forCourses(m.sem().id(), ids);
    }

    List<StudentClass> views(Mine m, List<LiveClass> list) {
        if (list.isEmpty()) return List.of();
        Map<UUID, Series> ss = series.inTenant(list.stream().map(LiveClass::getSeriesId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Series::getId, Function.identity()));
        Map<UUID, Attendance> att = attendance.forStudent(m.student().id(), list.stream().map(LiveClass::getId).toList()).stream()
                .collect(Collectors.toMap(Attendance::getClassId, Function.identity(), (a, b) -> a));
        String joinAs = Notifier.joinAs(m.student().fullName(), m.student().matricNumber());
        return list.stream().map(c -> {
            Series s = ss.get(c.getSeriesId());
            return views.student(c, s, s.getHostName(), joinAs, att.get(c.getId()));
        }).toList();
    }

    public Week week(CurrentUser cu, LocalDate from, LocalDate to, UUID courseId) {
        Mine m = mine(cu);
        LocalDate today = directory.today();
        LocalDate f = from != null ? from : today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate t = to != null ? to : f.plusDays(6);
        if (t.isBefore(f) || t.isAfter(f.plusDays(200))) throw ApiException.badRequest("invalid", "Choose a range of up to 200 days.");
        Instant a = Schedule.start(f, LocalTime.MIDNIGHT), b = Schedule.start(t.plusDays(1), LocalTime.MIDNIGHT);
        List<LiveClass> list = myClasses(m, courseId).stream().filter(c -> !c.getStartsAt().isBefore(a) && c.getStartsAt().isBefore(b)).toList();
        boolean thisWeek = !today.isBefore(f) && !today.isAfter(t) && from == null;
        return new Week(f, t, (thisWeek ? "This week · " : "") + Labels.range(f, t), views(m, list));
    }

    LiveClass mineOrRefuse(Mine m, UUID id) {
        LiveClass c = classes.findInTenant(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that class."));
        Set<UUID> reg = m.sem() != null && m.sem().id().equals(c.getSemesterId()) ? m.courses() : access.registered(m.student(), c.getSemesterId());
        if (!reg.contains(c.getCourseId())) throw new ApiException(HttpStatus.FORBIDDEN, "not_registered", "You are not registered for "
                + c.getCourseCode() + " this semester. Register the course first, or ask your study centre.");
        return c;
    }

    public StudentClass get(CurrentUser cu, UUID id) {
        Mine m = mine(cu);
        return views(m, List.of(mineOrRefuse(m, id))).get(0);
    }

    public JoinOut join(CurrentUser cu, UUID id) {
        Mine m = mine(cu);
        LiveClass c = mineOrRefuse(m, id);
        Series s = series.findInTenant(c.getSeriesId()).orElseThrow(ApiException::notFound);
        Instant now = clock.now();
        if (c.cancelled()) throw new ApiException(HttpStatus.CONFLICT, "cancelled", "This class was cancelled by " + c.getCancelledByName() + ". "
                + (c.getCancelMessage() == null ? "" : "\"" + c.getCancelMessage() + "\""));
        if (!now.isBefore(c.getEndsAt())) throw new ApiException(HttpStatus.CONFLICT, "class_ended", "This class ended at " + Labels.time(c.getEndsAt())
                + ". The recording will be on the course page within a day.");
        Instant opens = Reminders.joinOpensAt(c.getStartsAt());
        if (now.isBefore(opens)) throw new ApiException(HttpStatus.CONFLICT, "not_open_yet", "Join opens at " + Labels.time(opens)
                + (Labels.date(opens).equals(directory.today()) ? "" : " on " + Labels.day(Labels.date(opens))) + ", 10 minutes before the class.", null,
                Map.of("opensAt", opens));
        if (!s.ready()) throw new ApiException(HttpStatus.CONFLICT, "no_link", s.getHostName() + "'s meeting link is not ready yet. Try again in a few minutes.");
        String joinAs = Notifier.joinAs(m.student().fullName(), m.student().matricNumber());
        String fallback = s.getMode() == Series.Mode.GOOGLE_MEET
                ? "If Meet does not open, copy the link into Chrome, or install the Google Meet app. You do not need a Google account."
                : "If the meeting does not open, copy the link into your browser, or install the " + Views.providerName(s.getLinkProvider()) + " app.";
        return new JoinOut(s.getJoinUrl(), joinAs, "Join as \"" + joinAs + "\" so your attendance is counted.", fallback);
    }

    public Recordings recordings(CurrentUser cu, UUID courseId) {
        Mine m = mine(cu);
        Instant now = clock.now();
        List<RecordingRow> rows = new ArrayList<>();
        List<LiveClass> list = new ArrayList<>(myClasses(m, courseId).stream().filter(c -> !c.cancelled() && c.ended(now)).toList());
        list.sort(Comparator.comparing(LiveClass::getStartsAt).reversed());
        for (LiveClass c : list) {
            MyRecording r = Views.studentRecording(c);
            if (r == null || c.getRecordingStatus() == RecordingStatus.HIDDEN || c.getRecordingStatus() == RecordingStatus.MANUAL) continue;
            boolean pub = "PUBLISHED".equals(r.status());
            String meta = c.getCourseCode() + " · " + Labels.day(Labels.date(c.getStartsAt()))
                    + (pub && c.getRecordingDurationSeconds() != null ? " · " + Labels.minutes(Math.max(1, c.getRecordingDurationSeconds() / 60))
                    : r.status().equals("PREPARING") ? " · being prepared" : " · not recorded");
            rows.add(new RecordingRow(c.getId(), new CourseRef(c.getCourseId(), c.getCourseCode(), c.getCourseTitle()), c.getTitle(), Labels.date(c.getStartsAt()),
                    meta, r.status(), r.itemId(), r.offeringId(), r.weekNumber(), pub ? c.getRecordingDurationSeconds() : null,
                    pub ? c.getRecordingSizeBytes() : null, pub ? Labels.size(c.getRecordingSizeBytes()) : null));
        }
        return new Recordings(rows);
    }

    public Summary summary(CurrentUser cu) {
        Mine m = mine(cu);
        Instant now = clock.now();
        List<LiveClass> list = myClasses(m, null).stream().filter(c -> !c.cancelled()).toList();
        LiveClass live = list.stream().filter(c -> Reminders.joinOpen(now, c.getStartsAt(), c.getEndsAt())).findFirst().orElse(null);
        LiveClass next = list.stream().filter(c -> c.getStartsAt().isAfter(now) && (live == null || !c.getId().equals(live.getId()))).findFirst().orElse(null);
        List<LiveClass> recent = list.stream().filter(c -> c.ended(now) && c.getEndsAt().isAfter(now.minus(Duration.ofDays(7)))
                && c.getAttendanceStatus() == LiveClass.AttendanceStatus.READY).sorted(Comparator.comparing(LiveClass::getStartsAt).reversed()).toList();
        LiveClass missed = null;
        if (!recent.isEmpty()) {
            Map<UUID, Attendance> att = attendance.forStudent(m.student().id(), recent.stream().map(LiveClass::getId).toList()).stream()
                    .collect(Collectors.toMap(Attendance::getClassId, Function.identity(), (a, b) -> a));
            missed = recent.stream().filter(c -> att.get(c.getId()) != null && att.get(c.getId()).getStatus() == Attendance.Status.ABSENT).findFirst().orElse(null);
        }
        List<LiveClass> pick = new ArrayList<>();
        for (LiveClass c : new LiveClass[]{live, next, missed}) if (c != null) pick.add(c);
        Map<UUID, StudentClass> v = views(m, pick).stream().collect(Collectors.toMap(StudentClass::id, Function.identity(), (a, b) -> a));
        return new Summary(live == null ? null : v.get(live.getId()), next == null ? null : v.get(next.getId()), missed == null ? null : v.get(missed.getId()));
    }
}
