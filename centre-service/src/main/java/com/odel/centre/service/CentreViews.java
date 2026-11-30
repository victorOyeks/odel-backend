package com.odel.centre.service;

import com.odel.centre.client.PeerClient;
import com.odel.centre.client.ReportingClient;
import com.odel.centre.dto.CentreDtos.NoteIn;
import com.odel.centre.dto.PeerDtos.*;
import com.odel.centre.entity.*;
import com.odel.centre.repository.*;
import com.odel.centre.service.StudentRows.Query;
import com.odel.centre.service.StudentRows.Row;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.tenancy.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;

/**
 * The coordinator's centre pages that read: the centre switcher, the dashboard (CD-01, CD-01b), a student's record and notes (CD-03,
 * CD-03b), exports (CD-02b) and payments at the centre (D2 B26, read-only, never the split).
 */
@Service
public class CentreViews {
    private final CentreStudents students;
    private final SessionRepository sessions;
    private final SessionStudentRepository sessionStudents;
    private final ChangeRequestRepository requests;
    private final NoteRepository notes;
    private final SessionService sessionService;
    private final Directory directory;
    private final PeerClient peers;
    private final ReportingClient reporting;
    private final AuditService audit;
    private final Clock clock;

    public CentreViews(CentreStudents students, SessionRepository sessions, SessionStudentRepository sessionStudents, ChangeRequestRepository requests,
                       NoteRepository notes, SessionService sessionService, Directory directory, PeerClient peers,
                       ReportingClient reporting, AuditService audit, Clock clock) {
        this.students = students;
        this.sessions = sessions;
        this.sessionStudents = sessionStudents;
        this.requests = requests;
        this.notes = notes;
        this.sessionService = sessionService;
        this.directory = directory;
        this.peers = peers;
        this.reporting = reporting;
        this.audit = audit;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ the switcher

    public Map<String, Object> centres(Optional<Set<UUID>> limit) {
        Map<UUID, Long> counts = new HashMap<>();
        for (StudentRef s : peers.roster()) if (s.centreId() != null) counts.merge(s.centreId(), 1L, Long::sum);
        Map<UUID, UUID> coordinators = new HashMap<>();
        for (CentreCoordinator c : peers.coordinators()) if (c.userId() != null) coordinators.put(c.centreId(), c.userId());
        List<Map<String, Object>> items = new ArrayList<>();
        for (CentreRef c : directory.centres()) {
            if (limit.isPresent() && !limit.get().contains(c.id())) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.id());
            m.put("code", c.code());
            m.put("name", c.name());
            UUID co = coordinators.get(c.id());
            if (co != null) m.put("coordinator", Map.of("id", co, "fullName", Objects.requireNonNullElse(peers.name(co), "")));
            m.put("students", counts.getOrDefault(c.id(), 0L));
            items.add(m);
        }
        items.sort(Comparator.comparing(m -> String.valueOf(m.get("name"))));
        return Map.of("items", items);
    }

    // ------------------------------------------------------------------ CD-01, CD-01b

