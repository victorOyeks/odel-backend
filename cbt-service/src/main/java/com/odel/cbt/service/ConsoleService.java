package com.odel.cbt.service;

import com.odel.cbt.client.PeerClient;
import com.odel.cbt.config.CbtClock;
import com.odel.cbt.config.CbtProperties;
import com.odel.cbt.dto.CbtDtos.*;
import com.odel.cbt.dto.PeerDtos.*;
import com.odel.cbt.entity.*;
import com.odel.cbt.repository.*;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.tenancy.TenantContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * The exam-day console (CO-04 … CO-06b, XO-10, XO-10b): every seat live, start, pause and resume the room, extra time for the room or one
 * candidate, moving a candidate to another computer, ending one candidate's exam, incidents, ending the session (no-shows become ABSENT,
 * offline computers wait for their answers), the session report (JSON, PDF, CSV) and the all-centres view.
 */
@Service
public class ConsoleService {
    private final SlotRepository slots;
    private final SittingRepository sittings;
    private final CandidateRepository candidates;
    private final AttemptRepository attempts;
    private final IncidentRepository incidents;
    private final Rooms rooms;
    private final HallService hall;
    private final Submitter submitter;
    private final com.odel.cbt.client.ExamClient exams;
    private final Notifier notifier;
    private final PeerClient peers;
    private final Access access;
    private final AuditService audit;
    private final StringRedisTemplate redis;
    private final CbtClock clock;
    private final CbtProperties props;
    private HallComputers computers;
    private ComputerRemovalRepository removals;

    @org.springframework.beans.factory.annotation.Autowired
    void setComputers(HallComputers computers) {
        this.computers = computers;
    }

    @org.springframework.beans.factory.annotation.Autowired
    void setRemovals(ComputerRemovalRepository removals) {
        this.removals = removals;
    }

    /** How the changes from removed computers ended, per attempt of the sitting (owner decision of 30 Nov 2026). */
    Map<UUID, RemovedComputerRules.Counts> removedCounts(Sitting st) {
        Map<UUID, RemovedComputerRules.Counts> out = new HashMap<>();
        if (removals == null) return out;
        for (Object[] row : removals.outcomesForSitting(st.getId())) {
            UUID id = row[0] instanceof UUID u ? u : UUID.fromString(row[0].toString());
            out.merge(id, RemovedComputerRules.Counts.NONE.plus(row[1].toString(), ((Number) row[2]).intValue()), RemovedComputerRules.Counts::plus);
        }
        return out;
    }

    public ConsoleService(SlotRepository slots, SittingRepository sittings, CandidateRepository candidates, AttemptRepository attempts,
                          IncidentRepository incidents, Rooms rooms, HallService hall, Submitter submitter, com.odel.cbt.client.ExamClient exams,
                          Notifier notifier, PeerClient peers,
                          Access access, AuditService audit, StringRedisTemplate redis, CbtClock clock, CbtProperties props) {
        this.slots = slots;
        this.sittings = sittings;
        this.candidates = candidates;
        this.attempts = attempts;
        this.incidents = incidents;
        this.rooms = rooms;
        this.hall = hall;
        this.submitter = submitter;
        this.exams = exams;
        this.notifier = notifier;
        this.peers = peers;
        this.access = access;
        this.audit = audit;
        this.redis = redis;
        this.clock = clock;
        this.props = props;
    }

    Sitting sitting(UUID id, boolean lock) {
        return (lock ? sittings.lock(id) : sittings.findInTenant(id))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that sitting."));
    }

    ExamSlot slot(Sitting st) {
        return slots.findInTenant(st.getSlotId()).orElseThrow();
    }

    Sitting editable(CurrentUser cu, UUID id) {
        Sitting st = sitting(id, true);
        access.centre(cu, st.getCentreId(), st.getCentreName(), Access.What.CONSOLE);
        if (!slot(st).cbt()) throw new ApiException(HttpStatus.CONFLICT, "paper_sitting", "This is a paper sitting: mark attendance instead.");
        return st;
    }

    // ------------------------------------------------------------------ lists and the console

    @Transactional(readOnly = true)
    public Map<String, Object> today(CurrentUser cu, LocalDate date, UUID centreId) {
        Optional<Set<UUID>> mine = access.centres(cu);
        LocalDate d = date == null ? Labels.date(clock.now()) : date;
        Instant from = Labels.at(d, java.time.LocalTime.MIN), to = Labels.at(d.plusDays(1), java.time.LocalTime.MIN);
        List<Map<String, Object>> items = new ArrayList<>();
        for (ExamSlot s : slots.between(from, to)) {
            if (s.getStatus() != ExamSlot.Status.PUBLISHED) continue;
            for (Sitting st : sittings.forSlot(s.getId())) {
                if (centreId != null && !centreId.equals(st.getCentreId())) continue;
                if (mine.isPresent() && !mine.get().contains(st.getCentreId())) continue;
                List<Candidate> cs = candidates.forSitting(st.getId()).stream().filter(Candidate::booked).toList();
                long signedIn = attempts.forCandidates(cs.stream().map(Candidate::getId).toList()).size();
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", st.getId());
                m.put("slot", Map.of("id", s.getId(), "course", Views.course(s), "label", Labels.when(s.getStartsAt(), s.getEndsAt()), "mode", s.getMode().name()));
                m.put("centre", new Ref(st.getCentreId(), st.getCentreName(), st.getCentreCode()));
                m.put("room", st.getRoomName());
                m.put("status", st.getStatus().name());
                m.put("expected", cs.size());
                m.put("signedIn", signedIn);
                items.add(m);
            }
        }
        return Map.of("date", d.toString(), "items", items);
    }

    record Seat(Candidate c, Attempt a) {}

