package com.odel.exam.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.files.Csv;
import com.odel.common.files.StorageService;
import com.odel.common.files.StoredFiles;
import com.odel.common.security.CurrentUser;
import com.odel.common.tenancy.TenantContext;
import com.odel.exam.client.PeerClient;
import com.odel.exam.dto.BankDtos.UploadIn;
import com.odel.exam.dto.BankDtos.UploadLink;
import com.odel.exam.dto.MarkingDtos.*;
import com.odel.exam.dto.PeerDtos.CourseStudent;
import com.odel.exam.dto.PeerDtos.StudentRef;
import com.odel.exam.entity.Exam;
import com.odel.exam.entity.Result;
import com.odel.exam.entity.ScoreBatch;
import com.odel.exam.repository.ExamRepository;
import com.odel.exam.repository.ScoreBatchRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.*;

/** Paper exam scores (LX-03 … LX-04e): the score sheet, upload or typed scores, the row report, fixes, missing students, confirm. */
@Service
public class ScoreService {
    static final long MAX_BYTES = 5L * 1024 * 1024;
    static final TypeReference<List<ScoreRows.Row>> ROWS = new TypeReference<>() {};
    static final TypeReference<List<ScoreRows.Missing>> MISSING = new TypeReference<>() {};

    private final ExamSetupService setup;
    private final ExamRepository exams;
    private final ScoreBatchRepository batches;
    private final ResultService results;
    private final PeerClient peers;
    private final AccessService access;
    private final AuditService audit;
    private final StorageService storage;
    private final StoredFiles files;
    private final TransactionTemplate tx;
    private final Clock clock;

    public ScoreService(ExamSetupService setup, ExamRepository exams, ScoreBatchRepository batches, ResultService results, PeerClient peers,
                        AccessService access, AuditService audit, StorageService storage, StoredFiles files, TransactionTemplate tx, Clock clock) {
        this.setup = setup;
        this.exams = exams;
        this.batches = batches;
        this.results = results;
        this.peers = peers;
        this.access = access;
        this.audit = audit;
        this.storage = storage;
        this.files = files;
        this.tx = tx;
        this.clock = clock;
    }

    ExamSetupService.Ctx ctx(CurrentUser cu, UUID examId) {
        ExamSetupService.Ctx c = setup.ctx(cu, examId);
        access.mark(cu, c.course());
        Exam e = c.exam();
        if (e.getMode() != Exam.Mode.PAPER) throw new ApiException(HttpStatus.CONFLICT, "not_paper", "This is a CBT exam: its answers are marked here, not uploaded.");
        if (e.getStatus() == Exam.Status.DRAFT) throw new ApiException(HttpStatus.CONFLICT, "not_published", "The exam is not published yet.");
        return c;
    }

    static void requireOpen(Exam e) {
        if (e.getStatus() == Exam.Status.MARKED) throw new ApiException(HttpStatus.CONFLICT, "marking_complete",
                "Marking is complete. A change now goes through a result change request.");
    }

    List<CourseStudent> classList(Exam e) {
        List<CourseStudent> list = setup.safeClassList(e);
        if (list.isEmpty()) throw new ApiException(HttpStatus.CONFLICT, "no_students", "No student is registered for " + e.getCourseCode() + " this semester.");
        return list;
    }

    public String sheet(CurrentUser cu, UUID examId) {
        Exam e = ctx(cu, examId).exam();
        StringBuilder sb = new StringBuilder("matric_number,full_name,centre,score\r\n");
        List<CourseStudent> list = new ArrayList<>(classList(e));
        list.sort(Comparator.comparing((CourseStudent s) -> s.centreName() == null ? "" : s.centreName()).thenComparing(CourseStudent::matricNumber));
        for (CourseStudent s : list) sb.append(Csv.line(Arrays.asList(s.matricNumber(), s.fullName(), s.centreName() == null ? "" : s.centreName(), ""))).append("\r\n");
        return sb.toString();
    }

    String prefix(UUID examId) {
        return "exam/" + TenantContext.require() + "/exams/" + examId + "/scores";
    }

    public UploadLink uploadLink(CurrentUser cu, UUID examId, UploadIn in) {
        Exam e = ctx(cu, examId).exam();
        requireOpen(e);
        return QuestionImportService.link(storage, clock, prefix(examId), in, Set.of("csv", "xlsx"), MAX_BYTES, "a .csv or .xlsx file");
    }

