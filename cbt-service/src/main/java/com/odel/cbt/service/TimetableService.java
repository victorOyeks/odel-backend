package com.odel.cbt.service;

import com.odel.cbt.client.ExamClient;
import com.odel.cbt.client.FeeCheck;
import com.odel.cbt.client.PeerClient;
import com.odel.cbt.config.CbtClock;
import com.odel.cbt.config.CbtProperties;
import com.odel.cbt.dto.CbtDtos.*;
import com.odel.cbt.dto.ExamDtos.ExamInfo;
import com.odel.cbt.dto.PeerDtos.*;
import com.odel.cbt.entity.*;
import com.odel.cbt.repository.*;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.tenancy.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

/**
 * The exam timetable (XO-07, XO-08, XO-08b, XO-08c, B24): the plan for an exam at a time (candidates per centre, rooms free at that time
 * and their working seats, students with another exam then), saving it (with a special slot for a clash or a full centre), moving,
 * cancelling and publishing; absentees, make-ups and moving a booking to another centre.
 */
@Service
public class TimetableService {
    private final SlotRepository slots;
    private final SittingRepository sittings;
    private final CandidateRepository candidates;
    private final AttemptRepository attempts;
    private final ExamClient exams;
    private final PeerClient peers;
    private final FeeCheck fees;
    private final Rooms rooms;
    private final SemesterDirectory calendar;
    private final Notifier notifier;
    private final AuditService audit;
    private final CbtClock clock;
    private final CbtProperties props;
    private final SeatFaultLog faultLog;

    public TimetableService(SlotRepository slots, SittingRepository sittings, CandidateRepository candidates, AttemptRepository attempts,
                            ExamClient exams, PeerClient peers, FeeCheck fees, Rooms rooms, SemesterDirectory calendar, Notifier notifier,
                            AuditService audit, CbtClock clock, CbtProperties props, SeatFaultLog faultLog) {
        this.slots = slots;
        this.sittings = sittings;
        this.candidates = candidates;
        this.attempts = attempts;
        this.exams = exams;
        this.peers = peers;
        this.fees = fees;
        this.rooms = rooms;
        this.calendar = calendar;
        this.notifier = notifier;
        this.audit = audit;
        this.clock = clock;
        this.props = props;
        this.faultLog = faultLog;
    }

    // ------------------------------------------------------------------ exams and centres

