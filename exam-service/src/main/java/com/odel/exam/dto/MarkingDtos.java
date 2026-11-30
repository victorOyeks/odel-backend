package com.odel.exam.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.odel.exam.dto.BankDtos.CourseView;
import com.odel.exam.dto.ExamDtos.SemesterRef;
import com.odel.exam.service.Model.Answer;
import com.odel.exam.service.Model.GuidePoint;
import com.odel.exam.service.ScoreRows;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Marking (XO-09, LX-01, LX-02), paper scores (LX-03 … LX-04e), results, and the internal calls of cbt-service and B6. */
public final class MarkingDtos {
    private MarkingDtos() {}

    // ---- XO-09
    public record ProgressCards(long examsSat, long examsScheduled, int objectiveMarkedPercent, long objectiveScripts, int theoryMarkedPercent,
                                long theoryMarked, long theoryTotal, long paperIn, long paperTotal, long paperLecturersToUpload) {}

    public record ProgressRow(UUID examId, CourseView course, String mode, String modeLabel, long scripts, String objectiveLabel, String theoryLabel,
                              long theoryMarked, long theoryTotal, String paperLabel, String status, String statusLabel, String lecturer, boolean canRemind) {}

    public record Progress(SemesterRef semester, ProgressCards cards, List<ProgressRow> items) {}

    // ---- LX-01
    public record ExamSummary(UUID id, CourseView course, String mode, String status, String title, double totalMarks) {}

    public record ObjectivePart(String status, Double average, double max) {}

    public record TheoryQuestionProgress(UUID questionId, int number, String title, double marks, long answered, long marked, Double average, String label) {}

    public record TheoryPart(long marked, long total, int perScript, List<TheoryQuestionProgress> questions) {}

    public record ExamMarking(ExamSummary exam, long scripts, int registered, long absent, ObjectivePart objective, TheoryPart theory, LocalDate due,
                              String dueLabel, boolean canComplete, boolean namesShown) {}

    // ---- LX-02
    public record ScriptQuestion(UUID id, int number, String text, double marks, List<GuidePoint> markingGuide) {}

    public record MarkView(double marks, List<Double> points, String comment, String markedBy, Instant markedAt) {}

    public record Script(UUID submissionId, String candidate, int position, int of, String label, ScriptQuestion question, String answer, int wordCount,
                         MarkView mark) {}

    public record NextScript(Script script, String message) {}

    public record MarkIn(Double marks, List<Double> points, String comment) {}

    public record Marked(Script script, Script next) {}

    public record Reminded(String message) {}

    // ---- results
    public record ResultRow(UUID studentId, String matricNumber, String fullName, String centre, String status, Double objective, Double theory,
                            Double score, double maxScore, String source, @JsonProperty("final") boolean finalResult) {}

    public record ResultList(List<ResultRow> items, Map<String, Long> counts) {}

    // ---- paper scores
    public record TypedRow(String matricNumber, Double score, Boolean absent) {}

    public record ScoresIn(String key, String fileName, UUID centreId, List<TypedRow> rows) {}

    public record ScoreRowIn(String matricNumber, Double score, Boolean absent) {}

    public record MissingIn(String decision, Double score) {}

    public record BatchView(UUID id, String source, String fileName, String status, double maxScore, int rowsInFile, int ready, int needFixing, int skipped,
                            int missingCount, List<ScoreRows.Row> rows, List<ScoreRows.Missing> missing, String message) {}

    public record ConfirmResult(int added, int absent, int incomplete, int skipped, int registered, String message) {}

    // ---- internal (cbt-service, B6)
    public record PaperIn(UUID examId, UUID studentId, UUID attemptId, Integer variant) {}

    public record SubmissionIn(UUID attemptId, UUID examId, UUID studentId, UUID paperId, Instant submittedAt, Boolean late, String reason,
                               List<Answer> answers) {}

    public record SubmissionResult(UUID submissionId, UUID attemptId, String status, double objectiveScore, double objectiveMax, int theoryAnswered,
                                   boolean duplicate, boolean revised, int answers, int ignored) {}

    public record AbsencesIn(UUID examId, List<UUID> studentIds) {}

    public record AbsencesResult(int marked, int skipped) {}

    public record InternalExam(UUID id, UUID courseId, String courseCode, String courseTitle, UUID semesterId, UUID sessionId, String mode, String status,
                               int durationMinutes, double totalMarks, int objectiveCount, int theoryShown, int theoryAnswerCount, int questionCount,
                               int paperVersion, Instant publishedAt, String title, Instant printAt, boolean online) {}

    public record InternalExams(List<InternalExam> items) {}

    public record InternalResult(UUID examId, UUID courseId, String courseCode, UUID semesterId, UUID studentId, String matricNumber, String status,
                                 Double score, double maxScore, String source, @JsonProperty("final") boolean finalResult, Instant updatedAt) {}

    public record InternalResults(List<InternalResult> items) {}
}
