package com.odel.assessment.service;

import com.odel.assessment.entity.Attempt;
import com.odel.assessment.entity.AttemptAnswer;
import com.odel.assessment.entity.Question;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Auto-marking: multiple choice, true/false and fill-in (case and space insensitive, accepted alternatives); short answers wait. */
class QuizMarkingTest {

    static Question question(Question.Type type, String answer, String accepted, int marks) {
        Question question = new Question();
        question.setType(type);
        question.setAnswer(answer);
        question.setOptions("Array\nLinked list\nStack\nQueue");
        question.setAcceptedAnswers(accepted);
        question.setMarks(BigDecimal.valueOf(marks));
        return question;
    }

    @Test
    void multipleChoiceIsRightOnlyForTheMarkedOption() {
        Question question = question(Question.Type.MCQ, "2", null, 1);

        assertThat(QuizMarking.mark(question, "2").awarded()).isEqualByComparingTo("1");
        assertThat(QuizMarking.mark(question, " 2 ").right()).isTrue();
        assertThat(QuizMarking.mark(question, "1").awarded()).isEqualByComparingTo("0");
        assertThat(QuizMarking.mark(question, null).right()).isFalse();
    }

    @Test
    void trueFalseIgnoresCase() {
        Question question = question(Question.Type.TRUE_FALSE, "true", null, 2);

        assertThat(QuizMarking.mark(question, "TRUE").awarded()).isEqualByComparingTo("2");
        assertThat(QuizMarking.mark(question, "false").awarded()).isEqualByComparingTo("0");
    }

    @Test
    void fillInIgnoresCaseAndSpacesAndTakesAnyAcceptedAnswer() {
        Question question = question(Question.Type.FILL_IN, null, "linked list\nLinkedList\nsingly linked list", 1);

        assertThat(QuizMarking.mark(question, "Linked  List").right()).isTrue();
        assertThat(QuizMarking.mark(question, "LINKEDLIST").right()).isTrue();
        assertThat(QuizMarking.mark(question, " singly linked list ").right()).isTrue();
        assertThat(QuizMarking.mark(question, "linked lists").right()).isFalse();
        assertThat(QuizMarking.mark(question, "").right()).isFalse();
    }

    @Test
    void shortAnswersWaitForAMarkerUnlessLeftBlank() {
        Question question = question(Question.Type.SHORT_ANSWER, null, null, 2);
        AttemptAnswer written = new AttemptAnswer();
        written.setAnswer("A stack keeps the calls in order");
        AttemptAnswer blank = new AttemptAnswer();

        AttemptService.markAutomatically(question, written);
        AttemptService.markAutomatically(question, blank);

        assertThat(QuizMarking.mark(question, "anything").awarded()).isNull();
        assertThat(written.getAwarded()).isNull();
        assertThat(blank.getAwarded()).isEqualByComparingTo("0");
    }

    @Test
    void theScoreAddsMarkedAnswersAndCountsShortAnswersStillToMark() {
        AttemptAnswer right = answerWith("1");
        AttemptAnswer wrong = answerWith("0");
        AttemptAnswer waiting = answerWith(null);
        Attempt attempt = new Attempt();

        AttemptService.rescore(attempt, List.of(right, wrong, waiting));

        assertThat(attempt.getScore()).isEqualByComparingTo("1");
        assertThat(attempt.getToMark()).isEqualTo(1);
    }

    @Test
    void theRightAnswerIsShownInWords() {
        assertThat(AttemptService.rightAnswer(question(Question.Type.MCQ, "2", null, 1))).isEqualTo("Stack");
        assertThat(AttemptService.rightAnswer(question(Question.Type.TRUE_FALSE, "false", null, 1))).isEqualTo("False");
        assertThat(AttemptService.rightAnswer(question(Question.Type.FILL_IN, null, "linked list\nLinkedList", 1))).isEqualTo("linked list");
    }

    private static AttemptAnswer answerWith(String awarded) {
        AttemptAnswer answer = new AttemptAnswer();
        if (awarded != null) {
            answer.setAwarded(new BigDecimal(awarded));
        }
        return answer;
    }
}
