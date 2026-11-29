package com.odel.exam.service;

import com.odel.common.ApiException;
import com.odel.exam.dto.MarkingDtos.*;
import com.odel.exam.dto.PeerDtos.CourseStudent;
import com.odel.exam.entity.*;
import com.odel.exam.repository.*;
import com.odel.exam.service.Model.Answer;
import com.odel.exam.service.Model.Option;
import com.odel.exam.service.Model.PaperItem;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.*;

/**
 * cbt-service hands over a candidate's final answers (idempotent by attempt): objective answers are marked at once, theory answers wait
 * for the lecturer under a candidate code. Submissions of one exam are taken one at a time (a short lock), so replays, races and the
 * candidate codes stay right under load.
 */
@Service
public class SubmissionService {
    private final ExamRepository exams;
    private final PaperRepository papers;
    private final SubmissionRepository submissions;
    private final TheoryAnswerRepository theory;
    private final PaperService paperService;
    private final ResultService results;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final SplittableRandom codes = new SplittableRandom();

    public SubmissionService(ExamRepository exams, PaperRepository papers, SubmissionRepository submissions, TheoryAnswerRepository theory,
                             PaperService paperService, ResultService results, JdbcTemplate jdbc, TransactionTemplate tx, Clock clock) {
        this.exams = exams;
        this.papers = papers;
        this.submissions = submissions;
        this.theory = theory;
        this.paperService = paperService;
        this.results = results;
        this.jdbc = jdbc;
        this.tx = tx;
        this.clock = clock;
    }

    /** The answers in a fixed order (by question, options sorted, text trimmed): equal answers give the same hash. */
    static List<Answer> canonical(List<Answer> in) {
        Map<UUID, Answer> by = new TreeMap<>();
        if (in != null) for (Answer a : in) {
            if (a == null || a.questionId() == null) continue;
            List<String> opts = a.optionIds() == null ? List.of() : a.optionIds().stream().filter(Objects::nonNull).distinct().sorted().toList();
            String text = a.text() == null || a.text().isBlank() ? null : a.text().strip();
            if (text != null && text.length() > 50_000) text = text.substring(0, 50_000);
            by.put(a.questionId(), new Answer(a.questionId(), opts, text));
        }
        return new ArrayList<>(by.values());
    }

    record Marking(double objective, double max, List<TheoryAnswer> theory, int counted, int ignored) {}

    /** Marks the objective answers against the frozen questions and collects the written ones. */
    static Marking mark(List<PaperItem> items, Map<UUID, PoolQuestion> pool, List<Answer> answers) {
        Map<UUID, Answer> byQ = new HashMap<>();
        for (Answer a : answers) byQ.put(a.questionId(), a);
        Set<UUID> onPaper = new HashSet<>();
        double score = 0, max = 0;
        int counted = 0;
        List<TheoryAnswer> written = new ArrayList<>();
        for (PaperItem it : items) {
            onPaper.add(it.q());
            PoolQuestion p = pool.get(it.q());
            if (p == null) continue;
            Answer a = byQ.get(it.q());
            if ("A".equals(it.s())) {
                max += p.getMarks();
                List<String> correct = JsonText.list(p.getOptions(), Option.class).stream().filter(Option::correct).map(Option::id).toList();
                if (a != null && !a.optionIds().isEmpty()) counted++;
                if (a != null && Marker.right(correct, a.optionIds())) score += p.getMarks();
            } else if (a != null && a.text() != null) {
                counted++;
                TheoryAnswer t = new TheoryAnswer();
                t.setQuestionId(it.q());
                t.setText(a.text());
                t.setWordCount(Marker.words(a.text()));
                written.add(t);
            }
        }
        int ignored = (int) answers.stream().filter(a -> !onPaper.contains(a.questionId())).count();
        return new Marking(score, max, written, counted, ignored);
    }

