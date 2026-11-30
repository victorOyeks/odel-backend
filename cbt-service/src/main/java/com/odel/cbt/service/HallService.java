package com.odel.cbt.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.odel.cbt.client.ExamClient;
import com.odel.cbt.client.FeeCheck;
import com.odel.cbt.config.CbtClock;
import com.odel.cbt.config.CbtProperties;
import com.odel.cbt.dto.CbtDtos.*;
import com.odel.cbt.dto.ExamDtos.Paper;
import com.odel.cbt.entity.*;
import com.odel.cbt.repository.*;
import com.odel.common.ApiException;
import com.odel.common.Tokens;
import com.odel.common.audit.AuditService;
import com.odel.common.tenancy.TenantContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * The exam hall (X-10 … X-16b, E-25 … E-31): the room a hall computer is set up for, sign-in at the seat by matric number and slip code
 * (only at the booked centre, room and time; the server's clock), the paper (fetched from exam-service once per attempt and served the
 * same every time), the answer sync (per-attempt sequence numbers: stored once, the newest per question wins, gaps reported, final once
 * everything is in) and the receipt.
 */
@Service
public class HallService {
    static final int MAX_ANSWER = 20_000;
    static final int SIGN_IN_TRIES = 5;
    static final int RESUME_GRACE_SECONDS = 15;
    static final int LATE_EVENT_SECONDS = 60;

    private final RoomSetupRepository setups;
    private final SittingRepository sittings;
    private final SlotRepository slots;
    private final CandidateRepository candidates;
    private final AttemptRepository attempts;
    private final Slips slips;
    private final FeeCheck fees;
    private final ExamClient exams;
    private final Submitter submitter;
    private final AuditService audit;
    private final StringRedisTemplate redis;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final CbtClock clock;
    private final CbtProperties props;
    private final HallComputers computers;

    public HallService(HallComputers computers, RoomSetupRepository setups, SittingRepository sittings, SlotRepository slots, CandidateRepository candidates,
                       AttemptRepository attempts, Slips slips, FeeCheck fees, ExamClient exams, Submitter submitter, AuditService audit,
                       StringRedisTemplate redis, JdbcTemplate jdbc, TransactionTemplate tx, ObjectMapper json, CbtClock clock, CbtProperties props) {
        this.computers = computers;
        this.setups = setups;
        this.sittings = sittings;
        this.slots = slots;
        this.candidates = candidates;
        this.attempts = attempts;
        this.slips = slips;
        this.fees = fees;
        this.exams = exams;
        this.submitter = submitter;
        this.audit = audit;
        this.redis = redis;
        this.jdbc = jdbc;
        this.tx = tx;
        this.json = json;
        this.clock = clock;
        this.props = props;
    }

    // ------------------------------------------------------------------ the room

    RoomSetup hall(String key) {
        if (key == null || key.isBlank()) throw notSetUp();
        return setups.byHallKey(key.trim()).orElseThrow(HallService::notSetUp);
    }

    static ApiException notSetUp() {
        return new ApiException(HttpStatus.NOT_FOUND, "not_set_up", "This computer is not set up for an exam room. Ask the invigilator.");
    }

    record Current(Sitting sitting, ExamSlot slot) {}

    /** The room's sitting now (its sign-in window is open or it is running), else the next one, else the last one. */
    Optional<Current> current(UUID roomId, Instant now) {
        List<Current> all = new ArrayList<>();
        for (Sitting st : sittings.forRoom(roomId)) {
            ExamSlot s = slots.findInTenant(st.getSlotId()).orElse(null);
            if (s == null || s.getStatus() != ExamSlot.Status.PUBLISHED || !s.cbt()) continue;
            all.add(new Current(st, s));
        }
        Duration opens = Duration.ofMinutes(props.signInOpensMinutes());
        Optional<Current> live = all.stream().filter(c -> !c.sitting().ended() && (c.sitting().started()
                || (!now.isBefore(c.slot().getStartsAt().minus(opens)) && now.isBefore(c.slot().getEndsAt().plus(Duration.ofHours(3))))))
                .min(Comparator.comparing(c -> c.slot().getStartsAt()));
        if (live.isPresent()) return live;
        Optional<Current> next = all.stream().filter(c -> !c.sitting().ended() && c.slot().getStartsAt().isAfter(now)).min(Comparator.comparing(c -> c.slot().getStartsAt()));
        if (next.isPresent()) return next;
        return all.stream().max(Comparator.comparing(c -> c.slot().getStartsAt()));
    }

