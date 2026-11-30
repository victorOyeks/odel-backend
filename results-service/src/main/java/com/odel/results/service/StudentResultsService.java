package com.odel.results.service;

import com.odel.common.ApiException;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.results.client.PeerClient;
import com.odel.results.dto.PeerDtos.*;
import com.odel.results.dto.SheetDtos.SemesterRef;
import com.odel.results.dto.StudentDtos.*;
import com.odel.results.entity.*;
import com.odel.results.repository.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

/** The student's own results (G-01 … G-04b, E-32 … E-34b): only published, released semesters; plus the public statement check. */
@Service
public class StudentResultsService {
    private final TermRepository terms;
    private final SheetRepository sheets;
    private final SheetRowRepository rows;
    private final StatementRepository statements;
    private final HoldRepository holds;
    private final ChangeRequestRepository changes;
    private final HistoryResultRepository history;
    private final TermService termService;
    private final Directory directory;
    private final PeerClient peers;

    public StudentResultsService(TermRepository terms, SheetRepository sheets, SheetRowRepository rows, StatementRepository statements, HoldRepository holds,
                                 ChangeRequestRepository changes, HistoryResultRepository history, TermService termService, Directory directory, PeerClient peers) {
        this.terms = terms;
        this.sheets = sheets;
        this.rows = rows;
        this.statements = statements;
        this.holds = holds;
        this.changes = changes;
        this.history = history;
        this.termService = termService;
        this.directory = directory;
        this.peers = peers;
    }

    StudentRef student(CurrentUser cu) {
        if (cu.activeRole() != Role.STUDENT) throw new ApiException(HttpStatus.FORBIDDEN, "forbidden", "Results here are for students. Staff use Results in the staff menu.");
        return directory.me(cu.userId());
    }

    static String standingLabel(String s) {
        return switch (s == null ? "GOOD" : s) {
            case "PROBATION" -> "On probation";
            case "WITHDRAW" -> "Advised to withdraw";
            default -> "Good standing";
        };
    }

    // ------------------------------------------------------------------ G-01 hub