    @Transactional(readOnly = true)
    public Map<String, Object> console(CurrentUser cu, UUID id) {
        Sitting st = sitting(id, false);
        access.centre(cu, st.getCentreId(), st.getCentreName(), Access.What.READ);
        return view(st, access.can(cu, st.getCentreId(), Access.What.CONSOLE));
    }

    Map<String, Object> view(Sitting st, boolean canEdit) {
        ExamSlot s = slot(st);
        Instant now = clock.now();
        List<Candidate> cs = candidates.forSitting(st.getId()).stream().filter(Candidate::booked).filter(Candidate::seated).toList();
        Map<UUID, Attempt> att = cs.isEmpty() ? Map.of() : attempts.forCandidates(cs.stream().map(Candidate::getId).toList()).stream()
                .collect(Collectors.toMap(Attempt::getCandidateId, a -> a));
        CbtCentre centre = rooms.centre(st.getCentreId());
        Rooms.RoomInfo room = rooms.room(centre, st.getRoomId());
        RoomSetup setup = rooms.setup(st.getRoomId(), st.getCentreId());
        Map<String, Integer> tiles = new LinkedHashMap<>();
        for (String k : List.of("expected", "signedIn", "writing", "offline", "paused", "submitted", "absent", "notStarted", "awaitingSync")) tiles.put(k, 0);
        tiles.put("expected", cs.size());
        List<Map<String, Object>> seats = new ArrayList<>();
        Set<String> taken = new HashSet<>();
        for (Candidate c : cs.stream().sorted(Comparator.comparing(Candidate::getSeat)).toList()) {
            Attempt a = att.get(c.getId());
            String state = Views.state(c, a, st, now, props.offlineSeconds());
            taken.add(c.getSeat());
            if (a != null) tiles.merge("signedIn", 1, Integer::sum);
            switch (state) {
                case "WRITING" -> tiles.merge("writing", 1, Integer::sum);
                case "OFFLINE" -> tiles.merge("offline", 1, Integer::sum);
                case "PAUSED" -> tiles.merge("paused", 1, Integer::sum);
                case "SUBMITTED" -> tiles.merge("submitted", 1, Integer::sum);
                case "ABSENT" -> tiles.merge("absent", 1, Integer::sum);
                case "AWAITING_SYNC" -> tiles.merge("awaitingSync", 1, Integer::sum);
                case "SEATED" -> tiles.merge("notStarted", 1, Integer::sum);
                default -> { }
            }
            ClockView k = hall.clock(st, c, a, now);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("seat", c.getSeat());
            m.put("candidateId", c.getId());
            m.put("fullName", c.getFullName());
            m.put("matricNumber", c.getMatricNumber());
            m.put("state", state);
            m.put("answered", a == null ? 0 : a.getAnswered());
            m.put("questions", a == null ? 0 : a.getQuestions());
            m.put("lastSeenLabel", a == null ? null : Labels.ago(a.getLastContactAt(), now));
            m.put("remainingSeconds", a == null || !st.started() ? null : k.remainingSeconds());
            m.put("extraMinutes", c.getExtraMinutes());
            m.put("receiptCode", a != null && a.submitted() ? a.getReceiptCode() : null);
            m.put("note", c.getNote());
            seats.add(m);
        }
        List<String> free = room.workingSeats(true).stream().filter(x -> !taken.contains(x)).toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", st.getId());
        out.put("slot", Map.of("id", s.getId(), "course", Views.course(s), "label", Labels.when(s.getStartsAt(), s.getEndsAt()), "durationMinutes", s.getDurationMinutes(),
                "kind", s.getKind().name()));
        out.put("centre", new Ref(st.getCentreId(), st.getCentreName(), st.getCentreCode()));
        out.put("room", st.getRoomName());
        out.put("status", st.getStatus().name());
        out.put("hallLink", "/exam-hall?room=" + setup.getHallKey());
        // the room's set-up computers (sign-in works only on them): the count here, the list at …/computers
        int pcs = computers == null ? 0 : computers.count(st.getRoomId(), now);
        out.put("computers", Map.of("count", pcs, "label", HallComputers.countLabel(pcs)));
        out.put("invigilators", st.invigilators().stream().map(u -> new Person(u, peers.name(u))).toList());
        ClockView roomClock = hall.clock(st, new Candidate(), null, now);
        out.put("clock", roomClock);
        out.put("lateUntilLabel", Labels.time((st.started() ? st.getStartedAt() : s.getStartsAt()).plus(Duration.ofMinutes(props.lateMinutes()))));
        out.put("tiles", tiles);
        out.put("seats", seats);
        out.put("freeSeats", free);
        out.put("outOfOrder", List.copyOf(room.outOfOrder()));
        out.put("incidents", incidents.forSitting(st.getId()).stream().map(Views::incident).toList());
        out.put("canEdit", canEdit && !st.ended());
        int missing = tiles.get("notStarted");
        out.put("startWarning", !st.started() && missing > 0 ? missing + " not here. They can sign in until "
                + Labels.time((st.started() ? st.getStartedAt() : later(now, s.getStartsAt())).plus(Duration.ofMinutes(props.lateMinutes()))) + "." : null);
        return out;
    }

    static Instant later(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }

    // ------------------------------------------------------------------ actions

