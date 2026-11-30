package com.odel.assessment.service;

import com.odel.assessment.entity.Assessment;
import com.odel.assessment.entity.Attempt;
import com.odel.assessment.entity.Extension;
import com.odel.assessment.entity.Submission;
import com.odel.common.ApiException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The CA roll-up as the design works it (Adeola: Quiz 1 9/10 of 5 = 4.5, Assignment 1 8/10 of 10 = 8, Quiz 2 8/10 of 5 = 4,
 * Assignment 2 7.5/10 of 10 = 7.5 → 24 of 30), weights that must add up, the late penalty, and what missing work counts.
 */
class CourseworkRollupTest {
    final UUID quiz1 = UUID.randomUUID(), assignment1 = UUID.randomUUID(), quiz2 = UUID.randomUUID(), assignment2 = UUID.randomUUID();
    final Instant now = Instant.parse("2027-04-02T10:00:00Z");

    @Test
    void adeolasCourseworkIsTwentyFourOfThirty() {
        List<Rollup.Column> columns = List.of(column(quiz1, 5), column(assignment1, 10), column(quiz2, 5), column(assignment2, 10));
        Map<UUID, BigDecimal> marks = Map.of(quiz1, new BigDecimal("9"), assignment1, new BigDecimal("8"), quiz2, new BigDecimal("8"),
                assignment2, new BigDecimal("7.5"));

        assertThat(Rollup.counts(columns.get(0), new BigDecimal("9"))).isEqualByComparingTo("4.5");
        assertThat(Rollup.ca(columns, marks)).isEqualByComparingTo("24");
        assertThat(Rollup.weightsAddUp(columns, 30)).isTrue();
    }

    @Test
    void missingMarksCountNothingAndSharesRoundToTwoDecimals() {
        Rollup.Column thirds = new Rollup.Column(quiz1, new BigDecimal("10"), new BigDecimal("3"));

        assertThat(Rollup.counts(thirds, BigDecimal.ONE)).isEqualByComparingTo("3.33");
        assertThat(Rollup.counts(thirds, null)).isEqualByComparingTo("0");
        assertThat(Rollup.ca(List.of(thirds), Map.of())).isEqualByComparingTo("0");
    }

    @Test
    void weightsThatDoNotAddUpAreRefusedWithHowMuchIsOff() {
        Assessment first = assessment(quiz1, "5");
        Assessment second = assessment(assignment1, "10");
        Assessment third = assessment(quiz2, "10");
        Assessment fourth = assessment(assignment2, "10");
        List<Assessment> list = List.of(first, second, third, fourth);

        assertThatThrownBy(() -> GradebookService.checkTotal(list, Map.of(quiz2, new BigDecimal("10")), 30))
                .isInstanceOf(ApiException.class)
                .hasMessage("The weights add up to 35, but coursework is out of 30. Lower one of them by 5.")
                .extracting("code").isEqualTo("weights_do_not_add_up");
        assertThatThrownBy(() -> GradebookService.checkTotal(list, Map.of(quiz2, new BigDecimal("0")), 30))
                .hasMessage("The weights add up to 25, but coursework is out of 30. Add 5 more.");
        GradebookService.checkTotal(list, Map.of(quiz2, new BigDecimal("5")), 30);
    }

    @Test
    void aLateSubmissionLosesItsPenaltyButNeverGoesBelowZero() {
        BigDecimal penalty = Rollup.latePenalty(new BigDecimal("10"), 10);

        assertThat(penalty).isEqualByComparingTo("1");
        assertThat(Rollup.afterPenalty(new BigDecimal("8"), penalty)).isEqualByComparingTo("7");
        assertThat(Rollup.afterPenalty(new BigDecimal("0.5"), penalty)).isEqualByComparingTo("0");
        assertThat(Rollup.latePenalty(new BigDecimal("10"), 0)).isEqualByComparingTo("0");
    }

    @Test
    void aQuizCountsItsBestAttemptAndAMissedClosedQuizCountsZero() {
        Assessment quiz = assessment(quiz1, "5");
        quiz.setKind(Assessment.Kind.QUIZ);
        Attempt best = new Attempt();
        best.setScore(new BigDecimal("9"));
        best.setToMark(0);

        CourseworkMarks.Cell taken = CourseworkMarks.quizCell(quiz, best, now, false);
        CourseworkMarks.Cell missed = CourseworkMarks.quizCell(quiz, null, now, false);

        assertThat(taken.counts()).isEqualByComparingTo("4.5");
        assertThat(missed.mark()).isEqualByComparingTo("0");
        assertThat(missed.tag()).isEqualTo("Not attempted");
    }

    @Test
    void anAssignmentCountsOnlyOnceReleasedAndTheStudentSeesNothingBefore() {
        Assessment assignment = assessment(assignment1, "10");
        Submission submission = new Submission();
        submission.setStatus(Submission.Status.MARKED);
        submission.setFinalMark(new BigDecimal("8"));

        CourseworkMarks.Cell staffBefore = CourseworkMarks.assignmentCell(assignment, submission, null, now, false);
        CourseworkMarks.Cell studentBefore = CourseworkMarks.assignmentCell(assignment, submission, null, now, true);
        submission.setStatus(Submission.Status.RELEASED);
        CourseworkMarks.Cell released = CourseworkMarks.assignmentCell(assignment, submission, null, now, true);

        assertThat(staffBefore.mark()).isEqualByComparingTo("8");
        assertThat(staffBefore.counts()).isEqualByComparingTo("0");
        assertThat(staffBefore.tag()).isEqualTo("Not released");
        assertThat(studentBefore.mark()).isNull();
        assertThat(released.counts()).isEqualByComparingTo("8");
    }

    @Test
    void missingWorkIsZeroOnceClosedButNotWhileSheHasMoreTime() {
        Assessment assignment = assessment(assignment1, "10");
        Extension extension = new Extension();
        extension.setNewDueAt(now.plus(Duration.ofDays(2)));

        CourseworkMarks.Cell notSubmitted = CourseworkMarks.assignmentCell(assignment, null, null, now, false);
        CourseworkMarks.Cell moreTime = CourseworkMarks.assignmentCell(assignment, null, extension, now, false);

        assertThat(notSubmitted.tag()).isEqualTo("Not submitted");
        assertThat(notSubmitted.mark()).isEqualByComparingTo("0");
        assertThat(moreTime.tag()).isEqualTo("More time");
        assertThat(moreTime.mark()).isNull();
    }

    private static Rollup.Column column(UUID id, int weight) {
        return new Rollup.Column(id, BigDecimal.valueOf(weight), BigDecimal.TEN);
    }

    private Assessment assessment(UUID id, String weight) {
        Assessment assessment = new Assessment();
        assessment.setId(id);
        assessment.setKind(Assessment.Kind.ASSIGNMENT);
        assessment.setTitle("Assessment");
        assessment.setStatus(Assessment.Status.PUBLISHED);
        assessment.setWeight(new BigDecimal(weight));
        assessment.setTotalMarks(BigDecimal.TEN);
        assessment.setOpensAt(now.minus(Duration.ofDays(20)));
        assessment.setClosesAt(now.minus(Duration.ofDays(10)));
        assessment.setLateRule("CLOSED");
        return assessment;
    }
}