    @Transactional(readOnly = true)
    public Me me(CurrentUser cu) {
        StudentRef st = student(cu);
        SemesterItem cur = directory.pick(null);
        List<Term> mine = terms.forStudent(st.id());
        List<Term> released = mine.stream().filter(t -> "RELEASED".equals(t.getStatus())).toList();
        Term latestT = released.isEmpty() ? null : released.get(released.size() - 1);
        Current current = null;
        if (cur != null) {
            Optional<Term> t = mine.stream().filter(x -> x.getSemesterId().equals(cur.id())).findFirst();
            List<Sheet> hers = rows.forStudent(st.id()).stream().map(r -> sheets.findInTenant(r.getSheetId()).orElse(null))
                    .filter(s -> s != null && s.getSemesterId().equals(cur.id())).toList();
            boolean marked = !hers.isEmpty() && hers.stream().allMatch(s -> !s.editable());
            boolean approved = !hers.isEmpty() && hers.stream().allMatch(s -> s.getStatus() == Sheet.Status.APPROVED || s.getStatus() == Sheet.Status.PUBLISHED);
            String state = t.map(x -> "HELD".equals(x.getStatus()) ? "HELD" : "PUBLISHED").orElse("NOT_YET");
            HeldInfo held = null;
            if (state.equals("HELD")) {
                Hold h = holds.active(st.id(), cur.id()).orElse(null);
                Hold.Reason reason = h == null ? Hold.Reason.UNIVERSITY : h.getReason();
                held = new HeldInfo(reason.name(), reason == Hold.Reason.CONDUCT
                        ? "Your results are held while a conduct case is open. Contact the ODeL office. Your earlier results are under CGPA history."
                        : "Your results are held at the university's request. Contact the ODeL office. Your earlier results are under CGPA history.");
            }
            String label = switch (state) {
                case "PUBLISHED" -> "Your results are out";
                case "HELD" -> "Your results are held";
                default -> "Your results are being approved. We will tell you by email, push and in the app when they are out.";
            };
            current = new Current(new SemesterRef(cur.id(), Directory.label(cur)), state, label,
                    List.of(new TimelineStep("Lecturers submit scores", marked), new TimelineStep("Approvals: HOD, faculty board, ODeL director, Senate", approved),
                            new TimelineStep("Published", state.equals("PUBLISHED"))), held);
        }
        List<Notice> notices = new ArrayList<>();
        for (Term t : mine) {
            String lbl = Directory.label(t.getSessionName(), t.getSemesterNumber());
            if ("HELD".equals(t.getStatus())) {
                notices.add(new Notice("HELD", "Results held", "Your " + lbl + " results are held. Contact the ODeL office.", t.getPublishedAt(), "/results"));
                continue;
            }
            notices.add(new Notice("PUBLISHED", "Results published", "Your " + lbl + " results are out: GPA " + Labels.gpa(t.getGpa()) + ", CGPA " + Labels.gpa(t.getCgpa()) + ".",
                    t.getPublishedAt(), Notifier.studentLink(t.getSemesterId())));
            if ("PROBATION".equals(t.getStanding()) || "WITHDRAW".equals(t.getStanding())) {
                notices.add(new Notice(t.getStanding(), "WITHDRAW".equals(t.getStanding()) ? "Advised to withdraw" : "Academic probation",
                        "Your CGPA is " + Labels.gpa(t.getCgpa()) + ". Talk to your study centre's counsellor about the next semester.", t.getPublishedAt(),
                        Notifier.studentLink(t.getSemesterId())));
            }
        }
        for (ChangeRequest c : changes.appliedFor(st.id())) {
            Sheet s = sheets.findInTenant(c.getSheetId()).orElse(null);
            if (s == null || s.getStatus() != Sheet.Status.PUBLISHED) continue;
            notices.add(new Notice("CHANGED", "Result corrected", s.getCourseCode() + " was corrected: " + c.getOldGrade() + " → " + c.getNewGrade()
                    + (c.getGpaAfter() == null ? "" : ". GPA " + Labels.gpa(c.getGpaAfter()) + ", CGPA " + Labels.gpa(c.getCgpaAfter())) + ".", c.getDirectorAt(),
                    Notifier.studentLink(s.getSemesterId())));
        }
        notices.sort(Comparator.comparing(Notice::at, Comparator.nullsLast(Comparator.reverseOrder())));
        return new Me(current, latestT == null ? null : new Latest(latestT.getSemesterId(), Directory.label(latestT.getSessionName(), latestT.getSemesterNumber()),
                latestT.getGpa(), latestT.getCgpa()), latestT == null ? null : latestT.getCgpa(), latestT == null ? "GOOD" : latestT.getStanding(),
                standingLabel(latestT == null ? null : latestT.getStanding()), notices);
    }

    // ------------------------------------------------------------------ G-02 semester

    /** Her published, released semester; otherwise not_published or held. */
    public Term releasedTerm(UUID studentId, UUID semesterId) {
        Term t = terms.find(studentId, semesterId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_published", "Results for this semester are not out yet."));
        if ("HELD".equals(t.getStatus())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "held", "Your results for this semester are held. Contact the ODeL office.");
        }
        return t;
    }

    @Transactional(readOnly = true)
    public SemesterResults semester(CurrentUser cu, UUID semesterId) {
        StudentRef st = student(cu);
        return semesterFor(st, semesterId);
    }

