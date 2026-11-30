package com.odel.exam.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.TenantId;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One exam per course per semester: CBT (draw rules, theory questions) or paper (question paper, total marks). */
@Entity
@Table(name = "exams")
@Getter
@Setter
public class Exam {
    public enum Mode { CBT, PAPER }

    public enum Status { DRAFT, PUBLISHED, MARKING, MARKED }

    @Id
    private UUID id;
    @TenantId
    private UUID tenantId;
    private UUID courseId;
    private String courseCode;
    private String courseTitle;
    private UUID semesterId;
    private UUID sessionId;
    private String semesterLabel;
    @Enumerated(EnumType.STRING)
    private Mode mode;
    @Enumerated(EnumType.STRING)
    private Status status;
    private String title;
    private int durationMinutes;
    private boolean shuffleQuestions;
    private boolean shuffleOptions;
    private String instructions;
    private String rules;
    private String theoryIds;
    private int theoryAnswerCount;
    private double totalMarks;
    private long seed;
    private int paperVersion;
    private UUID bankId;
    private Integer bankVersion;
    private String paperFileKey;
    private String paperFileName;
    private Long paperSize;
    private Instant paperUploadedAt;
    private String paperUploadedByName;
    private Instant printAt;
    private LocalDate scoresDueOn;
    private Instant publishedAt;
    private String publishedByName;
    private UUID createdBy;
    private String createdByName;
    private Instant createdAt;
    private Instant updatedAt;
    private Instant lastSubmissionAt;
    private Instant scriptsToldAt;
    private Instant remindedAt;
    private Instant markedAt;
    private String markedByName;
    // B10 online proctored (PR-03 rules)
    private boolean onlineProctored;
    private Instant opensAt;
    private Instant closesAt;
    private int snapshotIntervalSeconds;
    private int snapshotGapMinutes;
    private int snapshotMaxKb;
    private int maxWarnings;
    private int allowedTabSwitches;
    private int keepSnapshotsDays;
}