    public SubmissionResult submit(SubmissionIn in) {
        if (in == null || in.attemptId() == null || in.examId() == null || in.studentId() == null || in.paperId() == null) {
            throw ApiException.badRequest("invalid", "attemptId, examId, studentId and paperId are required.");
        }
        Exam exam = exams.findInTenant(in.examId()).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that exam."));
        if (exam.getMode() != Exam.Mode.CBT) throw new ApiException(HttpStatus.CONFLICT, "not_cbt", "This is a paper exam: its scores are uploaded.");
        if (exam.getStatus() == Exam.Status.DRAFT) throw new ApiException(HttpStatus.CONFLICT, "not_published", "The exam is not published.");
        List<Answer> answers = canonical(in.answers());
        String hash = PaperDrawer.sha256(JsonText.write(answers));
        List<PoolQuestion> list = paperService.poolFor(exam);
        Map<UUID, PoolQuestion> pool = new HashMap<>();
        for (PoolQuestion p : list) pool.put(p.getQuestionId(), p);
        Map<UUID, CourseStudent> students = results.students(exam);
        return tx.execute(s -> {
            jdbc.queryForObject("select pg_advisory_xact_lock(?)", Object.class, exam.getId().getMostSignificantBits() ^ exam.getId().getLeastSignificantBits());
            Exam e = exams.findInTenant(exam.getId()).orElseThrow();
            Instant now = clock.instant();
            Optional<Submission> byAttempt = submissions.byAttempt(in.attemptId());
            if (byAttempt.isPresent()) {
                Submission sub = byAttempt.get();
                if (!sub.getExamId().equals(e.getId()) || !sub.getStudentId().equals(in.studentId())) {
                    throw new ApiException(HttpStatus.CONFLICT, "attempt_mismatch", "This attempt belongs to another exam or candidate.");
                }
                if (sub.getAnswersHash().equals(hash)) return result(sub, true, false, 0);
                if (theory.forSubmission(sub.getId()).stream().anyMatch(a -> a.getMarks() != null)) {
                    throw new ApiException(HttpStatus.CONFLICT, "marking_started", "The lecturer has started marking this script; its answers cannot change now.");
                }
                Paper paper = papers.findInTenant(sub.getPaperId()).orElseThrow();
                Marking m = mark(JsonText.list(paper.getContent(), PaperItem.class), pool, answers);
                theory.deleteForSubmission(sub.getId());
                theory.flush();
                sub.setAnswers(JsonText.write(answers));
                sub.setAnswersHash(hash);
                sub.setAnswerCount(m.counted());
                sub.setObjectiveScore(m.objective());
                sub.setObjectiveMax(m.max());
                sub.setTheoryAnswered(m.theory().size());
                sub.setRevisedAt(now);
                if (in.late() != null) sub.setLate(sub.isLate() || in.late());
                if (in.reason() != null) sub.setReason(trim(in.reason(), 30));
                submissions.save(sub);
                saveTheory(e, sub, m.theory());
                results.fromSubmission(e, sub, students);
                e.setLastSubmissionAt(now);
                exams.save(e);
                return result(sub, false, true, m.ignored());
            }
            if (submissions.byStudent(e.getId(), in.studentId()).isPresent()) {
                throw new ApiException(HttpStatus.CONFLICT, "already_submitted", "This candidate has already submitted the " + e.getCourseCode() + " exam.");
            }
            Paper paper = papers.findInTenant(in.paperId()).orElse(null);
            if (paper == null || !paper.getExamId().equals(e.getId()) || !paper.getStudentId().equals(in.studentId())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "wrong_paper", "This paper is not the candidate's paper for this exam.");
            }
            Marking m = mark(JsonText.list(paper.getContent(), PaperItem.class), pool, answers);
            Set<String> used = new HashSet<>(submissions.codes(e.getId()));
            Submission sub = new Submission();
            sub.setId(UUID.randomUUID());
            sub.setExamId(e.getId());
            sub.setStudentId(in.studentId());
            sub.setPaperId(paper.getId());
            sub.setAttemptId(in.attemptId());
            sub.setAnswers(JsonText.write(answers));
            sub.setAnswersHash(hash);
            sub.setAnswerCount(m.counted());
            sub.setSubmittedAt(in.submittedAt() == null ? now : in.submittedAt());
            sub.setReceivedAt(now);
            sub.setLate(Boolean.TRUE.equals(in.late()));
            sub.setReason(in.reason() == null ? null : trim(in.reason(), 30));
            sub.setObjectiveScore(m.objective());
            sub.setObjectiveMax(m.max());
            sub.setTheoryAnswered(m.theory().size());
            synchronized (codes) {
                sub.setCandidateCode(Marker.candidateCode(used, codes));
            }
            submissions.save(sub);
            saveTheory(e, sub, m.theory());
            results.fromSubmission(e, sub, students);
            if (e.getStatus() == Exam.Status.PUBLISHED) e.setStatus(Exam.Status.MARKING);
            e.setLastSubmissionAt(now);
            exams.save(e);
            return result(sub, false, false, m.ignored());
        });
    }

    void saveTheory(Exam e, Submission sub, List<TheoryAnswer> written) {
        for (TheoryAnswer t : written) {
            t.setId(UUID.randomUUID());
            t.setExamId(e.getId());
            t.setSubmissionId(sub.getId());
            t.setCandidateCode(sub.getCandidateCode());
            theory.save(t);
        }
    }

    static String trim(String s, int n) {
        return s.length() > n ? s.substring(0, n) : s;
    }

    SubmissionResult result(Submission sub, boolean duplicate, boolean revised, int ignored) {
        boolean waiting = sub.getTheoryAnswered() > 0 && theory.forSubmission(sub.getId()).stream().anyMatch(a -> a.getMarks() == null);
        return new SubmissionResult(sub.getId(), sub.getAttemptId(), waiting ? "AWAITING_THEORY" : "MARKED", sub.getObjectiveScore(), sub.getObjectiveMax(),
                sub.getTheoryAnswered(), duplicate, revised, sub.getAnswerCount(), ignored);
    }

    /** No-shows when a sitting ends (cbt-service): ABSENT until a submission arrives. */
    public AbsencesResult absences(AbsencesIn in) {
        if (in == null || in.examId() == null) throw ApiException.badRequest("invalid", "examId is required.");
        Exam e = exams.findInTenant(in.examId()).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that exam."));
        Map<UUID, CourseStudent> students = results.students(e);
        List<UUID> ids = in.studentIds() == null ? List.of() : in.studentIds().stream().filter(Objects::nonNull).distinct().toList();
        int[] n = new int[2];
        tx.executeWithoutResult(s -> {
            for (UUID id : ids) {
                if (submissions.byStudent(e.getId(), id).isPresent()) {
                    n[1]++;
                    continue;
                }
                results.absent(e, id, students);
                n[0]++;
            }
        });
        return new AbsencesResult(n[0], n[1]);
    }
}