    public SemesterResults semesterFor(StudentRef st, UUID semesterId) {
        Term t = releasedTerm(st.id(), semesterId);
        List<Line> lines = lines(st.id(), semesterId);
        List<CourseLine> courses = lines.stream().map(l -> {
            SheetRow r = l.row();
            boolean inc = ResultMath.INCOMPLETE_GRADE.equals(r.getGrade());
            Optional<ChangeRequest> ch = changes.appliedFor(st.id()).stream().filter(c -> c.getSheetId().equals(l.sheet().getId())).reduce((a, b) -> b);
            BigDecimal exam = r.getExam() == null ? null : ResultMath.scaleExam(r.getExam(), r.getExamMax(), l.examWeight());
            return new CourseLine(l.sheet().getCourseCode(), l.sheet().getCourseTitle(), l.sheet().getUnits(), r.getCa() == null ? null : ResultMath.plain(r.getCa()),
                    exam, r.getTotal(), r.getGrade(), r.getPoint(), r.getPoint() != null && r.getPoint() == 0, inc ? "INCOMPLETE" : "GRADED",
                    inc ? "Not counted in your GPA yet" : null, ch.map(c -> new Amended(c.getDirectorAt(), "Corrected " + Labels.shortDay(c.getDirectorAt()))).orElse(null));
        }).toList();
        Statement s = statements.current(st.id(), semesterId).orElse(null);
        List<ChangeNote> notes = new ArrayList<>();
        for (ChangeRequest c : changes.appliedFor(st.id())) {
            if (!c.getSemesterId().equals(semesterId)) continue;
            Sheet sh = sheets.findInTenant(c.getSheetId()).orElse(null);
            if (sh == null) continue;
            notes.add(new ChangeNote(sh.getCourseCode(), new GradeTotal(c.getOldGrade(), c.getOldTotal()), new GradeTotal(c.getNewGrade(), c.getNewTotal()), c.getReason(),
                    List.of("Lecturer · " + c.getRequestedByName() + " · asked " + Labels.shortDay(c.getRequestedAt()),
                            "HOD · " + c.getHodByName() + " · approved " + Labels.shortDay(c.getHodAt()),
                            "ODeL director · " + c.getDirectorByName() + " · signed off " + Labels.shortDay(c.getDirectorAt()),
                            "Your results updated · " + Labels.shortDay(c.getDirectorAt())), c.getDirectorAt()));
        }
        List<String> carry = courses.stream().filter(CourseLine::carryOver).map(CourseLine::code).toList();
        return new SemesterResults(new SemesterRef(semesterId, Directory.label(t.getSessionName(), t.getSemesterNumber())), courses, t.getUnits(), t.getPoints(),
                t.getGpa(), t.getCgpa(), t.getPending() > 0 ? Labels.plural(t.getPending(), "course", "courses") + " pending" : null, t.getStanding(),
                standingLabel(t.getStanding()), carry,
                s == null ? null : new StatementRef(s.getCode(), s.getVersion(), s.getVersion() > 1, "/api/v1/results/me/semesters/" + semesterId + "/statement.pdf"), notes);
    }

    public record Line(Sheet sheet, SheetRow row, int examWeight) {}

    /** Her rows on the semester's published sheets, in course order. */
    public List<Line> lines(UUID studentId, UUID semesterId) {
        List<Line> out = new ArrayList<>();
        for (SheetRow r : rows.forStudent(studentId)) {
            Sheet s = sheets.findInTenant(r.getSheetId()).orElse(null);
            if (s == null || !s.getSemesterId().equals(semesterId) || s.getStatus() != Sheet.Status.PUBLISHED) continue;
            Map<String, Rules> frozen = null;
            int weight = 70;
            try {
                frozen = s.getRules() == null ? null : new com.fasterxml.jackson.databind.ObjectMapper().readValue(s.getRules(),
                        new com.fasterxml.jackson.core.type.TypeReference<Map<String, Rules>>() {});
            } catch (Exception ignored) { }
            if (frozen != null) {
                Rules rr = frozen.getOrDefault(r.getProgrammeId() == null ? "default" : r.getProgrammeId().toString(), frozen.get("default"));
                if (rr != null) weight = rr.examWeight();
            }
            out.add(new Line(s, r, weight));
        }
        out.sort(Comparator.comparing(l -> l.sheet().getCourseCode()));
        return out;
    }

