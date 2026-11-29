package com.odel.results.dto;

import com.odel.results.dto.ChangeDtos.StudentBrief;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Responses: the university portal sync (RS-16 … RS-16d). */
public final class SyncDtos {
    private SyncDtos() {}

    public record BatchItem(UUID id, String kind, Instant createdAt, String label, int records, int accepted, int rejected, int pending, int sentByFile, String mode) {}

    public record SyncList(List<BatchItem> items, int withheld, String note) {}

    public record Attempt(Instant at, String status, String reason) {}

    public record RecordView(UUID id, StudentBrief student, String courseCode, String status, String reason, String fix, int attempts, Instant lastAttemptAt,
                             Instant acceptedAt, List<Attempt> log) {}

    public record BatchView(BatchItem batch, List<RecordView> records, String message) {}

    public record RecordDetail(RecordView record, Object payload) {}
}
