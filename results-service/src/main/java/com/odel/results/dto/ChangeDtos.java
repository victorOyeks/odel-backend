package com.odel.results.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.odel.results.dto.SheetDtos.CourseView;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Requests and responses: changes after submission (RS-07, RS-07b, RS-11 … RS-11d, RS-17c). */
public final class ChangeDtos {
    private ChangeDtos() {}

    public record ChangeIn(UUID studentId, String part, BigDecimal newScore, String reason, String evidence, String evidenceKey) {}

    public record DeclineIn(String reason) {}

    public record Score(BigDecimal score, Integer total, String grade, Integer point) {}

    public record StudentBrief(UUID id, String matricNumber, String fullName) {}

    public record StepDone(String by, Instant at, String label) {}

    public record Declined(String by, Instant at, String reason, String step) {}

    public record Effect(BigDecimal gpaBefore, BigDecimal gpaAfter, BigDecimal cgpaBefore, BigDecimal cgpaAfter) {}

    public record SenateNoted(String minuteRef, Instant at) {}

    public record ChangeView(UUID id, UUID sheetId, CourseView course, StudentBrief student, String part, Score old, @JsonProperty("new") Score next,
                             String reason, String evidence, String evidenceUrl, String status, String statusLabel, String requestedBy,
                             Instant requestedAt, StepDone hod, StepDone director, Declined declined, Effect effect, SenateNoted senateNoted) {}

    public record ChangeList(java.util.List<ChangeView> items) {}
}