    // ------------------------------------------------------------------ G-03 history, G-04 progress

    @Transactional(readOnly = true)
    public History history(CurrentUser cu) {
        StudentRef st = student(cu);
        TermService.Worked w = worked(st);
        Map<UUID, Term> mine = terms.forStudent(st.id()).stream().collect(Collectors.toMap(Term::getSemesterId, t -> t));
        List<HistoryItem> items = new ArrayList<>();
        BigDecimal cgpa = null;
        int units = 0;
        for (ResultMath.TermOut t : w.terms()) {
            UUID semId = w.semesterIds().get(t.key());
            if (semId != null) {
                Term saved = mine.get(semId);
                if (saved == null || !"RELEASED".equals(saved.getStatus())) continue;
            }
            items.add(new HistoryItem(semId, Directory.label(t.sessionName(), t.semesterNumber()), t.level(), t.units(), t.gpa(), t.cgpa(), t.standing(),
                    semId == null ? "EARLIER" : "PLATFORM", semId != null));
            cgpa = t.cgpa();
            units = t.cumUnits();
        }
        return new History(items, cgpa, units);
    }

    @Transactional(readOnly = true)
    public Progress progress(CurrentUser cu) {
        StudentRef st = student(cu);
        TermService.Worked w = worked(st);
        Map<UUID, Term> mine = terms.forStudent(st.id()).stream().collect(Collectors.toMap(Term::getSemesterId, t -> t));
        ResultMath.TermOut last = null;
        Map<String, String> failedIn = new HashMap<>();
        Map<String, Integer> unitsOf = new HashMap<>();
        for (ResultMath.TermOut t : w.terms()) {
            UUID semId = w.semesterIds().get(t.key());
            if (semId != null && (mine.get(semId) == null || !"RELEASED".equals(mine.get(semId).getStatus()))) continue;
            last = t;
            for (String code : t.failedHere()) failedIn.put(code, Directory.label(t.sessionName(), t.semesterNumber()));
        }
        for (HistoryResult h : history.forStudent(st.id())) unitsOf.put(h.getCourseCode(), h.getUnits());
        for (List<SheetRow> rs : w.rowsByKey().values()) for (SheetRow r : rs) sheets.findInTenant(r.getSheetId()).ifPresent(s -> unitsOf.put(s.getCourseCode(), s.getUnits()));
        SemesterItem cur = directory.pick(null);
        GradingInForce g = directory.grading(cur == null ? null : cur.sessionId());
        ProgrammeRules p = Directory.programme(g, st.programmeId());
        Rules rules = Directory.rulesFor(g, st.programmeId());
        int passed = last == null ? 0 : last.cumUnitsPassed();
        Integer required = p == null ? null : p.minUnitsToGraduate();
        List<CarryOverItem> carry = last == null ? List.of() : last.carryOversOutstanding().stream()
                .map(c -> new CarryOverItem(c, unitsOf.getOrDefault(c, 0), failedIn.get(c))).toList();
        GradView gv;
        ResultMath.Graduation gr = p == null || last == null ? null : ResultMath.graduation(st.level(), p.finalLevel(), p.minUnitsToGraduate(), last.semesterNumber(),
                last.cumUnitsPassed(), last.cgpa(), last.carryOversOutstanding(), last.pending(),
                rules.standing() != null && Boolean.TRUE.equals(rules.standing().carryOverBeforeGraduating()), rules.standing() == null ? List.of() : rules.standing().classes());
        if (gr == null) gv = new GradView("NOT_YET", null, List.of(), "The Registry confirms graduation eligibility after your final-level results.");
        else if (gr.status().equals("ELIGIBLE")) gv = new GradView("ELIGIBLE", gr.degreeClass(), List.of(),
                "You have met the requirements. The Registry will confirm your graduation and class of degree (" + gr.degreeClass() + ").");
        else gv = new GradView("NOT_ELIGIBLE", null, gr.reasons(), "Not yet: " + String.join("; ", gr.reasons()) + ".");
        return new Progress(p == null ? null : new ProgrammeBrief(p.id(), p.code(), p.name()), st.level(), p == null ? 0 : p.finalLevel(), passed, required,
                required == null || required == 0 ? null : Math.min(100, (int) Math.round(passed * 100.0 / required)), carry, gv);
    }