    /** The room a set-up hall computer is in (403 with the room's names when this computer is not set up for it). */
    public Map<String, Object> room(String key, String computerSecret) {
        Instant now = clock.now();
        return tx.execute(t -> {
            RoomSetup r = hall(key);
            HallComputer pc = computers.require(computerSecret, r.getRoomId(), now, true);
            Optional<Current> cur = current(r.getRoomId(), now);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("serverTime", now);
            m.put("computer", computers.view(pc, now));
            if (cur.isEmpty()) {
                m.put("sitting", null);
                m.put("message", "No exam is booked in this room.");
                return m;
            }
            Sitting st = cur.get().sitting();
            ExamSlot s = cur.get().slot();
            m.put("centre", st.getCentreName());
            m.put("room", st.getRoomName());
            Map<String, Object> sm = new LinkedHashMap<>();
            sm.put("id", st.getId());
            sm.put("course", s.getCourseCode() + " · " + s.getCourseTitle());
            sm.put("label", Labels.when(s.getStartsAt(), s.getEndsAt()));
            sm.put("status", st.getStatus().name());
            sm.put("startsAt", s.getStartsAt());
            sm.put("lateUntil", st.started() ? st.getStartedAt().plus(Duration.ofMinutes(props.lateMinutes())) : null);
            m.put("sitting", sm);
            Instant opensAt = s.getStartsAt().minus(Duration.ofMinutes(props.signInOpensMinutes()));
            m.put("message", st.ended() ? s.getCourseCode() + " has ended in this room."
                    : now.isBefore(opensAt) ? s.getCourseCode() + " starts at " + Labels.time(s.getStartsAt()) + ". Sign-in opens at " + Labels.time(opensAt) + "."
                    : st.started() ? s.getCourseCode() + " has started. You can still sign in until "
                    + Labels.time(st.getStartedAt().plus(Duration.ofMinutes(props.lateMinutes()))) + "."
                    : "Sign in with your matric number and the slip code for " + s.getCourseCode() + ".");
            return m;
        });
    }

    // ------------------------------------------------------------------ sign-in

    public record SignedIn(Map<String, Object> body) {}