    @Transactional(readOnly = true)
    public Map<String, Object> overview(CentreRef centre, UUID semesterId) {
        Instant now = clock.instant();
        CentreStudents.Loaded l = students.load(centre.id(), semesterId);
        StudentRows.Counts c = StudentRows.counts(l.rows());
        Optional<ActivitySummary> sum = l.rows().isEmpty() ? Optional.empty() : reporting.summary(centre.id());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("centre", Map.of("id", centre.id(), "code", centre.code(), "name", centre.name()));
        if (l.semester() != null) out.put("semester", Map.of("id", l.semester().id(), "label", Directory.label(l.semester())));
        out.put("state", l.semester() == null ? "NO_SESSION" : l.rows().isEmpty() ? "NO_STUDENTS" : "READY");
        Map<String, Object> cards = new LinkedHashMap<>();
        cards.put("students", Map.of("count", c.all(), "filter", Map.of()));
        cards.put("feePaid", Map.of("count", c.paid(), "filter", Map.of("fee", "PAID")));
        cards.put("registered", Map.of("count", c.registered(), "filter", Map.of("registration", "REGISTERED")));
        // Weekly active is reporting-service's number only (registered students active in 7 days), the same the director sees;
        // without it the card stays empty rather than counting another way.
        Integer weekly = sum.map(ActivitySummary::weeklyActivePercent).orElse(null);
        Map<String, Object> active = new LinkedHashMap<>();
        if (weekly != null) {
            active.put("percent", weekly);
        }
        active.put("filter", Map.of("activity", "ACTIVE"));
        cards.put("active", active);
        int inactive = sum.map(ActivitySummary::inactive).orElse(c.inactive());
        cards.put("inactive", Map.of("count", inactive, "label", inactive + (inactive == 1 ? " inactive student" : " inactive students"),
                "filter", Map.of("activity", "INACTIVE")));
        out.put("cards", cards);
        Map<String, Object> act = CentreStudents.activity(l);
        sum.ifPresent(s -> {
            if (s.computedAt() != null) act.put("computedAt", s.computedAt());
        });
        out.put("activity", act);
        LocalDate today = Labels.date(now);
        Instant dayStart = Labels.at(today, LocalTime.MIN), weekEnd = Labels.at(today.plusDays(7), LocalTime.MIN);
        List<CentreSession> soon = sessions.forCentreBetween(centre.id(), dayStart, weekEnd).stream().filter(s -> !s.cancelled()).toList();
        Map<UUID, List<SessionStudent>> lists = sessionService.lists(soon);
        out.put("today", soon.stream().filter(s -> Labels.date(s.getStartsAt()).equals(today))
                .map(s -> sessionService.view(s, lists.getOrDefault(s.getId(), List.of()), now)).toList());
        out.put("thisWeek", soon.stream().filter(s -> !Labels.date(s.getStartsAt()).equals(today))
                .map(s -> sessionService.view(s, lists.getOrDefault(s.getId(), List.of()), now)).toList());
        Optional<CentreRooms> rooms = peers.centreRooms(centre.id());
        int total = 0, working = 0;
        List<Map<String, Object>> out_ = new ArrayList<>();
        List<CbtRoom> academicRooms = directory.rooms(centre.id());
        if (rooms.isPresent() && rooms.get().items() != null) {
            for (RoomView r : rooms.get().items()) {
                total += r.computers();
                working += r.workingSeats();
                for (String seat : r.outOfOrder() == null ? List.<String>of() : r.outOfOrder())
                    out_.add(Map.of("roomId", r.id(), "room", r.name(), "seat", seat));
            }
        } else {
            for (CbtRoom r : academicRooms) {
                total += r.computers();
                working += r.computers();
            }
        }
        Map<String, Object> comp = new LinkedHashMap<>();
        comp.put("total", total);
        comp.put("working", working);
        comp.put("outOfService", out_);
        comp.put("label", out_.isEmpty() ? "All computers working" : out_.size() + (out_.size() == 1 ? " computer" : " computers") + " out of service");
        out.put("computers", comp);
        requests.forCentre(centre.id()).stream().filter(r -> r.getStatus() == ChangeRequest.Status.PENDING).findFirst()
                .ifPresent(r -> out.put("changeRequest", ProfileService.view(r)));
        List<Map<String, Object>> checklist = new ArrayList<>();
        checklist.add(Map.of("key", "STUDENTS_IMPORTED", "label", c.all() > 0 ? c.all() + " students imported" : "Students imported · by the ODeL office",
                "done", c.all() > 0));
        checklist.add(Map.of("key", "REGISTRATION", "label", c.registered() > 0 ? c.registered() + " registered" : "Registration · when the window opens",
                "done", c.registered() > 0));
        checklist.add(Map.of("key", "ROOMS", "label", academicRooms.size() + (academicRooms.size() == 1 ? " room, " : " rooms, ") + total + " computers",
                "done", !academicRooms.isEmpty()));
        out.put("checklist", checklist);
        return out;
    }

    // ------------------------------------------------------------------ CD-03, CD-03b