    TermService.Worked worked(StudentRef st) {
        SemesterItem cur = directory.pick(null);
        Standing standing = cur == null ? null : termService.standing(cur.sessionId(), st.programmeId());
        return termService.work(List.of(st.id()), null, standing).get(st.id());
    }

    // ------------------------------------------------------------------ statement (G-02b) and the public check

    @Transactional
    public byte[] statementPdf(CurrentUser cu, UUID semesterId) {
        StudentRef st = student(cu);
        SemesterResults sr = semesterFor(st, semesterId);
        Term t = releasedTerm(st.id(), semesterId);
        Statement s = statements.current(st.id(), semesterId).orElseGet(() -> termService.statement(t));
        List<Statement> all = statements.all(st.id(), semesterId);
        String amended = null;
        if (s.getVersion() > 1 && all.size() > 1) {
            Statement prev = all.get(all.size() - 2);
            amended = "Amended " + Labels.longDay(s.getIssuedAt()) + "; replaces the statement of " + Labels.shortDay(prev.getIssuedAt());
        }
        TenantView tv = peers.tenant();
        List<StatementPdf.Line> lines = sr.courses().stream().map(c -> new StatementPdf.Line(c.code(), c.title(), c.units(), Labels.score(c.ca()), Labels.score(c.exam()),
                c.total() == null ? "" : c.total().toString(), c.grade(), c.point() == null ? "" : c.point().toString())).toList();
        String verifyAt = peers.portal() + "/verify-results";
        return StatementPdf.render(new StatementPdf.Data(tv.name(), (tv.shortName() == null ? "" : tv.shortName()) + " · Open and Distance e-Learning",
                tv.primaryColor(), "Statement of result · " + sr.semester().label(),
                List.of(new String[]{"Name", st.fullName()}, new String[]{"Matric number", st.matricNumber()},
                        new String[]{"Programme", st.programmeName() == null ? "" : st.programmeName()}, new String[]{"Level", st.level() + "L"},
                        new String[]{"Study centre", st.centreName() == null ? "" : st.centreName()}),
                lines, "GPA " + Labels.gpa(sr.gpa()) + " · CGPA " + Labels.gpa(sr.cgpa()) + " · " + sr.standingLabel()
                + (sr.gpaNote() == null ? "" : " · " + sr.gpaNote()), amended,
                "Verification code " + s.getCode() + " · check it at " + verifyAt));
    }

    @Transactional(readOnly = true)
    public Verify verify(String code) {
        String c = code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
        Statement s = statements.byCode(c).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found",
                "We could not find a statement with this code. Check the code on the statement."));
        StudentRef st = directory.roster().get(s.getStudentId());
        Term t = terms.find(s.getStudentId(), s.getSemesterId()).orElse(null);
        String uni;
        try {
            uni = peers.tenant().name();
        } catch (RuntimeException e) {
            uni = null;
        }
        boolean current = s.getReplacedAt() == null;
        return new Verify(true, current, st == null ? null : new StudentName(st.fullName(), st.matricNumber()), uni,
                t == null ? null : Directory.label(t.getSessionName(), t.getSemesterNumber()), s.getGpa(), s.getCgpa(), s.getIssuedAt(),
                current ? "This statement is genuine." : "This statement was replaced by an amended one on " + Labels.longDay(s.getReplacedAt()) + ".",
                "STATEMENT");
    }
}