    @Transactional
    public Map<String, Object> start(CurrentUser cu, UUID id, ConfirmIn in) {
        Sitting st = editable(cu, id);
        ExamSlot s = slot(st);
        Instant now = clock.now();
        if (st.started()) return view(st, true);
        if (now.isBefore(s.getStartsAt().minus(Duration.ofMinutes(30)))) throw new ApiException(HttpStatus.CONFLICT, "too_early",
                "You can start from " + Labels.time(s.getStartsAt().minus(Duration.ofMinutes(30))) + " (30 minutes before the start time).");
        List<Candidate> cs = candidates.forSitting(st.getId()).stream().filter(Candidate::booked).filter(Candidate::seated).toList();
        Set<UUID> signed = attempts.forCandidates(cs.stream().map(Candidate::getId).toList()).stream().map(Attempt::getCandidateId).collect(Collectors.toSet());
        long missing = cs.stream().filter(c -> !signed.contains(c.getId())).count();
        if (missing > 0 && (in == null || !Boolean.TRUE.equals(in.confirm()))) throw new ApiException(HttpStatus.CONFLICT, "confirm_start",
                missing + " not here. They can sign in until " + Labels.time(now.plus(Duration.ofMinutes(props.lateMinutes()))) + ". Start anyway?", null,
                Map.of("startWarning", missing + " not here. They can sign in until " + Labels.time(now.plus(Duration.ofMinutes(props.lateMinutes()))) + "."));
        st.setStatus(Sitting.Status.RUNNING);
        st.setStartedAt(now);
        st.setStartedByName(access.actor(cu).name());
        st.setUpdatedAt(now);
        // a candidate who signed in before the start never had a power cut: the waiting time is not a pause
        for (Attempt a : attempts.forCandidates(cs.stream().map(Candidate::getId).toList())) if (a.getLastContactAt().isBefore(now)) a.setLastContactAt(now);
        audit.record(new AuditService.Entry(TenantContext.require(), access.actor(cu), "CBT_SESSION_STARTED", "CBT", st.getId(),
                "Started " + s.getCourseCode() + " in " + st.getRoomName() + " at " + st.getCentreName() + " · " + signed.size() + " of " + cs.size() + " signed in", null, null));
        return view(st, true);
    }

    Incident log(Sitting st, Incident.Kind kind, Candidate c, String note, CurrentUser cu, Instant now) {
        Incident i = new Incident();
        i.setId(UUID.randomUUID());
        i.setSittingId(st.getId());
        i.setKind(kind);
        i.setSeat(c == null ? null : c.getSeat());
        i.setCandidateId(c == null ? null : c.getId());
        i.setCandidateName(c == null ? null : c.getFullName());
        i.setNote(note == null || note.isBlank() ? null : note.trim().length() > 500 ? note.trim().substring(0, 500) : note.trim());
        i.setAt(now);
        i.setByUser(cu == null ? null : cu.userId());
        i.setByName(cu == null ? "The platform" : access.actor(cu).name());
        return incidents.save(i);
    }

    void requireRunning(Sitting st) {
        if (!st.started()) throw new ApiException(HttpStatus.CONFLICT, "not_started", "Start the session first.");
        if (st.ended()) throw new ApiException(HttpStatus.CONFLICT, "ended", "This session has ended.");
    }

    @Transactional
    public Map<String, Object> pause(CurrentUser cu, UUID id, ReasonIn in) {
        Sitting st = editable(cu, id);
        requireRunning(st);
        Instant now = clock.now();
        if (st.getPausedAt() == null) {
            st.setPausedAt(now);
            st.setPauseReason(in == null || in.reason() == null || in.reason().isBlank() ? "Paused by the invigilator" : in.reason().trim());
            st.setStatus(Sitting.Status.PAUSED);
            st.setUpdatedAt(now);
            log(st, Incident.Kind.PAUSED, null, st.getPauseReason(), cu, now);
            audit.record(new AuditService.Entry(TenantContext.require(), access.actor(cu), "CBT_SESSION_PAUSED", "CBT", st.getId(),
                    "Paused " + st.getRoomName() + " at " + st.getCentreName() + ": " + st.getPauseReason(), null, null));
        }
        Map<String, Object> v = view(st, true);
        v.put("message", "Clock paused for the whole room since " + Labels.time(st.getPausedAt()));
        return v;
    }

    @Transactional
    public Map<String, Object> resume(CurrentUser cu, UUID id) {
        Sitting st = editable(cu, id);
        requireRunning(st);
        Instant now = clock.now();
        if (st.getPausedAt() != null) {
            int secs = (int) Math.max(0, Duration.between(st.getPausedAt(), now).getSeconds());
            st.setPausedSeconds(st.getPausedSeconds() + secs);
            st.setPausedAt(null);
            st.setStatus(Sitting.Status.RUNNING);
            st.setUpdatedAt(now);
            // nobody was writing while the room was paused: their silence is not a power cut of their own
            for (Candidate c : candidates.forSitting(st.getId())) attempts.forCandidate(c.getId()).ifPresent(a -> {
                if (a.getStatus() == Attempt.Status.IN_PROGRESS && a.getLastContactAt().isBefore(now)) a.setLastContactAt(now);
            });
            log(st, Incident.Kind.RESUMED, null, "Paused " + Labels.minutes(secs), cu, now);
            audit.record(new AuditService.Entry(TenantContext.require(), access.actor(cu), "CBT_SESSION_RESUMED", "CBT", st.getId(),
                    "Resumed " + st.getRoomName() + " at " + st.getCentreName() + " after " + Labels.minutes(secs), null, null));
        }
        Map<String, Object> v = view(st, true);
        v.put("message", "Clock running again");
        return v;
    }