    @Transactional(readOnly = true)
    public Map<String, Object> record(CentreRef centre, UUID studentId, UUID semesterId) {
        StudentRef s = students.student(centre.id(), centre.name(), studentId);
        Instant now = clock.instant();
        SemesterItem sem = directory.pick(semesterId);
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> st = new LinkedHashMap<>();
        st.put("id", s.id());
        st.put("fullName", s.fullName());
        st.put("matricNumber", s.matricNumber());
        st.put("email", s.email());
        st.put("programme", Map.of("id", s.programmeId(), "code", Objects.requireNonNullElse(s.programmeCode(), ""), "name", Objects.requireNonNullElse(s.programmeName(), "")));
        st.put("level", s.level());
        st.put("levelLabel", Labels.level(s.level()));
        st.put("status", s.status());
        st.put("centre", Map.of("id", centre.id(), "name", centre.name()));
        out.put("student", st);
        if (sem != null) {
            Map<String, Object> reg = new LinkedHashMap<>();
            reg.put("semesterLabel", Directory.label(sem));
            try {
                StudentCourses sc = peers.studentCourses(s.id(), sem.id());
                reg.put("registered", sc != null && sc.registered());
                reg.put("courses", sc == null || sc.courses() == null ? List.of() : sc.courses().stream()
                        .map(c -> Map.of("id", c.courseId(), "code", c.code(), "title", c.title(), "units", c.units())).toList());
                reg.put("units", sc == null ? 0 : sc.totalUnits());
                if (sc != null && sc.slipNumber() != null) reg.put("slipNumber", sc.slipNumber());
            } catch (RuntimeException e) {
                reg.put("registered", null);
                reg.put("message", "Registration could not be read just now. Try again in a minute.");
            }
            out.put("registration", reg);
            try {
                FeeStatus f = peers.fees(sem.id(), List.of(s.id())).get(s.id());
                Map<String, Object> fee = new LinkedHashMap<>();
                String status = f == null ? "NOT_PAID" : f.status();
                fee.put("status", status);
                fee.put("label", "PAID".equals(status) && f.paidAt() != null ? "Paid · " + Labels.fullDay(f.paidAt()) : CentreStudents.feeLabel(status));
                if (f != null && f.reference() != null) fee.put("reference", f.reference());
                if (f != null && f.paidAt() != null) fee.put("paidAt", f.paidAt());
                out.put("fee", fee);
            } catch (RuntimeException e) {
                out.put("fee", Map.of("status", "UNKNOWN", "label", "Could not be read just now"));
            }
        }
        Row row = students.load(centre.id(), semesterId).rows().stream().filter(r -> r.studentId().equals(s.id())).findFirst().orElse(null);
        if (row != null) out.put("activity", CentreStudents.row(row, now).get("activity"));
        List<SessionStudent> marks = sessionStudents.forStudent(s.id());
        Map<UUID, CentreSession> ss = new HashMap<>();
        if (!marks.isEmpty()) for (CentreSession x : sessions.byIds(marks.stream().map(SessionStudent::getSessionId).toList())) ss.put(x.getId(), x);
        List<Map<String, Object>> tut = new ArrayList<>();
        int held = 0, attended = 0;
        for (SessionStudent m : marks) {
            CentreSession x = ss.get(m.getSessionId());
            if (x == null || x.cancelled() || !x.getCentreId().equals(centre.id())) continue;
            boolean past = x.ended(now) || x.saved();
            if (past) {
                held++;
                if (m.getMark() == SessionStudent.Mark.PRESENT || m.getMark() == SessionStudent.Mark.LATE) attended++;
            }
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("sessionId", x.getId());
            t.put("label", x.displayTitle() + " · " + Labels.day(Labels.date(x.getStartsAt())));
            t.put("startsAt", x.getStartsAt());
            t.put("mark", m.getMark() == null ? null : m.getMark().name());
            tut.add(t);
        }
        tut.sort(Comparator.comparing((Map<String, Object> t) -> (Instant) t.get("startsAt")).reversed());
        out.put("tutorials", Map.of("held", held, "attended", attended, "items", tut));
        out.put("notes", notes.forStudent(s.id()).stream().filter(n -> n.getCentreId().equals(centre.id())).map(CentreViews::note).toList());
        return out;
    }

