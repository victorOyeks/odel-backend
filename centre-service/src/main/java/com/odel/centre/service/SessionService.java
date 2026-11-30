package com.odel.centre.service;

import com.odel.centre.client.PeerClient;
import com.odel.centre.config.CentreProperties;
import com.odel.centre.dto.CentreDtos.*;
import com.odel.centre.dto.PeerDtos.*;
import com.odel.centre.entity.CentreSession;
import com.odel.centre.entity.SessionStudent;
import com.odel.centre.repository.SessionRepository;
import com.odel.centre.repository.SessionStudentRepository;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.tenancy.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;

/**
 * In-person sessions at a centre (CD-05, CD-05b, CD-05c, CD-05f): tutorials and paper-exam sittings for a course, in a room, with the
 * list of expected students (the centre's students registered for the course this semester). Adding, moving and cancelling tell the
 * students by email and bell when asked.
 */
@Service
public class SessionService {
    static final java.util.regex.Pattern TIME = java.util.regex.Pattern.compile("^([01]?\\d|2[0-3]):([0-5]\\d)$");

    private final SessionRepository sessions;
    private final SessionStudentRepository students;
    private final PeerClient peers;
    private final Directory directory;
    private final Notifier notifier;
    private final AuditService audit;
    private final CentreProperties props;
    private final Clock clock;

    public SessionService(SessionRepository sessions, SessionStudentRepository students, PeerClient peers, Directory directory, Notifier notifier,
                          AuditService audit, CentreProperties props, Clock clock) {
        this.sessions = sessions;
        this.students = students;
        this.peers = peers;
        this.directory = directory;
        this.notifier = notifier;
        this.audit = audit;
        this.props = props;
        this.clock = clock;
    }

    public CentreSession get(UUID id) {
        return sessions.findInTenant(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that session."));
    }

    // ------------------------------------------------------------------ list (CD-05)

    @Transactional(readOnly = true)
    public Map<String, Object> list(UUID centreId, String when, String kind, int page, int size) {
        Instant now = clock.instant();
        String w = when == null || when.isBlank() ? "ALL" : when.toUpperCase(Locale.ROOT);
        if (!Set.of("ALL", "UPCOMING", "PAST").contains(w)) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Check the filters.",
                Map.of("when", "Use UPCOMING, PAST or ALL."));
        List<CentreSession> all = new ArrayList<>(sessions.forCentre(centreId));
        all.removeIf(s -> (w.equals("UPCOMING") && s.ended(now)) || (w.equals("PAST") && !s.ended(now))
                || (kind != null && !kind.isBlank() && !s.getKind().name().equalsIgnoreCase(kind)));
        if (w.equals("PAST")) Collections.reverse(all);
        List<CentreSession> pg = StudentRows.page(all, page, size);
        Map<UUID, List<SessionStudent>> lists = lists(pg);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", pg.stream().map(s -> view(s, lists.getOrDefault(s.getId(), List.of()), now)).toList());
        out.put("page", page);
        out.put("size", size);
        out.put("total", all.size());
        if (all.isEmpty()) out.put("empty", w.equals("PAST") ? "No sessions held yet." : "No sessions planned. Add a tutorial.");
        return out;
    }

    public Map<UUID, List<SessionStudent>> lists(Collection<CentreSession> ss) {
        Map<UUID, List<SessionStudent>> m = new HashMap<>();
        if (ss.isEmpty()) return m;
        for (SessionStudent x : students.forSessions(ss.stream().map(CentreSession::getId).toList()))
            m.computeIfAbsent(x.getSessionId(), k -> new ArrayList<>()).add(x);
        return m;
    }

    // ------------------------------------------------------------------ add, edit, cancel (CD-05b, CD-05c)