    Set<String> universityMatrics() {
        Set<String> out = new HashSet<>();
        try {
            for (StudentRef s : peers.roster()) out.add(ScoreRows.normMatric(s.matricNumber()));
        } catch (RuntimeException ignored) { }
        return out;
    }

    public BatchView check(CurrentUser cu, UUID examId, ScoresIn in) {
        ExamSetupService.Ctx c = ctx(cu, examId);
        Exam e = c.exam();
        requireOpen(e);
        List<CourseStudent> list = classList(e);
        List<ScoreRows.Row> raw;
        ScoreBatch b = new ScoreBatch();
        b.setId(UUID.randomUUID());
        b.setExamId(examId);
        if (in != null && in.key() != null && !in.key().isBlank()) {
            String key = in.key().trim();
            if (!key.startsWith(prefix(examId) + "/") || key.contains("..")) throw new ApiException(HttpStatus.BAD_REQUEST, "upload_missing",
                    "We could not find the uploaded file. Upload it again.");
            String name = in.fileName() == null || in.fileName().isBlank() ? key.substring(key.lastIndexOf('/') + 1) : in.fileName().trim();
            raw = ScoreRows.fromSheet(SheetReader.read(name, files.read(key, MAX_BYTES)));
            b.setSource(ScoreBatch.Source.FILE);
            b.setFileKey(key);
            b.setFileName(name.length() > 300 ? name.substring(0, 300) : name);
        } else {
            if (in == null || in.rows() == null || in.rows().isEmpty()) throw ApiException.badRequest("invalid", "Upload the score sheet or type the scores.");
            raw = new ArrayList<>();
            int n = 1;
            for (TypedRow t : in.rows()) {
                n++;
                String rawScore = Boolean.TRUE.equals(t.absent()) ? "ABS" : t.score() == null ? "" : Labels.marks(t.score());
                raw.add(new ScoreRows.Row(n, t.matricNumber(), null, null, null, rawScore, null, false, null, List.of()));
            }
            b.setSource(ScoreBatch.Source.TYPED);
        }
        List<ScoreRows.Row> rows = ScoreRows.check(raw, list, universityMatrics(), e.getTotalMarks(), e.getCourseCode());
        // A typed batch covers one centre: the others are not "missing" from it.
        List<CourseStudent> expected = in != null && in.centreId() != null && b.getSource() == ScoreBatch.Source.TYPED
                ? list.stream().filter(s -> in.centreId().equals(s.centreId())).toList() : list;
        List<ScoreRows.Missing> missing = ScoreRows.missing(rows, expected, Map.of());
        b.setStatus(ScoreBatch.Status.CHECKED);
        b.setRows(JsonText.write(rows));
        b.setMissing(JsonText.write(missing));
        b.setCheckedAt(clock.instant());
        b.setCheckedByName(access.actor(cu).name());
        batches.save(b);
        return view(e, b, rows, missing, null, null);
    }

