package com.odel.assessment.repository;

import com.odel.assessment.entity.QuizQuestion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Tenant-filtered queries only. */
public interface QuizQuestionRepository extends JpaRepository<QuizQuestion, UUID> {
    @Query("select x from QuizQuestion x where x.assessmentId = ?1 order by x.position")
    List<QuizQuestion> forQuiz(UUID assessmentId);

    @Query("select x from QuizQuestion x where x.questionId in ?1")
    List<QuizQuestion> usingQuestions(Collection<UUID> questionIds);

    @Modifying
    @Query("delete from QuizQuestion x where x.assessmentId = ?1")
    void deleteForQuiz(UUID assessmentId);
}
