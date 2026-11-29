package com.odel.results.dto;

import com.odel.results.dto.ChangeDtos.StudentBrief;
import com.odel.results.dto.SheetDtos.SemesterRef;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Requests and responses: publishing and holds (RS-15 … RS-15g). */
public final class PublishDtos {
    private PublishDtos() {}

    public record WaitingSheet(String code, String statusLabel) {}

    public record SheetCounts(int approved, int total, List<WaitingSheet> waiting) {}

    public record StudentCounts(int release, int held, int total) {}

    public record HoldCounts(int conduct, int university) {}

    public record Scheduled(UUID id, Instant at, String label) {}

    public record Done(UUID id, Instant at, String label, int released, int held, int sheets, String by) {}

    public record PublishView(SemesterRef semester, SheetCounts sheets, StudentCounts students, HoldCounts holds, Scheduled scheduled, List<Done> published,
                              String note, boolean canPublish) {}

    public record PublishIn(UUID semesterId, String when, Instant at, Boolean confirm) {}

    public record PublicationView(UUID id, String status, Instant scheduledFor, String scheduledLabel, Instant publishedAt, int released, int held, int sheets,
                                  String message) {}

    public record HoldIn(UUID studentId, UUID semesterId, String reason, String note) {}

    public record HoldView(UUID id, StudentBrief student, String centre, UUID semesterId, String reason, String reasonLabel, String note, Instant since,
                           String by, String status, Instant releasedAt, String releasedBy) {}

    public record HoldList(List<HoldView> items) {}

    /** A student found to place a hold on (RS-15g): only what the dialog shows. held: her results are already held this semester. */
    public record StudentHit(UUID id, String matricNumber, String fullName, String centre, String programme, int level, boolean held) {}

    public record StudentHits(List<StudentHit> items) {}
}
