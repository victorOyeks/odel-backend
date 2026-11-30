package com.odel.exam.service;

import com.odel.exam.dto.MarkingDtos.InternalResult;
import com.odel.exam.entity.Exam;
import com.odel.exam.entity.OnlineSitting;
import com.odel.exam.entity.Result;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** What results-service reads for an online exam: HELD with no score while under review or with the panel; the panel's zero as 0. */
class HeldResultsTest {
    static Result scored() {
        Result result = new Result();
        result.setExamId(UUID.randomUUID());
        result.setCourseId(UUID.randomUUID());
        result.setCourseCode("MTH 202");
        result.setSemesterId(UUID.randomUUID());
        result.setStudentId(UUID.randomUUID());
        result.setMatricNumber("WU/ODL/24/0153");
        result.setStatus(Result.Status.SCORED);
        result.setScore(31.0);
        result.setMaxScore(40);
        result.setSource(Result.Source.CBT);
        result.setUpdatedAt(Instant.now());
        return result;
    }

    @Test
    void aSittingUnderReviewHoldsTheScore() {
        OnlineSitting sitting = new OnlineSitting();
        sitting.setReview(OnlineSitting.Review.PENDING);
        InternalResult held = InternalService.view(scored(), sitting);
        assertThat(held.status()).isEqualTo("HELD");
        assertThat(held.score()).isNull();
    }

    @Test
    void aClearedOrUnflaggedSittingKeepsItsScore() {
        assertThat(InternalService.view(scored(), null).score()).isEqualTo(31.0);
        OnlineSitting cleared = new OnlineSitting();
        cleared.setReview(OnlineSitting.Review.CLEARED);
        assertThat(InternalService.view(scored(), cleared).status()).isEqualTo("SCORED");
    }

    @Test
    void thePanelsZeroIsSentAsZero() {
        OnlineSitting zero = new OnlineSitting();
        zero.setReview(OnlineSitting.Review.REFERRED);
        zero.setOutcome(OnlineSitting.Outcome.MARK_ZERO);
        InternalResult result = InternalService.view(scored(), zero);
        assertThat(result.status()).isEqualTo("SCORED");
        assertThat(result.score()).isEqualTo(0.0);
    }

    @Test
    void anOnlineExamIsNotInTheCbtList() {
        Exam online = new Exam();
        online.setMode(Exam.Mode.CBT);
        online.setOnlineProctored(true);
        Exam centre = new Exam();
        centre.setMode(Exam.Mode.CBT);
        assertThat(InternalService.modeMatches(online, "CBT")).isFalse();
        assertThat(InternalService.modeMatches(online, "ONLINE")).isTrue();
        assertThat(InternalService.modeMatches(centre, "CBT")).isTrue();
        assertThat(InternalService.modeMatches(centre, null)).isTrue();
    }
}
