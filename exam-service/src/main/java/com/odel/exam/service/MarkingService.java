package com.odel.exam.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.tenancy.TenantContext;
import com.odel.exam.config.ExamProperties;
import com.odel.exam.dto.BankDtos.CourseView;
import com.odel.exam.dto.ExamDtos.SemesterRef;
import com.odel.exam.dto.MarkingDtos.*;
import com.odel.exam.dto.PeerDtos.CourseStudent;
import com.odel.exam.dto.PeerDtos.SemesterItem;
import com.odel.exam.dto.PeerDtos.TaughtCourse;
import com.odel.exam.entity.*;
import com.odel.exam.repository.*;
import com.odel.exam.service.AccessService.Level;
import com.odel.exam.service.Model.GuidePoint;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/** Marking progress (XO-09), the lecturer's scripts (LX-01) and theory marking (LX-02), marking complete, reminders, results. */
@Service
public class MarkingService {
    private final ExamSetupService setup;
    private final ExamRepository exams;
    private final SubmissionRepository submissions;
    private final TheoryAnswerRepository answers;
    private final ResultRepository resultRepo;
    private final ResultService results;
    private final PaperService paperService;
    private final Directory directory;
    private final AccessService access;
    private final AuditService audit;
    private final Notifier notifier;
    private final ExamProperties props;
    private final TransactionTemplate tx;
    private final Clock clock;

    public MarkingService(ExamSetupService setup, ExamRepository exams, SubmissionRepository submissions, TheoryAnswerRepository answers,
                          ResultRepository resultRepo, ResultService results, PaperService paperService, Directory directory, AccessService access,
                          AuditService audit, Notifier notifier, ExamProperties props, TransactionTemplate tx, Clock clock) {
        this.setup = setup;
        this.exams = exams;
        this.submissions = submissions;
        this.answers = answers;
        this.resultRepo = resultRepo;
        this.results = results;
        this.paperService = paperService;
        this.directory = directory;
        this.access = access;
        this.audit = audit;
        this.notifier = notifier;
        this.props = props;
        this.tx = tx;
        this.clock = clock;
    }

    static CourseView course(Exam e) {
        return new CourseView(e.getCourseId(), e.getCourseCode(), e.getCourseTitle());
    }

    // ---- XO-09

    public Progress progress(CurrentUser cu, UUID semesterId) {
        access.requireStaff(cu);
        SemesterItem sem = directory.require(semesterId);
        Map<UUID, TaughtCourse> taught = directory.taught(sem.sessionId()).stream().collect(Collectors.toMap(t -> t.course().id(), t -> t, (a, b) -> a));
        Map<UUID, long[]> theory = setup.theoryCounts(sem.id());
        Map<UUID, Long> resultCounts = setup.resultCounts(sem.id());
        long sat = 0, scheduled = 0, scripts = 0, thMarked = 0, thTotal = 0, paperIn = 0, paperTotal = 0;
        List<ProgressRow> rows = new ArrayList<>();
        for (Exam e : exams.forSemester(sem.id())) {
            TaughtCourse t = taught.get(e.getCourseId());
            if (t == null || !access.sees(cu, t) || e.getStatus() == Exam.Status.DRAFT) continue;
            scheduled++;
            boolean cbt = e.getMode() == Exam.Mode.CBT;
            long subs = cbt ? submissions.countForExam(e.getId()) : 0;
            long res = resultCounts.getOrDefault(e.getId(), 0L);
            long[] th = theory.getOrDefault(e.getId(), new long[]{0, 0});
            if (cbt ? subs > 0 : res > 0) sat++;
            String lecturer = t.lecturerId() == null ? null : access.actorName(t.lecturerId());
            String status, statusLabel, theoryLabel = null, paperLabel = null;
            if (cbt) {
                scripts += subs;
                thMarked += th[1];
                thTotal += th[0];
                long scriptsDone = scriptsFullyMarked(e);
                theoryLabel = PaperService.theoryIds(e).isEmpty() ? "No theory" : scriptsDone + " of " + subs + " scripts";
            } else {
                paperTotal++;
                if (res > 0) paperIn++;
                paperLabel = res > 0 ? res + " scores in" : e.getScoresDueOn() == null ? "Upload due" : "Upload due " + Labels.shortDay(e.getScoresDueOn());
            }
            status = e.getStatus().name();
            statusLabel = e.getStatus() == Exam.Status.MARKED ? "Done" : !cbt && res == 0 ? paperLabel : subs == 0 && cbt ? "Not sat yet" : "After marking";
            rows.add(new ProgressRow(e.getId(), course(e), e.getMode().name(), cbt ? "CBT" : "Paper", cbt ? subs : res, cbt ? subs + " marked" : "—",
                    theoryLabel, th[1], th[0], cbt ? null : paperLabel, status, statusLabel, lecturer,
                    e.getStatus() != Exam.Status.MARKED && access.level(cu, t) == Level.MANAGE && t.lecturerId() != null));
        }
        int thPct = thTotal == 0 ? 100 : (int) Math.floor(100.0 * thMarked / thTotal);
        ProgressCards cards = new ProgressCards(sat, scheduled, 100, scripts, thPct, thMarked, thTotal, paperIn, paperTotal, paperTotal - paperIn);
        return new Progress(new SemesterRef(sem.id(), Directory.semesterLabel(sem)), cards, rows);
    }