    public Map<String, Object> signIn(SignInIn in, String computerSecret) {
        // only on a computer set up for this room (checked before the slip code, so slip codes cannot be tried from anywhere else)
        tx.executeWithoutResult(st -> computers.require(computerSecret, hall(in == null ? null : in.hallKey()).getRoomId(), clock.now(), true));
        String matric = in.matricNumber() == null ? "" : in.matricNumber().trim().toUpperCase(Locale.ROOT);
        if (matric.isEmpty() || in.slipCode() == null || in.slipCode().isBlank()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid",
                "Enter your matric number and slip code.", Map.of("matricNumber", "Enter your matric number.", "slipCode", "Enter the slip code from your exam slip."));
        String triesKey = "cbt:tries:" + TenantContext.require() + ":" + matric;
        String t = redis.opsForValue().get(triesKey);
        if (t != null && Integer.parseInt(t) >= SIGN_IN_TRIES) throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "too_many_tries",
                "Too many tries. Ask the invigilator to help you sign in.");
        Instant now = clock.now();
        Map<String, Object> out = tx.execute(st -> signInTx(in, matric, now, computerSecret));
        if (out == null) {
            Long n = redis.opsForValue().increment(triesKey);
            if (n != null && n == 1) redis.expire(triesKey, Duration.ofMinutes(15));
            throw new ApiException(HttpStatus.UNAUTHORIZED, "wrong_details", "That matric number and slip code do not match. Check your slip, or ask the invigilator.");
        }
        redis.delete(triesKey);
        return out;
    }

    /** Null when the matric number and slip code do not match any booking (counted as a wrong try). */
    Map<String, Object> signInTx(SignInIn in, String matric, Instant now, String computerSecret) {
        RoomSetup hall = hall(in.hallKey());
        HallComputer pc = computers.require(computerSecret, hall.getRoomId(), now, true);
        Candidate c = null;
        for (Candidate x : candidates.bookedByMatric(matric)) {
            if (slips.matches(x, in.slipCode())) {
                c = x;
                break;
            }
        }
        if (c == null) return null;
        ExamSlot s = slots.findInTenant(c.getSlotId()).orElseThrow();
        if (s.getStatus() != ExamSlot.Status.PUBLISHED || !s.cbt()) throw new ApiException(HttpStatus.CONFLICT, "wrong_slot",
                "This slip code is not for a CBT exam that is on. Ask the invigilator.");
        c = candidates.lock(c.getId()).orElseThrow();
        Sitting st = c.getSittingId() == null ? null : sittings.findInTenant(c.getSittingId()).orElse(null);
        Attempt existing = attempts.lockForCandidate(c.getId()).orElse(null);
        if (existing != null && existing.submitted()) throw new ApiException(HttpStatus.CONFLICT, "already_submitted",
                "You have already submitted " + s.getCourseCode() + ". Your receipt is " + existing.getReceiptCode() + ".");
        if (!c.eligible()) {
            boolean paid = false;
            try {
                paid = c.getEligibility() == Candidate.Eligibility.NOT_PAID && fees.paid(s.getSemesterId(), List.of(c.getStudentId())).getOrDefault(c.getStudentId(), false);
            } catch (RuntimeException ignored) { }
            if (!paid) throw new ApiException(HttpStatus.FORBIDDEN, "not_eligible", c.getEligibility() == Candidate.Eligibility.NOT_PAID
                    ? "You cannot sit this exam: your fee for this semester is not paid. Pay it, then see the invigilator."
                    : "You cannot sit this exam: you are not registered for " + s.getCourseCode() + ". See the invigilator.");
            c.setEligibility(Candidate.Eligibility.ELIGIBLE);
        }
        if (st == null) throw new ApiException(HttpStatus.CONFLICT, "no_seat", "You do not have a seat for " + s.getCourseCode() + " yet. Ask the invigilator.");
        String booked = st.getCentreName() + " · " + st.getRoomName() + " for " + s.getCourseCode() + ", " + Labels.at(s.getStartsAt());
        if (!st.getCentreId().equals(hall.getCentreId())) throw new ApiException(HttpStatus.CONFLICT, "wrong_centre",
                "You are booked at " + booked + ". Ask the invigilator: only the exams unit can move you.", null,
                Map.of("booked", Map.of("centre", st.getCentreName(), "room", st.getRoomName(), "seat", c.getSeat(), "label", Labels.at(s.getStartsAt()))));
        if (!st.getRoomId().equals(hall.getRoomId())) throw new ApiException(HttpStatus.CONFLICT, "wrong_room",
                "Your seat is " + c.getSeat() + " in " + st.getRoomName() + ". Please go to " + st.getRoomName() + ".");
        Instant opensAt = s.getStartsAt().minus(Duration.ofMinutes(props.signInOpensMinutes()));
        if (now.isBefore(opensAt)) throw new ApiException(HttpStatus.CONFLICT, "wrong_slot",
                "Your " + s.getCourseCode() + " exam is " + Labels.at(s.getStartsAt()) + ". Sign-in opens at " + Labels.time(opensAt)
                        + (Labels.date(opensAt).equals(Labels.date(now)) ? "" : " on " + Labels.day(Labels.date(opensAt))) + ".");
        if (st.ended()) throw new ApiException(HttpStatus.CONFLICT, "session_ended", "This exam has ended.");
        if (!st.started() && now.isAfter(s.getEndsAt().plus(Duration.ofHours(3)))) throw new ApiException(HttpStatus.CONFLICT, "session_ended", "This exam has ended.");
        if (existing == null && st.started() && now.isAfter(st.getStartedAt().plus(Duration.ofMinutes(props.lateMinutes()))))
            throw new ApiException(HttpStatus.CONFLICT, "sign_in_closed", "Sign-in closed at "
                    + Labels.time(st.getStartedAt().plus(Duration.ofMinutes(props.lateMinutes()))) + ". Please see the invigilator.");

        String token = Tokens.random(32);
        String hash = Tokens.sha256(token);
        int credited = 0;
        boolean resumed = existing != null;
        Attempt a = existing;
        if (a == null) {
            a = new Attempt();
            a.setId(UUID.randomUUID());
            a.setCandidateId(c.getId());
            a.setSlotId(s.getId());
            a.setSittingId(st.getId());
            a.setExamId(s.getExamId());
            a.setStudentId(c.getStudentId());
            a.setReceiptCode(receipt());
            a.setStatus(Attempt.Status.IN_PROGRESS);
            a.setFirstSignInAt(now);
            a.setSignIns(1);
            a.setHandoverStatus(Attempt.Handover.NONE);
            a.setCreatedAt(now);
            c.setAttendance(Candidate.Attendance.PRESENT);
            c.setAbsenceReason(null);
        } else {
            revoke(a.getTokenHash(), a.getId());
            a.setSignIns(a.getSignIns() + 1);
            a.setSittingId(st.getId());
            if (a.getPausedAt() != null) {
                // moved by the invigilator: paused from the move until now
                a.setPausedSeconds(a.getPausedSeconds() + (int) Math.max(0, Duration.between(a.getPausedAt(), now).getSeconds()));
                a.setPausedAt(null);
            } else if (a.getStatus() == Attempt.Status.IN_PROGRESS && st.started() && st.getPausedAt() == null) {
                // automatic on return: the time since the server last heard from her (a power cut, a closed browser)
                Instant from = a.getLastContactAt().isBefore(st.getStartedAt()) ? st.getStartedAt() : a.getLastContactAt();
                credited = ClockRules.credit(from, now, a.getAutoPauseSeconds(), props.maxAutoPauseMinutes(), RESUME_GRACE_SECONDS);
                a.setPausedSeconds(a.getPausedSeconds() + credited);
                a.setAutoPauseSeconds(a.getAutoPauseSeconds() + credited);
            }
        }
        a.setTokenHash(hash);
        a.setTokenIssuedAt(now);
        a.setComputerId(pc.getId());
        a.setDeviceId(in.deviceId() == null ? null : in.deviceId().length() > 100 ? in.deviceId().substring(0, 100) : in.deviceId());
        a.setLastContactAt(now);
        a.setUpdatedAt(now);
        attempts.saveAndFlush(a);
        c.setUpdatedAt(now);
        audit.record(new AuditService.Entry(TenantContext.require(), new AuditService.Actor(c.getUserId(), TenantContext.require(), c.getFullName(), "STUDENT"),
                "CBT_SIGN_IN", "CBT", a.getId(), c.getFullName() + " (" + c.getMatricNumber() + ") " + (resumed ? "signed in again" : "signed in") + " at "
                + st.getCentreName() + " · " + st.getRoomName() + " · " + c.getSeat() + (pc.getLabel() == null ? "" : " (computer " + pc.getLabel() + ")") + " for " + s.getCourseCode()
                + (credited > 0 ? " · " + credited + " s given back" : ""), null, null));

        String seat = SeatLabels.normalise(in.seat() != null && !in.seat().isBlank() ? in.seat() : pc.getLabel());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("token", token);
        out.put("attemptId", a.getId());
        out.put("candidate", Map.of("fullName", c.getFullName(), "matricNumber", c.getMatricNumber(), "seat", c.getSeat()));
        out.put("exam", Map.of("course", s.getCourseCode() + " · " + s.getCourseTitle(), "durationMinutes", s.getDurationMinutes(),
                "label", Labels.when(s.getStartsAt(), s.getEndsAt())));
        out.put("receiptCode", a.getReceiptCode());
        out.put("resumed", resumed);
        out.put("pausedSecondsCredited", credited);
        out.put("seatNote", seat != null && !seat.equals(c.getSeat()) ? "Your seat is " + c.getSeat() + ". Please move to it." : null);
        out.put("state", a.getStatus() == Attempt.Status.AWAITING_SYNC ? "AWAITING_SYNC" : st.started() ? "WRITING" : "SIGNED_IN");
        out.put("clock", clock(st, c, a, now));
        out.put("serverTime", now);
        // her answers as the server has them, so another computer (a move, a dead computer) carries on where she was
        ResumeState r = resumeState(a, TenantContext.require());
        out.put("lastSeq", r.lastSeq());
        out.put("ackedThrough", r.ackedThrough());
        out.put("nextSeq", r.nextSeq());
        out.put("missing", r.missing());
        out.put("answers", r.answers());
        out.put("flagged", r.flagged());
        return out;
    }

    /** The server's copy of an attempt's answers (her own answers only; read-only, so signing in again gives the same). */
    ResumeState resumeState(Attempt a, UUID tenant) {
        if (a.getEvents() == 0 && a.getAckedThrough() == 0) {
            Integer any = jdbc.queryForObject("select count(*) from answer_events where attempt_id = ? and tenant_id = ?", Integer.class, a.getId(), tenant);
            if (any == null || any == 0) return ResumeRules.of(0, List.of(), List.of());
        }
        List<Integer> above = jdbc.queryForList("select seq from answer_events where attempt_id = ? and tenant_id = ? and seq > ? order by seq limit 20000",
                Integer.class, a.getId(), tenant, a.getAckedThrough());
        List<StoredAnswer> answers = jdbc.query("select question_id, answer, seq, answered_at from answers where attempt_id = ? and tenant_id = ? and answer is not null order by seq",
                (rs, n) -> {
                    JsonNode v;
                    try {
                        v = json.readTree(rs.getString(2));
                    } catch (Exception e) {
                        v = null;
                    }
                    Timestamp t = rs.getTimestamp(4);
                    return new StoredAnswer(rs.getString(1), v, rs.getInt(3), t == null ? null : t.toInstant());
                }, a.getId(), tenant);
        List<StoredFlag> flags = jdbc.query("select question_id, flagged, seq from flags where attempt_id = ? and tenant_id = ? order by seq",
                (rs, n) -> new StoredFlag(rs.getString(1), rs.getBoolean(2), rs.getInt(3)), a.getId(), tenant);
        return ResumeRules.of(a.getAckedThrough(), above, answers, flags);
    }

    String receipt() {
        for (int i = 0; i < 20; i++) {
            String r = Receipts.next();
            if (attempts.receiptUsed(r) == 0) return r;
        }
        throw new IllegalStateException("No free receipt code");
    }

    void revoke(String hash, UUID attemptId) {
        if (hash == null) return;
        redis.opsForValue().set("cbt:revoked:" + hash, attemptId.toString(), Duration.ofDays(2));
    }

    /** The attempt for a token, or 401 (revoked: signed in elsewhere or moved; unknown: signed out). */
    Attempt byToken(String token, boolean lock) {
        if (token == null || token.isBlank()) throw new ApiException(HttpStatus.UNAUTHORIZED, "signed_out", "Sign in with your matric number and slip code.");
        String hash = Tokens.sha256(token.trim());
        Optional<Attempt> a = lock ? attempts.lockByToken(hash) : attempts.byToken(hash);
        if (a.isPresent()) return a.get();
        String revoked = redis.opsForValue().get("cbt:revoked:" + hash);
        if (revoked != null && revoked.startsWith("removed:")) throw new ApiException(HttpStatus.UNAUTHORIZED, "computer_removed",
                "The invigilator removed this computer from the room. Ask the invigilator which computer to use and sign in there: your saved answers carry on.");
        if (revoked != null) throw new ApiException(HttpStatus.UNAUTHORIZED, "token_revoked",
                "You signed in on another computer, or the invigilator moved you. Continue there, or sign in again here.");
        throw new ApiException(HttpStatus.UNAUTHORIZED, "signed_out", "Sign in with your matric number and slip code.");
    }

    // ------------------------------------------------------------------ the clock

    public ClockView clock(Sitting st, Candidate c, Attempt a, Instant now) {
        ClockRules.Room room = new ClockRules.Room(st.getStartedAt(), durationOf(st), st.getPausedSeconds(), st.getPausedAt(), st.getExtraMinutes(), st.getEndedAt());
        ClockRules.Person p = new ClockRules.Person(c.getExtraMinutes(), a == null ? 0 : a.getPausedSeconds(), a == null ? null : a.getPausedAt(),
                a != null && a.getStatus() != Attempt.Status.IN_PROGRESS);
        ClockRules.Clock k = ClockRules.clock(room, p, now);
        String reason = null;
        if (k.status() == ClockRules.Status.PAUSED) reason = st.getPausedAt() != null
                ? (st.getPauseReason() == null ? "The invigilator has paused the exam" : st.getPauseReason()) + " · the clock is paused for the whole room"
                : "You were moved · your clock is paused until you sign in at your new seat";
        return new ClockView(k.status().name(), k.startedAt(), k.endsAt(), k.endsAt() == null ? null : Labels.time(k.endsAt()), k.remainingSeconds(),
                st.getExtraMinutes() + c.getExtraMinutes(), reason, k.fiveMinutes() ? "FIVE_MINUTES" : null);
    }

    private final Map<UUID, Integer> durations = Collections.synchronizedMap(new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, Integer> e) {
            return size() > 2000;
        }
    });

    int durationOf(Sitting st) {
        Integer d = durations.get(st.getSlotId());
        if (d != null) return d;
        int v = slots.findInTenant(st.getSlotId()).map(ExamSlot::getDurationMinutes).orElse(0);
        durations.put(st.getSlotId(), v);
        return v;
    }

    public void forgetDuration(UUID slotId) {
        durations.remove(slotId);
    }

    // ------------------------------------------------------------------ the paper

    public Map<String, Object> paper(String token, String computerSecret) {
        Instant now = clock.now();
        Attempt a = tx.execute(t -> {
            Attempt x = byToken(token, false);
            computers.require(computerSecret, sittings.findInTenant(x.getSittingId()).orElseThrow().getRoomId(), now, false);
            return x;
        });
        if (a.getPaperJson() == null) {
            // a make-up (an earlier attempt at this exam) gets a fresh draw
            Integer earlier = jdbc.queryForObject("select count(*) from attempts where exam_id = ? and student_id = ? and id <> ? and created_at < ?",
                    Integer.class, a.getExamId(), a.getStudentId(), a.getId(), Timestamp.from(a.getCreatedAt()));
            Paper p = exams.paper(a.getExamId(), a.getStudentId(), a.getId(), earlier == null ? 0 : earlier);
            List<String> ids = questionIds(p.paper());
            String text;
            try {
                text = json.writeValueAsString(p.paper());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            tx.executeWithoutResult(t -> {
                Attempt x = attempts.lock(a.getId()).orElseThrow();
                if (x.getPaperJson() != null) return; // another request stored it first: keep that one
                x.setPaperId(p.paperId());
                x.setPaperVersion(p.version());
                x.setPaperChecksum(p.checksum());
                x.setPaperJson(text);
                x.setQuestionIds(String.join("\n", ids));
                x.setQuestions(ids.size());
                x.setUpdatedAt(now);
            });
        }
        return tx.execute(t -> {
            Attempt x = byToken(token, false);
            Candidate c = candidates.findInTenant(x.getCandidateId()).orElseThrow();
            Sitting st = sittings.findInTenant(x.getSittingId()).orElseThrow();
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("attemptId", x.getId());
            out.put("paperId", x.getPaperId());
            out.put("version", x.getPaperVersion());
            out.put("checksum", x.getPaperChecksum());
            try {
                out.put("paper", json.readTree(x.getPaperJson()));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            out.put("questions", x.getQuestions());
            out.put("receiptCode", x.getReceiptCode());
            out.put("clock", clock(st, c, x, now));
            out.put("serverTime", now);
            return out;
        });
    }

    /** Every questions[].id in the paper, at any depth, in order. */
    static List<String> questionIds(JsonNode paper) {
        List<String> out = new ArrayList<>();
        collect(paper, out);
        return out;
    }

    private static void collect(JsonNode n, List<String> out) {
        if (n == null) return;
        if (n.isArray()) {
            for (JsonNode x : n) collect(x, out);
            return;
        }
        if (!n.isObject()) return;
        n.fields().forEachRemaining(e -> {
            if (e.getKey().equals("questions") && e.getValue().isArray()) {
                for (JsonNode q : e.getValue()) {
                    if (q.hasNonNull("questionId")) out.add(q.get("questionId").asText());
                else if (q.hasNonNull("id")) out.add(q.get("id").asText());
                    collect(q, out);
                }
            } else if (e.getValue().isContainerNode()) {
                collect(e.getValue(), out);
            }
        });
    }

    // ------------------------------------------------------------------ the receipt

    public Map<String, Object> receipt(String token) {
        return tx.execute(t -> {
            Attempt a = byToken(token, false);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("receiptCode", a.getReceiptCode());
            out.put("submitted", a.submitted());
            out.put("submittedAt", a.getSubmittedAt());
            out.put("submittedLabel", a.getSubmittedAt() == null ? null : Labels.at(a.getSubmittedAt()));
            out.put("answered", a.getAnswered());
            out.put("questions", a.getQuestions());
            out.put("emailed", a.getReceiptSentAt() != null);
            out.put("syncedLate", a.isSyncedLate());
            out.put("state", a.getStatus().name());
            return out;
        });
    }

    // ------------------------------------------------------------------ the answer sync

    public SyncOut sync(String token, String computerSecret, SyncIn in) {
        Instant now = clock.now();
        return tx.execute(t -> syncTx(token, computerSecret, in == null ? new SyncIn(List.of(), null, false, null, null) : in, now));
    }

    SyncOut syncTx(String token, String computerSecret, SyncIn in, Instant now) {
        Attempt a = byToken(token, true);
        Candidate c = candidates.findInTenant(a.getCandidateId()).orElseThrow();
        Sitting st = sittings.findInTenant(a.getSittingId()).orElseThrow();
        // the answers come only from a set-up computer of her room (a run-out set-up does not stop an exam already being written)
        computers.require(computerSecret, st.getRoomId(), now, false);
        UUID tenant = TenantContext.require();
        a.setLastContactAt(now);
        if (in.lastSeq() != null && in.lastSeq() > a.getClientLastSeq()) a.setClientLastSeq(in.lastSeq());
        boolean wantsFinal = Boolean.TRUE.equals(in.fin());
        if (wantsFinal && a.getFinalSeq() == null && !a.submitted()) {
            int f = in.finalSeq() != null ? in.finalSeq() : in.lastSeq() != null ? in.lastSeq() : a.getAckedThrough();
            a.setFinalSeq(Math.max(0, f));
            if (a.getFinalSeq() > a.getClientLastSeq()) a.setClientLastSeq(a.getFinalSeq());
        }

        List<Integer> acked = new ArrayList<>();
        List<Rejected> rejected = new ArrayList<>();
        List<SyncEvent> events = in.events() == null ? List.of() : in.events();
        Set<String> onPaper = a.getQuestionIds() == null ? null : new HashSet<>(Arrays.asList(a.getQuestionIds().split("\n")));
        Instant hardEnd = null;
        if (a.getStatus() == Attempt.Status.AWAITING_SYNC && a.getEndedAt() != null) hardEnd = a.getEndedAt().plusSeconds(LATE_EVENT_SECONDS);
        else if (st.started()) {
            Instant ends = clock(st, c, a, now).endsAt();
            if (ends != null) hardEnd = ends.plusSeconds(LATE_EVENT_SECONDS);
        }
        // what may be stored; refusals that use up a seq (so the run 1..n stays unbroken) are kept with their reason
        List<SyncEvent> fresh = new ArrayList<>();
        List<Rejected> consumed = new ArrayList<>();
        Map<Integer, SyncEvent> bySeq = new HashMap<>();
        Set<Integer> seen = new HashSet<>();
        for (SyncEvent e : events) {
            if (e == null || e.seq() == null || e.seq() <= 0) {
                rejected.add(new Rejected(e == null || e.seq() == null ? 0 : e.seq(), "bad_seq"));
                continue;
            }
            int seq = e.seq();
            if (!seen.add(seq)) continue;
            bySeq.put(seq, e);
            if (a.submitted() || (a.getFinalSeq() != null && seq > a.getFinalSeq())) {
                // after the end: replays of what is stored are acknowledged, anything new is refused
                fresh.add(e);
                continue;
            }
            if (e.questionId() == null || e.questionId().isBlank() || e.questionId().length() > 100) { consumed.add(new Rejected(seq, "bad_question")); continue; }
            if (onPaper != null && !onPaper.contains(e.questionId())) { consumed.add(new Rejected(seq, "not_on_paper")); continue; }
            // a flag event carries no answer (anything sent with it is ignored)
            String ans = e.flagEvent() || e.answer() == null || e.answer().isNull() ? null : e.answer().toString();
            if (ans != null && ans.length() > MAX_ANSWER) { consumed.add(new Rejected(seq, "answer_too_long")); continue; }
            if (!st.started()) { consumed.add(new Rejected(seq, "not_started")); continue; }
            if (hardEnd != null && e.at() != null && e.at().isAfter(hardEnd)) { consumed.add(new Rejected(seq, "after_time")); continue; }
            fresh.add(e);
        }
        if (!consumed.isEmpty()) {
            List<SyncEvent> refused = new ArrayList<>();
            Map<Integer, String> why = new HashMap<>();
            for (Rejected r : consumed) {
                SyncEvent e = bySeq.get(r.seq());
                refused.add(new SyncEvent(e.seq(), e.questionId() == null ? "" : e.questionId().length() > 100 ? e.questionId().substring(0, 100) : e.questionId(),
                        null, e.at(), e.flag()));
                why.put(r.seq(), r.reason());
            }
            insertRefused(a.getId(), tenant, refused, why, now);
            rejected.addAll(consumed);
        }
        if (!fresh.isEmpty()) {
            boolean closed = a.submitted();
            List<SyncEvent> storable = new ArrayList<>();
            List<Integer> replayOnly = new ArrayList<>();
            for (SyncEvent e : fresh) {
                if (closed || (a.getFinalSeq() != null && e.seq() > a.getFinalSeq())) replayOnly.add(e.seq());
                else storable.add(e);
            }
            if (!replayOnly.isEmpty()) {
                Set<Integer> stored = new HashSet<>(jdbc.query(con -> {
                    PreparedStatement ps = con.prepareStatement("select seq from answer_events where attempt_id = ? and seq = any(?)");
                    ps.setObject(1, a.getId());
                    ps.setArray(2, con.createArrayOf("int4", replayOnly.toArray()));
                    return ps;
                }, (rs, n) -> rs.getInt(1)));
                for (int seq : replayOnly) {
                    if (stored.contains(seq)) acked.add(seq);
                    else rejected.add(new Rejected(seq, "submitted"));
                }
            }
            if (!storable.isEmpty()) {
                List<Integer> inserted = insertEvents(a.getId(), tenant, storable, now);
                Set<Integer> ins = new HashSet<>(inserted);
                // the newest new event per question goes to answers, or to flags for a flag event (an older one never overwrites a newer
                // one); flags never touch the answers, so they never count towards marking
                Map<String, SyncEvent> newest = new HashMap<>();
                Map<String, SyncEvent> newestFlag = new HashMap<>();
                for (SyncEvent e : storable) {
                    if (!ins.contains(e.seq())) continue;
                    (e.flagEvent() ? newestFlag : newest).merge(e.questionId(), e, (x, y) -> x.seq() >= y.seq() ? x : y);
                }
                if (!newest.isEmpty()) upsertAnswers(a.getId(), tenant, newest.values(), now);
                if (!newestFlag.isEmpty()) upsertFlags(a.getId(), tenant, newestFlag.values(), now);
                a.setEvents(a.getEvents() + inserted.size());
                storable.forEach(e -> acked.add(e.seq()));
                if (!newest.isEmpty()) a.setAnswered(count(a.getId()));
            }
        }
        // how far everything is in, and what is missing
        int upTo = Math.max(a.getClientLastSeq(), a.getFinalSeq() == null ? 0 : a.getFinalSeq());
        List<Integer> above = jdbc.queryForList("select seq from answer_events where attempt_id = ? and seq > ? order by seq limit 20000", Integer.class,
                a.getId(), a.getAckedThrough());
        a.setAckedThrough(SyncRules.ackedThrough(a.getAckedThrough(), above));
        List<String> missing = SyncRules.missing(a.getAckedThrough(), upTo, above, 50);

        String message = null;
        if (!a.submitted() && a.getFinalSeq() != null && a.getAckedThrough() >= a.getFinalSeq()) {
            boolean late = a.getStatus() == Attempt.Status.AWAITING_SYNC;
            ClockView k = clock(st, c, a, now);
            Attempt.SubmitKind kind = late ? Attempt.SubmitKind.LATE_SYNC : "ENDED".equals(k.status()) ? Attempt.SubmitKind.TIME_UP : Attempt.SubmitKind.ONLINE;
            submitter.submit(a, kind, now, null);
            message = late ? "Your answers have reached the university. Receipt " + a.getReceiptCode() + "."
                    : "Your exam is submitted. Receipt " + a.getReceiptCode() + ".";
        } else if (a.getFinalSeq() != null && !a.submitted()) {
            message = "Sending your last answers…";
        }
        a.setUpdatedAt(now);
        ClockView k = clock(st, c, a, now);
        String state = a.submitted() ? "SUBMITTED" : a.getStatus() == Attempt.Status.AWAITING_SYNC ? "AWAITING_SYNC" : !st.started() ? "SIGNED_IN"
                : "PAUSED".equals(k.status()) ? "PAUSED" : "WRITING";
        Collections.sort(acked);
        return new SyncOut(acked, a.getAckedThrough(), missing, rejected, now, k, state, a.submitted(), a.getReceiptCode(), message);
    }

    List<Integer> insertEvents(UUID attemptId, UUID tenant, List<SyncEvent> es, Instant now) {
        Integer[] seqs = es.stream().map(SyncEvent::seq).toArray(Integer[]::new);
        String[] qs = es.stream().map(SyncEvent::questionId).toArray(String[]::new);
        String[] ans = es.stream().map(e -> e.flagEvent() || e.answer() == null || e.answer().isNull() ? null : e.answer().toString()).toArray(String[]::new);
        Boolean[] flag = es.stream().map(SyncEvent::flag).toArray(Boolean[]::new);
        Timestamp[] at = es.stream().map(e -> e.at() == null ? null : Timestamp.from(e.at())).toArray(Timestamp[]::new);
        return jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    insert into answer_events (attempt_id, seq, tenant_id, question_id, answer, client_at, received_at, flag)
                    select ?, x.seq, ?, x.q, x.a, x.at, ?, x.f from unnest(?::int4[], ?::text[], ?::text[], ?::timestamptz[], ?::bool[]) as x(seq, q, a, at, f)
                    on conflict (attempt_id, seq) do nothing returning seq""");
            ps.setObject(1, attemptId);
            ps.setObject(2, tenant);
            ps.setTimestamp(3, Timestamp.from(now));
            ps.setArray(4, con.createArrayOf("int4", seqs));
            ps.setArray(5, con.createArrayOf("text", qs));
            ps.setArray(6, con.createArrayOf("text", ans));
            ps.setArray(7, con.createArrayOf("timestamptz", at));
            ps.setArray(8, con.createArrayOf("bool", flag));
            return ps;
        }, (rs, n) -> rs.getInt(1));
    }

    void insertRefused(UUID attemptId, UUID tenant, List<SyncEvent> es, Map<Integer, String> why, Instant now) {
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    insert into answer_events (attempt_id, seq, tenant_id, question_id, answer, client_at, received_at, rejected, flag)
                    select ?, x.seq, ?, x.q, null, x.at, ?, x.r, x.f from unnest(?::int4[], ?::text[], ?::timestamptz[], ?::text[], ?::bool[]) as x(seq, q, at, r, f)
                    on conflict (attempt_id, seq) do nothing""");
            ps.setObject(1, attemptId);
            ps.setObject(2, tenant);
            ps.setTimestamp(3, Timestamp.from(now));
            ps.setArray(4, con.createArrayOf("int4", es.stream().map(SyncEvent::seq).toArray()));
            ps.setArray(5, con.createArrayOf("text", es.stream().map(SyncEvent::questionId).toArray()));
            ps.setArray(6, con.createArrayOf("timestamptz", es.stream().map(e -> e.at() == null ? null : Timestamp.from(e.at())).toArray()));
            ps.setArray(7, con.createArrayOf("text", es.stream().map(e -> why.get(e.seq())).toArray()));
            ps.setArray(8, con.createArrayOf("bool", es.stream().map(SyncEvent::flag).toArray()));
            return ps;
        });
    }

    void upsertAnswers(UUID attemptId, UUID tenant, Collection<SyncEvent> es, Instant now) {
        List<SyncEvent> list = new ArrayList<>(es);
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    insert into answers (attempt_id, question_id, tenant_id, seq, answer, answered_at, updated_at)
                    select ?, x.q, ?, x.seq, x.a, x.at, ? from unnest(?::text[], ?::int4[], ?::text[], ?::timestamptz[]) as x(q, seq, a, at)
                    on conflict (attempt_id, question_id) do update set seq = excluded.seq, answer = excluded.answer,
                      answered_at = excluded.answered_at, updated_at = excluded.updated_at
                    where answers.seq < excluded.seq""");
            ps.setObject(1, attemptId);
            ps.setObject(2, tenant);
            ps.setTimestamp(3, Timestamp.from(now));
            Array q = con.createArrayOf("text", list.stream().map(SyncEvent::questionId).toArray());
            ps.setArray(4, q);
            ps.setArray(5, con.createArrayOf("int4", list.stream().map(SyncEvent::seq).toArray()));
            ps.setArray(6, con.createArrayOf("text", list.stream().map(e -> e.answer() == null || e.answer().isNull() ? null : e.answer().toString()).toArray()));
            ps.setArray(7, con.createArrayOf("timestamptz", list.stream().map(e -> e.at() == null ? null : Timestamp.from(e.at())).toArray()));
            return ps;
        });
    }

    /** The latest flag state per question (the highest seq wins, whatever order the events arrive in). */
    void upsertFlags(UUID attemptId, UUID tenant, Collection<SyncEvent> es, Instant now) {
        List<SyncEvent> list = new ArrayList<>(es);
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    insert into flags (attempt_id, question_id, tenant_id, seq, flagged, updated_at)
                    select ?, x.q, ?, x.seq, x.f, ? from unnest(?::text[], ?::int4[], ?::bool[]) as x(q, seq, f)
                    on conflict (attempt_id, question_id) do update set seq = excluded.seq, flagged = excluded.flagged, updated_at = excluded.updated_at
                    where flags.seq < excluded.seq""");
            ps.setObject(1, attemptId);
            ps.setObject(2, tenant);
            ps.setTimestamp(3, Timestamp.from(now));
            ps.setArray(4, con.createArrayOf("text", list.stream().map(SyncEvent::questionId).toArray()));
            ps.setArray(5, con.createArrayOf("int4", list.stream().map(SyncEvent::seq).toArray()));
            ps.setArray(6, con.createArrayOf("bool", list.stream().map(SyncEvent::flag).toArray()));
            return ps;
        });
    }

    int count(UUID attemptId) {
        Integer n = jdbc.queryForObject("select count(*) from answers where attempt_id = ? and answer is not null", Integer.class, attemptId);
        return n == null ? 0 : n;
    }
}
