package com.odel.results.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Requests and responses: score sheets (RS-01 … RS-06c). */
public final class SheetDtos {
    private SheetDtos() {}

    public record CourseView(UUID id, String code, String title, int units, int level) {}

    public record Person(UUID id, String fullName) {}

    public record Named(UUID id, String name) {}

    public record SemesterRef(UUID id, String label) {}

    public record StepView(int index, String kind, String label) {}

    public record Weights(int ca, int exam, String label) {}

    public record RowView(UUID studentId, String matricNumber, String fullName, String centre, String programme, BigDecimal ca, int caMax,
                          BigDecimal exam, int examMax, String examSource, String examStatus, Integer total, String grade, Integer point,
                          String decision, List<String> missing, String flag, boolean changed, Was was) {}

    /** The row's values when the sheet was last returned (shown only for a row changed since then): old → new. */
    public record Was(BigDecimal ca, BigDecimal exam, Integer total, String grade, String decision, Instant at) {}

    public record GradeCount(String grade, long count) {}

    public record Stats(int students, int complete, int missing, Integer passRate, int passed, BigDecimal average, List<GradeCount> grades, String label) {}

    public record Event(String action, String step, String by, Instant at, String label, String comment, String answer) {}

    public record Returned(String by, String stepLabel, String comment, Instant at) {}

    public record Can(boolean edit, boolean submit, boolean approve, @JsonProperty("return") boolean ret, boolean requestChange) {}

    public record SheetView(UUID id, CourseView course, SemesterRef semester, Person lecturer, Named department, Named faculty, String status,
                            String statusLabel, StepView step, String caSource, String caSourceLabel, Weights weights, List<RowView> rows, Stats stats,
                            List<Event> timeline, Returned returned, Can can) {}

    public record SheetItem(UUID id, CourseView course, Person lecturer, Named department, String status, String statusLabel, int students,
                            int caIn, int examIn, int missing, Instant submittedAt, String waitingSinceLabel, boolean canEdit) {}

    public record SheetList(SemesterRef semester, List<SheetItem> items, String empty) {}

    public record SubmitIn(Boolean confirm, String answer) {}

    public record UploadLinkIn(String fileName, Long size) {}

    public record UploadLink(String key, String url, String method, Map<String, String> headers, Instant expiresAt) {}

    public record FileIn(String key, String fileName) {}

    public record CaRow(int row, String matricNumber, String fullName, BigDecimal ca, String status, String problem) {}

    public record MissingStudent(UUID studentId, String matricNumber, String fullName) {}

    public record CaCheck(UUID id, List<CaRow> rows, int ready, int needFixing, List<MissingStudent> missingStudents, String message) {}

    public record CaSourceIn(String source) {}
}