    long scriptsFullyMarked(Exam e) {
        Map<UUID, Boolean> done = new HashMap<>();
        for (Submission s : submissions.forExam(e.getId())) done.put(s.getId(), true);
        for (TheoryAnswer a : answers.forExam(e.getId())) if (a.getMarks() == null) done.put(a.getSubmissionId(), false);
        return done.values().stream().filter(Boolean::booleanValue).count();
    }

    // ---- LX-01

    ExamSetupService.Ctx markerCtx(CurrentUser cu, UUID examId) {
        ExamSetupService.Ctx c = setup.ctx(cu, examId);
        if (c.exam().getStatus() == Exam.Status.DRAFT) throw new ApiException(HttpStatus.CONFLICT, "not_published", "The exam is not published yet.");
        return c;
    }

    record TheoryQ(UUID id, int number, String text, double marks, List<GuidePoint> guide) {}

    List<TheoryQ> theoryQuestions(Exam e) {
        Map<UUID, PoolQuestion> pool = new HashMap<>();
        for (PoolQuestion p : paperService.poolFor(e)) pool.put(p.getQuestionId(), p);
        int objective = PaperService.rules(e).stream().mapToInt(Model.Rule::total).sum();
        List<TheoryQ> out = new ArrayList<>();
        int n = objective + 1;
        for (UUID id : PaperService.theoryIds(e)) {
            PoolQuestion p = pool.get(id);
            if (p == null) continue;
            out.add(new TheoryQ(id, n++, p.getText(), p.getMarks(), JsonText.list(p.getMarkingGuide(), GuidePoint.class)));
        }
        return out;
    }

    static String title(String text) {
        String t = text.replaceAll("\\s+", " ").trim();
        int dot = t.indexOf('.');
        if (dot > 10 && dot < 70) t = t.substring(0, dot);
        return t.length() > 70 ? t.substring(0, 67) + "…" : t;
    }

