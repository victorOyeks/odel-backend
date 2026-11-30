package com.odel.assessment.service;

import com.odel.assessment.entity.Assessment;
import com.odel.assessment.entity.Attempt;
import com.odel.assessment.entity.ExtraAttempt;
import com.odel.common.ApiException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The server's quiz clock: the earlier of the time limit and the close time, a few seconds' grace, open and close, extra attempts. */
class QuizTimerTest {
    final Instant start = Instant.parse("2027-03-01T09:00:00Z");

    @Test
    void anAttemptEndsAtItsTimeLimit() {
        Instant closes = start.plus(Duration.ofDays(3));

        assertThat(QuizTimer.endsAt(start, 20, closes)).isEqualTo(start.plus(Duration.ofMinutes(20)));
    }

    @Test
    void anAttemptStartedNearTheCloseEndsAtTheClose() {
        Instant closes = start.plus(Duration.ofMinutes(5));

        assertThat(QuizTimer.endsAt(start, 20, closes)).isEqualTo(closes);
        assertThat(QuizTimer.endsAt(start, null, closes)).isEqualTo(closes);
    }

    @Test
    void secondsLeftNeverGoBelowZeroAndTimeIsUpOnlyAfterTheGrace() {
        Instant ends = start.plus(Duration.ofMinutes(20));

        assertThat(QuizTimer.secondsLeft(ends, start)).isEqualTo(1200);
        assertThat(QuizTimer.secondsLeft(ends, ends.plusSeconds(30))).isZero();
        assertThat(QuizTimer.timeIsUp(ends, ends.plusSeconds(3))).as("an answer already on its way still counts").isFalse();
        assertThat(QuizTimer.timeIsUp(ends, ends.plusSeconds(6))).isTrue();
    }

    @Test
    void aQuizCanOnlyBeStartedWhileOpen() {
        Assessment quiz = quiz();

        assertThatThrownBy(() -> AttemptService.requireOpen(quiz, quiz.getClosesAt(), quiz.getOpensAt().minusSeconds(1)))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("not_open");
        assertThatThrownBy(() -> AttemptService.requireOpen(quiz, quiz.getClosesAt(), quiz.getClosesAt()))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("closed");
        AttemptService.requireOpen(quiz, quiz.getClosesAt(), quiz.getOpensAt().plusSeconds(1));
    }

    @Test
    void anotherAttemptAddsToTheLimitAndCanCloseLater() {
        Assessment quiz = quiz();
        ExtraAttempt extra = new ExtraAttempt();
        extra.setExtra(1);
        extra.setClosesAt(quiz.getClosesAt().plus(Duration.ofDays(2)));

        assertThat(AttemptService.attemptLimitFor(quiz, Optional.empty())).isEqualTo(2);
        assertThat(AttemptService.attemptLimitFor(quiz, Optional.of(extra))).isEqualTo(3);
        assertThat(AttemptService.closesAtFor(quiz, Optional.of(extra))).isEqualTo(extra.getClosesAt());
    }

    @Test
    void resultsShowAfterSubmittingOrOnlyAfterTheClose() {
        Assessment quiz = quiz();
        Attempt submitted = new Attempt();
        submitted.setStatus(Attempt.Status.SUBMITTED);
        Attempt running = new Attempt();
        running.setStatus(Attempt.Status.IN_PROGRESS);
        Instant during = quiz.getOpensAt().plusSeconds(60);

        assertThat(AttemptService.resultsShown(quiz, submitted, during)).isTrue();
        assertThat(AttemptService.resultsShown(quiz, running, during)).isFalse();
        quiz.setShowResults("AFTER_CLOSE");
        assertThat(AttemptService.resultsShown(quiz, submitted, during)).isFalse();
        assertThat(AttemptService.resultsShown(quiz, submitted, quiz.getClosesAt())).isTrue();
    }

    private Assessment quiz() {
        Assessment quiz = new Assessment();
        quiz.setKind(Assessment.Kind.QUIZ);
        quiz.setTitle("Quiz 1 · Arrays");
        quiz.setStatus(Assessment.Status.PUBLISHED);
        quiz.setOpensAt(start);
        quiz.setClosesAt(start.plus(Duration.ofDays(3)));
        quiz.setAttemptLimit(2);
        quiz.setShowResults("AFTER_SUBMIT");
        return quiz;
    }
}
