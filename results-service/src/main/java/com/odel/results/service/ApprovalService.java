package com.odel.results.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import com.odel.results.client.PeerClient;
import com.odel.results.dto.ApprovalDtos.*;
import com.odel.results.dto.ChangeDtos.ChangeView;
import com.odel.results.dto.PeerDtos.*;
import com.odel.results.dto.SheetDtos.*;
import com.odel.results.entity.*;
import com.odel.results.repository.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * The approval chain (RS-08 … RS-13c) and Senate (RS-17 …): each step approves or returns; an approval moves the sheet to the next step
 * and locks the one before; a return always goes to the lecturer, and a resubmitted sheet climbs from the first step again.
 */
@Service
public class ApprovalService {
    private final SheetRepository sheets;
    private final SheetRowRepository rows;
    private final SenateDecisionRepository decisions;
    private final ChangeRequestRepository changes;
    private final SheetService sheetService;
    private final ChangeService changeService;
    private final SettingsService settings;
    private final TermService termService;
    private final Directory directory;
    private final AccessService access;
    private final PeerClient peers;
    private final Notifier notifier;
    private final AuditService audit;
    private final Clock clock;

    public ApprovalService(SheetRepository sheets, SheetRowRepository rows, SenateDecisionRepository decisions, ChangeRequestRepository changes,
                           SheetService sheetService, ChangeService changeService, SettingsService settings, TermService termService, Directory directory,
                           AccessService access, PeerClient peers, Notifier notifier, AuditService audit, Clock clock) {
        this.sheets = sheets;
        this.rows = rows;
        this.decisions = decisions;
        this.changes = changes;
        this.sheetService = sheetService;
        this.changeService = changeService;
        this.settings = settings;
        this.termService = termService;
        this.directory = directory;
        this.access = access;
        this.peers = peers;
        this.notifier = notifier;
        this.audit = audit;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ inbox (RS-08, RS-12a, RS-13a, RS-17a)

    @Transactional(readOnly = true)
    public Inbox inbox(CurrentUser cu, UUID semesterId) {
        access.requireStaff(cu);
        String kind = AccessService.stepOf(cu.activeRole());
        if (kind == null) throw AccessService.readOnly();
        SemesterItem sem = directory.require(semesterId);
        List<String> steps = settings.steps();
        GradingInForce g = directory.grading(sem.sessionId());
        Map<UUID, DepartmentRef> depts = Directory.departments(g);
        Map<UUID, FacultyRef> facs = Directory.faculties(g);
        List<Sheet> all = sheets.forSemester(sem.id());
        int myIndex = steps.indexOf(kind);
        List<Sheet> mine = myIndex < 0 ? List.of() : all.stream()
                .filter(s -> s.getStatus() == Sheet.Status.SUBMITTED && s.getStep() == myIndex && access.actsAt(cu, kind, s)).toList();
        Map<UUID, List<SheetRow>> rowsBySheet = rows.forSheets(mine.stream().map(Sheet::getId).toList()).stream().collect(Collectors.groupingBy(SheetRow::getSheetId));
        Map<String, List<Sheet>> grouped = new LinkedHashMap<>();
        for (Sheet s : mine) grouped.computeIfAbsent(groupKey(kind, s), k -> new ArrayList<>()).add(s);
        Instant now = clock.instant();
        List<Group> groups = new ArrayList<>();
        for (Map.Entry<String, List<Sheet>> e : grouped.entrySet()) {
            Sheet first = e.getValue().get(0);
            List<Sheet> scope = all.stream().filter(s -> groupKey(kind, s).equals(e.getKey())).toList();
            int in = (int) scope.stream().filter(s -> reached(s, myIndex)).count();
            DepartmentRef d = first.getDepartmentId() == null ? null : depts.get(first.getDepartmentId());
            FacultyRef f = first.getFacultyId() == null ? null : facs.get(first.getFacultyId());
            List<InboxSheet> list = e.getValue().stream().map(s -> {
                Stats st = SheetService.stats(rowsBySheet.getOrDefault(s.getId(), List.of()));
                List<String> flags = new ArrayList<>();
                if (st.passRate() != null && st.passRate() < 50) flags.add("Pass rate " + st.passRate() + "%");
                long inc = rowsBySheet.getOrDefault(s.getId(), List.of()).stream().filter(r -> ResultMath.INCOMPLETE_GRADE.equals(r.getGrade())).count();
                if (inc > 0) flags.add(Labels.plural(inc, "incomplete", "incomplete"));
                long fixed = rowsBySheet.getOrDefault(s.getId(), List.of()).stream().filter(SheetService::changedSinceReturn).count();
                if (fixed > 0) flags.add("Changed since the return: " + Labels.plural(fixed, "student", "students"));
                Instant since = s.getUpdatedAt();
                return new InboxSheet(s.getId(), SheetService.course(s), peers.name(s.getLecturerId()), st.students(), st.passRate(), since,
                        Labels.waiting(since, now), flags);
            }).toList();
            String label = switch (kind) {
                case "HOD", "FACULTY_BOARD" -> d == null ? "Courses with no department" : d.name();
                case "DIRECTOR" -> f == null ? "Courses with no faculty" : f.name();
                default -> Directory.label(sem);
            };
            int students = (int) rowsBySheet.entrySet().stream().filter(x -> e.getValue().stream().anyMatch(s -> s.getId().equals(x.getKey())))
                    .flatMap(x -> x.getValue().stream()).map(SheetRow::getStudentId).distinct().count();
            int waiting = scope.size() - in;
            groups.add(new Group(e.getKey(), label, d == null ? null : new Named(d.id(), d.name()), f == null ? null : new Named(f.id(), f.name()),
                    sem.id(), Directory.label(sem), list, in, scope.size(), students, in + " of " + scope.size() + " courses in" + (waiting > 0 ? " · " + waiting + " waiting" : "")));
        }
        List<ChangeView> waitingChanges = changeService.waitingFor(cu);
        return new Inbox(new SemesterRef(sem.id(), Directory.label(sem)), kind, Chain.label(kind), groups, waitingChanges, new Counts(mine.size(), waitingChanges.size()));
    }

    static String groupKey(String kind, Sheet s) {
        return switch (kind) {
            case "HOD", "FACULTY_BOARD" -> "DEPARTMENT:" + s.getDepartmentId();
            case "DIRECTOR" -> "FACULTY:" + s.getFacultyId();
            default -> "SEMESTER:" + s.getSemesterId();
        };
    }

    /** Has the sheet reached (or passed) the step with this index? */
    static boolean reached(Sheet s, int index) {
        return switch (s.getStatus()) {
            case SUBMITTED -> s.getStep() >= index;
            case APPROVED, PUBLISHED -> true;
            default -> false;
        };
    }

    // ------------------------------------------------------------------ approve and return

    @Transactional
    public SheetView approve(CurrentUser cu, UUID sheetId, CommentIn in) {
        Sheet s = sheetService.sheet(sheetId);
        access.requireSees(cu, s);
        String kind = currentStep(s);
        requireActs(cu, s, kind);
        advance(s, kind, in == null ? null : trimTo(in.comment(), 1000), access.actor(cu));
        return sheetService.view(cu, s);
    }

    @Transactional
    public BulkApproved approveAll(CurrentUser cu, BulkApproveIn in) {
        access.requireStaff(cu);
        String kind = AccessService.stepOf(cu.activeRole());
        if (kind == null) throw AccessService.readOnly();
        if ("SENATE".equals(kind)) throw useSenate();
        if (in == null || !Boolean.TRUE.equals(in.confirm())) {
            throw ApiException.badRequest("confirm_needed", "Confirm the approval: the course sheets lock and go to the next step.");
        }
        SemesterItem sem = directory.require(in.semesterId());
        List<String> steps = settings.steps();
        int index = steps.indexOf(kind);
        if (index < 0) throw new ApiException(HttpStatus.CONFLICT, "not_in_chain", Chain.label(kind) + " is not a step of this university's approval order.");
        List<Sheet> scope = sheets.forSemester(sem.id()).stream()
                .filter(s -> in.departmentId() == null || in.departmentId().equals(s.getDepartmentId()))
                .filter(s -> in.facultyId() == null || in.facultyId().equals(s.getFacultyId()))
                .filter(s -> inScope(cu, kind, s)).toList();
        List<Sheet> here = scope.stream().filter(s -> s.getStatus() == Sheet.Status.SUBMITTED && s.getStep() == index).toList();
        int notYet = (int) scope.stream().filter(s -> !reached(s, index)).count();
        if (here.isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "nothing_to_approve", "No course sheets are waiting for " + Chain.who(kind) + " here"
                    + (notYet > 0 ? " (" + Labels.plural(notYet, "sheet is", "sheets are") + " still at an earlier step)." : "."));
        }
        AuditService.Actor actor = access.actor(cu);
        for (Sheet s : here) advance(s, kind, null, actor);
        String next = index + 1 < steps.size() ? steps.get(index + 1) : null;
        return new BulkApproved(here.size(), notYet, next, Labels.plural(here.size(), "course sheet", "course sheets") + " approved · "
                + (next == null ? "ready to publish" : Labels.lowerFirst(Chain.with(next))));
    }

