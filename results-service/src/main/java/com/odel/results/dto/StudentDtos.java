package com.odel.results.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.odel.results.dto.SheetDtos.SemesterRef;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Responses: the student's results (G-01 … G-04b, E-32 … E-34b) and the public statement check. */
public final class StudentDtos {
    private StudentDtos() {}

    public record TimelineStep(String label, boolean done) {}

    public record HeldInfo(String reason, String message) {}

    public record Current(SemesterRef semester, String state, String stateLabel, List<TimelineStep> timeline, HeldInfo held) {}

    public record Latest(UUID semesterId, String label, BigDecimal gpa, BigDecimal cgpa) {}

    public record Notice(String kind, String title, String body, Instant at, String link) {}

    public record Me(Current current, Latest latest, BigDecimal cgpa, String standing, String standingLabel, List<Notice> notices) {}

    public record Amended(Instant at, String label) {}

    public record CourseLine(String code, String title, int units, BigDecimal ca, BigDecimal exam, Integer total, String grade, Integer point, boolean carryOver,
                             String status, String note, Amended amended) {}

    public record StatementRef(String code, int version, boolean amended, String url) {}

    public record GradeTotal(String grade, Integer total) {}

    public record ChangeNote(String courseCode, GradeTotal old, @JsonProperty("new") GradeTotal next, String reason, List<String> steps, Instant at) {}

    public record SemesterResults(SemesterRef semester, List<CourseLine> courses, int units, int points, BigDecimal gpa, BigDecimal cgpa, String gpaNote,
                                  String standing, String standingLabel, List<String> carryOvers, StatementRef statement, List<ChangeNote> changes) {}

    public record HistoryItem(UUID semesterId, String label, Integer level, int units, BigDecimal gpa, BigDecimal cgpa, String standing, String source, boolean open) {}

    public record History(List<HistoryItem> items, BigDecimal cgpa, int unitsCounted) {}

    public record CarryOverItem(String code, int units, String from) {}

    public record ProgrammeBrief(UUID id, String code, String name) {}

    public record GradView(String status, String degreeClass, List<String> reasons, String message) {}

    public record Progress(ProgrammeBrief programme, int level, int finalLevel, int unitsPassed, Integer unitsRequired, Integer percent,
                           List<CarryOverItem> carryOvers, GradView graduation) {}

    public record StudentName(String fullName, String matricNumber) {}

    /** document: STATEMENT (a statement of result) or TRANSCRIPT (B10); for a transcript "semester" says what it covers. */
    public record Verify(boolean valid, boolean current, StudentName student, String university, String semester, BigDecimal gpa, BigDecimal cgpa,
                         Instant issuedAt, String message, String document) {}
}
