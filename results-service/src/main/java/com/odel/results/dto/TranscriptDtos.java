package com.odel.results.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** B10 transcripts: the student's request and tracking (TR-00 … TR-03) and the Registry's list and check (RX-01, RX-02). */
public final class TranscriptDtos {
    private TranscriptDtos() {}

    public record RequestIn(
            String type,
            String delivery,
            String receiverName,
            String receiverEmail,
            String address,
            String purpose) {}

    public record HoldIn(String reason, String message) {}

    public record RejectIn(String reason) {}

    public record Step(String key, String label, boolean done, Instant at) {}

    public record Request(
            UUID id,
            String number,
            String type,
            String typeLabel,
            String delivery,
            String deliveryLabel,
            String receiverName,
            String receiverEmail,
            String address,
            String purpose,
            int fee,
            String feeLabel,
            String status,
            String statusLabel,
            String holdReason,
            String holdMessage,
            String rejectedReason,
            String code,
            String checkAt,
            Instant signedAt,
            String signedBy,
            Instant createdAt,
            List<Step> steps,
            boolean canDownload) {}

    public record Requests(List<Request> items) {}

    public record StudentBrief(UUID id, String matricNumber, String fullName, String programme) {}

    public record Row(
            UUID id,
            String number,
            StudentBrief student,
            String typeLabel,
            String deliveryLabel,
            String sendTo,
            String status,
            String statusLabel,
            Instant createdAt) {}

    public record Page(List<Row> items, int page, int size, long total, Map<String, Long> counts) {}

    public record CourseLine(String code, String title, int units, Integer total, String grade, Integer point) {}

    public record SemesterBlock(String label, Integer level, List<CourseLine> courses, BigDecimal gpa, BigDecimal cgpa, String source) {}

    public record Check(String label, boolean ok, String note) {}

    /** RX-02: the request, the full transcript as it will print, and the checks before signing. */
    public record Detail(
            Request request,
            StudentBrief student,
            List<SemesterBlock> semesters,
            BigDecimal cgpa,
            String covers,
            List<Check> checks,
            boolean canSign,
            boolean canHold,
            boolean canRelease,
            boolean canReject) {}
}
