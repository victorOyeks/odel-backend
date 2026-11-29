package com.odel.results.service;

import com.odel.results.dto.PeerDtos.*;
import com.odel.results.entity.*;
import com.odel.results.repository.*;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Each student's semesters: earlier results imported plus every published sheet (and, for a broadsheet, the semester being approved),
 * worked out by {@link ResultMath#terms}; the published ones are kept as {@link Term}s with their statements.
 */
@Service
public class TermService {
    private static final String ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
    private final SecureRandom random = new SecureRandom();
    private final SheetRepository sheets;
    private final SheetRowRepository rows;
    private final HistoryResultRepository history;
    private final TermRepository terms;
    private final StatementRepository statements;
    private final HoldRepository holds;
    private final Directory directory;
    private final Clock clock;

    public TermService(SheetRepository sheets, SheetRowRepository rows, HistoryResultRepository history, TermRepository terms,
                       StatementRepository statements, HoldRepository holds, Directory directory, Clock clock) {
        this.sheets = sheets;
        this.rows = rows;
        this.history = history;
        this.terms = terms;
        this.statements = statements;
        this.holds = holds;
        this.directory = directory;
        this.clock = clock;
    }

    /** A student's semesters worked out; semesterIds maps each platform semester's key to its id. */
    public record Worked(UUID studentId, List<ResultMath.TermOut> terms, Map<String, UUID> semesterIds, Map<String, List<SheetRow>> rowsByKey,
                         Map<String, Integer> levels) {
        public Optional<ResultMath.TermOut> term(UUID semesterId) {
            for (ResultMath.TermOut t : terms) if (semesterId.equals(semesterIds.get(t.key()))) return Optional.of(t);
            return Optional.empty();
        }
    }

    /**
     * Works out the students' semesters from earlier results and published sheets; with includeSemesterId, that semester's graded rows
     * count even before publishing (the broadsheet's provisional GPA and CGPA).
     */
    public Map<UUID, Worked> work(Collection<UUID> studentIds, UUID includeSemesterId, Standing standing) {
        Map<UUID, Worked> out = new HashMap<>();
        if (studentIds.isEmpty()) return out;
        List<SheetRow> all = rows.forStudents(studentIds);
        Map<UUID, Sheet> sheetById = sheets.findAllInTenant(all.stream().map(SheetRow::getSheetId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Sheet::getId, s -> s));
        Map<UUID, List<SheetRow>> rowsByStudent = all.stream().collect(Collectors.groupingBy(SheetRow::getStudentId));
        Map<UUID, List<HistoryResult>> histByStudent = history.forStudents(studentIds).stream().collect(Collectors.groupingBy(HistoryResult::getStudentId));
        BigDecimal probation = standing == null || standing.probationBelow() == null ? new BigDecimal("1.00") : standing.probationBelow();
        int withdraw = standing == null || standing.withdrawAfterProbationSemesters() == null ? 2 : standing.withdrawAfterProbationSemesters();
        for (UUID sid : studentIds) {
            Map<String, List<ResultMath.CourseResult>> byKey = new TreeMap<>();
            Map<String, String> sessionOf = new HashMap<>();
            Map<String, Integer> numberOf = new HashMap<>();
            Map<String, UUID> semIds = new HashMap<>();
            Map<String, List<SheetRow>> rowsByKey = new HashMap<>();
            Map<String, Integer> levels = new HashMap<>();
            for (HistoryResult h : histByStudent.getOrDefault(sid, List.of())) {
                String k = ResultMath.key(h.getSessionName(), h.getSemesterNumber());
                byKey.computeIfAbsent(k, x -> new ArrayList<>()).add(new ResultMath.CourseResult(h.getCourseCode(), h.getUnits(), h.getPoint()));
                sessionOf.put(k, h.getSessionName());
                numberOf.put(k, h.getSemesterNumber());
            }
            for (SheetRow r : rowsByStudent.getOrDefault(sid, List.of())) {
                Sheet s = sheetById.get(r.getSheetId());
                if (s == null) continue;
                boolean counts = s.getStatus() == Sheet.Status.PUBLISHED || s.getSemesterId().equals(includeSemesterId);
                if (!counts || r.getGrade() == null) continue;
                String k = ResultMath.key(s.getSessionName(), s.getSemesterNumber());
                byKey.computeIfAbsent(k, x -> new ArrayList<>()).add(new ResultMath.CourseResult(s.getCourseCode(), s.getUnits(), r.getPoint()));
                sessionOf.put(k, s.getSessionName());
                numberOf.put(k, s.getSemesterNumber());
                semIds.put(k, s.getSemesterId());
                rowsByKey.computeIfAbsent(k, x -> new ArrayList<>()).add(r);
                if (r.getLevel() != null) levels.put(k, r.getLevel());
            }
            List<ResultMath.TermIn> in = byKey.entrySet().stream()
                    .map(e -> new ResultMath.TermIn(e.getKey(), sessionOf.get(e.getKey()), numberOf.get(e.getKey()), levels.get(e.getKey()), e.getValue())).toList();
            out.put(sid, new Worked(sid, ResultMath.terms(in, probation, withdraw), semIds, rowsByKey, levels));
        }
        return out;
    }

    /** The standing rules of the student's programme in force for the session. */
    public Standing standing(UUID sessionId, UUID programmeId) {
        Rules r = Directory.rulesFor(directory.grading(sessionId), programmeId);
        return r.standing();
    }

    /** One saved semester before and after it was worked out again. */
    public record Saved(Term term, boolean created, BigDecimal gpaBefore, BigDecimal cgpaBefore, String statusBefore, String standingBefore) {}

    /**
     * Saves every published semester of the student as worked out now (status HELD while a hold is active), issuing or replacing statements.
     * amendedAt is set on a semester whose figures change when markAmended.
     */
    public List<Saved> save(Worked w, boolean markAmended) {
        Instant now = clock.instant();
        List<Saved> out = new ArrayList<>();
        Set<UUID> published = new HashSet<>();
        for (Map.Entry<String, List<SheetRow>> e : w.rowsByKey().entrySet()) {
            UUID semId = w.semesterIds().get(e.getKey());
            boolean any = false;
            for (SheetRow r : e.getValue()) {
                Sheet s = sheets.findInTenant(r.getSheetId()).orElse(null);
                if (s != null && s.getStatus() == Sheet.Status.PUBLISHED) { any = true; break; }
            }
            if (any) published.add(semId);
        }
        for (ResultMath.TermOut t : w.terms()) {
            UUID semId = w.semesterIds().get(t.key());
            if (semId == null || !published.contains(semId)) continue;
            Optional<Term> existing = terms.find(w.studentId(), semId);
            Term term = existing.orElseGet(() -> {
                Term n = new Term();
                n.setId(UUID.randomUUID());
                n.setStudentId(w.studentId());
                n.setSemesterId(semId);
                n.setPublishedAt(now);
                return n;
            });
            BigDecimal gpaBefore = term.getGpa(), cgpaBefore = term.getCgpa();
            String statusBefore = term.getStatus(), standingBefore = term.getStanding();
            term.setSessionName(t.sessionName());
            term.setSemesterNumber(t.semesterNumber());
            term.setLevel(t.level());
            term.setUnits(t.units());
            term.setPoints(t.points());
            term.setGpa(t.gpa());
            term.setCumUnits(t.cumUnits());
            term.setCumPoints(t.cumPoints());
            term.setCgpa(t.cgpa());
            term.setUnitsPassed(t.unitsPassed());
            term.setCumUnitsPassed(t.cumUnitsPassed());
            term.setPending(t.pending());
            term.setStanding(t.standing());
            term.setStatus(holds.active(w.studentId(), semId).isPresent() ? "HELD" : "RELEASED");
            boolean changed = existing.isPresent() && (gpaBefore == null || gpaBefore.compareTo(t.gpa()) != 0 || cgpaBefore.compareTo(t.cgpa()) != 0);
            if (markAmended && changed) term.setAmendedAt(now);
            terms.save(term);
            if ("RELEASED".equals(term.getStatus())) statement(term);
            out.add(new Saved(term, existing.isEmpty(), gpaBefore, cgpaBefore, statusBefore, standingBefore));
        }
        return out;
    }

    /** The current statement for a released semester; a new version (and code) when the figures changed. */
    public Statement statement(Term t) {
        Optional<Statement> cur = statements.current(t.getStudentId(), t.getSemesterId());
        if (cur.isPresent() && cur.get().getGpa().compareTo(t.getGpa()) == 0 && cur.get().getCgpa().compareTo(t.getCgpa()) == 0) return cur.get();
        int version = 1;
        if (cur.isPresent()) {
            cur.get().setReplacedAt(clock.instant());
            statements.saveAndFlush(cur.get());
            version = cur.get().getVersion() + 1;
        }
        Statement s = new Statement();
        s.setId(UUID.randomUUID());
        s.setCode(newCode());
        s.setStudentId(t.getStudentId());
        s.setSemesterId(t.getSemesterId());
        s.setVersion(version);
        s.setGpa(t.getGpa());
        s.setCgpa(t.getCgpa());
        s.setIssuedAt(clock.instant());
        statements.save(s);
        return s;
    }

    String newCode() {
        for (int attempt = 0; attempt < 20; attempt++) {
            StringBuilder sb = new StringBuilder("ODR-");
            for (int i = 0; i < 8; i++) {
                if (i == 4) sb.append('-');
                sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
            }
            String code = sb.toString();
            if (statements.byCode(code).isEmpty()) return code;
        }
        throw new IllegalStateException("No free statement code");
    }

    /** "ODR-7K2M-X9QP": prefix, 4, dash, 4 from the unambiguous alphabet. */
    public static boolean looksLikeCode(String code) {
        return code != null && code.matches("ODR-[" + ALPHABET + "]{4}-[" + ALPHABET + "]{4}");
    }
}