    /** Within the caller's departments (HOD) or faculties (dean); the director sees everything. */
    private boolean inScope(CurrentUser cu, String kind, Sheet s) {
        return access.actsAt(cu, kind, s);
    }

    void advance(Sheet s, String kind, String comment, AuditService.Actor actor) {
        List<String> steps = settings.steps();
        sheetService.event(s, "APPROVED", kind, comment, null, actor);
        int next = s.getStep() + 1;
        Instant now = clock.instant();
        if (next >= steps.size()) {
            s.setStatus(Sheet.Status.APPROVED);
            s.setApprovedAt(now);
        }
        s.setStep(Math.min(next, steps.size() - 1));
        s.setUpdatedAt(now);
        sheets.save(s);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "RESULTS_APPROVED", "result_sheet", s.getId(),
                actor.name() + " approved " + s.getCourseCode() + " (" + Chain.label(kind) + ")", Map.of("step", kind),
                SheetService.withRefs(s, Map.of("step", s.getStatus() == Sheet.Status.APPROVED ? "APPROVED" : steps.get(s.getStep())))));
        if (s.getStatus() == Sheet.Status.SUBMITTED) sheetService.tellStep(s, steps.get(s.getStep()));
    }

    @Transactional
    public SheetView returnOne(CurrentUser cu, UUID sheetId, CommentIn in) {
        Sheet s = sheetService.sheet(sheetId);
        access.requireSees(cu, s);
        String kind = currentStep(s);
        requireActs(cu, s, kind);
        String comment = comment(in == null ? null : in.comment());
        sendBack(s, kind, comment, access.actor(cu), "RETURNED");
        return sheetService.view(cu, s);
    }

    @Transactional
    public BulkReturned returnMany(CurrentUser cu, BulkReturnIn in) {
        access.requireStaff(cu);
        if (in == null || in.sheetIds() == null || in.sheetIds().isEmpty()) throw ApiException.badRequest("invalid", "Choose the course sheets to return.");
        String comment = comment(in.comment());
        AuditService.Actor actor = access.actor(cu);
        int n = 0;
        for (UUID id : in.sheetIds()) {
            Sheet s = sheetService.sheet(id);
            access.requireSees(cu, s);
            String kind = currentStep(s);
            requireActs(cu, s, kind);
            sendBack(s, kind, comment, actor, "RETURNED");
            n++;
        }
        return new BulkReturned(n, "Returned to " + Labels.plural(n, "lecturer", "lecturers"));
    }

    /** Back to the lecturer: editable again with the rules in force; when resubmitted it starts from the first step. */
    void sendBack(Sheet s, String kind, String comment, AuditService.Actor actor, String action) {
        sheetService.markReturned(s); // the rows as they are now: what she changes since shows old → new (RS-06b)
        s.setStatus(Sheet.Status.RETURNED);
        s.setStep(0);
        s.setRules(null);
        s.setApprovedAt(null);
        s.setUpdatedAt(clock.instant());
        sheets.save(s);
        sheetService.event(s, action, kind, comment, null, actor);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "SENATE_NOT_APPROVED".equals(action) ? "RESULTS_SENATE_NOT_APPROVED" : "RESULTS_RETURNED",
                "result_sheet", s.getId(), actor.name() + " returned " + s.getCourseCode() + " to the lecturer (" + Chain.label(kind) + "): " + comment,
                Map.of("step", kind), SheetService.withRefs(s, Map.of("comment", comment))));
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("courseCode", s.getCourseCode());
        v.put("courseTitle", s.getCourseTitle());
        v.put("by", actor.name());
        v.put("step", Chain.label(kind));
        v.put("comment", comment);
        notifier.toStaff(s.getLecturerId() == null ? List.of() : List.of(s.getLecturerId()), "results.returned", v, Notifier.sheetLink(s.getId()));
    }

    private String currentStep(Sheet s) {
        if (s.getStatus() != Sheet.Status.SUBMITTED) {
            throw new ApiException(HttpStatus.CONFLICT, "not_waiting", s.getCourseCode() + " is not waiting for an approval (" + Labels.lowerFirst(sheetService.statusLabel(s, settings.steps())) + ").");
        }
        List<String> steps = settings.steps();
        return steps.get(Math.min(s.getStep(), steps.size() - 1));
    }

    private void requireActs(CurrentUser cu, Sheet s, String kind) {
        if ("SENATE".equals(kind) && (cu.activeRole() == Role.REGISTRY || cu.activeRole() == Role.ODEL_ADMIN)) throw useSenate();
        if (!access.actsAt(cu, kind, s)) {
            String mine = AccessService.stepOf(cu.activeRole());
            throw new ApiException(HttpStatus.FORBIDDEN, "not_your_step", s.getCourseCode() + " is " + Labels.lowerFirst(Chain.with(kind)) + "."
                    + (mine == null ? " You can view it but not approve it." : " You can act on it when it reaches " + Chain.who(mine) + "."));
        }
    }

    static ApiException useSenate() {
        return new ApiException(HttpStatus.CONFLICT, "use_senate_decision", "Record Senate's decision with the minute reference (Senate approvals).");
    }

    static String comment(String c) {
        String t = c == null ? "" : c.trim();
        if (t.length() < 5 || t.length() > 1000) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Say what needs fixing (at least 5 characters).", Map.of("comment", "Say what needs fixing (at least 5 characters)."));
        }
        return t;
    }

    static String trimTo(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    // ------------------------------------------------------------------ Senate (RS-17, RS-17b, RS-17c)

    @Transactional(readOnly = true)
    public SenateView senate(CurrentUser cu, UUID semesterId) {
        access.requireStaff(cu);
        SemesterItem sem = directory.require(semesterId);
        List<Sheet> waiting = waitingForSenate(sem.id());
        GradingInForce g = directory.grading(sem.sessionId());
        Map<UUID, FacultyRef> facs = Directory.faculties(g);
        Map<UUID, Long> byFaculty = waiting.stream().filter(s -> s.getFacultyId() != null).collect(Collectors.groupingBy(Sheet::getFacultyId, Collectors.counting()));
        List<FacultyCount> fc = byFaculty.entrySet().stream().map(e -> new FacultyCount(e.getKey(), Optional.ofNullable(facs.get(e.getKey())).map(FacultyRef::name).orElse(""),
                e.getValue().intValue())).sorted(Comparator.comparing(FacultyCount::name)).toList();
        int students = (int) rows.forSheets(waiting.stream().map(Sheet::getId).toList()).stream().map(SheetRow::getStudentId).distinct().count();
        List<SenateDecisionView> ds = decisions.forSemester(sem.id()).stream().map(d -> new SenateDecisionView(d.getId(), d.getDecision(), d.getMinuteRef(),
                d.getMeetingOn(), d.getComment(), d.getRecordedByName(), d.getAt(), d.getSheets())).toList();
        return new SenateView(new Waiting(waiting.size(), students, fc), ds, changeService.toNote(sem.id()));
    }

    /**
     * RS-17a: the sheets waiting for Senate, by faculty and department, with counts (what the Registry takes to the meeting and records
     * the decision on). Registry, ODeL admin, director, management.
     */
    @Transactional(readOnly = true)
    public SenateWaiting senateWaiting(CurrentUser cu, UUID semesterId) {
        access.requireStaff(cu);
        if (!AccessService.SEE_ALL.contains(cu.activeRole())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "forbidden", "Senate's list is for the Registry, the ODeL office and management. Your sheets are in your approvals inbox.");
        }
        SemesterItem sem = directory.require(semesterId);
        List<Sheet> waiting = waitingForSenate(sem.id());
        GradingInForce g = directory.grading(sem.sessionId());
        Map<UUID, List<SheetRow>> rowsBySheet = rows.forSheets(waiting.stream().map(Sheet::getId).toList()).stream().collect(Collectors.groupingBy(SheetRow::getSheetId));
        return senateWaiting(new SemesterRef(sem.id(), Directory.label(sem)), waiting, rowsBySheet, Directory.departments(g), Directory.faculties(g),
                id -> peers.name(id), clock.instant());
    }

    /** Groups the waiting sheets: faculties by name, departments by name, courses by code; a sheet with no faculty or department is grouped as such. */
    static SenateWaiting senateWaiting(SemesterRef semester, List<Sheet> waiting, Map<UUID, List<SheetRow>> rowsBySheet, Map<UUID, DepartmentRef> depts,
                                       Map<UUID, FacultyRef> facs, java.util.function.Function<UUID, String> names, Instant now) {
        Map<Optional<UUID>, Map<Optional<UUID>, List<Sheet>>> tree = waiting.stream().collect(Collectors.groupingBy(s -> Optional.ofNullable(s.getFacultyId()),
                Collectors.groupingBy(s -> Optional.ofNullable(s.getDepartmentId()))));
        List<WaitingFaculty> out = new ArrayList<>();
        for (Map.Entry<Optional<UUID>, Map<Optional<UUID>, List<Sheet>>> fe : tree.entrySet()) {
            List<WaitingDepartment> ds = new ArrayList<>();
            for (Map.Entry<Optional<UUID>, List<Sheet>> de : fe.getValue().entrySet()) {
                List<Sheet> list = de.getValue().stream().sorted(Comparator.comparing(Sheet::getCourseCode)).toList();
                List<InboxSheet> items = list.stream().map(s -> {
                    Stats st = SheetService.stats(rowsBySheet.getOrDefault(s.getId(), List.of()));
                    List<String> flags = new ArrayList<>();
                    if (st.passRate() != null && st.passRate() < 50) flags.add("Pass rate " + st.passRate() + "%");
                    return new InboxSheet(s.getId(), SheetService.course(s), names.apply(s.getLecturerId()), st.students(), st.passRate(), s.getUpdatedAt(),
                            s.getUpdatedAt() == null ? null : Labels.waiting(s.getUpdatedAt(), now), flags);
                }).toList();
                String name = de.getKey().map(depts::get).map(DepartmentRef::name).orElse("Courses with no department");
                ds.add(new WaitingDepartment(de.getKey().orElse(null), name, list.size(), students(list, rowsBySheet), items));
            }
            ds.sort(Comparator.comparing(WaitingDepartment::name));
            List<Sheet> all = fe.getValue().values().stream().flatMap(List::stream).toList();
            String name = fe.getKey().map(facs::get).map(FacultyRef::name).orElse("Courses with no faculty");
            out.add(new WaitingFaculty(fe.getKey().orElse(null), name, all.size(), students(all, rowsBySheet), ds));
        }
        out.sort(Comparator.comparing(WaitingFaculty::name));
        int students = students(waiting, rowsBySheet);
        String summary = waiting.isEmpty() ? "Nothing waiting for Senate"
                : Labels.plural(waiting.size(), "course sheet", "course sheets") + " · " + Labels.plural(students, "student", "students") + " · "
                + Labels.plural(out.size(), "faculty", "faculties");
        return new SenateWaiting(semester, waiting.size(), students, summary, out);
    }

    private static int students(List<Sheet> list, Map<UUID, List<SheetRow>> rowsBySheet) {
        return (int) list.stream().flatMap(s -> rowsBySheet.getOrDefault(s.getId(), List.of()).stream()).map(SheetRow::getStudentId).distinct().count();
    }

    private List<Sheet> waitingForSenate(UUID semesterId) {
        List<String> steps = settings.steps();
        int idx = steps.indexOf("SENATE");
        if (idx < 0) return List.of();
        return sheets.forSemester(semesterId).stream().filter(s -> s.getStatus() == Sheet.Status.SUBMITTED && s.getStep() == idx).toList();
    }

    @Transactional
    public SenateDecisionView decide(CurrentUser cu, SenateIn in) {
        AccessService.requireAny(cu, Role.REGISTRY, Role.ODEL_ADMIN);
        SemesterItem sem = directory.require(in.semesterId());
        String decision = in.decision() == null ? "" : in.decision().trim().toUpperCase(Locale.ROOT);
        Map<String, String> f = new LinkedHashMap<>();
        if (!decision.equals("APPROVED") && !decision.equals("NOT_APPROVED")) f.put("decision", "Choose Approved or Not approved.");
        String minute = in.minuteRef() == null ? "" : in.minuteRef().trim();
        if (minute.length() < 3 || minute.length() > 60) f.put("minuteRef", "Enter Senate's minute reference (for example SEN/2027/04/12).");
        LocalDate today = LocalDate.now(clock.withZone(Labels.LAGOS));
        if (in.meetingOn() == null) f.put("meetingOn", "Enter the date of the Senate meeting.");
        else if (in.meetingOn().isAfter(today)) f.put("meetingOn", "The meeting date cannot be in the future.");
        String comment = in.comment() == null ? null : in.comment().trim();
        if (decision.equals("NOT_APPROVED") && (comment == null || comment.length() < 5)) f.put("comment", "Say what Senate asked for (at least 5 characters).");
        if (comment != null && comment.length() > 1000) f.put("comment", "Keep it under 1,000 characters.");
        if (!f.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", f.values().iterator().next(), f);
        List<Sheet> waiting = waitingForSenate(sem.id());
        if (in.sheetIds() != null && !in.sheetIds().isEmpty()) {
            Set<UUID> ids = new HashSet<>(in.sheetIds());
            waiting = waiting.stream().filter(s -> ids.contains(s.getId())).toList();
        }
        if (waiting.isEmpty()) throw new ApiException(HttpStatus.CONFLICT, "nothing_waiting", "No course sheets are waiting for Senate in " + Directory.label(sem) + ".");
        AuditService.Actor actor = access.actor(cu);
        Instant now = clock.instant();
        for (Sheet s : waiting) {
            if (decision.equals("APPROVED")) {
                s.setStatus(Sheet.Status.APPROVED);
                s.setApprovedAt(now);
                s.setUpdatedAt(now);
                sheets.save(s);
                sheetService.event(s, "SENATE_APPROVED", "SENATE", "Minute " + minute, null, actor);
            } else {
                sendBack(s, "SENATE", "Senate: " + comment, actor, "SENATE_NOT_APPROVED");
            }
        }
        SenateDecision d = new SenateDecision();
        d.setId(UUID.randomUUID());
        d.setSemesterId(sem.id());
        d.setDecision(decision);
        d.setMinuteRef(minute);
        d.setMeetingOn(in.meetingOn());
        d.setComment(comment);
        d.setSheets(waiting.size());
        d.setRecordedBy(cu.userId());
        d.setRecordedByName(actor.name());
        d.setAt(now);
        decisions.save(d);
        if (decision.equals("APPROVED")) {
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "RESULTS_SENATE_APPROVED", "senate_decision", d.getId(),
                    actor.name() + " recorded Senate's approval of " + Labels.plural(waiting.size(), "course sheet", "course sheets") + " (minute " + minute + ")", null,
                    Map.of("semesterId", sem.id().toString(), "minuteRef", minute, "sheets", waiting.size())));
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("courseCode", Labels.plural(waiting.size(), "course", "courses"));
            v.put("courseTitle", "");
            v.put("semesterLabel", Directory.label(sem));
            v.put("step", "Publishing");
            v.put("lecturer", "Senate");
            notifier.toStaff(access.approvers("DIRECTOR", null, null), "results.step_waiting", v, "/staff/results/publish");
        }
        return new SenateDecisionView(d.getId(), d.getDecision(), d.getMinuteRef(), d.getMeetingOn(), d.getComment(), d.getRecordedByName(), d.getAt(), d.getSheets());
    }

    // ------------------------------------------------------------------ broadsheets and summaries (RS-09, RS-09c, RS-12, RS-13)

    @Transactional(readOnly = true)
    public Broadsheet broadsheet(CurrentUser cu, UUID semesterId, UUID departmentId, Integer level) {
        return broadsheet(cu, semesterId, departmentId, null, level);
    }

    /** RS-09 the broadsheet of a department at a level, or (B10) of one programme: its department comes from the programme. */
    @Transactional(readOnly = true)
    public Broadsheet broadsheet(CurrentUser cu, UUID semesterId, UUID askedDepartmentId, UUID programmeId, Integer level) {
        access.requireStaff(cu);
        SemesterItem sem = directory.require(semesterId);
        GradingInForce g = directory.grading(sem.sessionId());
        Map<UUID, ProgrammeRules> progs = programmesById(g);
        UUID departmentId = departmentOf(askedDepartmentId, programmeId, progs);
        DepartmentRef dept = Directory.departments(g).get(departmentId);
        if (dept == null) {
            throw ApiException.notFound();
        }
        requireDepartmentView(cu, dept);
        List<StudentRef> students = broadsheetStudents(progs, departmentId, programmeId, level);
        Map<UUID, Sheet> semSheets = sheets.forSemester(sem.id()).stream().collect(Collectors.toMap(Sheet::getId, s -> s));
        Map<UUID, List<SheetRow>> rowsByStudent = rows.forStudents(students.stream().map(StudentRef::id).toList()).stream()
                .filter(r -> semSheets.containsKey(r.getSheetId())).collect(Collectors.groupingBy(SheetRow::getStudentId));
        List<StudentRef> withRows = students.stream().filter(s -> rowsByStudent.containsKey(s.id())).toList();
        Map<UUID, List<StudentRef>> byProgramme = withRows.stream().collect(Collectors.groupingBy(StudentRef::programmeId));
        Map<UUID, TermService.Worked> worked = new HashMap<>();
        for (Map.Entry<UUID, List<StudentRef>> e : byProgramme.entrySet()) {
            Standing st = Directory.rulesFor(g, e.getKey()).standing();
            worked.putAll(termService.work(e.getValue().stream().map(StudentRef::id).toList(), sem.id(), st));
        }
        LinkedHashMap<UUID, Sheet> courseCols = new LinkedHashMap<>();
        rowsByStudent.values().stream().flatMap(List::stream).map(r -> semSheets.get(r.getSheetId())).distinct()
                .sorted(Comparator.comparing(Sheet::getCourseCode)).forEach(s -> courseCols.put(s.getId(), s));
        List<String> steps = settings.steps();
        boolean finalLevel = false;
        int eligible = 0, finalists = 0, probation = 0, carry = 0, counted = 0, passed = 0;
        List<BroadStudent> out = new ArrayList<>();
        for (StudentRef s : withRows) {
            ProgrammeRules p = progs.get(s.programmeId());
            Rules rules = Directory.rulesFor(g, s.programmeId());
            List<SheetRow> rs = rowsByStudent.get(s.id());
            Map<UUID, SheetRow> bySheet = rs.stream().collect(Collectors.toMap(SheetRow::getSheetId, r -> r, (a, b) -> a));
            List<Cell> cells = courseCols.values().stream().map(c -> {
                SheetRow r = bySheet.get(c.getId());
                return r == null ? null : new Cell(c.getCourseId(), c.getCourseCode(), r.getTotal(), r.getGrade(), r.getGrade() == null);
            }).filter(Objects::nonNull).toList();
            for (SheetRow r : rs) if (r.getPoint() != null) { counted++; if (r.getPoint() > 0) passed++; }
            TermService.Worked w = worked.get(s.id());
            ResultMath.TermOut t = w == null ? null : w.term(sem.id()).orElse(null);
            List<String> flags = new ArrayList<>();
            List<String> failed = t == null ? List.of() : t.failedHere();
            if (!failed.isEmpty()) flags.add("Carry-over: " + String.join(", ", failed));
            carry += failed.size();
            if (t != null && !t.standing().equals("GOOD")) {
                probation++;
                flags.add(t.standing().equals("WITHDRAW") ? "Advised to withdraw" : "Probation");
            }
            if (t != null && t.pending() > 0) flags.add(Labels.plural(t.pending(), "course incomplete", "courses incomplete"));
            GraduationView gv = null;
            if (p != null && t != null) {
                ResultMath.Graduation gr = ResultMath.graduation(s.level(), p.finalLevel(), p.minUnitsToGraduate(), sem.number(), t.cumUnitsPassed(), t.cgpa(),
                        t.carryOversOutstanding(), t.pending(), rules.standing() != null && Boolean.TRUE.equals(rules.standing().carryOverBeforeGraduating()),
                        rules.standing() == null ? List.of() : rules.standing().classes());
                if (gr != null) {
                    finalLevel = true;
                    finalists++;
                    if (gr.status().equals("ELIGIBLE")) eligible++;
                    gv = new GraduationView(gr.status(), gr.degreeClass(), gr.reasons());
                    flags.add(gr.status().equals("ELIGIBLE") ? "Eligible · " + gr.degreeClass() : "Not eligible · " + String.join("; ", gr.reasons()));
                }
            }
            out.add(new BroadStudent(s.id(), s.matricNumber(), s.fullName(), s.centreName(), s.programmeCode(), cells, t == null ? 0 : t.units(),
                    t == null ? null : t.gpa(), t == null ? null : t.cgpa(), !courseCols.values().stream().allMatch(c -> c.getStatus() == Sheet.Status.PUBLISHED),
                    t == null ? "GOOD" : t.standing(), flags, gv));
        }
        List<Sheet> deptSheets = semSheets.values().stream().filter(x -> departmentId.equals(x.getDepartmentId()) && (level == null || x.getLevel() == level)).toList();
        int in = (int) deptSheets.stream().filter(x -> x.getStatus() != Sheet.Status.DRAFT && x.getStatus() != Sheet.Status.RETURNED).count();
        List<BroadCourse> courses = courseCols.values().stream().map(c -> new BroadCourse(c.getCourseId(), c.getCourseCode(), c.getUnits(), c.getStatus().name(),
                sheetService.statusLabel(c, steps))).toList();
        Cards cards = new Cards(out.size(), in, deptSheets.size(), counted == 0 ? null : (int) Math.round(passed * 100.0 / counted), probation, carry,
                finalLevel ? new Eligible(eligible, finalists) : null);
        return new Broadsheet(new Named(dept.id(), dept.name()), level, new SemesterRef(sem.id(), Directory.label(sem)), finalLevel, courses, out, cards);
    }

    /** The programme's name for a broadsheet title (null when none was asked for). */
    public String programmeName(UUID semesterId, UUID programmeId) {
        if (programmeId == null) {
            return null;
        }
        SemesterItem semester = directory.require(semesterId);
        ProgrammeRules programme = programmesById(directory.grading(semester.sessionId())).get(programmeId);
        return programme == null ? null : programme.name();
    }

    public String universityName() {
        try {
            return peers.tenant().name();
        } catch (RuntimeException e) {
            return "";
        }
    }

    static Map<UUID, ProgrammeRules> programmesById(GradingInForce grading) {
        Map<UUID, ProgrammeRules> out = new HashMap<>();
        if (grading.programmes() == null) {
            return out;
        }
        for (ProgrammeRules programme : grading.programmes()) {
            out.put(programme.id(), programme);
        }
        return out;
    }

    /** The department asked for, or the programme's own department. */
    static UUID departmentOf(UUID departmentId, UUID programmeId, Map<UUID, ProgrammeRules> programmes) {
        if (programmeId != null) {
            ProgrammeRules programme = programmes.get(programmeId);
            if (programme == null) {
                throw ApiException.notFound();
            }
            return programme.departmentId();
        }
        if (departmentId == null) {
            throw ApiException.badRequest("invalid", "Choose a department or a programme.");
        }
        return departmentId;
    }

    /** The students of the department (or only of the programme) at the level, by matric number. */
    private List<StudentRef> broadsheetStudents(Map<UUID, ProgrammeRules> programmes, UUID departmentId, UUID programmeId, Integer level) {
        List<StudentRef> out = new ArrayList<>();
        for (StudentRef student : directory.roster().values()) {
            ProgrammeRules programme = student.programmeId() == null ? null : programmes.get(student.programmeId());
            if (programme == null || !departmentId.equals(programme.departmentId())) {
                continue;
            }
            if (programmeId != null && !programmeId.equals(student.programmeId())) {
                continue;
            }
            if (level != null && student.level() != level) {
                continue;
            }
            out.add(student);
        }
        out.sort(Comparator.comparing(StudentRef::matricNumber));
        return out;
    }

    private void requireDepartmentView(CurrentUser cu, DepartmentRef dept) {
        Role r = cu.activeRole();
        if (AccessService.SEE_ALL.contains(r)) return;
        if (r == Role.HOD && access.scopes(cu.userId(), Role.HOD).contains(dept.id())) return;
        if (r == Role.DEAN && dept.facultyId() != null && access.scopes(cu.userId(), Role.DEAN).contains(dept.facultyId())) return;
        throw new ApiException(HttpStatus.FORBIDDEN, "not_your_department", dept.name() + " is not in your scope.");
    }

    @Transactional(readOnly = true)
    public Summary summary(CurrentUser cu, UUID semesterId, UUID askedFaculty) {
        access.requireStaff(cu);
        Role role = cu.activeRole();
        // A dean without a faculty asked for gets her own faculty's departments (RS-12), also when nothing waits at her step.
        UUID facultyId = askedFaculty == null && role == Role.DEAN ? access.scopes(cu.userId(), Role.DEAN).stream().findFirst().orElse(null) : askedFaculty;
        SemesterItem sem = directory.require(semesterId);
        GradingInForce g = directory.grading(sem.sessionId());
        if (facultyId != null && !AccessService.SEE_ALL.contains(role) && !(role == Role.DEAN && access.scopes(cu.userId(), Role.DEAN).contains(facultyId))) {
            throw new ApiException(HttpStatus.FORBIDDEN, "not_your_faculty", "This faculty is not in your scope.");
        }
        if (facultyId == null && !AccessService.SEE_ALL.contains(role)) throw ApiException.forbidden();
        List<Sheet> all = sheets.forSemester(sem.id()).stream().filter(s -> facultyId == null || facultyId.equals(s.getFacultyId())).toList();
        List<String> steps = settings.steps();
        String myKind = AccessService.stepOf(role);
        int myIndex = myKind == null ? steps.size() : Math.max(0, steps.indexOf(myKind));
        Map<UUID, List<Sheet>> grouped = all.stream().filter(s -> (facultyId == null ? s.getFacultyId() : s.getDepartmentId()) != null)
                .collect(Collectors.groupingBy(s -> facultyId == null ? s.getFacultyId() : s.getDepartmentId()));
        Map<UUID, DepartmentRef> depts = Directory.departments(g);
        Map<UUID, FacultyRef> facs = Directory.faculties(g);
        List<SummaryRow> out = new ArrayList<>();
        int ts = 0, ta = 0, tStud = 0, tProb = 0, tc = 0, tp = 0;
        for (Map.Entry<UUID, List<Sheet>> e : grouped.entrySet()) {
            List<Sheet> list = e.getValue();
            List<SheetRow> rs = rows.forSheets(list.stream().map(Sheet::getId).toList());
            Set<UUID> students = rs.stream().map(SheetRow::getStudentId).collect(Collectors.toSet());
            int c = 0, p = 0;
            for (SheetRow r : rs) if (r.getPoint() != null) { c++; if (r.getPoint() > 0) p++; }
            int prob = 0;
            Map<UUID, TermService.Worked> w = termService.work(students, sem.id(), g.defaultRules().standing());
            for (TermService.Worked x : w.values()) if (x.term(sem.id()).map(t -> !t.standing().equals("GOOD")).orElse(false)) prob++;
            int approvedHere = (int) list.stream().filter(s -> reached(s, myIndex + 1) || (s.getStatus() == Sheet.Status.SUBMITTED && s.getStep() > myIndex)).count();
            Sheet lowest = list.stream().min(Comparator.comparing(ApprovalService::rank)).orElse(list.get(0));
            String name = facultyId == null ? Optional.ofNullable(facs.get(e.getKey())).map(FacultyRef::name).orElse("") : Optional.ofNullable(depts.get(e.getKey())).map(DepartmentRef::name).orElse("");
            out.add(new SummaryRow(e.getKey(), name, list.size(), approvedHere, students.size(), c == 0 ? null : (int) Math.round(p * 100.0 / c), prob,
                    lowest.getStatus().name() + (lowest.getStatus() == Sheet.Status.SUBMITTED ? ":" + steps.get(lowest.getStep()) : ""),
                    sheetService.statusLabel(lowest, steps)));
            ts += list.size();
            ta += approvedHere;
            tStud += students.size();
            tProb += prob;
            tc += c;
            tp += p;
        }
        out.sort(Comparator.comparing(SummaryRow::name));
        SummaryRow totals = new SummaryRow(null, "Total", ts, ta, tStud, tc == 0 ? null : (int) Math.round(tp * 100.0 / tc), tProb, null, null);
        return new Summary(new SemesterRef(sem.id(), Directory.label(sem)), facultyId == null ? "FACULTY" : "DEPARTMENT", out, totals);
    }

    static int rank(Sheet s) {
        return switch (s.getStatus()) {
            case DRAFT, RETURNED -> 0;
            case SUBMITTED -> 1 + s.getStep();
            case APPROVED -> 100;
            case PUBLISHED -> 101;
        };
    }

    /** Senate notes changes applied after approval (RS-17c). */
    @Transactional
    public Noted note(CurrentUser cu, NoteIn in) {
        return changeService.note(cu, in);
    }

    public static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
