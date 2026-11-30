package com.odel.assessment.service;

import com.odel.assessment.entity.Question;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Auto-marking of quiz answers. Multiple choice, true/false and fill in the blank are marked at once (full marks or nothing); a short
 * answer waits for a marker. Fill-in answers are compared ignoring case and spaces against every accepted answer.
 */
public final class QuizMarking {
    private QuizMarking() {}

    /** awarded: null while a marker has to decide (short answers). right: null for the same. */
    public record Mark(BigDecimal awarded, Boolean right) {}

    /** Marks one answer to one question. */
    public static Mark mark(Question question, String answer) {
        if (question.getType() == Question.Type.SHORT_ANSWER) {
            return new Mark(null, null);
        }
        boolean right = isRight(question, answer);
        if (right) {
            return new Mark(question.getMarks(), true);
        }
        return new Mark(BigDecimal.ZERO, false);
    }

    static boolean isRight(Question question, String answer) {
        if (answer == null || answer.isBlank()) {
            return false;
        }
        if (question.getType() == Question.Type.FILL_IN) {
            String given = normalise(answer);
            for (String accepted : lines(question.getAcceptedAnswers())) {
                if (normalise(accepted).equals(given)) {
                    return true;
                }
            }
            return false;
        }
        // MCQ: the option's index; TRUE_FALSE: "true" or "false".
        String key = question.getAnswer() == null ? "" : question.getAnswer().trim();
        return key.equalsIgnoreCase(answer.trim());
    }

    /** Lower case with every space removed: "Linked  List" and "linkedlist" are the same answer. */
    public static String normalise(String text) {
        if (text == null) {
            return "";
        }
        return text.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
    }

    /** The non-blank lines of a text kept one item per line (options, accepted answers). */
    public static List<String> lines(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        for (String line : text.split("\n")) {
            if (!line.isBlank()) {
                out.add(line.trim());
            }
        }
        return out;
    }
}
