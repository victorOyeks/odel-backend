package com.odel.exam.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.odel.exam.dto.BankDtos.CourseView;
import com.odel.exam.dto.BankDtos.Counts3;
import com.odel.exam.service.Model.GuidePoint;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Exams (XO-05c … XO-06) and papers. */
public final class ExamDtos {
    private ExamDtos() {}

    public record SemesterRef(UUID id, String label) {}

    public record MarkingLabel(String label) {}

    public record ExamRow(UUID id, CourseView course, String mode, String modeLabel, String questionsLabel, int durationMinutes, String durationLabel,
                          int candidates, String setBy, String lecturer, String status, String statusLabel, LocalDate scoresDueOn,
                          String scoresDueLabel, MarkingLabel marking, String action) {}

    public record CourseOption(UUID id, String code, String title, boolean hasExam, boolean hasBank) {}

    public record ExamList(SemesterRef semester, List<ExamRow> items, List<CourseOption> courses) {}

    public record ExamIn(UUID courseId, UUID semesterId, String mode) {}

    public record BankRef(UUID id, String status, int version, String label) {}

    public record RuleView(UUID topicId, String topic, String type, int easy, int medium, int hard, Counts3 inBank,
                           @JsonProperty("short") Map<String, Integer> shortBy, double marks) {}

    public record TopicOption(UUID topicId, String topic, long approved) {}

    public record TheoryQuestion(UUID id, int number, String text, String topic, double marks) {}

    public record TheoryView(List<TheoryQuestion> questions, int answerCount, String label) {}

    public record Totals(int objective, double objectiveMarks, int theoryShown, int theoryAnswered, double theoryMarks, double totalMarks, String label) {}

    public record Problem(String code, UUID topicId, String topic, String type, String difficulty, Integer wanted, Integer available, String message) {}

    public record Check(boolean ok, List<Problem> problems) {}

    public record PaperFile(String fileName, Long size, Instant uploadedAt, String uploadedBy, Instant printAt, String printLabel) {}

    public record ExamCan(boolean edit, boolean publish, boolean unpublish, boolean mark, boolean uploadScores) {}

    public record ExamView(UUID id, CourseView course, SemesterRef semester, String mode, String status, String statusLabel, String title, String subtitle,
                           int candidates, int durationMinutes, boolean shuffleQuestions, boolean shuffleOptions, String instructions, BankRef bank,
                           List<RuleView> rules, List<TopicOption> otherTopics, TheoryView theory, Totals totals, Check check, PaperFile paper,
                           double totalMarks, LocalDate scoresDueOn, int paperVersion, Instant publishedAt, String publishedBy, String setBy,
                           long papersDrawn, long submissions, ExamCan can, String message) {}

    public record RuleIn(UUID topicId, String type, Integer easy, Integer medium, Integer hard) {}

    public record TheoryIn(List<UUID> questionIds, Integer answerCount) {}

    public record SetupIn(String title, Integer durationMinutes, Boolean shuffleQuestions, Boolean shuffleOptions, String instructions,
                          List<RuleIn> rules, TheoryIn theory, Double totalMarks, Instant printAt, LocalDate scoresDueOn) {}

    public record FileIn(String key, String fileName) {}

    public record FileLink(String url, String fileName, Instant expiresAt) {}

    // ---- papers
    public record Section(String key, String title, Boolean answerAll, Integer answerCount) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PaperOption(String id, String label, String text, Boolean correct, String bankLabel) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PaperQuestion(UUID questionId, int number, String section, String type, String topic, String difficulty, double marks, String text,
                                List<PaperOption> options, Integer choose, List<GuidePoint> markingGuide) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PaperView(UUID paperId, UUID examId, UUID studentId, Integer sample, Integer of, String studentLabel, Integer variant, int version,
                            String checksum, int durationMinutes, double totalMarks, List<Section> sections, List<PaperQuestion> questions) {}
}
