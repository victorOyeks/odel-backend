package com.odel.cbt.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.odel.cbt.client.ExamClient;
import com.odel.cbt.config.CbtClock;
import com.odel.cbt.dto.ExamDtos.*;
import com.odel.cbt.entity.*;
import com.odel.cbt.repository.*;
import com.odel.common.audit.AuditService;
import com.odel.common.tenancy.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

/**
 * Finishing an attempt: submitted (with how), or waiting for an offline computer's answers; then the hand-over to exam-service for
 * marking from an outbox (idempotent there by attempt id, retried here until accepted) and the receipt email.
 */
@Service
public class Submitter {
    private static final Logger log = LoggerFactory.getLogger(Submitter.class);
    private final AttemptRepository attempts;
    private final CandidateRepository candidates;
    private final SlotRepository slots;
    private final ExamClient exams;
    private final Notifier notifier;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final CbtClock clock;

    public Submitter(AttemptRepository attempts, CandidateRepository candidates, SlotRepository slots, ExamClient exams, Notifier notifier,
                     AuditService audit, JdbcTemplate jdbc, TransactionTemplate tx, ObjectMapper json, CbtClock clock) {
        this.attempts = attempts;
        this.candidates = candidates;
        this.slots = slots;
        this.exams = exams;
        this.notifier = notifier;
        this.audit = audit;
        this.jdbc = jdbc;
        this.tx = tx;
        this.json = json;
        this.clock = clock;
    }

    /** Marks the (locked) attempt submitted and queues the hand-over. Call inside the caller's transaction. */
    public void submit(Attempt a, Attempt.SubmitKind kind, Instant now, String byName) {
        if (a.submitted()) return;
        boolean late = a.getStatus() == Attempt.Status.AWAITING_SYNC || kind == Attempt.SubmitKind.LATE_SYNC || kind == Attempt.SubmitKind.INCOMPLETE_SYNC;
        a.setStatus(Attempt.Status.SUBMITTED);
        a.setSubmittedAt(now);
        a.setSubmitKind(kind);
        a.setSyncedLate(late);
        if (a.getFinalSeq() == null) a.setFinalSeq(a.getAckedThrough());
        if (a.getEndedAt() == null) a.setEndedAt(now);
        a.setPausedAt(null);
        a.setHandoverStatus(Attempt.Handover.PENDING);
        a.setUpdatedAt(now);
        Candidate c = candidates.findInTenant(a.getCandidateId()).orElse(null);
        audit.record(new AuditService.Entry(TenantContext.require(), new AuditService.Actor(c == null ? null : c.getUserId(), TenantContext.require(),
                byName != null ? byName : c == null ? "Candidate" : c.getFullName(), byName != null ? null : "STUDENT"), "CBT_SUBMITTED", "CBT", a.getId(),
                (c == null ? "A candidate" : c.getFullName() + " (" + c.getMatricNumber() + ")") + " submitted · " + kindLabel(kind) + " · " + a.getAnswered()
                        + " answers · receipt " + a.getReceiptCode(), null, null));
    }

    /** Puts the attempt aside until the offline computer sends the rest (CO-06b, X-16b). */
    public void awaitSync(Attempt a, Instant endedAt, Instant now) {
        if (a.getStatus() != Attempt.Status.IN_PROGRESS) return;
        a.setStatus(Attempt.Status.AWAITING_SYNC);
        a.setEndedAt(endedAt);
        a.setUpdatedAt(now);
    }

    static String kindLabel(Attempt.SubmitKind k) {
        return switch (k) {
            case ONLINE -> "by the candidate";
            case TIME_UP -> "time up";
            case ENDED_BY_STAFF -> "ended by the invigilator";
            case LATE_SYNC -> "sent after the end from an offline computer";
            case INCOMPLETE_SYNC -> "closed after the sync window with what arrived";
        };
    }

    // ------------------------------------------------------------------ outbox

    record Ref(UUID id, UUID tenantId) {}

