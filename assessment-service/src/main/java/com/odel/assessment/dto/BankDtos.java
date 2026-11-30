package com.odel.assessment.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** The question bank (AB-03b … AB-03i). */
public final class BankDtos {
    private BankDtos() {}

    public record QuestionIn(
            String type,
            String text,
            List<String> options,
            String answer,
            List<String> acceptedAnswers,
            String modelAnswer,
            BigDecimal marks,
            String topic
    ) {}

    public record QuestionView(
            UUID id,
            String type,
            String text,
            List<String> options,
            String answer,
            List<String> acceptedAnswers,
            String modelAnswer,
            BigDecimal marks,
            String topic,
            List<String> usedIn,
            Integer position
    ) {}
}