    public ExamMarking marking(CurrentUser cu, UUID examId) {
        ExamSetupService.Ctx c = markerCtx(cu, examId);
        Exam e = c.exam();
        List<Submission> subs = submissions.forExam(e.getId());
        List<TheoryAnswer> all = answers.forExam(e.getId());
        int registered = setup.candidates(e);
        long absent = resultRepo.forExam(e.getId()).stream().filter(r -> r.getStatus() == Result.Status.ABSENT).count();
        Double avg = subs.isEmpty() ? null : Math.round(subs.stream().mapToDouble(Submission::getObjectiveScore).average().orElse(0) * 10) / 10.0;
        double objMax = subs.isEmpty() ? 0 : subs.get(0).getObjectiveMax();
        List<TheoryQuestionProgress> qs = new ArrayList<>();
        for (TheoryQ q : theoryQuestions(e)) {
            List<TheoryAnswer> mine = all.stream().filter(a -> a.getQuestionId().equals(q.id())).toList();
            List<Double> marked = mine.stream().map(TheoryAnswer::getMarks).filter(Objects::nonNull).toList();
            Double qa = marked.isEmpty() ? null : Math.round(marked.stream().mapToDouble(Double::doubleValue).average().orElse(0) * 10) / 10.0;
            String t = title(q.text());
            qs.add(new TheoryQuestionProgress(q.id(), q.number(), t, q.marks(), mine.size(), marked.size(), qa,
                    "Q" + q.number() + " · " + t + " (" + Labels.marks(q.marks()) + ")"));
        }
        long markedCount = all.stream().filter(a -> a.getMarks() != null).count();
        boolean complete = e.getStatus() == Exam.Status.MARKED;
        boolean canComplete = !complete && !subs.isEmpty() && markedCount == all.size() && (c.level() == Level.LECTURE || c.admin());
        return new ExamMarking(new ExamSummary(e.getId(), course(e), e.getMode().name(), e.getStatus().name(), e.getTitle(), e.getTotalMarks()),
                subs.size(), registered, absent, new ObjectivePart(subs.isEmpty() ? "WAITING" : "MARKED", avg, objMax),
                new TheoryPart(markedCount, all.size(), e.getTheoryAnswerCount(), qs), e.getScoresDueOn(), Labels.day(e.getScoresDueOn()), canComplete, complete);
    }

    // ---- LX-02