    /** Hands every pending attempt to exam-service; returns how many were accepted. */
    public synchronized int handOver() {
        List<Ref> due = jdbc.query("select id, tenant_id from attempts where handover_status = 'PENDING' and (handover_tries < 3 or updated_at < ?) order by submitted_at limit 200",
                (rs, n) -> new Ref(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)), Timestamp.from(clock.now().minusSeconds(30)));
        int done = 0;
        for (Ref r : due) {
            Boolean ok = TenantContext.runAs(r.tenantId(), () -> handOver(r.id()));
            if (Boolean.TRUE.equals(ok)) done++;
        }
        return done;
    }

    boolean handOver(UUID attemptId) {
        Attempt a = tx.execute(s -> attempts.findInTenant(attemptId).orElse(null));
        if (a == null || a.getHandoverStatus() != Attempt.Handover.PENDING) return false;
        List<SubmittedAnswer> answers = jdbc.query("select question_id, answer, seq, answered_at from answers where attempt_id = ? and answer is not null order by question_id",
                (rs, n) -> answer(rs.getString(1), parse(rs.getString(2)), rs.getInt(3), rs.getTimestamp(4) == null ? null : rs.getTimestamp(4).toInstant()), attemptId);
        Attempt.SubmitKind kind = a.getSubmitKind() == null ? Attempt.SubmitKind.ONLINE : a.getSubmitKind();
        Submission sub = new Submission(a.getId(), a.getExamId(), a.getStudentId(), a.getPaperId(), a.getPaperVersion(), a.getSubmittedAt(),
                reason(kind), kind.name(), a.isSyncedLate(), answers);
        String error = null;
        try {
            exams.submit(sub);
        } catch (RuntimeException e) {
            error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        }
        String err = error;
        Instant now = clock.now();
        Candidate c = tx.execute(s -> {
            Attempt x = attempts.lock(attemptId).orElse(null);
            if (x == null) return null;
            x.setHandoverTries(x.getHandoverTries() + 1);
            x.setUpdatedAt(now);
            if (err == null) {
                x.setHandoverStatus(Attempt.Handover.DONE);
                x.setHandedOverAt(now);
                x.setHandoverError(null);
            } else {
                x.setHandoverError(err.length() > 300 ? err.substring(0, 300) : err);
            }
            if (x.getReceiptSentAt() == null) {
                x.setReceiptSentAt(now);
                return candidates.findInTenant(x.getCandidateId()).orElse(null);
            }
            return null;
        });
        if (err != null) log.warn("Hand-over of attempt {} to exam-service failed (will retry): {}", attemptId, err);
        if (c != null) receipt(a, c);
        return err == null;
    }

    void receipt(Attempt a, Candidate c) {
        ExamSlot s = slots.findInTenant(a.getSlotId()).orElse(null);
        if (s == null) return;
        Map<String, Object> v = notifier.slotVars(s);
        v.put("receiptCode", a.getReceiptCode());
        v.put("submittedAt", Labels.at(a.getSubmittedAt()));
        v.put("answered", a.getAnswered());
        v.put("questions", a.getQuestions());
        v.put("late", a.isSyncedLate() ? "Your computer sent the last answers after the exam ended, once it was back online. Nothing was lost." : "");
        notifier.toCandidates(List.of(c), "cbt.submitted", v, null, null);
    }

    /** exam-service's reason for each way an attempt ends. */
    static String reason(Attempt.SubmitKind k) {
        return switch (k) {
            case ONLINE -> "SUBMITTED";
            case TIME_UP -> "TIME_UP";
            case ENDED_BY_STAFF -> "ENDED_BY_INVIGILATOR";
            case LATE_SYNC, INCOMPLETE_SYNC -> "LATE_SYNC";
        };
    }

    /** The browser's answer ({"optionIds":[…]} or {"text":"…"}) as exam-service takes it. */
    static SubmittedAnswer answer(String questionId, JsonNode a, int seq, Instant at) {
        List<String> ids = null;
        String text = null;
        if (a != null && a.isObject()) {
            JsonNode o = a.has("optionIds") ? a.get("optionIds") : a.get("choice");
            if (o != null && o.isArray()) {
                ids = new ArrayList<>();
                for (JsonNode x : o) ids.add(x.asText());
            } else if (o != null && o.isTextual()) ids = List.of(o.asText());
            if (a.hasNonNull("text")) text = a.get("text").asText();
        } else if (a != null && a.isTextual()) {
            text = a.asText();
        }
        return new SubmittedAnswer(questionId, ids, text, seq, at);
    }

    JsonNode parse(String s) {
        if (s == null) return null;
        try {
            return json.readTree(s);
        } catch (Exception e) {
            return json.getNodeFactory().textNode(s);
        }
    }
}