    @Transactional
    public Map<String, Object> create(CentreRef centre, SessionIn in, AuditService.Actor actor) {
        Instant now = clock.instant();
        SemesterItem sem = directory.pick(null);
        if (sem == null) throw new ApiException(HttpStatus.CONFLICT, "no_session", "No academic session is set up yet. Ask the ODeL office.");
        CentreSession s = new CentreSession();
        s.setId(UUID.randomUUID());
        s.setCentreId(centre.id());
        s.setCentreName(centre.name());
        s.setSemesterId(sem.id());
        s.setStatus(CentreSession.Status.SCHEDULED);
        s.setQrKey(CheckInCodes.newKey());
        s.setCreatedById(actor.userId());
        s.setCreatedByName(actor.name());
        s.setCreatedAt(now);
        apply(s, in, centre, now, true);
        sessions.saveAndFlush(s);
        List<SessionStudent> list = refreshList(s);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "CENTRE_SESSION_ADDED", "CENTRE_SESSION", s.getId(),
                s.displayTitle() + " · " + Labels.when(s.getStartsAt(), s.getEndsAt()) + " at " + centre.name() + " (" + list.size() + " expected)", null, null));
        int told = Boolean.FALSE.equals(in.tellStudents()) ? 0 : tell(s, list, "centre.session_added", null);
        Map<String, Object> out = view(s, list, now);
        out.put("message", s.displayTitle() + " added" + (told > 0 ? " · " + told + " students told" : ""));
        return out;
    }

    @Transactional
    public Map<String, Object> update(CentreSession s, CentreRef centre, SessionIn in, AuditService.Actor actor) {
        Instant now = clock.instant();
        if (s.cancelled() || s.ended(now) || s.saved()) throw closed(s);
        String before = s.displayTitle() + " · " + Labels.when(s.getStartsAt(), s.getEndsAt()) + (s.getRoomName() == null ? "" : " · " + s.getRoomName());
        UUID oldCourse = s.getCourseId();
        apply(s, in, centre, now, false);
        s.setUpdatedAt(now);
        sessions.saveAndFlush(s);
        List<SessionStudent> list = oldCourse.equals(s.getCourseId()) ? students.forSession(s.getId()) : refreshList(s);
        String after = s.displayTitle() + " · " + Labels.when(s.getStartsAt(), s.getEndsAt()) + (s.getRoomName() == null ? "" : " · " + s.getRoomName());
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "CENTRE_SESSION_CHANGED", "CENTRE_SESSION", s.getId(),
                before + " → " + after, before, after));
        int told = Boolean.FALSE.equals(in.tellStudents()) ? 0 : tell(s, list, "centre.session_changed", null);
        Map<String, Object> out = view(s, list, now);
        out.put("message", (s.getKind() == CentreSession.Kind.PAPER_EXAM ? "Sitting" : "Tutorial") + " changed" + (told > 0 ? " · " + told + " students told" : ""));
        return out;
    }

    @Transactional
    public Map<String, Object> cancel(CentreSession s, CancelIn in, AuditService.Actor actor) {
        Instant now = clock.instant();
        if (s.cancelled() || s.ended(now)) throw closed(s);
        String reason = in == null || in.reason() == null ? "" : in.reason().trim();
        if (reason.isEmpty() || reason.length() > 300) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Say why it is cancelled.",
                Map.of("reason", "Give a reason of up to 300 characters; the students see it."));
        s.setStatus(CentreSession.Status.CANCELLED);
        s.setCancelReason(reason);
        s.setCheckInOpen(false);
        s.setUpdatedAt(now);
        sessions.saveAndFlush(s);
        List<SessionStudent> list = students.forSession(s.getId());
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "CENTRE_SESSION_CANCELLED", "CENTRE_SESSION", s.getId(),
                s.displayTitle() + " · " + Labels.when(s.getStartsAt(), s.getEndsAt()) + " cancelled: " + reason, null, null));
        int told = in.tellStudents() == null || in.tellStudents() ? tell(s, list, "centre.session_cancelled", reason) : 0;
        Map<String, Object> out = view(s, list, now);
        out.put("message", s.displayTitle() + " cancelled" + (told > 0 ? " · " + told + " students told" : ""));
        return out;
    }

    private void apply(CentreSession s, SessionIn in, CentreRef centre, Instant now, boolean creating) {
        Map<String, String> f = new LinkedHashMap<>();
        CentreSession.Kind kind = CentreSession.Kind.TUTORIAL;
        if (in.kind() != null && !in.kind().isBlank()) {
            try {
                kind = CentreSession.Kind.valueOf(in.kind().trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                f.put("kind", "Choose a tutorial or a paper exam.");
            }
        } else if (!creating) kind = s.getKind();
        CourseInfo course = null;
        if (in.courseId() == null) f.put("courseId", "Choose the course.");
        else {
            course = peers.course(in.courseId()).orElse(null);
            if (course == null) f.put("courseId", "We could not find that course. Choose one from the list.");
        }
        LocalTime start = parse(in.startTime()), end = parse(in.endTime());
        if (in.date() == null) f.put("date", "Choose the day.");
        else if (in.date().isBefore(Labels.date(now))) f.put("date", "Choose today or a later day.");
        if (start == null) f.put("startTime", "Give the start time, like 10:00.");
        if (end == null) f.put("endTime", "Give the end time, like 12:00.");
        if (start != null && end != null && !end.isAfter(start)) f.put("endTime", "The end must be after the start.");
        int late = in.lateAfterMinutes() == null ? (creating ? props.lateMinutes() : s.getLateAfterMinutes()) : in.lateAfterMinutes();
        if (late < 0 || late > 180) f.put("lateAfterMinutes", "Give 0 to 180 minutes.");
        CbtRoom room = null;
        if (in.roomId() != null) {
            room = directory.rooms(centre.id()).stream().filter(r -> r.id().equals(in.roomId())).findFirst().orElse(null);
            if (room == null) f.put("roomId", "Choose a room of " + centre.name() + ".");
        }
        if (in.title() != null && in.title().length() > 200) f.put("title", "Keep the title under 200 characters.");
        if (in.facilitator() != null && in.facilitator().length() > 200) f.put("facilitator", "Keep the name under 200 characters.");
        if (!f.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Check the highlighted fields.", f);
        Instant startsAt = Labels.at(in.date(), start), endsAt = Labels.at(in.date(), end);
        if (room != null) {
            for (CentreSession other : sessions.roomBusy(room.id(), startsAt, endsAt)) {
                if (other.getId().equals(s.getId())) continue;
                throw new ApiException(HttpStatus.CONFLICT, "room_busy", room.name() + " has " + other.displayTitle() + " at that time ("
                        + Labels.when(other.getStartsAt(), other.getEndsAt()) + "). Choose another room or time.");
            }
        }
        s.setKind(kind);
        s.setCourseId(course.id());
        s.setCourseCode(course.code());
        s.setCourseTitle(course.title());
        s.setTitle(in.title() == null || in.title().isBlank() ? null : in.title().trim());
        s.setRoomId(room == null ? null : room.id());
        s.setRoomName(room == null ? null : room.name());
        s.setStartsAt(startsAt);
        s.setEndsAt(endsAt);
        s.setFacilitator(in.facilitator() == null || in.facilitator().isBlank() ? null : in.facilitator().trim());
        s.setLateAfterMinutes(late);
        s.setUpdatedAt(now);
    }

    static LocalTime parse(String t) {
        if (t == null) return null;
        var m = TIME.matcher(t.trim());
        if (!m.matches()) return null;
        return LocalTime.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
    }

    /**
     * The list: the centre's students registered for the course this semester. New registrants are added; nobody already on it is
     * dropped (a mark is never lost).
     */
    @Transactional
    public List<SessionStudent> refreshList(CentreSession s) {
        List<SessionStudent> have = new ArrayList<>(students.forSession(s.getId()));
        Set<UUID> on = new HashSet<>();
        for (SessionStudent x : have) on.add(x.getStudentId());
        List<CourseStudent> cls;
        try {
            cls = peers.classList(s.getCourseId(), s.getSemesterId());
        } catch (RuntimeException e) {
            if (have.isEmpty()) throw e;
            return have;
        }
        for (CourseStudent c : cls) {
            if (!s.getCentreId().equals(c.centreId()) || on.contains(c.studentId())) continue;
            SessionStudent x = new SessionStudent();
            x.setId(UUID.randomUUID());
            x.setSessionId(s.getId());
            x.setStudentId(c.studentId());
            x.setUserId(c.userId());
            x.setMatricNumber(c.matricNumber());
            x.setFullName(c.fullName());
            students.save(x);
            have.add(x);
            on.add(c.studentId());
        }
        students.flush();
        have.sort(Comparator.comparing(SessionStudent::getFullName, String.CASE_INSENSITIVE_ORDER));
        return have;
    }

    private int tell(CentreSession s, List<SessionStudent> list, String template, String reason) {
        if (list.isEmpty()) return 0;
        Map<UUID, StudentRef> roster = new HashMap<>();
        for (StudentRef r : peers.roster()) roster.put(r.id(), r);
        List<Notifier.To> to = new ArrayList<>();
        for (SessionStudent x : list) {
            StudentRef r = roster.get(x.getStudentId());
            to.add(new Notifier.To(x.getUserId(), r == null ? null : r.email(), r == null || r.firstName() == null ? x.getFullName() : r.firstName()));
        }
        Map<String, Object> v = new HashMap<>();
        v.put("session", s.displayTitle());
        v.put("course", s.getCourseCode());
        v.put("when", Labels.when(s.getStartsAt(), s.getEndsAt()));
        v.put("room", s.getRoomName() == null ? "the centre" : s.getRoomName());
        v.put("centre", s.getCentreName());
        v.put("reason", reason == null ? "" : reason);
        notifier.send(to, template, v, "/");
        return to.size();
    }

    static ApiException closed(CentreSession s) {
        return new ApiException(HttpStatus.CONFLICT, "session_closed", s.cancelled() ? s.displayTitle() + " was cancelled."
                : s.saved() ? "The register for " + s.displayTitle() + " is saved. Use Correct attendance to change a mark."
                : s.displayTitle() + " has ended. Use Correct attendance to change a mark.");
    }

    // ------------------------------------------------------------------ views

    public static String when(CentreSession s, Instant now) {
        if (s.ended(now)) return "PAST";
        if (Labels.date(s.getStartsAt()).equals(Labels.date(now))) return "TODAY";
        return "UPCOMING";
    }

    public Map<String, Object> view(CentreSession s, List<SessionStudent> list, Instant now) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId());
        m.put("kind", s.getKind().name());
        m.put("course", Map.of("id", s.getCourseId(), "code", s.getCourseCode(), "title", s.getCourseTitle()));
        m.put("title", s.displayTitle());
        m.put("centre", Map.of("id", s.getCentreId(), "name", s.getCentreName()));
        if (s.getRoomId() != null) m.put("room", Map.of("id", s.getRoomId(), "name", s.getRoomName()));
        m.put("date", Labels.date(s.getStartsAt()));
        m.put("startTime", Labels.localTime(s.getStartsAt()).toString());
        m.put("endTime", Labels.localTime(s.getEndsAt()).toString());
        m.put("startsAt", s.getStartsAt());
        m.put("endsAt", s.getEndsAt());
        m.put("label", Labels.when(s.getStartsAt(), s.getEndsAt()));
        m.put("facilitator", s.getFacilitator());
        m.put("status", s.getStatus().name());
        m.put("when", when(s, now));
        m.put("cancelReason", s.getCancelReason());
        AttendanceRules.Counts c = AttendanceRules.counts(list);
        m.put("expected", list.size());
        m.put("marked", Map.of("present", c.present(), "late", c.late(), "absent", c.absent(), "notMarked", c.notMarked()));
        m.put("saved", s.saved());
        if (s.saved()) m.put("savedLabel", (c.present() + c.late()) + " of " + list.size() + " · saved " + Labels.time(s.getSavedAt()));
        Map<String, Object> ci = new LinkedHashMap<>();
        ci.put("open", s.checkInOpenAt(now));
        if (s.checkInOpenAt(now)) ci.put("closesAt", s.getEndsAt());
        ci.put("lateAfterMinutes", s.getLateAfterMinutes());
        ci.put("checkedIn", c.present() + c.late());
        m.put("checkIn", ci);
        return m;
    }
}
