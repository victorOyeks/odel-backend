package com.odel.support.dto;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Tickets: what the person and staff send, and what they see (docs/api-b9-support.md sections 2 and 3). */
public final class TicketDtos {
    private TicketDtos() {}

    // ---- in

    public record AttachmentIn(String key, String fileName) {}

    public record NewTicketIn(
            String category,
            String subject,
            String body,
            UUID courseId,
            List<AttachmentIn> attachments) {}

    public record MessageIn(
            String body,
            Boolean internal,
            Boolean askRaiser,
            List<AttachmentIn> attachments) {}

    public record NoteIn(String note, Boolean tellRaiser) {}

    public record ResolveIn(String body) {}

    public record CloseIn(Integer rating, String comment) {}

    public record ReopenIn(String body) {}

    public record AssigneeIn(UUID userId) {}

    public record CategoryIn(String category) {}

    public record UploadLinkIn(String fileName, Long size) {}

    // ---- out

    public record Ref(UUID id, String name) {}

    public record CourseBrief(UUID id, String code) {}

    public record Person(String name, String role, String matricNumber) {}

    public record ClockView(Instant dueAt, Long hoursLeft, boolean overdue, boolean paused, String label) {}

    public record TicketRow(
            UUID id,
            String number,
            String subject,
            String category,
            String categoryLabel,
            String level,
            String levelLabel,
            String status,
            String statusLabel,
            Person raisedBy,
            Ref centre,
            CourseBrief course,
            Ref assignedTo,
            Ref university,
            ClockView clock,
            Instant createdAt,
            String createdLabel,
            Instant updatedAt,
            String updatedLabel) {}

    public record AttachmentView(UUID id, String fileName, long size) {}

    public record MessageView(
            UUID id,
            String kind,
            Person author,
            boolean mine,
            String body,
            List<AttachmentView> attachments,
            Instant at,
            String atLabel) {}

    public record EventView(String action, String label, String by, String note, Instant at, String atLabel) {}

    /** Which buttons the screen shows. */
    public record Can(
            boolean reply,
            boolean note,
            boolean ask,
            boolean escalate,
            boolean sendBack,
            boolean resolve,
            boolean assign,
            boolean changeCategory,
            boolean close,
            boolean reopen) {}

    public record TicketView(
            @JsonUnwrapped TicketRow summary,
            List<MessageView> messages,
            List<EventView> history,
            String who,
            Integer rating,
            String ratingLabel,
            String ratingComment,
            Instant reopenUntil,
            Can can,
            String message) {}

    public record TicketPage(List<TicketRow> items, int page, int size, long total, Map<String, Long> counts) {}

    public record CategoryView(String code, String label) {}

    public record UploadLink(String key, String uploadUrl, String method, Map<String, String> headers, Instant expiresAt) {}

    public record FileLink(String url, String fileName) {}
}
