package com.odel.assessment.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The gradebook (MK-06 … MK-07) and the CA sent to the score sheet. */
public final class GradebookDtos {
    private GradebookDtos() {}

    public record Column(UUID assessmentId, String title, BigDecimal weight, BigDecimal totalMarks) {}

    public record StudentRef(UUID id, String matricNumber, String fullName, String centreName) {}

    public record CellView(UUID assessmentId, BigDecimal mark, BigDecimal counts, String tag) {}

    public record Row(StudentRef student, List<CellView> cells, BigDecimal ca, BigDecimal sentCa, boolean changedSinceSending) {}

    public record Sent(Instant at, String atLabel, int count) {}

    public record Gradebook(
            AssessmentDtos.CourseRef course,
            int caTotal,
            boolean weightsOk,
            List<Column> columns,
            List<Row> items,
            int page,
            int size,
            long total,
            Sent sent,
            int changesSinceSending
    ) {}

    public record SendResult(int applied, int skipped, Instant sentAt) {}
}