    static int minutes(MinutesIn in) {
        if (in == null || in.minutes() == null || in.minutes() < 1 || in.minutes() > 120) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid",
                "Enter the extra minutes.", Map.of("minutes", "Give between 1 and 120 minutes."));
        return in.minutes();
    }

    @Transactional
    public Map<String, Object> roomExtraTime(CurrentUser cu, UUID id, MinutesIn in) {
        Sitting st = editable(cu, id);
        requireRunning(st);
        int m = minutes(in);
        Instant now = clock.now();
        st.setExtraMinutes(st.getExtraMinutes() + m);
        st.setUpdatedAt(now);
        long told = candidates.forSitting(st.getId()).stream().filter(Candidate::booked).filter(Candidate::seated).count();
        log(st, Incident.Kind.EXTRA_TIME, null, m + " minutes for the room" + (in.reason() == null ? "" : ": " + in.reason()), cu, now);
        audit.record(new AuditService.Entry(TenantContext.require(), access.actor(cu), "CBT_EXTRA_TIME", "CBT", st.getId(),
                m + " minutes added for " + st.getRoomName() + " at " + st.getCentreName() + (in.reason() == null ? "" : " (" + in.reason() + ")"), null, null));
        Map<String, Object> v = view(st, true);
        v.put("message", m + " minutes added · " + told + " candidates told");
        return v;
    }

    Candidate candidateIn(CurrentUser cu, UUID candidateId) {
        Candidate c = candidates.lock(candidateId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that candidate."));
        if (c.getSittingId() == null) throw new ApiException(HttpStatus.CONFLICT, "no_seat", c.getFullName() + " has no seat in this exam.");
        Sitting st = sitting(c.getSittingId(), false);
        access.centre(cu, st.getCentreId(), st.getCentreName(), Access.What.CONSOLE);
        return c;
    }

    @Transactional
    public Map<String, Object> candidateExtraTime(CurrentUser cu, UUID candidateId, MinutesIn in) {
        Candidate c = candidateIn(cu, candidateId);
        Sitting st = sitting(c.getSittingId(), true);
        requireRunning(st);
        int m = minutes(in);
        Instant now = clock.now();
        c.setExtraMinutes(c.getExtraMinutes() + m);
        c.setUpdatedAt(now);
        log(st, Incident.Kind.EXTRA_TIME, c, m + " minutes" + (in.reason() == null ? "" : ": " + in.reason()), cu, now);
        audit.record(new AuditService.Entry(TenantContext.require(), access.actor(cu), "CBT_EXTRA_TIME", "CBT", c.getId(),
                m + " minutes added for " + c.getFullName() + " (" + c.getSeat() + ")" + (in.reason() == null ? "" : " (" + in.reason() + ")"), null, null));
        Map<String, Object> v = view(st, true);
        v.put("message", m + " minutes added for " + c.getFullName());
        return v;
    }

    /** E-30 / CO-05e: to a free working seat of the same slot at the same centre; her clock pauses until she signs in there. */
    @Transactional
    public Map<String, Object> move(CurrentUser cu, UUID candidateId, MoveIn in) {
        Candidate c = candidateIn(cu, candidateId);
        Sitting from = sitting(c.getSittingId(), true);
        if (from.ended()) throw new ApiException(HttpStatus.CONFLICT, "ended", "This session has ended.");
        ExamSlot s = slot(from);
        String seat = SeatLabels.normalise(in == null ? null : in.seat());
        if (seat == null) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose the new seat.", Map.of("seat", "Choose a free seat, for example A-36."));
        Sitting to = null;
        for (Sitting x : sittings.forSlotCentre(s.getId(), from.getCentreId())) if (seat.startsWith(x.getRoomLetter() + "-")) to = x;
        if (to == null) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "That seat is not in a room of this exam.",
                Map.of("seat", seat + " is not in a room of " + s.getCourseCode() + " at " + from.getCentreName() + "."));
        if (to.ended()) throw new ApiException(HttpStatus.CONFLICT, "ended", "That room's session has ended.");
        CbtCentre centre = rooms.centre(to.getCentreId());
        Rooms.RoomInfo r = rooms.room(centre, to.getRoomId());
        if (!r.allSeats(true).contains(seat)) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "That seat does not exist.", Map.of("seat", seat + " is not a seat in " + r.name() + "."));
        if (r.outOfOrder().contains(seat)) throw new ApiException(HttpStatus.CONFLICT, "seat_out_of_order", seat + " is out of order. Pick a working seat.");
        for (Candidate o : candidates.forSitting(to.getId())) if (o.booked() && seat.equals(o.getSeat()) && !o.getId().equals(c.getId()))
            throw new ApiException(HttpStatus.CONFLICT, "seat_taken", seat + " is " + o.getFullName() + "'s seat. Pick a free seat.");
        Instant now = clock.now();
        String was = c.getSeat();
        c.setSittingId(to.getId());
        c.setSeat(seat);
        c.setUpdatedAt(now);
        Optional<Attempt> oa = attempts.lockForCandidate(c.getId());
        if (oa.isPresent() && oa.get().getStatus() == Attempt.Status.IN_PROGRESS) {
            Attempt a = oa.get();
            if (a.getPausedAt() == null && from.started()) a.setPausedAt(now);
            hall.revoke(a.getTokenHash(), a.getId());
            a.setTokenHash(com.odel.common.Tokens.sha256(com.odel.common.Tokens.random(32)));
            a.setSittingId(to.getId());
            a.setUpdatedAt(now);
        }
        String note = (in.note() == null || in.note().isBlank() ? "" : in.note().trim() + " · ") + was + " → " + seat;
        log(from, Incident.Kind.MOVED, c, note, cu, now);
        audit.record(new AuditService.Entry(TenantContext.require(), access.actor(cu), "CBT_CANDIDATE_MOVED", "CBT", c.getId(),
                c.getFullName() + " moved from " + was + " to " + seat + " (" + s.getCourseCode() + ", " + from.getCentreName() + ")", null, null));
        Map<String, Object> v = view(from, true);
        v.put("message", c.getFullName() + " moved to " + seat + " · the clock is paused until " + Notifier.firstWord(c.getFullName()) + " signs in there");
        return v;
    }

    @Transactional
    public Map<String, Object> endCandidate(CurrentUser cu, UUID candidateId, ReasonIn in) {
        Candidate c = candidateIn(cu, candidateId);
        Sitting st = sitting(c.getSittingId(), true);
        Attempt a = attempts.lockForCandidate(c.getId()).orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "not_signed_in",
                c.getFullName() + " has not signed in, so there is no exam to end."));
        if (in == null || in.reason() == null || in.reason().isBlank()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Give a reason.",
                Map.of("reason", "Say why this candidate's exam is ended early."));
        Instant now = clock.now();
        if (!a.submitted()) {
            if (online(a, now)) submitter.submit(a, Attempt.SubmitKind.ENDED_BY_STAFF, now, access.actor(cu).name());
            else submitter.awaitSync(a, now, now);
            hall.revoke(a.getTokenHash(), a.getId());
        }
        log(st, Incident.Kind.ENDED_CANDIDATE, c, in.reason(), cu, now);
        audit.record(new AuditService.Entry(TenantContext.require(), access.actor(cu), "CBT_CANDIDATE_ENDED", "CBT", c.getId(),
                "Ended " + c.getFullName() + "'s exam (" + c.getSeat() + "): " + in.reason().trim(), null, null));
        Map<String, Object> v = view(st, true);
        v.put("message", c.getFullName() + "'s exam ended · answers kept");
        return v;
    }

    boolean online(Attempt a, Instant now) {
        return Duration.between(a.getLastContactAt(), now).getSeconds() <= props.offlineSeconds() && a.getClientLastSeq() <= a.getAckedThrough();
    }

    @Transactional
    public IncidentView incident(CurrentUser cu, UUID id, IncidentIn in) {
        Sitting st = editable(cu, id);
        Incident.Kind kind;
        try {
            kind = Incident.Kind.valueOf(in.kind() == null ? "" : in.kind().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            kind = null;
        }
        if (kind == null || !Set.of(Incident.Kind.POWER_CUT, Incident.Kind.COMPUTER_FAULT, Incident.Kind.LATE_ARRIVAL, Incident.Kind.MALPRACTICE,
                Incident.Kind.ILLNESS, Incident.Kind.OTHER).contains(kind)) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose what happened.",
                Map.of("kind", "Use POWER_CUT, COMPUTER_FAULT, LATE_ARRIVAL, MALPRACTICE, ILLNESS or OTHER."));
        Candidate c = null;
        if (in.candidateId() != null) c = candidates.findInTenant(in.candidateId()).filter(x -> st.getId().equals(x.getSittingId())).orElseThrow(() ->
                new ApiException(HttpStatus.NOT_FOUND, "not_found", "That candidate is not in this room."));
        else if (in.seat() != null) {
            String seat = SeatLabels.normalise(in.seat());
            c = candidates.forSitting(st.getId()).stream().filter(x -> x.booked() && Objects.equals(seat, x.getSeat())).findFirst().orElse(null);
        }
        Instant now = clock.now();
        Incident i = log(st, kind, c, in.note(), cu, now);
        if (c == null && in.seat() != null) i.setSeat(SeatLabels.normalise(in.seat()));
        audit.record(new AuditService.Entry(TenantContext.require(), access.actor(cu), "CBT_INCIDENT", "CBT", st.getId(),
                Views.incidentLabel(kind) + " in " + st.getRoomName() + " at " + st.getCentreName() + (i.getSeat() == null ? "" : " (" + i.getSeat() + ")")
                        + (i.getNote() == null ? "" : ": " + i.getNote()), null, null));
        if (Boolean.TRUE.equals(in.pauseRoom()) && st.started() && !st.ended() && st.getPausedAt() == null) {
            st.setPausedAt(now);
            st.setPauseReason(Views.incidentLabel(kind));
            st.setStatus(Sitting.Status.PAUSED);
            st.setUpdatedAt(now);
        }
        return Views.incident(i);
    }

    @Transactional
    public Map<String, Object> end(CurrentUser cu, UUID id, ConfirmIn in) {
        Sitting st = editable(cu, id);
        if (st.ended()) return report(st);
        Instant now = clock.now();
        ExamSlot s = slot(st);
        List<Candidate> cs = candidates.forSitting(st.getId()).stream().filter(Candidate::booked).filter(Candidate::seated).toList();
        List<Attempt> live = attempts.forCandidates(cs.stream().map(Candidate::getId).toList()).stream().filter(a -> a.getStatus() == Attempt.Status.IN_PROGRESS).toList();
        boolean timeUp = st.started() && cs.stream().allMatch(c -> {
            Attempt a = live.stream().filter(x -> x.getCandidateId().equals(c.getId())).findFirst().orElse(null);
            ClockView k = hall.clock(st, c, a, now);
            return k.endsAt() != null && !now.isBefore(k.endsAt());
        });
        if (!Boolean.TRUE.equals(in == null ? null : in.confirm())) throw new ApiException(HttpStatus.CONFLICT, "confirm_end",
                live.isEmpty() ? "Everyone has finished. End the session?" : live.size() + " still writing; their answers are submitted as they are.", null,
                Map.of("writing", live.size(), "timeUp", timeUp));
        if (!timeUp && (in.reason() == null || in.reason().isBlank())) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Give a reason.",
                Map.of("reason", "Time is not up yet. Say why the session ends early."));
        close(st, s, now, cu, in.reason() == null ? null : in.reason().trim(), false);
        return report(st);
    }

    /** Ends the room: writers submitted (or waiting for their computer), no-shows ABSENT, the report sent. Used by the console and the jobs. */
    public void close(Sitting st, ExamSlot s, Instant now, CurrentUser cu, String reason, boolean auto) {
        if (st.getPausedAt() != null) {
            st.setPausedSeconds(st.getPausedSeconds() + (int) Math.max(0, Duration.between(st.getPausedAt(), now).getSeconds()));
            st.setPausedAt(null);
        }
        List<Candidate> cs = candidates.forSitting(st.getId()).stream().filter(Candidate::booked).filter(Candidate::seated).toList();
        String by = cu == null ? "The platform" : access.actor(cu).name();
        int absent = 0;
        List<UUID> noShows = new ArrayList<>();
        for (Candidate c : cs) {
            Optional<Attempt> oa = attempts.lockForCandidate(c.getId());
            if (oa.isEmpty()) {
                if (c.getAttendance() != Candidate.Attendance.ABSENT) {
                    c.setAttendance(Candidate.Attendance.ABSENT);
                    if (c.getAbsenceReason() == null) c.setAbsenceReason("NO_SHOW");
                    c.setUpdatedAt(now);
                    absent++;
                    noShows.add(c.getStudentId());
                }
                continue;
            }
            Attempt a = oa.get();
            if (a.getStatus() != Attempt.Status.IN_PROGRESS) continue;
            ClockView k = hall.clock(st, c, a, now);
            Instant end = k.endsAt() != null && k.endsAt().isBefore(now) ? k.endsAt() : now;
            if (online(a, now)) submitter.submit(a, k.endsAt() != null && !now.isBefore(k.endsAt()) ? Attempt.SubmitKind.TIME_UP : Attempt.SubmitKind.ENDED_BY_STAFF, now, by);
            else submitter.awaitSync(a, end, now);
        }
        st.setStatus(Sitting.Status.ENDED);
        st.setEndedAt(now);
        st.setEndedByName(by);
        st.setEndReason(reason);
        st.setAutoEnded(auto);
        st.setUpdatedAt(now);
        audit.record(new AuditService.Entry(TenantContext.require(), cu == null ? AuditService.Actor.SYSTEM : access.actor(cu), "CBT_SESSION_ENDED", "CBT", st.getId(),
                "Ended " + s.getCourseCode() + " in " + st.getRoomName() + " at " + st.getCentreName() + (auto ? " (time over)" : "") + (reason == null ? "" : ": " + reason)
                        + (absent > 0 ? " · " + absent + " absent" : ""), null, null));
        sendReport(st, s);
        exams.absences(s.getExamId(), noShows);
    }

    void sendReport(Sitting st, ExamSlot s) {
        if (st.getReportSentAt() != null) return;
        st.setReportSentAt(clock.now());
        Set<UUID> to = new LinkedHashSet<>();
        try {
            Coordinators co = peers.coordinators(null);
            if (co != null && co.items() != null) for (CentreCoordinator c : co.items()) if (st.getCentreId().equals(c.centreId()) && c.userId() != null) to.add(c.userId());
            for (Staff x : peers.staff("EXAM_OFFICER")) to.add(x.id());
        } catch (RuntimeException ignored) { }
        if (to.isEmpty()) return;
        Map<String, Object> r = reportNumbers(st);
        Map<String, Object> v = new LinkedHashMap<>(notifier.slotVars(s));
        v.put("centre", st.getCentreName());
        v.put("room", st.getRoomName());
        v.put("sat", r.get("sat"));
        v.put("expected", r.get("expected"));
        v.put("submitted", r.get("submitted"));
        v.put("absent", ((List<?>) r.get("absent")).size());
        v.put("incidents", r.get("incidentCount"));
        v.put("syncNote", r.get("message"));
        notifier.toStaff(to, "cbt.session_report", v, "/staff/exams/console/" + st.getId() + "/report");
    }

    // ------------------------------------------------------------------ the report

    @Transactional(readOnly = true)
    public Map<String, Object> report(CurrentUser cu, UUID id) {
        Sitting st = sitting(id, false);
        access.centre(cu, st.getCentreId(), st.getCentreName(), Access.What.READ);
        return report(st);
    }

    Map<String, Object> report(Sitting st) {
        Map<String, Object> out = new LinkedHashMap<>(reportNumbers(st));
        out.put("sitting", Map.of("id", st.getId(), "centre", st.getCentreName(), "room", st.getRoomName(), "status", st.getStatus().name(),
                "startedAt", st.getStartedAt() == null ? "" : Labels.at(st.getStartedAt()), "endedAt", st.getEndedAt() == null ? "" : Labels.at(st.getEndedAt()),
                "endedBy", st.getEndedByName() == null ? "" : st.getEndedByName(), "endReason", st.getEndReason() == null ? "" : st.getEndReason()));
        return out;
    }

    Map<String, Object> reportNumbers(Sitting st) {
        Instant now = clock.now();
        ExamSlot s = slot(st);
        List<Candidate> cs = candidates.forSitting(st.getId()).stream().filter(Candidate::booked).filter(Candidate::seated).toList();
        Map<UUID, Attempt> att = cs.isEmpty() ? Map.of() : attempts.forCandidates(cs.stream().map(Candidate::getId).toList()).stream()
                .collect(Collectors.toMap(Attempt::getCandidateId, a -> a));
        List<Map<String, Object>> absent = new ArrayList<>(), waiting = new ArrayList<>();
        int submitted = 0, answers = 0, waitingAnswers = 0;
        for (Candidate c : cs) {
            Attempt a = att.get(c.getId());
            if (a == null) {
                if (c.getAttendance() == Candidate.Attendance.ABSENT) absent.add(Map.of("candidate", Views.candidate(c, null, st, now, props.offlineSeconds()),
                        "reason", c.getAbsenceReason() == null ? "NO_SHOW" : c.getAbsenceReason(), "reasonLabel", Views.absenceLabel(c.getAbsenceReason() == null ? "NO_SHOW" : c.getAbsenceReason())));
                continue;
            }
            answers += a.getAnswered(); // questions answered, not saved changes: a flag or a changed answer is not another answer
            if (a.submitted()) submitted++;
            if (a.getStatus() == Attempt.Status.AWAITING_SYNC) {
                int behind = Math.max(0, a.getClientLastSeq() - a.getAckedThrough());
                waitingAnswers += behind;
                waiting.add(Map.of("seat", c.getSeat(), "fullName", c.getFullName(), "lastSeenLabel", Labels.ago(a.getLastContactAt(), now), "behind", behind));
            }
        }
        List<Incident> inc = incidents.forSitting(st.getId());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("course", Views.course(s));
        m.put("label", Labels.when(s.getStartsAt(), s.getEndsAt()));
        m.put("expected", cs.size());
        m.put("sat", att.size());
        m.put("submitted", submitted);
        m.put("absent", absent);
        m.put("awaitingSync", waiting);
        m.put("answersOnServer", answers);
        m.put("incidents", inc.stream().map(Views::incident).toList());
        m.put("incidentCount", inc.stream().filter(i -> i.getKind() != Incident.Kind.PAUSED && i.getKind() != Incident.Kind.RESUMED).count());
        m.put("extraTime", inc.stream().filter(i -> i.getKind() == Incident.Kind.EXTRA_TIME).map(Views::incident).toList());
        m.put("moves", inc.stream().filter(i -> i.getKind() == Incident.Kind.MOVED).map(Views::incident).toList());
        // changes a removed computer sent after its removal: kept when made before it, refused when made after (counts, not answers)
        RemovedComputerRules.Counts rc = removedCounts(st).values().stream().reduce(RemovedComputerRules.Counts.NONE, RemovedComputerRules.Counts::plus);
        Map<String, Object> removed = new LinkedHashMap<>();
        removed.put("arrived", rc.arrived());
        removed.put("kept", rc.kept());
        removed.put("laterAnswer", rc.laterAnswer());
        removed.put("afterRemoval", rc.afterRemoval());
        removed.put("otherRefused", rc.otherRefused());
        removed.put("message", RemovedComputerRules.message(rc));
        m.put("removedComputers", removed);
        m.put("synced", waiting.isEmpty());
        m.put("message", waiting.isEmpty() ? "Every answer is on the server." : (waitingAnswers > 0 ? waitingAnswers + " answers are waiting from " : "Answers are waiting from ")
                + waiting.size() + (waiting.size() == 1 ? " seat" : " seats") + ". They arrive when those computers are back online.");
        return m;
    }

    @Transactional(readOnly = true)
    public byte[] reportPdf(CurrentUser cu, UUID id) {
        Sitting st = sitting(id, false);
        access.centre(cu, st.getCentreId(), st.getCentreName(), Access.What.READ);
        ExamSlot s = slot(st);
        Map<String, Object> r = report(st);
        var look = peers.look();
        List<String[]> rows = csvRows(st, s);
        List<String[]> inc = incidents.forSitting(st.getId()).stream().map(i -> new String[]{Labels.time(i.getAt()), Views.incidentLabel(i.getKind()),
                i.getSeat(), i.getCandidateName(), i.getNote(), i.getByName()}).toList();
        List<Pdfs.Table> tables = new ArrayList<>();
        tables.add(new Pdfs.Table(new String[]{"Seat", "Matric number", "Name", "State", "Answered", "Signed in", "Submitted", "Receipt", "Extra min"},
                new float[]{0.8f, 2f, 2.6f, 1.4f, 1f, 1.1f, 1.1f, 1.6f, 0.9f}, rows.stream().map(x -> Arrays.copyOf(x, 9)).toList()));
        if (!inc.isEmpty()) tables.add(new Pdfs.Table(new String[]{"Time", "What", "Seat", "Candidate", "Note", "By"}, new float[]{1f, 1.6f, 0.8f, 2f, 4f, 1.6f}, inc));
        return Pdfs.render(new Pdfs.Doc(look.name(), "Open and Distance e-Learning · Examinations", look.primaryColor(),
                "Session report · " + s.getCourseCode() + " · " + st.getRoomName(),
                List.of(new String[]{"Exam", s.getCourseCode() + " · " + s.getCourseTitle()}, new String[]{"When", Labels.when(s.getStartsAt(), s.getEndsAt())},
                        new String[]{"Where", st.getCentreName() + " · " + st.getRoomName()},
                        new String[]{"Candidates", r.get("sat") + " sat of " + r.get("expected") + " · " + r.get("submitted") + " submitted · " + ((List<?>) r.get("absent")).size() + " absent"},
                        new String[]{"Answers", r.get("message").toString()},
                        new String[]{"Removed computers", ((Map<?, ?>) r.get("removedComputers")).get("message").toString()}),
                tables, null, List.of("Invigilator", "Centre coordinator"), "Printed " + Labels.at(clock.now()), true));
    }

    @Transactional(readOnly = true)
    public String reportCsv(CurrentUser cu, UUID id) {
        Sitting st = sitting(id, false);
        access.centre(cu, st.getCentreId(), st.getCentreName(), Access.What.READ);
        StringBuilder sb = new StringBuilder("seat,matric_number,name,state,answered,signed_in,submitted,receipt,extra_minutes,notes\n");
        for (String[] r : csvRows(st, slot(st))) sb.append(Arrays.stream(r).map(ConsoleService::csv).collect(Collectors.joining(","))).append('\n');
        return sb.toString();
    }

    List<String[]> csvRows(Sitting st, ExamSlot s) {
        Instant now = clock.now();
        List<Candidate> cs = candidates.forSitting(st.getId()).stream().filter(Candidate::booked).filter(Candidate::seated)
                .sorted(Comparator.comparing(Candidate::getSeat)).toList();
        Map<UUID, Attempt> att = cs.isEmpty() ? Map.of() : attempts.forCandidates(cs.stream().map(Candidate::getId).toList()).stream()
                .collect(Collectors.toMap(Attempt::getCandidateId, a -> a));
        Map<UUID, RemovedComputerRules.Counts> removed = cs.isEmpty() ? Map.of() : removedCounts(st);
        List<String[]> out = new ArrayList<>();
        for (Candidate c : cs) {
            Attempt a = att.get(c.getId());
            String notes = c.getAbsenceReason() != null && a == null ? Views.absenceLabel(c.getAbsenceReason()) : a != null && a.isSyncedLate() ? "Answers synced after the end" : "";
            String fromRemoved = a == null ? "" : RemovedComputerRules.note(removed.getOrDefault(a.getId(), RemovedComputerRules.Counts.NONE));
            if (!fromRemoved.isEmpty()) notes = notes.isEmpty() ? fromRemoved : notes + " · " + fromRemoved;
            out.add(new String[]{c.getSeat(), c.getMatricNumber(), c.getFullName(), Views.state(c, a, st, now, props.offlineSeconds()),
                    a == null ? "" : Integer.toString(a.getAnswered()), a == null ? "" : Labels.time(a.getFirstSignInAt()),
                    a == null || a.getSubmittedAt() == null ? "" : Labels.time(a.getSubmittedAt()), a == null ? "" : a.getReceiptCode(),
                    Integer.toString(c.getExtraMinutes() + st.getExtraMinutes()), notes});
        }
        return out;
    }

    static String csv(String v) {
        if (v == null) return "";
        if (v.matches("^[=+\\-@].*")) v = "'" + v;
        return v.contains(",") || v.contains("\"") || v.contains("\n") ? "\"" + v.replace("\"", "\"\"") + "\"" : v;
    }

    // ------------------------------------------------------------------ XO-10 exam day

    @Transactional(readOnly = true)
    public Map<String, Object> examDay(CurrentUser cu, LocalDate date, Instant slotStartsAt) {
        access.staff(cu);
        Optional<Set<UUID>> mine = access.centres(cu);
        Instant now = clock.now();
        LocalDate d = date == null ? Labels.date(now) : date;
        Instant from = Labels.at(d, java.time.LocalTime.MIN), to = Labels.at(d.plusDays(1), java.time.LocalTime.MIN);
        List<Map<String, Object>> items = new ArrayList<>();
        int running = 0, total = 0, writing = 0, offline = 0, incidentsOpen = 0;
        Set<Instant> starts = new TreeSet<>();
        for (ExamSlot s : slots.between(from, to)) {
            if (s.getStatus() != ExamSlot.Status.PUBLISHED || !s.cbt()) continue;
            starts.add(s.getStartsAt());
            if (slotStartsAt != null && !slotStartsAt.equals(s.getStartsAt())) continue;
            for (Sitting st : sittings.forSlot(s.getId())) {
                if (mine.isPresent() && !mine.get().contains(st.getCentreId())) continue;
                List<Candidate> cs = candidates.forSitting(st.getId()).stream().filter(Candidate::booked).filter(Candidate::seated).toList();
                List<Attempt> as = attempts.forCandidates(cs.stream().map(Candidate::getId).toList());
                Map<UUID, Attempt> byC = as.stream().collect(Collectors.toMap(Attempt::getCandidateId, a -> a));
                int w = 0, o = 0, sub = 0, wait = 0;
                Instant last = null;
                for (Candidate c : cs) {
                    String state = Views.state(c, byC.get(c.getId()), st, now, props.offlineSeconds());
                    if (state.equals("WRITING")) w++;
                    if (state.equals("OFFLINE")) o++;
                    if (state.equals("SUBMITTED")) sub++;
                    if (state.equals("AWAITING_SYNC")) wait++;
                    Attempt a = byC.get(c.getId());
                    if (a != null && (last == null || a.getLastContactAt().isAfter(last))) last = a.getLastContactAt();
                }
                long inc = incidents.forSitting(st.getId()).stream().filter(i -> !Set.of(Incident.Kind.PAUSED, Incident.Kind.RESUMED, Incident.Kind.EXTRA_TIME).contains(i.getKind())).count();
                String status = !st.started() ? "NOT_STARTED" : st.ended() ? (wait > 0 ? "NOT_SYNCED" : "ENDED") : st.getPausedAt() != null ? "PAUSED" : "RUNNING";
                if (st.started() && !st.ended()) running++;
                total++;
                writing += w;
                offline += o;
                incidentsOpen += inc;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("sittingId", st.getId());
                m.put("course", Views.course(s));
                m.put("label", Labels.when(s.getStartsAt(), s.getEndsAt()));
                m.put("centre", new Ref(st.getCentreId(), st.getCentreName(), st.getCentreCode()));
                m.put("room", st.getRoomName());
                m.put("expected", cs.size());
                m.put("signedIn", as.size());
                m.put("writing", w);
                m.put("offline", o);
                m.put("submitted", sub);
                m.put("awaitingSync", wait);
                m.put("lastSyncLabel", last == null ? null : Labels.ago(last, now));
                m.put("incidents", inc);
                m.put("status", status);
                items.add(m);
            }
        }
        Map<String, Object> tiles = new LinkedHashMap<>();
        tiles.put("centresRunning", running + " of " + total);
        tiles.put("writing", writing);
        tiles.put("offline", offline);
        tiles.put("incidents", incidentsOpen);
        return Map.of("date", d.toString(), "slots", starts.stream().map(x -> Map.of("startsAt", x, "label", Labels.at(x))).toList(), "tiles", tiles, "items", items);
    }
}