    @Transactional(readOnly = true)
    public List<ExamItem> exams(UUID semesterId) {
        SemesterItem sem = calendar.require(semesterId);
        List<ExamSlot> all = slots.forSemester(sem.id());
        Map<UUID, Long> booked = all.isEmpty() ? Map.of() : candidates.forSlots(all.stream().map(ExamSlot::getId).toList()).stream()
                .filter(Candidate::booked).collect(Collectors.groupingBy(Candidate::getSlotId, Collectors.counting()));
        List<ExamItem> out = new ArrayList<>();
        for (ExamInfo e : exams.exams(sem.id())) {
            List<ExamSlot> mine = all.stream().filter(s -> s.getExamId().equals(e.id()) && s.live()).toList();
            List<Map<String, Object>> sl = mine.stream().map(s -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", s.getId());
                m.put("label", Labels.at(s.getStartsAt()));
                m.put("kind", s.getKind().name());
                m.put("status", s.getStatus().name());
                return m;
            }).toList();
            int count = (int) mine.stream().mapToLong(s -> booked.getOrDefault(s.getId(), 0L)).sum();
            if (count == 0) {
                try {
                    count = peers.classList(e.courseId(), sem.id()).size();
                } catch (RuntimeException ignored) { }
            }
            out.add(new ExamItem(e.id(), new CourseRef(e.courseId(), e.courseCode(), e.courseTitle()), e.semesterId(), e.mode(), e.durationMinutes(),
                    e.title(), e.status(), sl, count));
        }
        out.sort(Comparator.comparing((ExamItem x) -> x.course().code() == null ? "" : x.course().code()));
        return out;
    }

    @Transactional(readOnly = true)
    public List<CentreView> centres(UUID semesterId, Optional<Set<UUID>> limit) {
        Map<UUID, Long> students = new HashMap<>();
        try {
            for (StudentRef s : peers.roster().values()) if (s.centreId() != null) students.merge(s.centreId(), 1L, Long::sum);
        } catch (RuntimeException ignored) { }
        return rooms.centres().stream().filter(c -> limit.isEmpty() || limit.get().contains(c.id()))
                .map(c -> rooms.view(c, students.getOrDefault(c.id(), 0L).intValue())).toList();
    }

    @Transactional
    public RoomView outOfOrder(UUID roomId, OutOfOrderIn in, AuditService.Actor actor) {
        CbtCentre c = rooms.centreOfRoom(roomId);
        Rooms.RoomInfo r = rooms.room(c, roomId);
        Set<String> seats = normaliseSeats(r, in.seats());
        RoomView v = applySeats(c, r, seats, actor, in.note(), in.backBy(), null, null);
        RoomSetup setup = rooms.setup(roomId, c.id());
        setup.setNote(in.note() == null || in.note().isBlank() ? null : in.note().trim());
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "CBT_SEATS_OUT_OF_ORDER", "CBT", roomId,
                r.name() + " at " + c.name() + ": " + (seats.isEmpty() ? "every computer working" : String.join(", ", seats) + " out of order"), null, null));
        return v;
    }

    /** The seats named, as labels of this room ("a27" → A-27); a seat that is not in the room → 400. */
    public SortedSet<String> normaliseSeats(Rooms.RoomInfo r, Collection<String> in) {
        SortedSet<String> seats = new TreeSet<>();
        Set<String> all = new HashSet<>(r.allSeats(true));
        for (String s : in == null ? List.<String>of() : in) {
            String n = SeatLabels.normalise(s);
            if (n == null || !all.contains(n)) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Check the seat numbers.",
                    Map.of("seats", (n == null ? s : n) + " is not a seat in " + r.name() + " (" + SeatLabels.label(r.letter(), 1) + " to "
                            + SeatLabels.label(r.letter(), Math.max(1, r.computers())) + ")."));
            seats.add(n);
        }
        return seats;
    }

    /**
     * Sets the room's out-of-order seats. A seat newly out of order that is given to a candidate in a sitting not yet ended → 409
     * seat_in_use. Each seat's fault is opened or closed beside it (B7: back in service, checks).
     */
    @Transactional
    public RoomView applySeats(CbtCentre c, Rooms.RoomInfo r, Set<String> seats, AuditService.Actor actor, String note, LocalDate backBy,
                               LocalDate fixedOn, String fixNote) {
        UUID roomId = r.id();
        Instant now = clock.now();
        for (Sitting st : sittings.forRoom(roomId)) {
            if (st.ended()) continue;
            for (Candidate x : candidates.forSitting(st.getId())) {
                if (x.booked() && x.getSeat() != null && seats.contains(x.getSeat()) && !r.outOfOrder().contains(x.getSeat())) {
                    ExamSlot s = slots.findInTenant(st.getSlotId()).orElse(null);
                    if (s == null || !s.live() || s.getEndsAt().isBefore(now)) continue;
                    throw new ApiException(HttpStatus.CONFLICT, "seat_in_use", x.getSeat() + " is given to " + x.getFullName() + " for " + s.getCourseCode() + ". Move "
                            + "the candidate first.");
                }
            }
        }
        RoomSetup setup = rooms.setup(roomId, c.id());
        setup.setOutOfOrderSeats(seats);
        setup.setUpdatedAt(now);
        faultLog.sync(c.id(), roomId, r.outOfOrder(), seats, note, backBy, actor.name(), fixedOn, fixNote);
        Rooms.RoomInfo after = new Rooms.RoomInfo(r.id(), r.name(), r.letter(), r.seats(), r.computers(), seats);
        return new RoomView(r.id(), r.name(), r.letter(), r.seats(), r.computers(), List.copyOf(new TreeSet<>(seats)), after.workingSeats(true).size());
    }

    // ------------------------------------------------------------------ the plan

    record Student(UUID studentId, UUID userId, String matric, String fullName, String firstName, String email, UUID centreId, UUID homeCentreId,
                   UUID fromCandidateId) {}

    record CentrePlan(CbtCentre centre, List<Student> students, List<Planner.RoomCap> rooms) {
        int capacity() {
            return Planner.capacity(rooms);
        }

        int shortBy() {
            return Math.max(0, students.size() - capacity());
        }
    }

    record Plan(ExamInfo exam, ExamSlot.Mode mode, ExamSlot.Kind kind, SemesterItem semester, Instant start, Instant end, List<CentrePlan> centres,
                Map<UUID, List<Student>> withoutCbt, Map<UUID, ExamSlot> clashes, Map<UUID, Boolean> paid) {
        List<Student> all() {
            return centres.stream().flatMap(c -> c.students().stream()).toList();
        }
    }

    static Instant start(LocalDate date, String time) {
        Map<String, String> f = new LinkedHashMap<>();
        if (date == null) f.put("date", "Choose the exam date.");
        LocalTime t = null;
        try {
            t = time == null ? null : LocalTime.parse(time.trim());
        } catch (DateTimeException e) {
            t = null;
        }
        if (t == null) f.put("startTime", "Enter the start time as HH:mm, for example 09:00.");
        if (!f.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Check the date and time.", f);
        return Labels.at(date, t);
    }

    ExamInfo exam(UUID examId) {
        if (examId == null) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose the exam.", Map.of("examId", "Choose the exam."));
        ExamInfo e = exams.exam(examId);
        if (e.mode() == null || !(e.mode().equals("CBT") || e.mode().equals("PAPER"))) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid",
                "This exam is not a CBT or paper exam.", Map.of("examId", "Only CBT and paper exams are timetabled here. Online exams come later."));
        if (e.durationMinutes() == null || e.durationMinutes() <= 0) throw new ApiException(HttpStatus.CONFLICT, "exam_not_ready",
                "Set the exam's duration first, then timetable it.");
        return e;
    }

    Plan plan(SlotIn in, UUID excludeSlot) {
        ExamInfo exam = exam(in.examId());
        ExamSlot.Mode mode = ExamSlot.Mode.valueOf(exam.mode());
        ExamSlot.Kind kind = in.kind() == null || in.kind().isBlank() ? ExamSlot.Kind.REGULAR : kind(in.kind());
        SemesterItem sem = calendar.require(exam.semesterId());
        Instant start = start(in.date(), in.startTime());
        Instant end = start.plus(Duration.ofMinutes(exam.durationMinutes()));
        return plan(exam, mode, kind, sem, start, end, in, excludeSlot);
    }

    static ExamSlot.Kind kind(String k) {
        try {
            return ExamSlot.Kind.valueOf(k.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose the kind of slot.", Map.of("kind", "Use REGULAR, SPECIAL or MAKEUP."));
        }
    }

    Plan plan(ExamInfo exam, ExamSlot.Mode mode, ExamSlot.Kind kind, SemesterItem sem, Instant start, Instant end, SlotIn in, UUID excludeSlot) {
        Map<UUID, CbtCentre> centres = new LinkedHashMap<>();
        for (CbtCentre c : rooms.centres()) centres.put(c.id(), c);
        Map<UUID, UUID> moves = new HashMap<>();
        if (in.centreMoves() != null) for (CentreMove m : in.centreMoves()) if (m.fromCentreId() != null && m.toCentreId() != null) moves.put(m.fromCentreId(), m.toCentreId());

        // Who: the class list (not already booked in another slot of this exam), or the absentees for a make-up.
        List<Student> who = new ArrayList<>();
        if (kind == ExamSlot.Kind.MAKEUP) {
            if (in.candidateIds() == null || in.candidateIds().isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid",
                    "Choose the absent candidates to book.", Map.of("candidateIds", "Choose at least one absent candidate."));
            for (UUID id : in.candidateIds()) {
                Candidate c = candidates.findInTenant(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that candidate."));
                ExamSlot from = slots.findInTenant(c.getSlotId()).orElseThrow();
                if (!from.getExamId().equals(exam.id())) throw new ApiException(HttpStatus.BAD_REQUEST, "invalid", c.getFullName() + " was not booked for this exam.");
                if (c.getAttendance() != Candidate.Attendance.ABSENT) throw new ApiException(HttpStatus.CONFLICT, "not_absent",
                        c.getFullName() + " was not absent from " + from.getCourseCode() + ". Only absent candidates get a make-up.");
                if (makeupLive(c)) throw new ApiException(HttpStatus.CONFLICT, "already_booked", c.getFullName() + " already has a make-up booked.");
                UUID centre = moves.getOrDefault(c.getCentreId(), c.getCentreId());
                who.add(new Student(c.getStudentId(), c.getUserId(), c.getMatricNumber(), c.getFullName(), c.getFirstName(), c.getEmail(), centre, c.getHomeCentreId(), c.getId()));
            }
        } else {
            Set<UUID> bookedElsewhere = new HashSet<>();
            for (ExamSlot o : slots.forExam(exam.id())) {
                if (!o.live() || o.getId().equals(excludeSlot)) continue;
                for (Candidate c : candidates.forSlot(o.getId())) if (c.booked()) bookedElsewhere.add(c.getStudentId());
            }
            Map<UUID, StudentRef> roster;
            try {
                roster = peers.roster();
            } catch (RuntimeException e) {
                roster = Map.of();
            }
            for (CourseStudent s : peers.classList(exam.courseId(), sem.id())) {
                if (bookedElsewhere.contains(s.studentId()) || s.centreId() == null) continue;
                StudentRef r = roster.get(s.studentId());
                UUID centre = moves.getOrDefault(s.centreId(), s.centreId());
                who.add(new Student(s.studentId(), s.userId(), s.matricNumber(), s.fullName(), r == null ? null : r.firstName(), r == null ? null : r.email(),
                        centre, s.centreId(), null));
            }
        }
        who.sort(Comparator.comparing(Student::matric, String.CASE_INSENSITIVE_ORDER));

        // Where: the chosen centres (default: every centre with students; CBT only centres that run CBT).
        Set<UUID> chosen = in.centreIds() == null || in.centreIds().isEmpty() ? null : new LinkedHashSet<>(in.centreIds());
        Map<UUID, List<Student>> byCentre = new LinkedHashMap<>();
        Map<UUID, List<Student>> withoutCbt = new LinkedHashMap<>();
        for (Student s : who) {
            CbtCentre c = centres.get(s.centreId());
            if (c == null) continue;
            if (chosen != null && !chosen.contains(c.id())) continue;
            if (mode == ExamSlot.Mode.CBT && !c.runsCbt()) {
                withoutCbt.computeIfAbsent(c.id(), k -> new ArrayList<>()).add(s);
                continue;
            }
            byCentre.computeIfAbsent(c.id(), k -> new ArrayList<>()).add(s);
        }
        if (chosen != null) for (UUID id : chosen) {
            CbtCentre c = centres.get(id);
            if (c == null) throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that study centre.");
            if (mode == ExamSlot.Mode.CBT && !c.runsCbt()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", c.name() + " does not run CBT.",
                    Map.of("centreIds", c.name() + " does not run CBT. Turn on \"Runs CBT\" on the centre, or pick another centre."));
        }

        // Rooms busy at that time with another slot.
        Map<UUID, String> busy = new HashMap<>();
        List<ExamSlot> overlapping = slots.overlapping(start, end).stream().filter(o -> !o.getId().equals(excludeSlot)).toList();
        if (!overlapping.isEmpty()) {
            Map<UUID, ExamSlot> byId = overlapping.stream().collect(Collectors.toMap(ExamSlot::getId, x -> x));
            for (Sitting st : sittings.forSlots(byId.keySet())) {
                ExamSlot o = byId.get(st.getSlotId());
                busy.putIfAbsent(st.getRoomId(), o.getCourseCode() + " · " + Labels.time(o.getStartsAt()) + " – " + Labels.time(o.getEndsAt()));
            }
        }
        List<CentrePlan> plans = new ArrayList<>();
        for (var e : byCentre.entrySet()) {
            CbtCentre c = centres.get(e.getKey());
            List<Planner.RoomCap> caps = new ArrayList<>();
            for (Rooms.RoomInfo r : rooms.rooms(c)) {
                int working = r.workingSeats(mode == ExamSlot.Mode.CBT).size();
                if (working <= 0) continue;
                caps.add(new Planner.RoomCap(r.id(), r.name(), r.letter(), working, busy.get(r.id())));
            }
            plans.add(new CentrePlan(c, e.getValue(), caps));
        }
        plans.sort(Comparator.comparing(p -> p.centre().name()));

        // Students with another exam at that time (another exam's slot; the same exam's other slots are not a clash).
        Map<ExamSlot, Collection<UUID>> others = new LinkedHashMap<>();
        for (ExamSlot o : overlapping) {
            if (o.getExamId().equals(exam.id())) continue;
            others.put(o, candidates.forSlot(o.getId()).stream().filter(Candidate::booked).map(Candidate::getStudentId).toList());
        }
        List<UUID> ids = plans.stream().flatMap(p -> p.students().stream()).map(Student::studentId).toList();
        Map<UUID, ExamSlot> clashes = Planner.clashes(ids, others);
        Map<UUID, Boolean> paid;
        try {
            paid = ids.isEmpty() ? Map.of() : fees.paid(sem.id(), ids);
        } catch (RuntimeException e) {
            paid = Map.of();
        }
        return new Plan(exam, mode, kind, sem, start, end, plans, withoutCbt, clashes, paid);
    }

    Map<String, Object> planView(Plan p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("exam", Map.of("id", p.exam().id(), "course", new CourseRef(p.exam().courseId(), p.exam().courseCode(), p.exam().courseTitle()),
                "mode", p.mode().name(), "durationMinutes", p.exam().durationMinutes()));
        m.put("startsAt", p.start());
        m.put("endsAt", p.end());
        m.put("label", Labels.when(p.start(), p.end()));
        List<Student> all = p.all();
        long notPaid = all.stream().filter(s -> !p.paid().getOrDefault(s.studentId(), false)).count();
        m.put("candidates", all.size());
        m.put("eligible", all.size() - notPaid);
        m.put("notPaid", notPaid);
        List<String> problems = new ArrayList<>();
        List<Map<String, Object>> cs = new ArrayList<>();
        for (CentrePlan c : p.centres()) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("centre", new Ref(c.centre().id(), c.centre().name(), c.centre().code()));
            x.put("candidates", c.students().size());
            x.put("workingSeats", c.capacity());
            x.put("shortBy", c.shortBy());
            x.put("rooms", c.rooms().stream().map(r -> {
                Map<String, Object> rm = new LinkedHashMap<>();
                rm.put("id", r.roomId());
                rm.put("name", r.name());
                rm.put("workingSeats", r.workingSeats());
                rm.put("busyWith", r.busyWith());
                return rm;
            }).toList());
            if (c.shortBy() > 0) {
                Instant sug = Planner.suggestion(p.start(), p.exam().durationMinutes());
                x.put("suggestion", Map.of("date", Labels.date(sug).toString(), "startTime", Labels.localTime(sug).toString(), "label", Labels.at(sug),
                        "workingSeats", c.capacity()));
                problems.add(c.shortBy() + " more " + (c.shortBy() == 1 ? "student" : "students") + " than working "
                        + (p.mode() == ExamSlot.Mode.CBT ? "computers" : "seats") + " at " + c.centre().name());
            }
            cs.add(x);
        }
        m.put("centres", cs);
        List<Map<String, Object>> wo = new ArrayList<>();
        for (var e : p.withoutCbt().entrySet()) {
            CbtCentre c = rooms.findCentre(e.getKey()).orElse(null);
            String name = c == null ? "a centre" : c.name();
            int n = e.getValue().size();
            wo.add(Map.of("centre", new Ref(e.getKey(), name, c == null ? null : c.code()), "students", n,
                    "message", n + (n == 1 ? " student" : " students") + " at " + name + ": their centre does not run CBT. Send them to a centre that does."));
        }
        m.put("withoutCbtCentre", wo);
        List<Map<String, Object>> cl = new ArrayList<>();
        Map<UUID, Student> byId = p.all().stream().collect(Collectors.toMap(Student::studentId, s -> s, (a, b) -> a));
        for (var e : p.clashes().entrySet()) {
            Student s = byId.get(e.getKey());
            ExamSlot o = e.getValue();
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("student", new StudentInfo(s.studentId(), s.matric(), s.fullName()));
            x.put("centre", rooms.findCentre(s.centreId()).map(CbtCentre::name).orElse(null));
            x.put("with", Map.of("slotId", o.getId(), "course", o.getCourseCode(), "label", Labels.at(o.getStartsAt())));
            cl.add(x);
        }
        m.put("clashes", cl);
        m.put("clashCount", cl.size());
        if (!cl.isEmpty()) problems.add(cl.size() + (cl.size() == 1 ? " student has" : " students have") + " another exam at this time");
        if (!wo.isEmpty()) problems.add(wo.stream().mapToInt(x -> (int) x.get("students")).sum() + " students' centres do not run CBT");
        if (p.all().isEmpty()) problems.add("No student is left to book for this exam at these centres");
        m.put("problems", problems);
        m.put("ok", problems.isEmpty());
        return m;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> check(SlotIn in) {
        return planView(plan(in, null));
    }

    // ------------------------------------------------------------------ saving

    @Transactional
    public SlotCreated create(SlotIn in, AuditService.Actor actor) {
        Plan p = plan(in, null);
        Instant now = clock.now();
        if (!p.start().isAfter(now)) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "That time has passed.",
                Map.of("date", "Pick a date and time in the future."));
        if (p.all().isEmpty()) throw new ApiException(HttpStatus.CONFLICT, "no_candidates",
                "No student is left to book for " + p.exam().courseCode() + " at these centres. Check the centres, or the course's registrations.");
        Map<String, Object> view = planView(p);
        if (!p.clashes().isEmpty() && in.clashSlot() == null) throw new ApiException(HttpStatus.CONFLICT, "clash",
                p.clashes().size() + (p.clashes().size() == 1 ? " student has" : " students have") + " another exam at this time. Move them to a special slot.", null, view);

        Set<UUID> clashIds = new HashSet<>(p.clashes().keySet());
        Map<CbtCentre, List<Student>> main = new LinkedHashMap<>(), overflow = new LinkedHashMap<>(), clash = new LinkedHashMap<>();
        for (CentrePlan c : p.centres()) {
            List<Student> stay = c.students().stream().filter(s -> !clashIds.contains(s.studentId())).toList();
            List<Student> moved = c.students().stream().filter(s -> clashIds.contains(s.studentId())).toList();
            Planner.Split<Student> split = Planner.split(stay, c.capacity());
            if (!split.stay().isEmpty()) main.put(c.centre(), split.stay());
            if (!split.overflow().isEmpty()) overflow.put(c.centre(), split.overflow());
            if (!moved.isEmpty()) clash.put(c.centre(), moved);
        }
        if (!overflow.isEmpty() && in.overflow() == null) throw new ApiException(HttpStatus.CONFLICT, "over_capacity",
                overflow.entrySet().stream().map(e -> e.getValue().size() + " more " + (e.getValue().size() == 1 ? "student" : "students") + " than working "
                        + (p.mode() == ExamSlot.Mode.CBT ? "computers" : "seats") + " at " + e.getKey().name()).collect(Collectors.joining("; "))
                        + ". Add a second slot for them.", null, view);

        ExamSlot slot = build(p, p.kind(), null, p.start(), main, actor, now);
        List<ExamSlot> created = new ArrayList<>(List.of(slot));
        if (!overflow.isEmpty()) {
            Instant s2 = start(in.overflow().date(), in.overflow().startTime());
            created.add(build(p, ExamSlot.Kind.SPECIAL, slot.getId(), s2, overflow, actor, now));
        }
        if (!clash.isEmpty()) {
            Instant s3 = start(in.clashSlot().date(), in.clashSlot().startTime());
            created.add(build(p, ExamSlot.Kind.SPECIAL, slot.getId(), s3, clash, actor, now));
        }
        for (ExamSlot s : created.subList(1, created.size())) {
            if (!s.getStartsAt().isAfter(now)) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "The second slot's time has passed.",
                    Map.of("overflow", "Pick a time in the future."));
            for (ExamSlot o : slots.overlapping(s.getStartsAt(), s.getEndsAt())) {
                if (o.getId().equals(s.getId()) || o.getExamId().equals(s.getExamId())) continue;
                Set<UUID> theirs = candidates.forSlot(o.getId()).stream().filter(Candidate::booked).map(Candidate::getStudentId).collect(Collectors.toSet());
                for (Candidate c : candidates.forSlot(s.getId())) if (theirs.contains(c.getStudentId())) throw new ApiException(HttpStatus.CONFLICT, "clash",
                        c.getFullName() + " also has " + o.getCourseCode() + " at " + Labels.at(o.getStartsAt()) + ". Pick another time for the special slot.");
            }
        }
        // a make-up: the absent rows point at their new booking
        if (p.kind() == ExamSlot.Kind.MAKEUP) {
            for (Candidate nc : candidates.forSlot(slot.getId())) {
                if (nc.getMovedFromCandidateId() == null) continue;
                candidates.findInTenant(nc.getMovedFromCandidateId()).ifPresent(old -> {
                    old.setMovedToCandidateId(nc.getId());
                    old.setUpdatedAt(now);
                });
            }
        }
        int total = created.stream().mapToInt(s -> candidates.forSlot(s.getId()).size()).sum();
        int special = total - candidates.forSlot(slot.getId()).size();
        String msg = p.exam().courseCode() + " timetabled at " + main.size() + (main.size() == 1 ? " centre" : " centres") + " · " + total
                + (total == 1 ? " candidate" : " candidates") + (special > 0 ? " · " + special + " in a special slot" : "");
        return new SlotCreated(view(slot, true), created.subList(1, created.size()).stream().map(s -> view(s, true)).toList(), msg);
    }

    ExamSlot build(Plan p, ExamSlot.Kind kind, UUID parent, Instant start, Map<CbtCentre, List<Student>> who, AuditService.Actor actor, Instant now) {
        ExamSlot s = new ExamSlot();
        s.setId(UUID.randomUUID());
        s.setExamId(p.exam().id());
        s.setExamTitle(p.exam().title());
        s.setMode(p.mode());
        s.setCourseId(p.exam().courseId());
        s.setCourseCode(p.exam().courseCode());
        s.setCourseTitle(p.exam().courseTitle());
        s.setSemesterId(p.semester().id());
        s.setKind(kind);
        s.setParentSlotId(parent);
        s.setStatus(ExamSlot.Status.DRAFT);
        s.setStartsAt(start);
        s.setDurationMinutes(p.exam().durationMinutes());
        s.setEndsAt(start.plus(Duration.ofMinutes(p.exam().durationMinutes())));
        s.setCentreIdList(who.keySet().stream().map(CbtCentre::id).toList());
        s.setCreatedBy(actor.userId());
        s.setCreatedByName(actor.name());
        s.setCreatedAt(now);
        s.setUpdatedAt(now);
        slots.saveAndFlush(s);
        Set<UUID> busyRooms = busyRooms(s);
        for (var e : who.entrySet()) {
            for (Student st : e.getValue()) candidates.save(candidate(s, e.getKey(), st, p.paid().getOrDefault(st.studentId(), false), now));
            ensureRooms(s, e.getKey(), e.getValue().size(), busyRooms, now);
        }
        candidates.flush();
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "CBT_SLOT_CREATED", "CBT", s.getId(),
                "Timetabled " + s.getCourseCode() + " (" + Views.kindLabel(kind).toLowerCase(Locale.UK) + ") on " + Labels.when(s.getStartsAt(), s.getEndsAt())
                        + " at " + who.keySet().stream().map(CbtCentre::name).collect(Collectors.joining(", ")), null, null));
        return s;
    }

    Candidate candidate(ExamSlot s, CbtCentre c, Student st, boolean paid, Instant now) {
        Candidate x = new Candidate();
        x.setId(UUID.randomUUID());
        x.setSlotId(s.getId());
        x.setCentreId(c.id());
        x.setCentreCode(c.code());
        x.setCentreName(c.name());
        x.setHomeCentreId(st.homeCentreId());
        x.setStudentId(st.studentId());
        x.setUserId(st.userId());
        x.setMatricNumber(st.matric());
        x.setFullName(st.fullName());
        x.setFirstName(st.firstName());
        x.setEmail(st.email());
        x.setStatus(Candidate.Status.BOOKED);
        x.setEligibility(paid ? Candidate.Eligibility.ELIGIBLE : Candidate.Eligibility.NOT_PAID);
        x.setEligibilityCheckedAt(now);
        x.setAttendance(Candidate.Attendance.NONE);
        x.setMovedFromCandidateId(st.fromCandidateId());
        x.setCreatedAt(now);
        x.setUpdatedAt(now);
        return x;
    }

    /** Rooms used at the slot's time by another slot. */
    Set<UUID> busyRooms(ExamSlot s) {
        List<ExamSlot> o = slots.overlapping(s.getStartsAt(), s.getEndsAt()).stream().filter(x -> !x.getId().equals(s.getId())).toList();
        if (o.isEmpty()) return new HashSet<>();
        return sittings.forSlots(o.stream().map(ExamSlot::getId).toList()).stream().map(Sitting::getRoomId).collect(Collectors.toSet());
    }

    /** Makes sure the slot has sittings at the centre for at least {@code need} working seats (free rooms in letter order). */
    public List<Sitting> ensureRooms(ExamSlot s, CbtCentre c, int need, Set<UUID> busyRooms, Instant now) {
        List<Sitting> have = new ArrayList<>(sittings.forSlotCentre(s.getId(), c.id()));
        int cap = have.stream().mapToInt(Sitting::getWorkingSeats).sum();
        Set<UUID> used = have.stream().map(Sitting::getRoomId).collect(Collectors.toSet());
        for (Rooms.RoomInfo r : rooms.rooms(c)) {
            if (cap >= need && !have.isEmpty()) break;
            if (used.contains(r.id()) || busyRooms.contains(r.id())) continue;
            int working = r.workingSeats(s.cbt()).size();
            if (working <= 0) continue;
            have.add(sitting(s, c, r, working, now));
            cap += working;
        }
        return have;
    }

    Sitting sitting(ExamSlot s, CbtCentre c, Rooms.RoomInfo r, int working, Instant now) {
        Sitting st = new Sitting();
        st.setId(UUID.randomUUID());
        st.setSlotId(s.getId());
        st.setCentreId(c.id());
        st.setCentreCode(c.code());
        st.setCentreName(c.name());
        st.setRoomId(r.id());
        st.setRoomName(r.name());
        st.setRoomLetter(r.letter());
        st.setWorkingSeats(working);
        st.setStatus(Sitting.Status.SCHEDULED);
        st.setCreatedAt(now);
        st.setUpdatedAt(now);
        rooms.setup(r.id(), c.id());
        return sittings.saveAndFlush(st);
    }

    // ------------------------------------------------------------------ views

    public ExamSlot slot(UUID id) {
        return slots.findInTenant(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that exam slot."));
    }

    @Transactional(readOnly = true)
    public SlotView view(ExamSlot s, boolean withCentres) {
        List<Candidate> cs = candidates.forSlot(s.getId()).stream().filter(Candidate::booked).toList();
        List<Sitting> sts = sittings.forSlot(s.getId());
        Map<UUID, Attempt> att = cs.isEmpty() ? Map.of() : attempts.forCandidates(cs.stream().map(Candidate::getId).toList()).stream()
                .collect(Collectors.toMap(Attempt::getCandidateId, a -> a));
        return view(s, cs, sts, att, withCentres, false);
    }

    SlotView view(ExamSlot s, List<Candidate> cs, List<Sitting> sts, Map<UUID, Attempt> att, boolean withCentres, boolean clash) {
        int seated = (int) cs.stream().filter(c -> c.eligible() && c.seated()).count();
        int notEligible = (int) cs.stream().filter(c -> !c.eligible()).count();
        int absent = (int) cs.stream().filter(c -> c.getAttendance() == Candidate.Attendance.ABSENT).count();
        int submitted = (int) att.values().stream().filter(Attempt::submitted).count();
        List<SlotCentre> centres = null;
        if (withCentres) {
            centres = new ArrayList<>();
            Map<UUID, List<Candidate>> byCentre = cs.stream().collect(Collectors.groupingBy(Candidate::getCentreId, LinkedHashMap::new, Collectors.toList()));
            Set<UUID> ids = new LinkedHashSet<>(byCentre.keySet());
            sts.forEach(x -> ids.add(x.getCentreId()));
            for (UUID id : ids) {
                List<Candidate> mine = byCentre.getOrDefault(id, List.of());
                List<Sitting> rs = sts.stream().filter(x -> x.getCentreId().equals(id)).toList();
                String name = !rs.isEmpty() ? rs.get(0).getCentreName() : mine.get(0).getCentreName();
                String code = !rs.isEmpty() ? rs.get(0).getCentreCode() : mine.get(0).getCentreCode();
                centres.add(new SlotCentre(new Ref(id, name, code), mine.size(), (int) mine.stream().filter(c -> c.eligible() && c.seated()).count(),
                        (int) mine.stream().filter(c -> !c.eligible()).count(), !rs.isEmpty() && rs.stream().allMatch(x -> x.getSeatsConfirmedAt() != null),
                        rs.stream().map(x -> new SittingRef(x.getId(), x.getRoomName(), x.getStatus().name())).toList()));
            }
            centres.sort(Comparator.comparing(c -> c.centre().name()));
        }
        Instant late = s.getStartsAt().plus(Duration.ofMinutes(props.lateMinutes()));
        return new SlotView(s.getId(), Views.exam(s), Views.course(s), s.getSemesterId(), s.getKind().name(), s.getParentSlotId(), s.getStatus().name(),
                s.getStartsAt(), s.getEndsAt(), s.getDurationMinutes(), Labels.date(s.getStartsAt()), Labels.localTime(s.getStartsAt()).toString(),
                Labels.when(s.getStartsAt(), s.getEndsAt()), Labels.time(late), cs.size(), seated, notEligible, absent, submitted, centres,
                s.getPublishedAt(), s.getPublishedByName(), clash);
    }

    @Transactional(readOnly = true)
    public List<SlotView> list(UUID semesterId, LocalDate from, LocalDate to, UUID examId) {
        SemesterItem sem = calendar.require(semesterId);
        List<ExamSlot> all = slots.forSemester(sem.id()).stream()
                .filter(s -> examId == null || s.getExamId().equals(examId))
                .filter(s -> from == null || !Labels.date(s.getStartsAt()).isBefore(from))
                .filter(s -> to == null || !Labels.date(s.getStartsAt()).isAfter(to)).toList();
        if (all.isEmpty()) return List.of();
        List<UUID> ids = all.stream().map(ExamSlot::getId).toList();
        Map<UUID, List<Candidate>> cs = candidates.forSlots(ids).stream().filter(Candidate::booked).collect(Collectors.groupingBy(Candidate::getSlotId));
        Map<UUID, Attempt> att = new HashMap<>();
        for (Attempt a : attempts.forCandidates(cs.values().stream().flatMap(List::stream).map(Candidate::getId).toList())) att.put(a.getCandidateId(), a);
        List<SlotView> out = new ArrayList<>();
        for (ExamSlot s : all) {
            List<Candidate> mine = cs.getOrDefault(s.getId(), List.of());
            boolean clash = false;
            if (s.live()) {
                Set<UUID> me = mine.stream().map(Candidate::getStudentId).collect(Collectors.toSet());
                for (ExamSlot o : all) {
                    if (o == s || !o.live() || o.getExamId().equals(s.getExamId()) || !Planner.overlaps(s.getStartsAt(), s.getEndsAt(), o.getStartsAt(), o.getEndsAt())) continue;
                    if (cs.getOrDefault(o.getId(), List.of()).stream().anyMatch(c -> me.contains(c.getStudentId()))) clash = true;
                }
            }
            Map<UUID, Attempt> mineAtt = new HashMap<>();
            for (Candidate c : mine) if (att.containsKey(c.getId())) mineAtt.put(c.getId(), att.get(c.getId()));
            out.add(view(s, mine, List.of(), mineAtt, false, clash));
        }
        return out;
    }

    // ------------------------------------------------------------------ move, cancel, publish

    boolean anyStarted(ExamSlot s) {
        return sittings.forSlot(s.getId()).stream().anyMatch(Sitting::started);
    }

    @Transactional
    public SlotView move(UUID id, SlotPatch in, AuditService.Actor actor) {
        ExamSlot s = slot(id);
        if (!s.live()) throw new ApiException(HttpStatus.CONFLICT, "cancelled", "This slot was cancelled.");
        if (anyStarted(s)) throw new ApiException(HttpStatus.CONFLICT, "started", "This exam has started at a centre, so it cannot be moved.");
        Instant start = start(in.date(), in.startTime());
        Instant now = clock.now();
        if (!start.isAfter(now)) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "That time has passed.", Map.of("date", "Pick a date and time in the future."));
        Instant end = start.plus(Duration.ofMinutes(s.getDurationMinutes()));
        Set<UUID> mine = sittings.forSlot(s.getId()).stream().map(Sitting::getRoomId).collect(Collectors.toSet());
        Set<UUID> students = candidates.forSlot(s.getId()).stream().filter(Candidate::booked).map(Candidate::getStudentId).collect(Collectors.toSet());
        for (ExamSlot o : slots.overlapping(start, end)) {
            if (o.getId().equals(s.getId())) continue;
            for (Sitting st : sittings.forSlot(o.getId())) if (mine.contains(st.getRoomId())) throw new ApiException(HttpStatus.CONFLICT, "room_busy",
                    st.getRoomName() + " at " + st.getCentreName() + " is used by " + o.getCourseCode() + " then. Pick another time.");
            if (o.getExamId().equals(s.getExamId())) continue;
            for (Candidate c : candidates.forSlot(o.getId())) if (c.booked() && students.contains(c.getStudentId())) throw new ApiException(HttpStatus.CONFLICT, "clash",
                    c.getFullName() + " also has " + o.getCourseCode() + " then. Pick another time.");
        }
        String was = Labels.when(s.getStartsAt(), s.getEndsAt());
        s.setStartsAt(start);
        s.setEndsAt(end);
        s.setUpdatedAt(now);
        int told = 0;
        if (s.getStatus() == ExamSlot.Status.PUBLISHED) {
            Map<String, Object> v = notifier.slotVars(s);
            v.put("was", was);
            v.put("message", in.message() == null ? "" : in.message().trim());
            told = notifier.toCandidates(candidates.forSlot(s.getId()).stream().filter(Candidate::booked).toList(), "cbt.slot_moved", v, null, null);
        }
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "CBT_SLOT_MOVED", "CBT", s.getId(),
                "Moved " + s.getCourseCode() + " from " + was + " to " + Labels.when(start, end), null, null));
        SlotView v = view(s, true);
        return v;
    }

    /** An absentee's make-up counts only while its sitting is live (a cancelled one frees her to be booked again). */
    private boolean makeupLive(Candidate c) {
        if (c.getMovedToCandidateId() == null) return false;
        return candidates.findInTenant(c.getMovedToCandidateId()).flatMap(n -> slots.findInTenant(n.getSlotId())).map(ExamSlot::live).orElse(false);
    }

    @Transactional
    public int cancel(UUID id, CancelIn in, AuditService.Actor actor) {
        ExamSlot s = slot(id);
        if (!s.live()) return 0;
        if (anyStarted(s)) throw new ApiException(HttpStatus.CONFLICT, "started", "This exam has started at a centre, so it cannot be cancelled. End it from the console.");
        Instant now = clock.now();
        boolean published = s.getStatus() == ExamSlot.Status.PUBLISHED;
        s.setStatus(ExamSlot.Status.CANCELLED);
        s.setCancelledAt(now);
        if (s.getKind() == ExamSlot.Kind.MAKEUP) for (Candidate c : candidates.forSlot(s.getId())) {
            // the absentees it held are free to be booked again
            if (c.getMovedFromCandidateId() == null) continue;
            candidates.findInTenant(c.getMovedFromCandidateId()).filter(o -> c.getId().equals(o.getMovedToCandidateId())).ifPresent(o -> {
                o.setMovedToCandidateId(null);
                candidates.save(o);
            });
        }
        s.setCancelMessage(in == null || in.message() == null ? null : in.message().trim());
        s.setUpdatedAt(now);
        int told = 0;
        if (published) {
            Map<String, Object> v = notifier.slotVars(s);
            v.put("message", s.getCancelMessage() == null ? "" : s.getCancelMessage());
            told = notifier.toCandidates(candidates.forSlot(s.getId()).stream().filter(Candidate::booked).toList(), "cbt.slot_cancelled", v, null, null);
        }
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "CBT_SLOT_CANCELLED", "CBT", s.getId(),
                "Cancelled " + s.getCourseCode() + " on " + Labels.when(s.getStartsAt(), s.getEndsAt()) + (published ? " · " + told + " students told" : ""), null, null));
        return told;
    }

    /**
     * Brings the slot's bookings up to date: students newly registered at its centres are booked, students who dropped the course are
     * withdrawn (unless they have signed in), and everyone's fee is checked again. Returns the candidates now booked.
     */
    List<Candidate> refresh(ExamSlot s, Instant now) {
        List<Candidate> cs = new ArrayList<>(candidates.forSlot(s.getId()));
        if (s.getKind() != ExamSlot.Kind.MAKEUP) {
            peers.forgetClassList(s.getCourseId(), s.getSemesterId());
            List<CourseStudent> list = peers.classList(s.getCourseId(), s.getSemesterId());
            Set<UUID> registered = list.stream().map(CourseStudent::studentId).collect(Collectors.toSet());
            Set<UUID> inSlot = cs.stream().map(Candidate::getStudentId).collect(Collectors.toSet());
            Set<UUID> elsewhere = new HashSet<>();
            for (ExamSlot o : slots.forExam(s.getExamId())) {
                if (!o.live() || o.getId().equals(s.getId())) continue;
                for (Candidate c : candidates.forSlot(o.getId())) elsewhere.add(c.getStudentId());
            }
            Set<UUID> centres = new HashSet<>(s.centreIdList());
            Map<UUID, StudentRef> roster = null;
            for (CourseStudent st : list) {
                if (inSlot.contains(st.studentId()) || elsewhere.contains(st.studentId()) || !centres.contains(st.centreId())) continue;
                if (s.getKind() == ExamSlot.Kind.SPECIAL) continue; // a special slot keeps the students it was made for
                if (roster == null) roster = peers.roster();
                StudentRef r = roster.get(st.studentId());
                CbtCentre c = rooms.findCentre(st.centreId()).orElse(null);
                if (c == null) continue;
                Candidate x = candidate(s, c, new Student(st.studentId(), st.userId(), st.matricNumber(), st.fullName(), r == null ? null : r.firstName(),
                        r == null ? null : r.email(), c.id(), c.id(), null), false, now);
                candidates.save(x);
                cs.add(x);
            }
            Set<UUID> signedIn = attempts.forSlot(s.getId()).stream().map(Attempt::getCandidateId).collect(Collectors.toSet());
            for (Candidate c : cs) {
                if (c.getStatus() == Candidate.Status.BOOKED && !registered.contains(c.getStudentId()) && !signedIn.contains(c.getId())) {
                    c.setStatus(Candidate.Status.WITHDRAWN);
                    c.setEligibility(Candidate.Eligibility.NOT_REGISTERED);
                    c.setSittingId(null);
                    c.setSeat(null);
                    c.setUpdatedAt(now);
                } else if (c.getStatus() == Candidate.Status.WITHDRAWN && registered.contains(c.getStudentId())) {
                    c.setStatus(Candidate.Status.BOOKED);
                    c.setEligibility(Candidate.Eligibility.NOT_PAID);
                    c.setUpdatedAt(now);
                }
            }
        }
        List<Candidate> booked = cs.stream().filter(Candidate::booked).toList();
        recheckFees(s, booked, now);
        candidates.flush();
        return booked;
    }

    /** Fee status again for every booked candidate; a student who stopped being paid loses her seat (E-22). */
    void recheckFees(ExamSlot s, List<Candidate> booked, Instant now) {
        if (booked.isEmpty()) return;
        Map<UUID, Boolean> paid;
        try {
            paid = fees.paid(s.getSemesterId(), booked.stream().map(Candidate::getStudentId).toList());
        } catch (RuntimeException e) {
            return; // payment-service down: keep what we knew
        }
        for (Candidate c : booked) {
            if (c.getEligibility() == Candidate.Eligibility.NOT_REGISTERED) continue;
            boolean p = paid.getOrDefault(c.getStudentId(), false);
            Candidate.Eligibility e = p ? Candidate.Eligibility.ELIGIBLE : Candidate.Eligibility.NOT_PAID;
            if (e != c.getEligibility()) {
                c.setEligibility(e);
                if (!p && attempts.forCandidate(c.getId()).isEmpty()) {
                    c.setSittingId(null);
                    c.setSeat(null);
                }
                c.setUpdatedAt(now);
            }
            c.setEligibilityCheckedAt(now);
        }
    }

    @Transactional
    public Map<String, Object> publish(UUID id, AuditService.Actor actor) {
        ExamSlot s = slot(id);
        if (!s.live()) throw new ApiException(HttpStatus.CONFLICT, "cancelled", "This slot was cancelled.");
        Instant now = clock.now();
        List<ExamSlot> todo = new ArrayList<>(List.of(s));
        for (ExamSlot c : slots.forExam(s.getExamId())) if (s.getId().equals(c.getParentSlotId()) && c.getStatus() == ExamSlot.Status.DRAFT) todo.add(c);
        int told = 0, notPaid = 0;
        Set<UUID> coordinatorsTold = new HashSet<>();
        for (ExamSlot x : todo) {
            List<Candidate> booked = refresh(x, now);
            boolean first = x.getStatus() == ExamSlot.Status.DRAFT;
            x.setStatus(ExamSlot.Status.PUBLISHED);
            if (first) {
                x.setPublishedAt(now);
                x.setPublishedByName(actor.name());
            }
            x.setUpdatedAt(now);
            List<Candidate> toTell = booked.stream().filter(c -> c.getToldPublishedAt() == null).toList();
            Map<String, Object> v = notifier.slotVars(x);
            v.put("kind", Views.kindLabel(x.getKind()));
            List<Candidate> ok = toTell.stream().filter(Candidate::eligible).toList();
            List<Candidate> unpaid = toTell.stream().filter(c -> !c.eligible()).toList();
            told += notifier.toCandidates(ok, "cbt.timetable_published", v, null, null);
            Map<String, Object> v2 = new LinkedHashMap<>(v);
            v2.put("semesterLabel", calendar.label(x.getSemesterId()));
            notPaid += notifier.toCandidates(unpaid, "cbt.not_eligible", v2, null, null);
            toTell.forEach(c -> c.setToldPublishedAt(now));
            // each centre's coordinator: allocate seats
            Coordinators co = null;
            try {
                co = peers.coordinators(null);
            } catch (RuntimeException ignored) { }
            if (co != null && co.items() != null) {
                Map<UUID, Long> perCentre = booked.stream().collect(Collectors.groupingBy(Candidate::getCentreId, Collectors.counting()));
                for (CentreCoordinator cc : co.items()) {
                    if (cc.userId() == null || !perCentre.containsKey(cc.centreId())) continue;
                    Map<String, Object> cv = new LinkedHashMap<>(notifier.slotVars(x));
                    cv.put("centre", cc.centreName());
                    cv.put("candidates", perCentre.get(cc.centreId()));
                    notifier.toStaff(List.of(cc.userId()), "cbt.allocate_seats", cv, "/staff/exams/centre/" + x.getId() + "/" + cc.centreId());
                    coordinatorsTold.add(cc.userId());
                }
            }
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "CBT_SLOT_PUBLISHED", "CBT", x.getId(),
                    "Published " + x.getCourseCode() + " on " + Labels.when(x.getStartsAt(), x.getEndsAt()) + " · " + booked.size() + " candidates", null, null));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("slot", view(s, true));
        out.put("published", todo.size());
        out.put("told", told);
        out.put("notEligibleTold", notPaid);
        out.put("message", "Published · " + told + (told == 1 ? " student" : " students") + " told"
                + (notPaid > 0 ? " · " + notPaid + " not eligible told to pay" : "") + (todo.size() > 1 ? " · " + (todo.size() - 1) + " special slot published too" : ""));
        return out;
    }

    // ------------------------------------------------------------------ absentees, make-ups, rebooking

    @Transactional(readOnly = true)
    public List<Map<String, Object>> absentees(UUID semesterId, UUID examId) {
        SemesterItem sem = calendar.require(semesterId);
        List<ExamSlot> all = slots.forSemester(sem.id()).stream().filter(s -> examId == null || s.getExamId().equals(examId)).toList();
        Map<UUID, ExamSlot> byId = slots.forSemester(sem.id()).stream().collect(Collectors.toMap(ExamSlot::getId, x -> x));
        List<Map<String, Object>> out = new ArrayList<>();
        if (all.isEmpty()) return out;
        List<Candidate> cs = candidates.forSlots(all.stream().map(ExamSlot::getId).toList());
        Map<UUID, Candidate> byCand = new HashMap<>();
        for (Candidate c : candidates.forSlots(byId.keySet())) byCand.put(c.getId(), c);
        Instant now = clock.now();
        for (Candidate c : cs) {
            if (c.getAttendance() != Candidate.Attendance.ABSENT) continue;
            ExamSlot s = byId.get(c.getSlotId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("candidate", Views.candidate(c, null, null, now, props.offlineSeconds()));
            m.put("slot", Map.of("id", s.getId(), "exam", Views.exam(s), "course", Views.course(s), "label", Labels.when(s.getStartsAt(), s.getEndsAt()), "kind", s.getKind().name()));
            m.put("reason", c.getAbsenceReason());
            m.put("reasonLabel", Views.absenceLabel(c.getAbsenceReason()));
            Candidate next = c.getMovedToCandidateId() == null ? null : byCand.get(c.getMovedToCandidateId());
            ExamSlot ms = next == null ? null : byId.get(next.getSlotId());
            if (ms != null && !ms.live()) ms = null; // a cancelled make-up: she is Missed again and can be booked once more
            m.put("makeup", ms == null ? null : Map.of("slotId", ms.getId(), "label", Labels.at(ms.getStartsAt()), "status", ms.getStatus().name()));
            out.add(m);
        }
        return out;
    }

    @Transactional
    public CandidateView absence(UUID candidateId, AbsenceIn in, AuditService.Actor actor) {
        Candidate c = candidates.findInTenant(candidateId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that candidate."));
        Set<String> ok = Set.of("NO_SHOW", "SICK_EVIDENCE_SEEN", "TURNED_AWAY", "OTHER");
        if (in.reason() == null || !ok.contains(in.reason())) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose a reason.",
                Map.of("reason", "Use NO_SHOW, SICK_EVIDENCE_SEEN, TURNED_AWAY or OTHER."));
        if (c.getAttendance() != Candidate.Attendance.ABSENT) throw new ApiException(HttpStatus.CONFLICT, "not_absent",
                c.getFullName() + " is not marked absent. Absence is set when the sitting ends.");
        c.setAbsenceReason(in.reason());
        c.setAbsenceNote(in.note() == null || in.note().isBlank() ? null : in.note().trim());
        c.setUpdatedAt(clock.now());
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "CBT_ABSENCE_SET", "CBT", c.getId(),
                c.getFullName() + " (" + c.getMatricNumber() + ") absent: " + Views.absenceLabel(in.reason()), null, null));
        return Views.candidate(c, null, null, clock.now(), props.offlineSeconds());
    }

    /**
     * Moves a booking to another slot of the same exam and/or another centre (E-29 "Move a candidate here", a make-up). Not after she
     * signed in. The new booking gets its seat and a new slip code from the coordinator.
     */
    @Transactional
    public CandidateView rebook(UUID candidateId, RebookIn in, AuditService.Actor actor) {
        Candidate c = candidates.lock(candidateId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that candidate."));
        if (!c.booked()) throw new ApiException(HttpStatus.CONFLICT, "not_booked", "This booking was already moved.");
        if (attempts.forCandidate(c.getId()).isPresent()) throw new ApiException(HttpStatus.CONFLICT, "signed_in", c.getFullName() + " has already signed in to this exam.");
        ExamSlot from = slot(c.getSlotId());
        ExamSlot to = in.slotId() == null ? from : slot(in.slotId());
        if (!to.getExamId().equals(from.getExamId())) throw new ApiException(HttpStatus.BAD_REQUEST, "invalid", "Pick a slot of the same exam.");
        if (!to.live()) throw new ApiException(HttpStatus.CONFLICT, "cancelled", "That slot was cancelled.");
        CbtCentre centre = rooms.centre(in.centreId() == null ? c.getCentreId() : in.centreId());
        if (to.cbt() && !centre.runsCbt()) throw new ApiException(HttpStatus.BAD_REQUEST, "invalid", centre.name() + " does not run CBT.");
        Instant now = clock.now();
        if (to.getId().equals(from.getId())) {
            if (centre.id().equals(c.getCentreId())) throw new ApiException(HttpStatus.BAD_REQUEST, "invalid", "The candidate is already booked there.");
            c.setCentreId(centre.id());
            c.setCentreCode(centre.code());
            c.setCentreName(centre.name());
            c.setSittingId(null);
            c.setSeat(null);
            c.setSlipHash(null);
            c.setSlipIssuedAt(null);
            c.setSlipSeatSent(null);
            c.setUpdatedAt(now);
            if (!to.centreIdList().contains(centre.id())) {
                List<UUID> ids = new ArrayList<>(to.centreIdList());
                ids.add(centre.id());
                to.setCentreIdList(ids);
            }
            ensureRooms(to, centre, 1, busyRooms(to), now);
            tellRebooked(c, to);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "CBT_REBOOKED", "CBT", c.getId(),
                    c.getFullName() + " moved to " + centre.name() + " for " + to.getCourseCode() + " on " + Labels.at(to.getStartsAt()), null, null));
            return Views.candidate(c, null, null, now, props.offlineSeconds());
        }
        if (candidates.forSlot(to.getId()).stream().anyMatch(x -> x.getStudentId().equals(c.getStudentId())))
            throw new ApiException(HttpStatus.CONFLICT, "already_booked", c.getFullName() + " is already booked in that slot.");
        Candidate n = candidate(to, centre, new Student(c.getStudentId(), c.getUserId(), c.getMatricNumber(), c.getFullName(), c.getFirstName(), c.getEmail(),
                centre.id(), c.getHomeCentreId(), c.getId()), c.eligible(), now);
        candidates.saveAndFlush(n);
        c.setStatus(Candidate.Status.MOVED);
        c.setMovedToCandidateId(n.getId());
        c.setSittingId(null);
        c.setSeat(null);
        c.setUpdatedAt(now);
        if (!to.centreIdList().contains(centre.id())) {
            List<UUID> ids = new ArrayList<>(to.centreIdList());
            ids.add(centre.id());
            to.setCentreIdList(ids);
        }
        ensureRooms(to, centre, 1, busyRooms(to), now);
        tellRebooked(n, to);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "CBT_REBOOKED", "CBT", n.getId(),
                c.getFullName() + " moved from " + Labels.at(from.getStartsAt()) + " to " + to.getCourseCode() + " on " + Labels.at(to.getStartsAt()) + " at " + centre.name(), null, null));
        return Views.candidate(n, null, null, now, props.offlineSeconds());
    }

    void tellRebooked(Candidate c, ExamSlot to) {
        if (to.getStatus() != ExamSlot.Status.PUBLISHED) return;
        Map<String, Object> v = notifier.slotVars(to);
        notifier.toCandidates(List.of(c), "cbt.rebooked", v, null, null);
        c.setToldPublishedAt(clock.now());
    }
}
