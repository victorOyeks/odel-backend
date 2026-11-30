package com.odel.assessment.service;

import com.odel.assessment.entity.*;
import com.odel.assessment.repository.AttemptRepository;
import com.odel.assessment.repository.ExtensionRepository;
import com.odel.assessment.repository.SubmissionRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/**
 * Each student's mark on each assessment, and what it counts for in the coursework (CA). Used by the gradebook (staff), the CA sent
 * to the score sheet and the student's "My coursework". Three queries for any number of students.
 *
 * Rules: a quiz counts its best submitted attempt; an assignment counts its mark once released. Missing work counts 0 once the
 * assessment has closed ("Not submitted" / "Not attempted"); work not yet marked or released counts 0 for now and says so.
 */
@Service
public class CourseworkMarks {
    private final AttemptRepository attempts;
    private final SubmissionRepository submissions;
    private final ExtensionRepository extensions;

    public CourseworkMarks(AttemptRepository attempts, SubmissionRepository submissions, ExtensionRepository extensions) {
        this.attempts = attempts;
        this.submissions = submissions;
        this.extensions = extensions;
    }

    /** mark: what is shown (null for nothing yet); counts: what it adds to the CA; tag: a short note or null. */
    public record Cell(UUID assessmentId, BigDecimal mark, BigDecimal counts, String tag) {}

    /** Everything one student has on one assessment, loaded in bulk. */
    record Work(Attempt bestAttempt, Submission submission, Extension extension) {}

    /** student → assessment → cell. forStudent hides marks not yet released to her. */
    public Map<UUID, Map<UUID, Cell>> cells(List<Assessment> columns, Collection<UUID> studentIds, Instant now, boolean forStudent) {
        Map<UUID, Map<UUID, Cell>> out = new HashMap<>();
        if (columns.isEmpty() || studentIds.isEmpty()) {
            return out;
        }
        Map<String, Work> work = loadWork(columns, studentIds);
        for (UUID studentId : studentIds) {
            Map<UUID, Cell> row = new HashMap<>();
            for (Assessment assessment : columns) {
                Work found = work.getOrDefault(key(assessment.getId(), studentId), new Work(null, null, null));
                Cell cell;
                if (assessment.isQuiz()) {
                    cell = quizCell(assessment, found.bestAttempt(), now, forStudent);
                } else {
                    cell = assignmentCell(assessment, found.submission(), found.extension(), now, forStudent);
                }
                row.put(assessment.getId(), cell);
            }
            out.put(studentId, row);
        }
        return out;
    }

    private Map<String, Work> loadWork(List<Assessment> columns, Collection<UUID> studentIds) {
        List<UUID> assessmentIds = new ArrayList<>();
        for (Assessment assessment : columns) {
            assessmentIds.add(assessment.getId());
        }
        Map<String, Attempt> best = new HashMap<>();
        for (Attempt attempt : attempts.submittedFor(assessmentIds, studentIds)) {
            String key = key(attempt.getAssessmentId(), attempt.getStudentId());
            Attempt current = best.get(key);
            if (current == null || attempt.getScore().compareTo(current.getScore()) > 0) {
                best.put(key, attempt);
            }
        }
        Map<String, Submission> submitted = new HashMap<>();
        for (Submission submission : submissions.forStudents(assessmentIds, studentIds)) {
            submitted.put(key(submission.getAssessmentId(), submission.getStudentId()), submission);
        }
        Map<String, Extension> extended = new HashMap<>();
        for (Extension extension : extensions.approvedFor(assessmentIds, studentIds)) {
            extended.put(key(extension.getAssessmentId(), extension.getStudentId()), extension);
        }
        Set<String> keys = new HashSet<>();
        keys.addAll(best.keySet());
        keys.addAll(submitted.keySet());
        keys.addAll(extended.keySet());
        Map<String, Work> out = new HashMap<>();
        for (String key : keys) {
            out.put(key, new Work(best.get(key), submitted.get(key), extended.get(key)));
        }
        return out;
    }

    private static String key(UUID assessmentId, UUID studentId) {
        return assessmentId + "|" + studentId;
    }

    static Cell quizCell(Assessment quiz, Attempt best, Instant now, boolean forStudent) {
        Rollup.Column column = column(quiz);
        boolean closed = "CLOSED".equals(AssessmentService.state(quiz, now));
        if (best == null) {
            if (closed) {
                return new Cell(quiz.getId(), BigDecimal.ZERO, Rollup.counts(column, BigDecimal.ZERO), "Not attempted");
            }
            return new Cell(quiz.getId(), null, Rollup.counts(column, null), null);
        }
        boolean hidden = forStudent && "AFTER_CLOSE".equals(quiz.getShowResults()) && now.isBefore(quiz.getClosesAt());
        if (hidden) {
            return new Cell(quiz.getId(), null, Rollup.counts(column, null), "Result after closing");
        }
        String tag = null;
        if (best.getToMark() > 0) {
            tag = "Not marked yet";
        }
        return new Cell(quiz.getId(), best.getScore(), Rollup.counts(column, best.getScore()), tag);
    }

    static Cell assignmentCell(Assessment assignment, Submission submission, Extension extension, Instant now, boolean forStudent) {
        Rollup.Column column = column(assignment);
        BigDecimal nothing = Rollup.counts(column, null);
        if (submission == null) {
            if (extension != null && extension.getNewDueAt() != null && now.isBefore(extension.getNewDueAt())) {
                return new Cell(assignment.getId(), null, nothing, "More time");
            }
            if ("CLOSED".equals(AssessmentService.state(assignment, now))) {
                return new Cell(assignment.getId(), BigDecimal.ZERO, nothing, "Not submitted");
            }
            return new Cell(assignment.getId(), null, nothing, null);
        }
        if (submission.getStatus() == Submission.Status.RELEASED) {
            String tag = null;
            if (submission.isLate() && submission.getPenalty() != null && submission.getPenalty().signum() > 0) {
                tag = "Late −" + Labels.mark(submission.getPenalty());
            }
            return new Cell(assignment.getId(), submission.getFinalMark(), Rollup.counts(column, submission.getFinalMark()), tag);
        }
        if (forStudent) {
            return new Cell(assignment.getId(), null, nothing, "Being marked");
        }
        if (submission.onHold()) {
            return new Cell(assignment.getId(), submission.getFinalMark(), nothing, "On hold");
        }
        if (submission.getStatus() == Submission.Status.MARKED) {
            return new Cell(assignment.getId(), submission.getFinalMark(), nothing, "Not released");
        }
        return new Cell(assignment.getId(), null, nothing, "Not marked yet");
    }

    static Rollup.Column column(Assessment assessment) {
        return new Rollup.Column(assessment.getId(), assessment.getWeight(), assessment.getTotalMarks());
    }

    /** A student's CA from her cells (the sum of what each counts for). */
    public static BigDecimal ca(Map<UUID, Cell> row) {
        BigDecimal total = BigDecimal.ZERO.setScale(2);
        if (row == null) {
            return total;
        }
        for (Cell cell : row.values()) {
            total = total.add(cell.counts());
        }
        return total;
    }
}