    @Transactional
    public Map<String, Object> addNote(CentreRef centre, UUID studentId, NoteIn in, AuditService.Actor actor) {
        StudentRef s = students.student(centre.id(), centre.name(), studentId);
        String body = in == null || in.body() == null ? "" : in.body().trim();
        if (body.isEmpty() || body.length() > 2000) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Write the note.",
                Map.of("body", "Write 1 to 2,000 characters."));
        Note n = new Note();
        n.setId(UUID.randomUUID());
        n.setCentreId(centre.id());
        n.setStudentId(s.id());
        n.setBody(body);
        n.setByUserId(actor.userId());
        n.setByName(actor.name());
        n.setCreatedAt(clock.instant());
        notes.saveAndFlush(n);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "CENTRE_NOTE_ADDED", "STUDENT", s.id(),
                "Note on " + s.fullName() + " (" + s.matricNumber() + ") at " + centre.name(), null, null));
        return note(n);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> notes(CentreRef centre, UUID studentId) {
        StudentRef s = students.student(centre.id(), centre.name(), studentId);
        return Map.of("items", notes.forStudent(s.id()).stream().filter(n -> n.getCentreId().equals(centre.id())).map(CentreViews::note).toList());
    }

    static Map<String, Object> note(Note n) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", n.getId());
        m.put("body", n.getBody());
        m.put("by", n.getByName());
        m.put("at", n.getCreatedAt());
        m.put("atLabel", Labels.at(n.getCreatedAt()));
        return m;
    }

    // ------------------------------------------------------------------ CD-02b exports

    public record File(String name, String contentType, byte[] bytes) {}

    public File export(CentreRef centre, UUID semesterId, Query q, String format, AuditService.Actor actor) {
        String fmt = format == null ? "xlsx" : format.toLowerCase(Locale.ROOT);
        if (!fmt.equals("xlsx") && !fmt.equals("pdf")) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose Excel or PDF.",
                Map.of("format", "Use xlsx or pdf."));
        Instant now = clock.instant();
        CentreStudents.Loaded l = students.load(centre.id(), semesterId);
        List<Row> rows = StudentRows.filter(l.rows(), q);
        List<String> header = List.of("Name", "Matric number", "Programme", "Level", "Registered", "Courses", "Fee", "Last active", "Inactive", "Attendance %");
        List<List<Object>> data = new ArrayList<>(rows.size());
        for (Row r : rows) {
            data.add(Arrays.asList(r.fullName(), r.matricNumber(), r.programmeName(), r.level(), r.registered() ? "Yes" : "No", r.courses(),
                    CentreStudents.feeLabel(r.fee()), r.inactive() == null && r.lastActiveAt() == null ? "" : Labels.lastActive(r.lastActiveAt(), now),
                    r.inactive() == null ? "" : r.inactive() ? "Yes" : "No", r.attendancePercent()));
        }
        String base = slug(centre.name()) + "-students";
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "CENTRE_STUDENTS_EXPORTED", "CENTRE", centre.id(),
                rows.size() + " students of " + centre.name() + " exported (" + fmt + ")", null, null));
        if (fmt.equals("xlsx")) return new File(base + ".xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                Xlsx.sheet(centre.name(), header, data));
        String sub = (l.semester() == null ? "" : Directory.label(l.semester()) + " · ") + rows.size() + " students · " + Labels.at(now);
        return new File(base + ".pdf", "application/pdf", TablePdf.table(centre.name() + " · students", sub, header, data, peers.look().primaryColor()));
    }

    public File registerExport(CentreSession s, List<SessionStudent> list, String format) {
        String fmt = format == null ? "xlsx" : format.toLowerCase(Locale.ROOT);
        if (!fmt.equals("xlsx") && !fmt.equals("pdf")) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose Excel or PDF.",
                Map.of("format", "Use xlsx or pdf."));
        List<String> header = new ArrayList<>(List.of("Name", "Matric number", "Mark", "How", "Marked at", "Marked by"));
        boolean paper = s.getKind() == CentreSession.Kind.PAPER_EXAM;
        if (paper) header.add("Script collected");
        List<List<Object>> data = new ArrayList<>();
        for (SessionStudent x : list) {
            List<Object> r = new ArrayList<>(Arrays.asList(x.getFullName(), x.getMatricNumber(), x.getMark() == null ? "Not marked" : cap(x.getMark().name()),
                    x.getSource() == null ? "" : cap(x.getSource().name()), x.getMarkedAt() == null ? "" : Labels.at(x.getMarkedAt()), x.getMarkedBy()));
            if (paper) r.add(x.isScriptCollected() ? "Yes" : "No");
            data.add(r);
        }
        String base = slug(s.getCourseCode() + "-" + Labels.date(s.getStartsAt())) + "-attendance";
        if (fmt.equals("xlsx")) return new File(base + ".xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", Xlsx.sheet("Attendance", header, data));
        return new File(base + ".pdf", "application/pdf", TablePdf.table(s.displayTitle() + " · attendance",
                s.getCentreName() + " · " + Labels.when(s.getStartsAt(), s.getEndsAt()) + (s.getRoomName() == null ? "" : " · " + s.getRoomName()),
                header, data, peers.look().primaryColor()));
    }

    static String cap(String s) {
        return s.charAt(0) + s.substring(1).toLowerCase(Locale.ROOT);
    }

    static String slug(String s) {
        String x = s.toLowerCase(Locale.ROOT).replace("study centre", "").replaceAll("[^a-z0-9]+", "-").replaceAll("(^-+|-+$)", "");
        return x.isEmpty() ? "centre" : x;
    }

    // ------------------------------------------------------------------ D2 B26 payments at my centre

    public Map<String, Object> payments(CentreRef centre, UUID semesterId, String q, String status, int page, int size) {
        if (size < 1 || size > 200) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Check the page size.", Map.of("size", "Ask for 1 to 200 rows."));
        SemesterItem sem = directory.pick(semesterId);
        Map<String, Object> out = new LinkedHashMap<>();
        if (sem == null) {
            out.put("items", List.of());
            out.put("total", 0);
            return out;
        }
        List<StudentRef> mine = peers.roster().stream().filter(s -> centre.id().equals(s.centreId())).toList();
        Map<UUID, FeeStatus> fees = mine.isEmpty() ? Map.of() : peers.fees(sem.id(), mine.stream().map(StudentRef::id).toList());
        String st = status == null || status.isBlank() ? null : status.trim().toUpperCase(Locale.ROOT);
        if (st != null && !Set.of("PAID", "NOT_PAID", "CONFIRMING").contains(st)) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid",
                "Check the filters.", Map.of("status", "Use PAID, NOT_PAID or CONFIRMING."));
        String needle = q == null ? null : q.trim().toLowerCase(Locale.ROOT);
        int paid = 0, notPaid = 0, confirming = 0;
        List<Map<String, Object>> rows = new ArrayList<>();
        for (StudentRef s : mine) {
            FeeStatus f = fees.get(s.id());
            String fs = f == null ? "NOT_PAID" : f.status();
            if ("PAID".equals(fs)) paid++;
            else if ("CONFIRMING".equals(fs)) confirming++;
            else notPaid++;
            if (st != null && !(st.equals(fs) || (st.equals("NOT_PAID") && !"PAID".equals(fs) && !"CONFIRMING".equals(fs)))) continue;
            if (needle != null && !needle.isEmpty() && !(s.fullName().toLowerCase(Locale.ROOT).contains(needle)
                    || s.matricNumber().toLowerCase(Locale.ROOT).contains(needle)
                    || (f != null && f.reference() != null && f.reference().toLowerCase(Locale.ROOT).contains(needle)))) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("studentId", s.id());
            m.put("fullName", s.fullName());
            m.put("matricNumber", s.matricNumber());
            m.put("status", fs);
            m.put("label", CentreStudents.feeLabel(fs));
            if (f != null && f.reference() != null) m.put("reference", f.reference());
            if (f != null && f.paidAt() != null) {
                m.put("paidAt", f.paidAt());
                m.put("paidLabel", Labels.fullDay(f.paidAt()));
            }
            if (f != null && f.amount() != null) m.put("amount", f.amount());
            rows.add(m);
        }
        // Newest payment first, those who have not paid after, by name.
        rows.sort(Comparator.comparing((Map<String, Object> m) -> (Instant) m.get("paidAt"), Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(m -> String.valueOf(m.get("fullName")), String.CASE_INSENSITIVE_ORDER));
        out.put("semester", Map.of("id", sem.id(), "label", Directory.label(sem)));
        out.put("counts", Map.of("paid", paid, "notPaid", notPaid, "confirming", confirming));
        out.put("items", StudentRows.page(rows, page, size));
        out.put("page", page);
        out.put("size", size);
        out.put("total", rows.size());
        return out;
    }
}
