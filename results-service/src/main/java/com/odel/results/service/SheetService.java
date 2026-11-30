package com.odel.results.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.files.Csv;
import com.odel.common.files.StorageService;
import com.odel.common.files.StoredFiles;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import com.odel.results.client.PeerClient;
import com.odel.results.dto.PeerDtos.*;
import com.odel.results.dto.SheetDtos.*;
import com.odel.results.entity.*;
import com.odel.results.repository.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * The lecturer's score sheet (RS-01 … RS-06c): rows from the class list, exam scores from exam-service, coursework typed or uploaded,
 * missing scores flagged (never zero), totals and grades from each student's programme rules, submit (rules frozen, sheet locked).
 */
@Service
public class SheetService {
    private final SheetRepository sheets;
    private final SheetRowRepository rows;
    private final SheetEventRepository events;
    private final CaUploadRepository uploads;
    private final Directory directory;
    private final PeerClient peers;
    private final AccessService access;
    private final SettingsService settings;
    private final Notifier notifier;
    private final AuditService audit;
    private final StorageService storage;
    private final StoredFiles files;
    private final ObjectMapper json;
    private final Clock clock;

    public SheetService(SheetRepository sheets, SheetRowRepository rows, SheetEventRepository events, CaUploadRepository uploads, Directory directory,
                        PeerClient peers, AccessService access, SettingsService settings, Notifier notifier, AuditService audit, StorageService storage,
                        StoredFiles files, ObjectMapper json, Clock clock) {
        this.sheets = sheets;
        this.rows = rows;
        this.events = events;
        this.uploads = uploads;
        this.directory = directory;
        this.peers = peers;
        this.access = access;
        this.settings = settings;
        this.notifier = notifier;
        this.audit = audit;
        this.storage = storage;
        this.files = files;
        this.json = json;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ list (RS-01)

    @Transactional
    public SheetList list(CurrentUser cu, UUID semesterId, String status) {
        access.requireStaff(cu);
        SemesterItem sem = directory.require(semesterId);
        List<TaughtCourse> courses = directory.courses(sem);
        boolean lecturer = cu.activeRole() == Role.LECTURER;
        List<Sheet> out = new ArrayList<>();
        for (TaughtCourse c : courses) {
            if (lecturer && !cu.userId().equals(c.lecturerId())) continue;
            Sheet s = ensure(sem, c);
            if (s != null && access.sees(cu, s)) out.add(s);
        }
        if (status != null && !status.isBlank()) out.removeIf(s -> !s.getStatus().name().equalsIgnoreCase(status));
        Map<UUID, List<SheetRow>> byId = rows.forSheets(out.stream().map(Sheet::getId).toList()).stream().collect(Collectors.groupingBy(SheetRow::getSheetId));
        GradingInForce g = directory.grading(sem.sessionId());
        Map<UUID, DepartmentRef> depts = Directory.departments(g);
        List<String> steps = settings.steps();
        Instant now = clock.instant();
        List<SheetItem> items = out.stream().map(s -> {
            List<SheetRow> rs = byId.getOrDefault(s.getId(), List.of());
            int caIn = (int) rs.stream().filter(r -> r.getCa() != null).count();
            int examIn = (int) rs.stream().filter(r -> r.getExam() != null).count();
            int missing = (int) rs.stream().filter(r -> r.getGrade() == null).count();
            DepartmentRef d = s.getDepartmentId() == null ? null : depts.get(s.getDepartmentId());
            return new SheetItem(s.getId(), course(s), person(s.getLecturerId()), d == null ? null : new Named(d.id(), d.name()), s.getStatus().name(),
                    statusLabel(s, steps), rs.size(), caIn, examIn, missing, s.getSubmittedAt(),
                    s.getStatus() == Sheet.Status.SUBMITTED ? Labels.waiting(lastEventAt(s), now) : null, lecturer && s.editable());
        }).toList();
        String empty = items.isEmpty() && lecturer ? "No courses yet. Ask the ODeL office to name you on Staffing." : items.isEmpty() ? "No result sheets yet for this semester." : null;
        return new SheetList(new SemesterRef(sem.id(), Directory.label(sem)), items, empty);
    }

    /** The sheet of a course in a semester, made (and filled) the first time the course has registered students. */
    Sheet ensure(SemesterItem sem, TaughtCourse c) {
        Optional<Sheet> existing = sheets.find(c.course().id(), sem.id());
        if (existing.isPresent()) {
            Sheet s = existing.get();
            if (s.editable() && !Objects.equals(s.getLecturerId(), c.lecturerId())) {
                s.setLecturerId(c.lecturerId());
                sheets.save(s);
            }
            return s;
        }
        List<CourseStudent> students = directory.classList(c.course().id(), sem.id());
        if (students.isEmpty()) return null;
        Sheet s = new Sheet();
        s.setId(UUID.randomUUID());
        s.setCourseId(c.course().id());
        s.setCourseCode(c.course().code());
        s.setCourseTitle(c.course().title());
        s.setUnits(c.course().units());
        s.setLevel(c.course().level());
        s.setSemesterId(sem.id());
        s.setSessionId(sem.sessionId());
        s.setSessionName(sem.sessionName());
        s.setSemesterNumber(sem.number());
        s.setLecturerId(c.lecturerId());
        s.setStatus(Sheet.Status.DRAFT);
        s.setStep(0);
        s.setCaSource(Sheet.CaSource.TYPED);
        s.setCreatedAt(clock.instant());
        s.setUpdatedAt(clock.instant());
        sheets.saveAndFlush(s);
        refresh(s);
        return s;
    }

    // ------------------------------------------------------------------ one sheet (RS-02 …)

    @Transactional
    public SheetView get(CurrentUser cu, UUID id) {
        Sheet s = sheets.findInTenant(id).orElseThrow(ApiException::notFound);
        access.requireSees(cu, s);
        if (s.editable()) refresh(s);
        return view(cu, s);
    }

    public Sheet sheet(UUID id) {
        return sheets.findInTenant(id).orElseThrow(ApiException::notFound);
    }

    /**
     * Reads the class list, the students' programmes and exam-service's scores again (only while the sheet can be edited), keeps typed
     * coursework, and works out every row with the rules in force.
     */
    public void refresh(Sheet s) {
        if (!s.editable()) return;
        GradingInForce g = directory.grading(s.getSessionId());
        UUID dept = Directory.departmentOf(g, s.getCourseId());
        s.setDepartmentId(dept);
        s.setFacultyId(dept == null ? null : Optional.ofNullable(Directory.departments(g).get(dept)).map(DepartmentRef::facultyId).orElse(null));
        directory.course(directory.semester(s.getSemesterId()), s.getCourseId()).ifPresent(c -> s.setLecturerId(c.lecturerId()));
        List<CourseStudent> students = directory.classList(s.getCourseId(), s.getSemesterId());
        Map<UUID, StudentRef> roster = directory.roster();
        Map<UUID, ExamResult> exam = new HashMap<>();
        for (ExamResult r : peers.examResults(s.getCourseId(), s.getSemesterId())) exam.put(r.studentId(), r);
        Map<UUID, SheetRow> current = rows.forSheet(s.getId()).stream().collect(Collectors.toMap(SheetRow::getStudentId, r -> r, (a, b) -> a));
        Set<UUID> registered = new HashSet<>();
        Instant now = clock.instant();
        for (CourseStudent cs : students) {
            registered.add(cs.studentId());
            SheetRow r = current.get(cs.studentId());
            if (r == null) {
                r = new SheetRow();
                r.setId(UUID.randomUUID());
                r.setSheetId(s.getId());
                r.setStudentId(cs.studentId());
                r.setExamSource("NONE");
                r.setExamStatus("NONE");
                current.put(cs.studentId(), r);
            }
            r.setUserId(cs.userId());
            r.setMatricNumber(cs.matricNumber());
            r.setFullName(cs.fullName());
            r.setCentreId(cs.centreId());
            r.setCentreName(cs.centreName());
            StudentRef st = roster.get(cs.studentId());
            if (st != null) {
                r.setProgrammeId(st.programmeId());
                r.setLevel(st.level());
            }
            applyExam(r, exam.get(cs.studentId()), Directory.rulesFor(g, r.getProgrammeId()));
            r.setUpdatedAt(now);
        }
        List<SheetRow> drop = new ArrayList<>();
        for (SheetRow r : current.values()) {
            if (registered.contains(r.getStudentId())) continue;
            // No longer registered: dropped unless a score was typed for her (kept and flagged by the class list on the next registration).
            if (r.getCa() == null && !"TYPED".equals(r.getExamSource())) drop.add(r);
        }
        drop.forEach(r -> current.remove(r.getStudentId()));
        rows.deleteAll(drop);
        List<SheetRow> all = new ArrayList<>(current.values());
        regrade(s, all, g);
        rows.saveAll(all);
        s.setRefreshedAt(now);
        s.setUpdatedAt(now);
        sheets.save(s);
    }

    /** exam-service's result on a row: a final score is taken; anything else leaves the exam missing with its reason. A typed score stays only while exam-service has none. */
    static void applyExam(SheetRow r, ExamResult e, Rules rules) {
        if (e != null && "SCORED".equals(e.status()) && e.finalResult() && e.score() != null) {
            r.setExam(BigDecimal.valueOf(e.score()).setScale(2, RoundingMode.HALF_UP));
            r.setExamMax(BigDecimal.valueOf(e.maxScore() > 0 ? e.maxScore() : rules.examWeight()));
            r.setExamSource("EXAM");
            r.setExamStatus("SCORED");
            return;
        }
        if ("TYPED".equals(r.getExamSource())) return;
        r.setExam(null);
        r.setExamMax(null);
        r.setExamSource("NONE");
        if (e == null) r.setExamStatus("NONE");
        else if ("SCORED".equals(e.status())) r.setExamStatus("MARKING");
        else r.setExamStatus(e.status());
    }

    /** Works out every row: frozen rules once submitted, the rules in force before. */
    public void regrade(Sheet s, List<SheetRow> list, GradingInForce live) {
        Map<String, Rules> frozen = frozenRules(s);
        for (SheetRow r : list) {
            Rules rules = rulesFor(s, frozen, live, r.getProgrammeId());
            ResultMath.Graded gr = ResultMath.grade(rules, r.getCa(), r.getExam(), r.getExamMax(), r.getExamStatus(), r.getDecision());
            if (r.getDecision() != null && gr.missing().isEmpty()) r.setDecision(null); // nothing missing any more: the decision falls away
            r.setTotal(gr.total());
            r.setGrade(gr.grade());
            r.setPoint(gr.point());
        }
    }

    public Rules rulesFor(Sheet s, Map<String, Rules> frozen, GradingInForce live, UUID programmeId) {
        if (frozen != null) {
            Rules r = frozen.get(programmeId == null ? "default" : programmeId.toString());
            if (r == null) r = frozen.get("default");
            if (r != null) return r;
        }
        return Directory.rulesFor(live != null ? live : directory.grading(s.getSessionId()), programmeId);
    }

    public Map<String, Rules> frozenRules(Sheet s) {
        if (s.getRules() == null) return null;
        try {
            return json.readValue(s.getRules(), new TypeReference<Map<String, Rules>>() {});
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public ResultMath.Graded graded(Sheet s, SheetRow r) {
        Rules rules = rulesFor(s, frozenRules(s), null, r.getProgrammeId());
        return ResultMath.grade(rules, r.getCa(), r.getExam(), r.getExamMax(), r.getExamStatus(), r.getDecision());
    }

    // ------------------------------------------------------------------ typing (RS-02, RS-02b/c, RS-06b)

    /** RS-02: the lecturer types coursework, an exam score where none came from exam marking, or a decision for a missing score. */
    @Transactional
    public RowView setRow(CurrentUser cu, UUID sheetId, UUID studentId, JsonNode body) {
        Sheet s = sheet(sheetId);
        access.requireLecturer(cu, s);
        requireEditable(s);
        if (body.has("ca")) {
            requireCaNotFromAssessments(s);
        }
        SheetRow r = rows.find(sheetId, studentId).orElseThrow(ApiException::notFound);
        GradingInForce g = directory.grading(s.getSessionId());
        Rules rules = Directory.rulesFor(g, r.getProgrammeId());
        Map<String, Object> before = rowValues(r);
        Map<String, String> problems = new LinkedHashMap<>();
        if (body.has("ca")) {
            typeCa(r, body.get("ca"), rules, problems);
        }
        if (body.has("exam")) {
            typeExam(r, body.get("exam"), rules, problems);
        }
        if (!problems.isEmpty()) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", problems.values().iterator().next(), problems);
        }
        if (body.has("decision")) {
            decide(r, body.get("decision"), rules);
        }
        regrade(s, List.of(r), g);
        r.setUpdatedAt(clock.instant());
        rows.save(r);
        s.setUpdatedAt(clock.instant());
        sheets.save(s);
        auditTyping(cu, s, r, body, before);
        return rowView(r, rules);
    }

    /** Coursework sent from Assessments (B8) is not typed over: the lecturer changes the source first. */
    static void requireCaNotFromAssessments(Sheet s) {
        if (s.getCaSource() == Sheet.CaSource.COURSEWORK) {
            throw new ApiException(HttpStatus.CONFLICT, "ca_from_assessments", "Coursework on " + s.getCourseCode()
                    + " comes from Assessments. To type or upload it here instead, change the coursework source to Typed first.");
        }
    }

    private static void typeCa(SheetRow r, JsonNode value, Rules rules, Map<String, String> problems) {
        BigDecimal ca = number(value, "ca", problems, "Coursework");
        if (problems.containsKey("ca")) {
            return;
        }
        boolean outOfRange = ca != null && (ca.signum() < 0 || ca.compareTo(BigDecimal.valueOf(rules.caWeight())) > 0 || !half(ca));
        if (outOfRange) {
            problems.put("ca", "Coursework is out of " + rules.caWeight() + ": enter 0 to " + rules.caWeight() + " (halves allowed).");
            return;
        }
        if (ca == null) {
            r.setCa(null);
        } else {
            r.setCa(ca.setScale(2, RoundingMode.HALF_UP));
        }
    }

    private static void typeExam(SheetRow r, JsonNode value, Rules rules, Map<String, String> problems) {
        if ("EXAM".equals(r.getExamSource())) {
            BigDecimal scaled = ResultMath.scaleExam(r.getExam(), r.getExamMax(), rules.examWeight());
            throw new ApiException(HttpStatus.CONFLICT, "exam_from_cbt", r.getFullName() + "'s exam score comes from the exam marking ("
                    + Labels.score(scaled) + "). Ask the exam officer to correct it there.");
        }
        BigDecimal exam = number(value, "exam", problems, "Exam");
        if (problems.containsKey("exam")) {
            return;
        }
        boolean outOfRange = exam != null && (exam.signum() < 0 || exam.compareTo(BigDecimal.valueOf(rules.examWeight())) > 0 || !half(exam));
        if (outOfRange) {
            problems.put("exam", "Exam is out of " + rules.examWeight() + ": enter 0 to " + rules.examWeight() + " (halves allowed).");
            return;
        }
        if (exam == null) {
            r.setExam(null);
            r.setExamMax(null);
            r.setExamSource("NONE");
            return;
        }
        r.setExam(exam.setScale(2, RoundingMode.HALF_UP));
        r.setExamMax(BigDecimal.valueOf(rules.examWeight()));
        r.setExamSource("TYPED");
        r.setExamStatus("SCORED");
    }

    /** Absent or Incomplete, only for a row with something missing; null clears it. */
    private static void decide(SheetRow r, JsonNode value, Rules rules) {
        String decision = null;
        if (!value.isNull()) {
            decision = value.asText().trim().toUpperCase(Locale.ROOT);
        }
        if (decision != null && !decision.equals("ABSENT") && !decision.equals("INCOMPLETE")) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose Absent or Incomplete.", Map.of("decision", "Choose Absent or Incomplete."));
        }
        ResultMath.Graded probe = ResultMath.grade(rules, r.getCa(), r.getExam(), r.getExamMax(), r.getExamStatus(), null);
        if (decision != null && probe.missing().isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "nothing_missing", r.getFullName() + " has both scores. Absent and Incomplete are only for a missing score.");
        }
        r.setDecision(decision);
    }

