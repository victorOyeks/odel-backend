package com.odel.exam.service;

import com.odel.exam.entity.Exam;
import com.odel.exam.entity.Result;
import com.odel.exam.entity.Submission;
import com.odel.exam.repository.ResultRepository;
import com.odel.exam.repository.TheoryAnswerRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** An objective-only CBT exam (no theory section) must hand over: the theory mark stays empty, not a crash. */
class ResultFromSubmissionTest {

    @Test
    void objectiveOnlyExamScoresWithoutTheory() {
        ResultRepository results = mock(ResultRepository.class);
        TheoryAnswerRepository answers = mock(TheoryAnswerRepository.class);
        when(results.find(any(), any())).thenReturn(Optional.empty());
        when(answers.forSubmission(any())).thenReturn(List.of());
        ResultService service = new ResultService(results, answers, null, Clock.systemUTC());

        Exam e = new Exam();
        e.setId(UUID.randomUUID());
        e.setMode(Exam.Mode.CBT);
        e.setTheoryAnswerCount(0);
        Submission sub = new Submission();
        sub.setId(UUID.randomUUID());
        sub.setStudentId(UUID.randomUUID());
        sub.setObjectiveScore(12.0);

        Result r = service.fromSubmission(e, sub, Map.of());

        assertThat(r.getTheory()).isNull();
        assertThat(r.getObjective()).isEqualTo(12.0);
        assertThat(r.getScore()).isEqualTo(12.0);
        assertThat(r.getStatus()).isEqualTo(Result.Status.SCORED);
    }

    @Test
    void theoryExamWithNoTheoryAnswersScoresZeroTheory() {
        ResultRepository results = mock(ResultRepository.class);
        TheoryAnswerRepository answers = mock(TheoryAnswerRepository.class);
        when(results.find(any(), any())).thenReturn(Optional.empty());
        when(answers.forSubmission(any())).thenReturn(List.of());
        ResultService service = new ResultService(results, answers, null, Clock.systemUTC());

        Exam e = new Exam();
        e.setId(UUID.randomUUID());
        e.setMode(Exam.Mode.CBT);
        e.setTheoryAnswerCount(2);
        Submission sub = new Submission();
        sub.setId(UUID.randomUUID());
        sub.setStudentId(UUID.randomUUID());
        sub.setObjectiveScore(30.0);

        Result r = service.fromSubmission(e, sub, Map.of());

        assertThat(r.getTheory()).isEqualTo(0.0);
        assertThat(r.getScore()).isEqualTo(30.0);
    }
}