    TheoryQ question(Exam e, UUID questionId) {
        return theoryQuestions(e).stream().filter(q -> q.id().equals(questionId)).findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "That question is not a theory question of this exam."));
    }

    Script script(Exam e, TheoryQ q, List<TheoryAnswer> list, TheoryAnswer a) {
        int pos = list.indexOf(a) + 1;
        MarkView mv = a.getMarks() == null ? null : new MarkView(a.getMarks(), a.getPoints() == null ? null : JsonText.list(a.getPoints(), Double.class),
                a.getComment(), a.getMarkedByName(), a.getMarkedAt());
        return new Script(a.getSubmissionId(), a.getCandidateCode(), pos, list.size(), "Q" + q.number() + " · script " + pos + " of " + list.size(),
                new ScriptQuestion(q.id(), q.number(), q.text(), q.marks(), q.guide()), a.getText(), a.getWordCount(), mv);
    }

    public NextScript next(CurrentUser cu, UUID examId, UUID questionId, UUID after) {
        ExamSetupService.Ctx c = markerCtx(cu, examId);
        access.mark(cu, c.course());
        TheoryQ q = question(c.exam(), questionId);
        List<TheoryAnswer> list = answers.forQuestion(examId, questionId);
        TheoryAnswer n = nextUnmarked(list, after);
        if (n == null) return new NextScript(null, list.isEmpty() ? "Nobody answered Q" + q.number() + "." : "Every answer to Q" + q.number() + " is marked.");
        return new NextScript(script(c.exam(), q, list, n), null);
    }

    static TheoryAnswer nextUnmarked(List<TheoryAnswer> list, UUID after) {
        int start = 0;
        if (after != null) for (int i = 0; i < list.size(); i++) if (list.get(i).getSubmissionId().equals(after)) { start = i + 1; break; }
        for (int k = 0; k < list.size(); k++) {
            TheoryAnswer a = list.get((start + k) % list.size());
            if (a.getMarks() == null) return a;
        }
        return null;
    }

    public Script script(CurrentUser cu, UUID examId, UUID questionId, UUID submissionId) {
        ExamSetupService.Ctx c = markerCtx(cu, examId);
        access.mark(cu, c.course());
        TheoryQ q = question(c.exam(), questionId);
        List<TheoryAnswer> list = answers.forQuestion(examId, questionId);
        TheoryAnswer a = list.stream().filter(x -> x.getSubmissionId().equals(submissionId)).findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "That script has no answer to this question."));
        return script(c.exam(), q, list, a);
    }

    public Marked mark(CurrentUser cu, UUID examId, UUID questionId, UUID submissionId, MarkIn in) {
        ExamSetupService.Ctx c = markerCtx(cu, examId);
        access.mark(cu, c.course());
        Exam e = c.exam();
        if (e.getStatus() == Exam.Status.MARKED) throw new ApiException(HttpStatus.CONFLICT, "marking_complete",
                "Marking is complete. A change now goes through a result change request.");
        TheoryQ q = question(e, questionId);
        Map<String, String> f = new LinkedHashMap<>();
        Double marks = in == null ? null : in.marks();
        if (marks == null || marks < 0 || marks > q.marks() || Math.abs(marks * 2 - Math.rint(marks * 2)) > 1e-9) {
            f.put("marks", "Give a mark from 0 to " + Labels.marks(q.marks()) + " (halves allowed).");
        }
        List<Double> points = in == null || in.points() == null || in.points().isEmpty() ? null : in.points();
        if (points != null && f.isEmpty()) {
            if (points.size() != q.guide().size()) f.put("points", "Give a mark for each of the " + q.guide().size() + " points of the marking guide.");
            else {
                double sum = 0;
                for (int i = 0; i < points.size(); i++) {
                    Double p = points.get(i);
                    if (p == null || p < 0 || p > q.guide().get(i).marks()) {
                        f.put("points", "“" + q.guide().get(i).point() + "” is worth 0 to " + Labels.marks(q.guide().get(i).marks()) + ".");
                        break;
                    }
                    sum += p;
                }
                if (!f.containsKey("points") && Math.abs(sum - marks) > 1e-9) f.put("points", "The points add up to " + Labels.marks(sum) + ", not " + Labels.marks(marks) + ".");
            }
        }
        String comment = in == null || in.comment() == null || in.comment().isBlank() ? null : in.comment().trim();
        if (comment != null && comment.length() > 1000) f.put("comment", "Keep the comment under 1,000 characters.");
        if (!f.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", f.values().iterator().next(), f);
        TheoryAnswer a = answers.find(submissionId, questionId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "That script has no answer to this question."));
        AuditService.Actor actor = access.actor(cu);
        Map<UUID, CourseStudent> students = results.students(e);
        tx.executeWithoutResult(s -> {
            boolean firstOfScript = answers.forSubmission(submissionId).stream().allMatch(x -> x.getMarks() == null);
            a.setMarks(marks);
            a.setPoints(points == null ? null : JsonText.write(points));
            a.setComment(comment);
            a.setMarkedBy(cu.userId());
            a.setMarkedByName(actor.name());
            a.setMarkedAt(clock.instant());
            answers.save(a);
            answers.flush();
            Submission sub = submissions.findInTenant(submissionId).orElseThrow();
            results.fromSubmission(e, sub, students);
            if (firstOfScript) audit.record(new AuditService.Entry(TenantContext.require(), actor, "EXAM_THEORY_MARKED", "submission", submissionId,
                    "Started marking " + e.getCourseCode() + " script " + a.getCandidateCode(), null, null));
        });
        List<TheoryAnswer> list = answers.forQuestion(examId, questionId);
        TheoryAnswer saved = list.stream().filter(x -> x.getId().equals(a.getId())).findFirst().orElse(a);
        TheoryAnswer n = nextUnmarked(list, submissionId);
        return new Marked(script(e, q, list, saved), n == null ? null : script(e, q, list, n));
    }

    // ---- complete, remind

    public com.odel.exam.dto.ExamDtos.ExamView complete(CurrentUser cu, UUID examId) {
        ExamSetupService.Ctx c = markerCtx(cu, examId);
        access.mark(cu, c.course());
        Exam e = c.exam();
        if (e.getStatus() == Exam.Status.MARKED) throw new ApiException(HttpStatus.CONFLICT, "marking_complete", "Marking is already complete.");
        if (e.getMode() == Exam.Mode.CBT) {
            if (submissions.countForExam(examId) == 0) throw new ApiException(HttpStatus.CONFLICT, "no_scripts", "No candidate has submitted this exam yet.");
            List<TheoryAnswer> unmarked = answers.forExam(examId).stream().filter(a -> a.getMarks() == null).toList();
            if (!unmarked.isEmpty()) {
                Map<UUID, Long> byQ = unmarked.stream().collect(Collectors.groupingBy(TheoryAnswer::getQuestionId, Collectors.counting()));
                var worst = byQ.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow();
                int number = theoryQuestions(e).stream().filter(q -> q.id().equals(worst.getKey())).map(TheoryQ::number).findFirst().orElse(0);
                throw new ApiException(HttpStatus.CONFLICT, "theory_unmarked", Labels.plural(worst.getValue(), "answer", "answers") + " to Q" + number
                        + (worst.getValue() == 1 ? " is" : " are") + " not marked yet." + (byQ.size() > 1 ? " " + unmarked.size() + " in all." : ""));
            }
        } else if (resultRepo.forExam(examId).isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "no_scores", "Add the paper scores first.");
        }
        AuditService.Actor actor = access.actor(cu);
        tx.executeWithoutResult(s -> {
            for (Result r : resultRepo.forExam(examId)) {
                r.setFinalResult(true);
                r.setUpdatedAt(clock.instant());
                resultRepo.save(r);
            }
            e.setStatus(Exam.Status.MARKED);
            e.setMarkedAt(clock.instant());
            e.setMarkedByName(actor.name());
            exams.save(e);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "EXAM_MARKING_COMPLETED", "exam", examId,
                    "Completed marking of the " + e.getCourseCode() + " exam", null, null));
        });
        UUID officer = c.course().examOfficerId() != null ? c.course().examOfficerId() : notifier.firstAdmin();
        long n = resultRepo.forExam(examId).size();
        notifier.toStaff(officer, "exam.marking_done", Map.of("courseCode", e.getCourseCode(), "courseTitle", e.getCourseTitle(), "by", actor.name(),
                "results", n), Notifier.markingLink(examId));
        return setup.view(setup.ctx(cu, examId), "Marking complete · " + e.getCourseCode() + " results are ready");
    }

    public Reminded remind(CurrentUser cu, UUID examId) {
        ExamSetupService.Ctx c = markerCtx(cu, examId);
        access.manage(cu, c.course());
        Exam e = c.exam();
        if (e.getStatus() == Exam.Status.MARKED) throw new ApiException(HttpStatus.CONFLICT, "marking_complete", "Marking is already complete.");
        UUID lecturer = c.course().lecturerId();
        if (lecturer == null) throw new ApiException(HttpStatus.CONFLICT, "no_lecturer", e.getCourseCode() + " has no lecturer on Staffing. Name one first.");
        Instant now = clock.instant();
        if (e.getRemindedAt() != null && e.getRemindedAt().plus(Duration.ofHours(1)).isAfter(now)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "too_soon", "The lecturer was reminded less than an hour ago. Try again later.");
        }
        boolean ok = e.getMode() == Exam.Mode.CBT ? scriptsReady(e, lecturer, true)
                : notifier.toStaff(lecturer, "exam.scores_due", ExamSetupService.scoresDueVars(e, setup.candidates(e), true), Notifier.scoresLink(examId));
        if (!ok) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "not_sent", "The reminder could not be sent. Try again in a minute.");
        AuditService.Actor actor = access.actor(cu);
        String name = access.actorName(lecturer);
        tx.executeWithoutResult(s -> {
            e.setRemindedAt(now);
            exams.save(e);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "EXAM_LECTURER_REMINDED", "exam", examId,
                    "Reminded " + name + " about the " + e.getCourseCode() + " " + (e.getMode() == Exam.Mode.CBT ? "theory marking" : "paper scores"), null, null));
        });
        return new Reminded((name == null ? "The lecturer" : name) + " reminded");
    }

    /** "CSC 201 theory scripts ready to mark": to the lecturer (the job, or Remind). */
    public boolean scriptsReady(Exam e, UUID lecturer, boolean reminder) {
        long scripts = submissions.countForExam(e.getId());
        int registered = setup.candidates(e);
        List<TheoryQ> qs = theoryQuestions(e);
        String range = qs.isEmpty() ? "" : qs.size() == 1 ? "Q" + qs.get(0).number() : "Q" + qs.get(0).number() + "–Q" + qs.get(qs.size() - 1).number();
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("courseCode", e.getCourseCode());
        v.put("courseTitle", e.getCourseTitle());
        v.put("scripts", scripts);
        v.put("registered", registered);
        v.put("absent", Math.max(0, registered - scripts));
        v.put("questions", range);
        v.put("due", e.getScoresDueOn() == null ? "as soon as you can" : "by " + Labels.day(e.getScoresDueOn()));
        v.put("reminder", reminder ? "A reminder from the exams unit. " : "");
        return notifier.toStaff(lecturer, "exam.scripts_ready", v, Notifier.markingLink(e.getId()));
    }

    // ---- results

    public ResultList results(CurrentUser cu, UUID examId, String q, String status) {
        ExamSetupService.Ctx c = markerCtx(cu, examId);
        Exam e = c.exam();
        if (c.level() == Level.LECTURE && e.getStatus() != Exam.Status.MARKED) throw new ApiException(HttpStatus.FORBIDDEN, "names_hidden",
                "Names show once marking is complete. Mark every script, then submit.");
        if (c.level() == Level.READ) throw AccessService.readOnly();
        String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        String st = status == null || status.isBlank() ? null : status.trim().toUpperCase(Locale.ROOT);
        List<Result> all = resultRepo.forExam(examId);
        Map<String, Long> counts = new LinkedHashMap<>();
        counts.put("all", (long) all.size());
        for (Result.Status s : Result.Status.values()) counts.put(s.name(), all.stream().filter(r -> r.getStatus() == s).count());
        List<ResultRow> rows = all.stream()
                .filter(r -> st == null || r.getStatus().name().equals(st))
                .filter(r -> needle.isEmpty() || (r.getMatricNumber() != null && r.getMatricNumber().toLowerCase(Locale.ROOT).contains(needle))
                        || (r.getFullName() != null && r.getFullName().toLowerCase(Locale.ROOT).contains(needle)))
                .map(MarkingService::row).toList();
        return new ResultList(rows, counts);
    }

    static ResultRow row(Result r) {
        return new ResultRow(r.getStudentId(), r.getMatricNumber(), r.getFullName(), r.getCentreName(), r.getStatus().name(), r.getObjective(), r.getTheory(),
                r.getScore(), r.getMaxScore(), r.getSource().name(), r.isFinalResult());
    }

    public String resultsCsv(CurrentUser cu, UUID examId) {
        StringBuilder sb = new StringBuilder("matric_number,full_name,centre,status,objective,theory,score,max_score\r\n");
        for (ResultRow r : results(cu, examId, null, null).items()) {
            sb.append(com.odel.common.files.Csv.line(Arrays.asList(nz(r.matricNumber()), nz(r.fullName()), nz(r.centre()), r.status(), num(r.objective()),
                    num(r.theory()), num(r.score()), Labels.marks(r.maxScore())))).append("\r\n");
        }
        return sb.toString();
    }

    static String nz(String s) {
        return s == null ? "" : s;
    }

    static String num(Double d) {
        return d == null ? "" : Labels.marks(d);
    }

    // ---- the scripts-ready job

    public int scriptsReadyJob(int afterMinutes) {
        Instant cutoff = clock.instant().minus(Duration.ofMinutes(afterMinutes));
        int sent = 0;
        for (Exam e : exams.findAll()) {
            if (e.getMode() != Exam.Mode.CBT || e.getStatus() != Exam.Status.MARKING || e.getScriptsToldAt() != null) continue;
            if (e.getLastSubmissionAt() == null || e.getLastSubmissionAt().isAfter(cutoff) || PaperService.theoryIds(e).isEmpty()) continue;
            TaughtCourse t;
            try {
                t = directory.course(e.getSessionId(), e.getCourseId());
            } catch (RuntimeException ex) {
                continue;
            }
            if (t.lecturerId() == null || !scriptsReady(e, t.lecturerId(), false)) continue;
            e.setScriptsToldAt(clock.instant());
            exams.save(e);
            sent++;
        }
        return sent;
    }
}