    ScoreBatch find(UUID examId, UUID batchId) {
        ScoreBatch b = batches.findInTenant(batchId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find those scores."));
        if (!b.getExamId().equals(examId)) throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find those scores.");
        return b;
    }

    public BatchView get(CurrentUser cu, UUID examId, UUID batchId, String status) {
        Exam e = ctx(cu, examId).exam();
        ScoreBatch b = find(examId, batchId);
        return view(e, b, JsonText.read(b.getRows(), ROWS, List.of()), JsonText.read(b.getMissing(), MISSING, List.of()), status, null);
    }

    static BatchView view(Exam e, ScoreBatch b, List<ScoreRows.Row> rows, List<ScoreRows.Missing> missing, String status, String message) {
        int ready = 0, fix = 0, skipped = 0;
        for (ScoreRows.Row r : rows) {
            switch (r.status()) {
                case "READY" -> ready++;
                case "NEEDS_FIXING" -> fix++;
                case "SKIPPED" -> skipped++;
                default -> { }
            }
        }
        String st = status == null || status.isBlank() ? null : status.trim().toUpperCase(Locale.ROOT);
        List<ScoreRows.Row> shown = st == null ? rows : rows.stream().filter(r -> st.equals(r.status())).toList();
        String msg = message != null ? message : ready + " ready" + (fix > 0 ? " · " + fix + " need fixing" : "") + (skipped > 0 ? " · " + skipped + " skipped" : "")
                + (missing.isEmpty() ? "" : " · " + Labels.plural(missing.size(), "registered student has", "registered students have") + " no score");
        return new BatchView(b.getId(), b.getSource().name(), b.getFileName(), b.getStatus().name(), e.getTotalMarks(), rows.size(), ready, fix, skipped,
                missing.size(), shown, missing, msg);
    }

    ScoreBatch editable(Exam e, UUID batchId) {
        requireOpen(e);
        ScoreBatch b = find(e.getId(), batchId);
        if (b.getStatus() == ScoreBatch.Status.CONFIRMED) throw new ApiException(HttpStatus.CONFLICT, "already_added", "These scores have already been added.");
        return b;
    }

    BatchView recheck(Exam e, ScoreBatch b, List<ScoreRows.Row> rows, String message) {
        List<CourseStudent> list = classList(e);
        List<ScoreRows.Row> checked = ScoreRows.check(rows, list, universityMatrics(), e.getTotalMarks(), e.getCourseCode());
        Map<UUID, ScoreRows.Missing> prev = new HashMap<>();
        for (ScoreRows.Missing m : JsonText.read(b.getMissing(), MISSING, List.of())) prev.put(m.studentId(), m);
        Set<UUID> expectedIds = new HashSet<>(prev.keySet());
        for (ScoreRows.Row r : JsonText.read(b.getRows(), ROWS, List.of())) if (r.studentId() != null) expectedIds.add(r.studentId());
        List<CourseStudent> expected = b.getSource() == ScoreBatch.Source.TYPED ? list.stream().filter(s -> expectedIds.contains(s.studentId())).toList() : list;
        List<ScoreRows.Missing> missing = ScoreRows.missing(checked, expected, prev);
        b.setRows(JsonText.write(checked));
        b.setMissing(JsonText.write(missing));
        batches.save(b);
        return view(e, b, checked, missing, null, message);
    }

    public BatchView fixRow(CurrentUser cu, UUID examId, UUID batchId, int row, ScoreRowIn in) {
        Exam e = ctx(cu, examId).exam();
        ScoreBatch b = editable(e, batchId);
        List<ScoreRows.Row> rows = new ArrayList<>(JsonText.read(b.getRows(), ROWS, List.of()));
        int i = indexOf(rows, row);
        ScoreRows.Row old = rows.get(i);
        String raw = in != null && Boolean.TRUE.equals(in.absent()) ? "ABS" : in == null || in.score() == null ? "" : Labels.marks(in.score());
        rows.set(i, new ScoreRows.Row(old.row(), in == null || in.matricNumber() == null ? old.matricNumber() : in.matricNumber().trim(), old.fullName(), null, null,
                raw, null, false, null, List.of()));
        BatchView v = recheck(e, b, rows, null);
        boolean ok = v.rows().stream().anyMatch(r -> r.row() == row && "READY".equals(r.status()));
        return view(e, b, JsonText.read(b.getRows(), ROWS, List.of()), JsonText.read(b.getMissing(), MISSING, List.of()), null,
                ok ? "Row " + row + " is ready" : "Row " + row + " still needs fixing");
    }

    public BatchView skipRow(CurrentUser cu, UUID examId, UUID batchId, int row) {
        Exam e = ctx(cu, examId).exam();
        ScoreBatch b = editable(e, batchId);
        List<ScoreRows.Row> rows = new ArrayList<>(JsonText.read(b.getRows(), ROWS, List.of()));
        int i = indexOf(rows, row);
        ScoreRows.Row r = rows.get(i);
        rows.set(i, new ScoreRows.Row(r.row(), r.matricNumber(), r.fullName(), r.centre(), r.studentId(), r.raw(), r.score(), r.absent(), "SKIPPED", r.problems()));
        return recheck(e, b, rows, "Row " + row + " skipped");
    }

    static int indexOf(List<ScoreRows.Row> rows, int row) {
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).row() == row) return i;
        throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "Row " + row + " is not in this file.");
    }

    public BatchView decide(CurrentUser cu, UUID examId, UUID batchId, UUID studentId, MissingIn in) {
        Exam e = ctx(cu, examId).exam();
        ScoreBatch b = editable(e, batchId);
        List<ScoreRows.Missing> missing = new ArrayList<>(JsonText.read(b.getMissing(), MISSING, List.of()));
        int i = -1;
        for (int k = 0; k < missing.size(); k++) if (missing.get(k).studentId().equals(studentId)) i = k;
        if (i < 0) throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "That student is not on the missing list.");
        String d = in == null || in.decision() == null ? "" : in.decision().trim().toUpperCase(Locale.ROOT);
        if (!Set.of("ABSENT", "INCOMPLETE", "SCORE").contains(d)) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose absent, incomplete or a score.",
                Map.of("decision", "Choose absent, incomplete or a score."));
        Double score = null;
        if (d.equals("SCORE")) {
            score = in.score();
            if (score == null || score < 0 || score > e.getTotalMarks() || Math.abs(score * 2 - Math.rint(score * 2)) > 1e-9) {
                throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Give a score from 0 to " + Labels.marks(e.getTotalMarks()) + ".",
                        Map.of("score", "Give a score from 0 to " + Labels.marks(e.getTotalMarks()) + "."));
            }
        }
        ScoreRows.Missing m = missing.get(i);
        missing.set(i, new ScoreRows.Missing(m.studentId(), m.matricNumber(), m.fullName(), m.centre(), d, score));
        b.setMissing(JsonText.write(missing));
        batches.save(b);
        List<ScoreRows.Row> rows = JsonText.read(b.getRows(), ROWS, List.of());
        return view(e, b, rows, missing, null, m.fullName() + ": " + (d.equals("SCORE") ? Labels.marks(score) + " / " + Labels.marks(e.getTotalMarks()) : d.toLowerCase(Locale.ROOT)));
    }

    public ConfirmResult confirm(CurrentUser cu, UUID examId, UUID batchId) {
        ExamSetupService.Ctx c = ctx(cu, examId);
        Exam e = c.exam();
        ScoreBatch b = editable(e, batchId);
        List<ScoreRows.Row> rows = JsonText.read(b.getRows(), ROWS, List.of());
        List<ScoreRows.Missing> missing = JsonText.read(b.getMissing(), MISSING, List.of());
        long undecided = missing.stream().filter(m -> m.decision() == null).count();
        if (undecided > 0) throw new ApiException(HttpStatus.CONFLICT, "missing_undecided",
                "Choose absent, incomplete or a score for " + Labels.plural(undecided, "student", "students") + ".");
        Map<UUID, CourseStudent> students = results.students(e);
        AuditService.Actor actor = access.actor(cu);
        int[] n = new int[4];
        tx.executeWithoutResult(s -> {
            for (ScoreRows.Row r : rows) {
                if (!"READY".equals(r.status())) {
                    n[3]++;
                    continue;
                }
                if (r.absent()) {
                    results.paper(e, r.studentId(), Result.Status.ABSENT, null, students);
                    n[1]++;
                } else {
                    results.paper(e, r.studentId(), Result.Status.SCORED, r.score(), students);
                    n[0]++;
                }
            }
            for (ScoreRows.Missing m : missing) {
                switch (m.decision()) {
                    case "ABSENT" -> { results.paper(e, m.studentId(), Result.Status.ABSENT, null, students); n[1]++; }
                    case "INCOMPLETE" -> { results.paper(e, m.studentId(), Result.Status.INCOMPLETE, null, students); n[2]++; }
                    default -> { results.paper(e, m.studentId(), Result.Status.SCORED, m.score(), students); n[0]++; }
                }
            }
            b.setStatus(ScoreBatch.Status.CONFIRMED);
            b.setConfirmedAt(clock.instant());
            batches.save(b);
            Exam fresh = exams.findInTenant(examId).orElseThrow();
            if (fresh.getStatus() == Exam.Status.PUBLISHED) fresh.setStatus(Exam.Status.MARKING);
            exams.save(fresh);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "EXAM_SCORES_ADDED", "exam", examId,
                    "Added " + e.getCourseCode() + " paper scores" + (b.getFileName() == null ? " (typed)" : " from " + b.getFileName()) + ": " + n[0] + " scores, "
                            + n[1] + " absent, " + n[2] + " incomplete, " + n[3] + " rows skipped", null,
                    Map.of("scores", n[0], "absent", n[1], "incomplete", n[2], "skipped", n[3])));
        });
        String msg = Labels.plural(n[0], "score", "scores") + " added · " + n[1] + " absent · " + n[2] + " incomplete";
        return new ConfirmResult(n[0], n[1], n[2], n[3], students.size(), msg);
    }
}