    private void auditTyping(CurrentUser cu, Sheet s, SheetRow r, JsonNode body, Map<String, Object> before) {
        AuditService.Actor actor = access.actor(cu);
        String action = "RESULTS_CA_TYPED";
        if (body.has("exam")) {
            action = "RESULTS_EXAM_TYPED";
        }
        if (body.has("decision") && !body.has("ca") && !body.has("exam")) {
            action = "RESULTS_DECISION";
        }
        Map<String, Object> after = rowValues(r);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, action, "result_sheet", s.getId(),
                actor.name() + " changed " + r.getFullName() + " (" + r.getMatricNumber() + ") on " + s.getCourseCode() + ": " + describe(before, after),
                before, withRefs(s, after)));
    }

    static boolean half(BigDecimal v) {
        return v.multiply(BigDecimal.valueOf(2)).stripTrailingZeros().scale() <= 0;
    }

    static BigDecimal number(JsonNode n, String field, Map<String, String> f, String what) {
        if (n == null || n.isNull()) return null;
        if (n.isNumber()) return n.decimalValue();
        String t = n.asText().trim();
        if (t.isEmpty()) return null;
        try {
            return new BigDecimal(t);
        } catch (NumberFormatException e) {
            f.put(field, what + " must be a number.");
            return null;
        }
    }

    static Map<String, Object> rowValues(SheetRow r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("studentId", r.getStudentId());
        m.put("matric", r.getMatricNumber());
        m.put("ca", r.getCa() == null ? null : Labels.score(r.getCa()));
        m.put("exam", r.getExam() == null ? null : Labels.score(r.getExam()));
        m.put("decision", r.getDecision());
        m.put("total", r.getTotal());
        m.put("grade", r.getGrade());
        return m;
    }

    static String describe(Map<String, Object> before, Map<String, Object> after) {
        List<String> parts = new ArrayList<>();
        for (String k : List.of("ca", "exam", "decision", "grade")) {
            Object a = before.get(k), b = after.get(k);
            if (!Objects.equals(a, b)) parts.add((k.equals("ca") ? "CA" : k) + " " + (a == null ? "—" : a) + " → " + (b == null ? "—" : b));
        }
        return parts.isEmpty() ? "no change" : String.join(", ", parts);
    }

    public static Map<String, Object> withRefs(Sheet s, Map<String, Object> m) {
        Map<String, Object> out = new LinkedHashMap<>(m == null ? Map.of() : m);
        out.put("courseId", s.getCourseId().toString());
        out.put("courseCode", s.getCourseCode());
        out.put("semesterId", s.getSemesterId().toString());
        out.put("sheetId", s.getId().toString());
        return out;
    }

    static void requireEditable(Sheet s) {
        if (s.editable()) return;
        String when = s.getSubmittedAt() == null ? "" : " on " + Labels.shortDay(s.getSubmittedAt());
        throw new ApiException(HttpStatus.CONFLICT, "sheet_locked", s.getCourseCode() + " was submitted" + when
                + " and is locked. Ask for a score change (Request a change).");
    }

    /** What the sheet shows next to the coursework column. */
    static String caSourceLabel(Sheet.CaSource source) {
        if (source == Sheet.CaSource.COURSEWORK) {
            return "From assessments";
        }
        if (source == Sheet.CaSource.UPLOADED) {
            return "Uploaded";
        }
        return "Typed";
    }

    @Transactional
    public SheetView caSource(CurrentUser cu, UUID id, CaSourceIn in) {
        Sheet s = sheet(id);
        access.requireLecturer(cu, s);
        requireEditable(s);
        try {
            s.setCaSource(Sheet.CaSource.valueOf(in.source() == null ? "" : in.source().trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose typed, uploaded or coursework.", Map.of("source", "Choose typed, uploaded or coursework."));
        }
        sheets.save(s);
        return view(cu, s);
    }

    // ------------------------------------------------------------------ coursework upload

    @Transactional(readOnly = true)
    public UploadLink caUploadLink(CurrentUser cu, UUID id, UploadLinkIn in) {
        Sheet s = sheet(id);
        access.requireLecturer(cu, s);
        requireEditable(s);
        String name = in.fileName() == null ? "" : in.fileName().trim();
        Map<String, String> f = new LinkedHashMap<>();
        if (!name.toLowerCase(Locale.ROOT).endsWith(".csv")) f.put("fileName", "Upload a .csv file (download the template to start).");
        if (in.size() != null && in.size() > 2L * 1024 * 1024) f.put("size", "The file is over 2 MB.");
        if (!f.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", f.values().iterator().next(), f);
        String key = "imports/" + TenantContext.require() + "/results-ca-" + UUID.randomUUID() + ".csv";
        Duration ttl = Duration.ofMinutes(15);
        return new UploadLink(key, storage.presignPut(key, ttl), "PUT", Map.of("Content-Type", "text/csv"), clock.instant().plus(ttl));
    }

    @Transactional
    public String caTemplate(CurrentUser cu, UUID id) {
        Sheet s = sheet(id);
        access.requireSees(cu, s);
        StringBuilder sb = new StringBuilder(Csv.line(List.of("matric_number", "full_name", "ca")));
        for (SheetRow r : rows.forSheet(id)) sb.append(Csv.line(List.of(r.getMatricNumber(), r.getFullName(), r.getCa() == null ? "" : Labels.score(r.getCa()))));
        return sb.toString();
    }

    @Transactional
    public CaCheck caCheck(CurrentUser cu, UUID id, FileIn in) {
        Sheet s = sheet(id);
        access.requireLecturer(cu, s);
        requireEditable(s);
        String key = in.key() == null ? "" : in.key().trim();
        if (!key.startsWith("imports/" + TenantContext.require() + "/results-ca-") || key.contains("..")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "file_missing", "We could not find the uploaded file. Upload it again.");
        }
        List<List<String>> parsed = Csv.parse(files.read(key, 2L * 1024 * 1024));
        if (parsed.isEmpty()) throw ApiException.badRequest("empty_file", "The file is empty. Download the template and fill in the CA column.");
        List<String> header = parsed.get(0).stream().map(h -> h.trim().toLowerCase(Locale.ROOT)).toList();
        int mi = header.indexOf("matric_number"), ci = header.indexOf("ca");
        if (mi < 0 || ci < 0) throw ApiException.badRequest("bad_header", "The file needs the columns matric_number and ca: download the template and copy your scores into it.");
        GradingInForce g = directory.grading(s.getSessionId());
        Map<String, SheetRow> byMatric = new HashMap<>();
        for (SheetRow r : rows.forSheet(id)) byMatric.put(norm(r.getMatricNumber()), r);
        Map<String, Integer> seen = new HashMap<>();
        List<CaRow> out = new ArrayList<>();
        List<List<String>> data = parsed.subList(1, parsed.size());
        for (int i = 0; i < data.size(); i++) {
            List<String> cells = data.get(i);
            int rowNo = i + 2;
            String matric = mi < cells.size() ? cells.get(mi).trim() : "";
            String raw = ci < cells.size() ? cells.get(ci).trim() : "";
            if (matric.isEmpty() && raw.isEmpty()) continue;
            SheetRow r = byMatric.get(norm(matric));
            String problem = null;
            BigDecimal ca = null;
            if (r == null) problem = "No student with matric number " + (matric.isEmpty() ? "(empty)" : matric) + " is on this sheet";
            else if (seen.containsKey(norm(matric))) problem = "Appears twice (rows " + seen.get(norm(matric)) + " and " + rowNo + ")";
            else {
                int max = Directory.rulesFor(g, r.getProgrammeId()).caWeight();
                try {
                    ca = raw.isEmpty() ? null : new BigDecimal(raw);
                    if (ca == null) problem = "No coursework score";
                    else if (ca.signum() < 0) problem = "Coursework is below 0";
                    else if (ca.compareTo(BigDecimal.valueOf(max)) > 0) problem = "Coursework is above " + max;
                    else if (!half(ca)) problem = "Use whole or half marks";
                } catch (NumberFormatException e) {
                    problem = "Coursework \"" + raw + "\" is not a number";
                }
            }
            seen.putIfAbsent(norm(matric), rowNo);
            out.add(new CaRow(rowNo, matric, r == null ? null : r.getFullName(), problem == null ? ca : null, problem == null ? "READY" : "NEEDS_FIXING", problem));
        }
        if (out.isEmpty()) throw ApiException.badRequest("empty_file", "The file has no rows under the header.");
        // Not in the file: students on the sheet with no row in it at all. A student whose row needs fixing is in the file (counted
        // under "need fixing"), not missing from it.
        Set<String> inFile = out.stream().map(x -> norm(x.matricNumber())).filter(byMatric::containsKey).collect(Collectors.toSet());
        List<MissingStudent> missing = byMatric.values().stream().filter(r -> !inFile.contains(norm(r.getMatricNumber())))
                .sorted(Comparator.comparing(SheetRow::getMatricNumber)).map(r -> new MissingStudent(r.getStudentId(), r.getMatricNumber(), r.getFullName())).toList();
        CaUpload u = new CaUpload();
        u.setId(UUID.randomUUID());
        u.setSheetId(id);
        u.setFileName(in.fileName() == null ? "coursework.csv" : in.fileName());
        try {
            u.setRowsJson(json.writeValueAsString(out));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        u.setStatus("CHECKED");
        u.setCreatedAt(clock.instant());
        uploads.save(u);
        int ready = (int) out.stream().filter(x -> x.status().equals("READY")).count();
        int fix = out.size() - ready;
        return new CaCheck(u.getId(), out, ready, fix, missing, ready + " ready · " + fix + " need fixing · "
                + Labels.plural(missing.size(), "student", "students") + " not in the file");
    }

    @Transactional
    public SheetView caConfirm(CurrentUser cu, UUID id, UUID uploadId) {
        Sheet s = sheet(id);
        access.requireLecturer(cu, s);
        requireEditable(s);
        requireCaNotFromAssessments(s);
        CaUpload u = uploads.findInTenant(uploadId).filter(x -> x.getSheetId().equals(id)).orElseThrow(ApiException::notFound);
        if (!"CHECKED".equals(u.getStatus())) throw new ApiException(HttpStatus.CONFLICT, "already_confirmed", "This file was already added to the sheet.");
        List<CaRow> list;
        try {
            list = json.readValue(u.getRowsJson(), new TypeReference<List<CaRow>>() {});
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        Map<String, SheetRow> byMatric = new HashMap<>();
        for (SheetRow r : rows.forSheet(id)) byMatric.put(norm(r.getMatricNumber()), r);
        int applied = 0;
        for (CaRow c : list) {
            if (!"READY".equals(c.status())) continue;
            SheetRow r = byMatric.get(norm(c.matricNumber()));
            if (r == null) continue;
            r.setCa(c.ca().setScale(2, RoundingMode.HALF_UP));
            applied++;
        }
        List<SheetRow> all = new ArrayList<>(byMatric.values());
        regrade(s, all, directory.grading(s.getSessionId()));
        rows.saveAll(all);
        u.setStatus("CONFIRMED");
        uploads.save(u);
        s.setCaSource(Sheet.CaSource.UPLOADED);
        s.setUpdatedAt(clock.instant());
        sheets.save(s);
        AuditService.Actor actor = access.actor(cu);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "RESULTS_CA_UPLOADED", "result_sheet", s.getId(),
                actor.name() + " uploaded coursework for " + s.getCourseCode() + " (" + applied + " scores from " + u.getFileName() + ")", null,
                withRefs(s, Map.of("applied", applied, "fileName", u.getFileName()))));
        return view(cu, s);
    }

    static String norm(String matric) {
        return matric == null ? "" : matric.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    // ------------------------------------------------------------------ submit (RS-04, RS-06c)

    @Transactional
    public SheetView submit(CurrentUser cu, UUID id, SubmitIn in) {
        Sheet s = sheet(id);
        access.requireLecturer(cu, s);
        if (!s.editable()) throw new ApiException(HttpStatus.CONFLICT, "already_submitted", s.getCourseCode() + " is already submitted.");
        if (in == null || !Boolean.TRUE.equals(in.confirm())) {
            throw ApiException.badRequest("confirm_needed", "Confirm that the scores are final: the sheet locks when you submit.");
        }
        String answer = in.answer() == null || in.answer().isBlank() ? null : in.answer().trim();
        if (answer != null && answer.length() > 1000) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Keep your answer under 1,000 characters.", Map.of("answer", "Keep your answer under 1,000 characters."));
        refresh(s);
        List<SheetRow> list = rows.forSheet(id);
        if (list.isEmpty()) throw new ApiException(HttpStatus.CONFLICT, "no_students", "No students are registered for " + s.getCourseCode() + ".");
        GradingInForce g = directory.grading(s.getSessionId());
        List<Map<String, Object>> undecided = new ArrayList<>();
        int exams = 0, cas = 0;
        for (SheetRow r : list) {
            if (r.getGrade() != null) continue;
            ResultMath.Graded gr = ResultMath.grade(Directory.rulesFor(g, r.getProgrammeId()), r.getCa(), r.getExam(), r.getExamMax(), r.getExamStatus(), r.getDecision());
            if (gr.missing().contains("EXAM")) exams++;
            if (gr.missing().contains("CA")) cas++;
            undecided.add(Map.of("studentId", r.getStudentId(), "matricNumber", r.getMatricNumber(), "fullName", r.getFullName(), "flag", gr.flag() == null ? "" : gr.flag()));
        }
        if (!undecided.isEmpty()) {
            List<String> what = new ArrayList<>();
            if (exams > 0) what.add(Labels.plural(exams, "exam score", "exam scores"));
            if (cas > 0) what.add(cas + " coursework");
            throw new ApiException(HttpStatus.CONFLICT, "missing_scores", Labels.plural(undecided.size(), "student has", "students have") + " something missing ("
                    + String.join(", ", what) + "). Enter the score or choose Absent or Incomplete for each.", null, Map.of("students", undecided));
        }
        Map<String, Rules> frozen = new LinkedHashMap<>();
        frozen.put("default", g.defaultRules());
        for (SheetRow r : list) if (r.getProgrammeId() != null) frozen.putIfAbsent(r.getProgrammeId().toString(), Directory.rulesFor(g, r.getProgrammeId()));
        try {
            s.setRules(json.writeValueAsString(frozen));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        regrade(s, list, g);
        rows.saveAll(list);
        boolean again = s.getStatus() == Sheet.Status.RETURNED;
        s.setStatus(Sheet.Status.SUBMITTED);
        s.setStep(0);
        s.setSubmittedAt(clock.instant());
        s.setUpdatedAt(clock.instant());
        sheets.save(s);
        AuditService.Actor actor = access.actor(cu);
        List<String> steps = settings.steps();
        event(s, again ? "RESUBMITTED" : "SUBMITTED", steps.get(0), null, answer, actor);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, again ? "RESULTS_RESUBMITTED" : "RESULTS_SUBMITTED", "result_sheet", s.getId(),
                actor.name() + (again ? " resubmitted " : " submitted ") + s.getCourseCode() + " (" + list.size() + " students)", null,
                withRefs(s, answer == null ? Map.of("students", list.size()) : Map.of("students", list.size(), "answer", answer))));
        tellStep(s, steps.get(0));
        return view(cu, s);
    }

    /** "Results waiting for you" to everyone who acts at the step. */
    public void tellStep(Sheet s, String kind) {
        List<UUID> to = access.approvers(kind, s.getDepartmentId(), s.getFacultyId());
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("courseCode", s.getCourseCode());
        v.put("courseTitle", s.getCourseTitle());
        v.put("semesterLabel", Directory.label(s.getSessionName(), s.getSemesterNumber()));
        v.put("step", Chain.label(kind));
        v.put("lecturer", Optional.ofNullable(peers.name(s.getLecturerId())).orElse("The lecturer"));
        notifier.toStaff(to, "results.step_waiting", v, Notifier.APPROVALS_LINK);
    }

    public void event(Sheet s, String action, String stepKind, String comment, String answer, AuditService.Actor actor) {
        SheetEvent e = new SheetEvent();
        e.setId(UUID.randomUUID());
        e.setSheetId(s.getId());
        e.setAction(action);
        e.setStepKind(stepKind);
        e.setComment(comment);
        e.setAnswer(answer);
        e.setActorId(actor.userId());
        e.setActorName(actor.name());
        e.setActorRole(actor.role());
        e.setAt(clock.instant());
        events.save(e);
    }

    private Instant lastEventAt(Sheet s) {
        List<SheetEvent> list = events.forSheet(s.getId());
        return list.isEmpty() ? s.getSubmittedAt() : list.get(list.size() - 1).getAt();
    }

    // ------------------------------------------------------------------ views

    public static CourseView course(Sheet s) {
        return new CourseView(s.getCourseId(), s.getCourseCode(), s.getCourseTitle(), s.getUnits(), s.getLevel());
    }

    public Person person(UUID id) {
        return id == null ? null : new Person(id, peers.name(id));
    }

    public String statusLabel(Sheet s, List<String> steps) {
        return switch (s.getStatus()) {
            case DRAFT -> "Draft";
            case SUBMITTED -> Chain.with(steps.get(Math.min(s.getStep(), steps.size() - 1)));
            case RETURNED -> {
                List<SheetEvent> ev = events.forSheet(s.getId());
                String kind = ev.stream().filter(e -> e.getAction().startsWith("RETURNED") || e.getAction().equals("SENATE_NOT_APPROVED"))
                        .reduce((a, b) -> b).map(SheetEvent::getStepKind).orElse("HOD");
                yield "Returned by " + Chain.who(kind);
            }
            case APPROVED -> steps.contains("SENATE") ? "Approved by Senate · ready to publish" : "Approved · ready to publish";
            case PUBLISHED -> "Published";
        };
    }

    public RowView rowView(SheetRow r, Rules rules) {
        ResultMath.Graded gr = ResultMath.grade(rules, r.getCa(), r.getExam(), r.getExamMax(), r.getExamStatus(), r.getDecision());
        Was was = was(r, rules);
        return new RowView(r.getStudentId(), r.getMatricNumber(), r.getFullName(), r.getCentreName(), null, r.getCa() == null ? null : ResultMath.plain(r.getCa()),
                rules.caWeight(), gr.exam(), rules.examWeight(), r.getExamSource(), r.getExamStatus(), r.getTotal(), r.getGrade(), r.getPoint(),
                r.getDecision(), gr.missing(), gr.flag(), r.isChanged() || was != null, was);
    }

    // ------------------------------------------------------------------ changed since the return (RS-06b)

    /** Keeps every row's values as they are now, when the sheet goes back to the lecturer (called before the rules are unfrozen). */
    public void markReturned(Sheet s) {
        List<SheetRow> list = rows.forSheet(s.getId());
        Instant now = clock.instant();
        for (SheetRow r : list) snapshot(r, now);
        rows.saveAll(list);
    }

    static void snapshot(SheetRow r, Instant at) {
        r.setWasAt(at);
        r.setWasCa(r.getCa());
        r.setWasExam(r.getExam());
        r.setWasExamMax(r.getExamMax());
        r.setWasDecision(r.getDecision());
        r.setWasTotal(r.getTotal());
        r.setWasGrade(r.getGrade());
    }

    /** Has the row changed since the sheet was last returned? (Coursework, exam, decision, total or grade.) A row never returned: no. */
    public static boolean changedSinceReturn(SheetRow r) {
        if (r.getWasAt() == null) return false;
        return !same(r.getCa(), r.getWasCa()) || !same(r.getExam(), r.getWasExam()) || !same(r.getExamMax(), r.getWasExamMax())
                || !Objects.equals(r.getDecision(), r.getWasDecision()) || !Objects.equals(r.getTotal(), r.getWasTotal()) || !Objects.equals(r.getGrade(), r.getWasGrade());
    }

    static boolean same(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    /** The values at the return for a row changed since then (exam on the same scale as the row's exam), else null. */
    static Was was(SheetRow r, Rules rules) {
        if (!changedSinceReturn(r)) return null;
        return new Was(r.getWasCa() == null ? null : ResultMath.plain(r.getWasCa()), ResultMath.scaleExam(r.getWasExam(), r.getWasExamMax(), rules.examWeight()),
                r.getWasTotal(), r.getWasGrade(), r.getWasDecision(), r.getWasAt());
    }

    public SheetView view(CurrentUser cu, Sheet s) {
        GradingInForce g = directory.grading(s.getSessionId());
        Map<String, Rules> frozen = frozenRules(s);
        Map<UUID, String> progCodes = new HashMap<>();
        if (g.programmes() != null) for (ProgrammeRules p : g.programmes()) progCodes.put(p.id(), p.code());
        List<SheetRow> list = rows.forSheet(s.getId());
        List<RowView> rv = new ArrayList<>();
        for (SheetRow r : list) {
            RowView v = rowView(r, rulesFor(s, frozen, g, r.getProgrammeId()));
            rv.add(new RowView(v.studentId(), v.matricNumber(), v.fullName(), v.centre(), progCodes.get(r.getProgrammeId()), v.ca(), v.caMax(), v.exam(),
                    v.examMax(), v.examSource(), v.examStatus(), v.total(), v.grade(), v.point(), v.decision(), v.missing(), v.flag(), v.changed(), v.was()));
        }
        Rules main = rulesFor(s, frozen, g, list.stream().map(SheetRow::getProgrammeId).filter(Objects::nonNull)
                .collect(Collectors.groupingBy(x -> x, Collectors.counting())).entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null));
        List<String> steps = settings.steps();
        Map<UUID, DepartmentRef> depts = Directory.departments(g);
        Map<UUID, FacultyRef> facs = Directory.faculties(g);
        DepartmentRef d = s.getDepartmentId() == null ? null : depts.get(s.getDepartmentId());
        FacultyRef f = s.getFacultyId() == null ? null : facs.get(s.getFacultyId());
        List<SheetEvent> ev = events.forSheet(s.getId());
        List<Event> timeline = ev.stream().map(e -> new Event(e.getAction(), e.getStepKind(), e.getActorName(), e.getAt(),
                eventLabel(e), e.getComment(), e.getAnswer())).toList();
        Returned returned = null;
        if (s.getStatus() == Sheet.Status.RETURNED) {
            SheetEvent last = ev.stream().filter(e -> e.getAction().equals("RETURNED") || e.getAction().equals("SENATE_NOT_APPROVED")).reduce((a, b) -> b).orElse(null);
            if (last != null) returned = new Returned(last.getActorName(), Chain.who(last.getStepKind()), last.getComment(), last.getAt());
        }
        boolean lecturer = cu.activeRole() == Role.LECTURER && cu.userId().equals(s.getLecturerId());
        String kind = s.getStatus() == Sheet.Status.SUBMITTED ? steps.get(Math.min(s.getStep(), steps.size() - 1)) : null;
        boolean acts = kind != null && !kind.equals("SENATE") && access.actsAt(cu, kind, s);
        Can can = new Can(lecturer && s.editable(), lecturer && s.editable(), acts, acts,
                lecturer && (s.getStatus() == Sheet.Status.SUBMITTED || s.getStatus() == Sheet.Status.APPROVED || s.getStatus() == Sheet.Status.PUBLISHED));
        return new SheetView(s.getId(), course(s), new SemesterRef(s.getSemesterId(), Directory.label(s.getSessionName(), s.getSemesterNumber())),
                person(s.getLecturerId()), d == null ? null : new Named(d.id(), d.name()), f == null ? null : new Named(f.id(), f.name()),
                s.getStatus().name(), statusLabel(s, steps), kind == null ? null : new StepView(s.getStep(), kind, Chain.with(kind)), s.getCaSource().name(),
                caSourceLabel(s.getCaSource()),
                new Weights(main.caWeight(), main.examWeight(), "coursework out of " + main.caWeight() + " + exam out of " + main.examWeight()),
                rv, stats(list), timeline, returned, can);
    }

    static String eventLabel(SheetEvent e) {
        String when = Labels.shortDay(e.getAt());
        return switch (e.getAction()) {
            case "SUBMITTED" -> "Submitted by " + e.getActorName() + " · " + when;
            case "RESUBMITTED" -> "Resubmitted by " + e.getActorName() + " · " + when;
            case "RETURNED" -> "Returned by " + e.getActorName() + " (" + Chain.label(e.getStepKind()) + ") · " + when;
            case "APPROVED" -> "Approved by " + e.getActorName() + " (" + Chain.label(e.getStepKind()) + ") · " + when;
            case "SENATE_APPROVED" -> "Senate approved (recorded by " + e.getActorName() + ") · " + when;
            case "SENATE_NOT_APPROVED" -> "Senate did not approve (recorded by " + e.getActorName() + ") · " + when;
            case "PUBLISHED" -> "Published by " + e.getActorName() + " · " + when;
            case "CHANGED" -> "Score changed by request · " + when;
            default -> e.getAction() + " · " + when;
        };
    }

    public static Stats stats(List<SheetRow> list) {
        int complete = (int) list.stream().filter(r -> r.getGrade() != null).count();
        List<SheetRow> counted = list.stream().filter(r -> r.getPoint() != null).toList();
        int passed = (int) counted.stream().filter(r -> r.getPoint() > 0).count();
        Integer rate = counted.isEmpty() ? null : (int) Math.round(passed * 100.0 / counted.size());
        BigDecimal avg = counted.isEmpty() ? null : BigDecimal.valueOf(counted.stream().mapToInt(SheetRow::getTotal).average().orElse(0)).setScale(1, RoundingMode.HALF_UP);
        Map<String, Long> byGrade = list.stream().filter(r -> r.getGrade() != null).collect(Collectors.groupingBy(SheetRow::getGrade, TreeMap::new, Collectors.counting()));
        List<GradeCount> grades = byGrade.entrySet().stream().map(e -> new GradeCount(e.getKey(), e.getValue())).toList();
        String label = counted.isEmpty() ? "No grades yet" : passed + " of " + counted.size() + " passed (" + rate + "%)";
        return new Stats(list.size(), complete, list.size() - complete, rate, passed, avg, grades, label);
    }
}
