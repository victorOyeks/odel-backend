package com.odel.cbt.service;

import com.odel.cbt.config.CbtClock;
import com.odel.cbt.config.CbtProperties;
import com.odel.cbt.dto.CbtDtos.*;
import com.odel.cbt.entity.*;
import com.odel.cbt.repository.*;
import com.odel.common.ApiException;
import com.odel.common.Tokens;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.tenancy.TenantContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Hall computers (owner decision of 30 Nov 2026): the room's hall link alone no longer lets anyone sign in. The invigilator (or the
 * centre's coordinator, or the ODeL admin) shows a short setup code on the exam-day console; typed on a hall computer (no staff sign-in
 * there) it gives that computer a long random secret, kept in the browser and sent as {@code X-Cbt-Computer}. Only the secret's SHA-256
 * and the code's keyed hash are stored. Enrolment belongs to the room, not to one sitting, so every slot and make-up in the room reuses
 * it; it runs out {@code computerDays} after it was set up (a new code typed on the same computer renews it). Removing a computer stops
 * it at once and stops any exam being written on it (that candidate is paused and told to move).
 */
@Service
public class HallComputers {
    public static final String HEADER = "X-Cbt-Computer";
    static final int SETUP_TRIES = 10;
    static final int SEEN_EVERY_SECONDS = 30;

    private final HallComputerRepository computers;
    private final HallSetupCodeRepository codes;
    private final RoomSetupRepository setups;
    private final SittingRepository sittings;
    private final AttemptRepository attempts;
    private final CandidateRepository candidates;
    private final IncidentRepository incidents;
    private final ComputerRemovalRepository removals;
    private final Rooms rooms;
    private final Slips slips;
    private final Access access;
    private final AuditService audit;
    private final StringRedisTemplate redis;
    private final CbtClock clock;
    private final CbtProperties props;
    private final Random random = Tokens.secureRandom();

    public HallComputers(HallComputerRepository computers, HallSetupCodeRepository codes, RoomSetupRepository setups, SittingRepository sittings,
                         AttemptRepository attempts, CandidateRepository candidates, IncidentRepository incidents, ComputerRemovalRepository removals, Rooms rooms,
                         Slips slips, Access access, AuditService audit, StringRedisTemplate redis, CbtClock clock, CbtProperties props) {
        this.computers = computers;
        this.codes = codes;
        this.setups = setups;
        this.sittings = sittings;
        this.attempts = attempts;
        this.candidates = candidates;
        this.incidents = incidents;
        this.removals = removals;
        this.rooms = rooms;
        this.slips = slips;
        this.access = access;
        this.audit = audit;
        this.redis = redis;
        this.clock = clock;
        this.props = props;
    }

    // ------------------------------------------------------------------ the rules (pure)

    /** Why a computer cannot be used in a room now, or null when it can. Run-out is checked only where a sign-in starts. */
    static String refusal(HallComputer c, UUID roomId, Instant now, boolean checkExpiry) {
        if (c == null) return "computer_not_set_up";
        if (c.removed()) return "computer_removed";
        if (!c.getRoomId().equals(roomId)) return "computer_other_room";
        if (checkExpiry && c.expired(now)) return "computer_expired";
        return null;
    }

    /** The setup codes that still work (not run out), of those whose hash matched. */
    static Optional<HallSetupCode> usable(List<HallSetupCode> matched, Instant now) {
        return matched.stream().filter(x -> now.isBefore(x.getExpiresAt())).max(Comparator.comparing(HallSetupCode::getExpiresAt));
    }

    /** A seat label (A-14) or a short name the invigilator gives the computer; null when blank. */
    static String label(String typed) {
        if (typed == null || typed.isBlank()) return null;
        String seat = SeatLabels.normalise(typed);
        if (seat != null) return seat;
        String t = typed.trim().replaceAll("\\s+", " ");
        if (t.length() > 20 || !t.matches("[A-Za-z0-9 .\\-/]+")) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Check the seat.",
                Map.of("label", "Type the seat on this computer, for example A-14 (letters and numbers, at most 20)."));
        return t.toUpperCase(Locale.ROOT);
    }

    static String countLabel(int n) {
        return n == 0 ? "No computers set up yet" : n == 1 ? "1 computer set up" : n + " computers set up";
    }

    ApiException refused(String why, HallComputer c, Map<String, Object> room) {
        Map<String, Object> extra = room == null ? null : Map.of("room", room);
        return switch (why) {
            case "computer_removed" -> new ApiException(HttpStatus.FORBIDDEN, why,
                    "The invigilator removed this computer from the room. Ask the invigilator which computer to use: your saved answers carry on there.", null, extra);
            case "computer_other_room" -> new ApiException(HttpStatus.FORBIDDEN, why,
                    "This computer is set up for another exam room. Ask the invigilator to set it up for this room, or open the other room's hall link.", null, extra);
            case "computer_expired" -> new ApiException(HttpStatus.FORBIDDEN, why,
                    "This computer's set-up ran out on " + Labels.day(Labels.date(c.getExpiresAt())) + ". Ask the invigilator for a setup code to set it up again (it takes a minute).",
                    null, extra);
            default -> new ApiException(HttpStatus.FORBIDDEN, "computer_not_set_up",
                    "This computer is not set up for this room. Ask the invigilator to set it up.", null, extra);
        };
    }

    // ------------------------------------------------------------------ the check (exam hall)

    /** The room's names for the "not set up" screen (from its sittings; empty when it has none). */
    Map<String, Object> roomNames(UUID roomId) {
        Map<String, Object> m = new LinkedHashMap<>();
        sittings.forRoom(roomId).stream().max(Comparator.comparing(Sitting::getCreatedAt)).ifPresent(st -> {
            m.put("centre", st.getCentreName());
            m.put("room", st.getRoomName());
        });
        return m;
    }

    /**
     * The set-up computer behind {@code secret} for this room, or 403 with what to do. {@code checkExpiry}: sign-in only (an exam already
     * started on a computer carries on even if its set-up runs out during it). Last seen is kept to within {@link #SEEN_EVERY_SECONDS}.
     */
    public HallComputer require(String secret, UUID roomId, Instant now, boolean checkExpiry) {
        HallComputer c = secret == null || secret.isBlank() ? null : computers.bySecret(Tokens.sha256(secret.trim())).orElse(null);
        String why = refusal(c, roomId, now, checkExpiry);
        if (why != null) throw refused(why, c, roomNames(roomId));
        if (c.getLastSeenAt() == null || Duration.between(c.getLastSeenAt(), now).getSeconds() >= SEEN_EVERY_SECONDS) c.setLastSeenAt(now);
        return c;
    }

    /**
     * The removed computer still sending the changes it made before its removal (owner decision of 30 Nov 2026): the secret must be that
     * computer's, in the attempt's own room. A secret the server does not know, or one of another room, keeps its refusal (403); a set-up
     * computer that is not the removed one gives null (the token is not its own: nothing is taken from it).
     */
    public HallComputer requireRemoved(String secret, UUID roomId, UUID computerId) {
        HallComputer c = secret == null || secret.isBlank() ? null : computers.bySecret(Tokens.sha256(secret.trim())).orElse(null);
        if (c == null) throw refused("computer_not_set_up", null, roomNames(roomId));
        if (!c.getRoomId().equals(roomId)) throw refused("computer_other_room", c, roomNames(roomId));
        return c.getId().equals(computerId) && c.removed() ? c : null;
    }

    public Map<String, Object> view(HallComputer c, Instant now) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId());
        m.put("label", c.getLabel());
        m.put("enrolledAt", c.getEnrolledAt());
        m.put("enrolledLabel", Labels.at(c.getEnrolledAt()));
        m.put("expiresAt", c.getExpiresAt());
        m.put("expiresLabel", Labels.day(Labels.date(c.getExpiresAt())));
        m.put("expired", c.expired(now));
        m.put("expiringSoon", !c.expired(now) && c.getExpiresAt().isBefore(now.plus(Duration.ofDays(3))));
        m.put("lastSeenAt", c.getLastSeenAt());
        m.put("lastSeenLabel", c.getLastSeenAt() == null ? "Not used yet" : Labels.ago(c.getLastSeenAt(), now));
        return m;
    }

    // ------------------------------------------------------------------ setting up a computer (exam hall, no session)

    /**
     * Sets up the computer with a setup code shown on the console. {@code currentSecret}: the computer's old secret, if it has one for
     * this room (renewing keeps its row; the old secret stops). Needs the internet; the secret comes back once and only its hash is kept.
     */
    @Transactional
    public Map<String, Object> enrol(EnrolIn in, String currentSecret) {
        if (in == null || in.hallKey() == null || in.hallKey().isBlank()) throw HallService.notSetUp();
        RoomSetup room = setups.byHallKey(in.hallKey().trim()).orElseThrow(HallService::notSetUp);
        if (in.setupCode() == null || in.setupCode().isBlank()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Type the setup code.",
                Map.of("setupCode", "Type the 6-character setup code on the invigilator's screen."));
        String label = label(in.label());
        Instant now = clock.now();
        String triesKey = "cbt:setup-tries:" + TenantContext.require() + ":" + room.getRoomId();
        String t = redis.opsForValue().get(triesKey);
        if (t != null && Integer.parseInt(t) >= SETUP_TRIES) throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "too_many_tries",
                "Too many wrong setup codes for this room. Wait 10 minutes, then type a new code from the invigilator's screen.");
        String code = SlipCodes.normalise(in.setupCode());
        List<HallSetupCode> matched = code == null ? List.of() : codes.byHash(room.getRoomId(), slips.codes().setupHash(room.getRoomId(), code));
        Optional<HallSetupCode> ok = usable(matched, now);
        if (ok.isEmpty()) {
            Long n = redis.opsForValue().increment(triesKey);
            if (n != null && n == 1) redis.expire(triesKey, Duration.ofMinutes(10));
            if (!matched.isEmpty()) throw new ApiException(HttpStatus.UNAUTHORIZED, "setup_code_expired",
                    "That setup code has run out (a code works for " + props.setupCodeMinutes() + " minutes). Ask the invigilator for a new code.");
            throw new ApiException(HttpStatus.UNAUTHORIZED, "wrong_setup_code",
                    "That setup code is not right. Check it on the invigilator's screen and type it again.");
        }
        HallSetupCode used = ok.get();
        used.setUses(used.getUses() + 1);

        String secret = Tokens.random(32);
        HallComputer c = currentSecret == null || currentSecret.isBlank() ? null : computers.bySecret(Tokens.sha256(currentSecret.trim()))
                .filter(x -> !x.removed() && x.getRoomId().equals(room.getRoomId())).orElse(null);
        boolean renewed = c != null;
        if (c == null) {
            c = new HallComputer();
            c.setId(UUID.randomUUID());
            c.setRoomId(room.getRoomId());
            c.setCentreId(room.getCentreId());
        }
        c.setSecretHash(Tokens.sha256(secret));
        if (label != null || !renewed) c.setLabel(label);
        c.setSetupCodeId(used.getId());
        c.setEnrolledAt(now);
        c.setExpiresAt(now.plus(Duration.ofDays(props.computerDays())));
        c.setLastSeenAt(now);
        computers.saveAndFlush(c);
        redis.delete(triesKey);

        Map<String, Object> names = roomNames(room.getRoomId());
        String where = names.isEmpty() ? "this room" : names.get("centre") + " · " + names.get("room");
        String what = c.getLabel() == null ? "A computer" : "Computer " + c.getLabel();
        audit.record(new AuditService.Entry(TenantContext.require(), new AuditService.Actor(used.getCreatedBy(), TenantContext.require(),
                used.getCreatedByName() == null ? "Hall computer" : used.getCreatedByName(), "HALL_COMPUTER"),
                "CBT_COMPUTER_SET_UP", "CBT", c.getId(), what + (renewed ? " set up again for " : " set up for ") + where
                + " with the setup code from " + (used.getCreatedByName() == null ? "the console" : used.getCreatedByName())
                + " · until " + Labels.day(Labels.date(c.getExpiresAt())), null, null));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("computerSecret", secret);
        out.put("computer", view(c, now));
        out.put("centre", names.get("centre"));
        out.put("room", names.get("room"));
        out.put("renewed", renewed);
        out.put("message", "This computer is set up for " + where + (c.getLabel() == null ? "" : " (" + c.getLabel() + ")") + " until "
                + Labels.day(Labels.date(c.getExpiresAt())) + ". It keeps working when the internet drops.");
        return out;
    }

    // ------------------------------------------------------------------ the console (invigilator, coordinator, ODeL admin)

    public record Issued(UUID id, String code, Instant expiresAt) {}

    /** A new setup code for the room (the code itself is returned once; its keyed hash is stored). */
    public Issued issue(RoomSetup room, UUID byUser, String byName, Instant now) {
        String code = SlipCodes.randomSetupCode(random);
        HallSetupCode x = new HallSetupCode();
        x.setId(UUID.randomUUID());
        x.setRoomId(room.getRoomId());
        x.setCodeHash(slips.codes().setupHash(room.getRoomId(), code));
        x.setExpiresAt(now.plus(Duration.ofMinutes(props.setupCodeMinutes())));
        x.setCreatedBy(byUser);
        x.setCreatedByName(byName);
        x.setCreatedAt(now);
        codes.saveAndFlush(x);
        return new Issued(x.getId(), code, x.getExpiresAt());
    }

    Sitting sitting(UUID id) {
        return sittings.findInTenant(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that sitting."));
    }

    @Transactional
    public Map<String, Object> newCode(CurrentUser cu, UUID sittingId) {
        Sitting st = sitting(sittingId);
        access.centre(cu, st.getCentreId(), st.getCentreName(), Access.What.CONSOLE);
        RoomSetup room = rooms.setup(st.getRoomId(), st.getCentreId());
        Instant now = clock.now();
        AuditService.Actor me = access.actor(cu);
        Issued i = issue(room, cu.userId(), me.name(), now);
        audit.record(new AuditService.Entry(TenantContext.require(), me, "CBT_COMPUTER_CODE", "CBT", i.id(),
                "Setup code shown for " + st.getCentreName() + " · " + st.getRoomName() + " (works until " + Labels.time(i.expiresAt()) + ")", null, null));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", i.code());
        out.put("display", SlipCodes.showSetup(i.code()));
        out.put("expiresAt", i.expiresAt());
        out.put("expiresLabel", Labels.time(i.expiresAt()));
        out.put("validMinutes", props.setupCodeMinutes());
        out.put("serverTime", now);
        out.put("room", st.getRoomName());
        out.put("hallLink", "/exam-hall?room=" + room.getHallKey());
        out.put("message", "Open the hall link on each computer in " + st.getRoomName() + " and type this code. It works on any number of computers until "
                + Labels.time(i.expiresAt()) + ".");
        return out;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> list(CurrentUser cu, UUID sittingId) {
        Sitting st = sitting(sittingId);
        access.centre(cu, st.getCentreId(), st.getCentreName(), Access.What.READ);
        return listOf(st, access.can(cu, st.getCentreId(), Access.What.CONSOLE));
    }

    /** How many computers of the room are set up and not run out (the console's count). */
    public int count(UUID roomId, Instant now) {
        return (int) computers.forRoom(roomId).stream().filter(c -> !c.expired(now)).count();
    }

    Map<String, Object> listOf(Sitting st, boolean canEdit) {
        Instant now = clock.now();
        List<HallComputer> all = computers.forRoom(st.getRoomId());
        Map<UUID, Attempt> on = new HashMap<>();
        if (!all.isEmpty()) for (Attempt a : attempts.inProgressOn(all.stream().map(HallComputer::getId).toList())) on.put(a.getComputerId(), a);
        List<Map<String, Object>> items = new ArrayList<>();
        for (HallComputer c : all.stream().sorted(Comparator.comparing((HallComputer c) -> c.getLabel() == null ? "~" : c.getLabel())
                .thenComparing(HallComputer::getEnrolledAt)).toList()) {
            Map<String, Object> m = view(c, now);
            Attempt a = on.get(c.getId());
            Candidate who = a == null ? null : candidates.findInTenant(a.getCandidateId()).orElse(null);
            m.put("candidate", who == null ? null : Map.of("id", who.getId(), "fullName", who.getFullName(), "seat", who.getSeat() == null ? "" : who.getSeat()));
            items.add(m);
        }
        int n = (int) all.stream().filter(c -> !c.expired(now)).count();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("room", Map.of("id", st.getRoomId(), "name", st.getRoomName()));
        out.put("centre", st.getCentreName());
        out.put("count", n);
        out.put("label", countLabel(n));
        out.put("items", items);
        out.put("setupCodeMinutes", props.setupCodeMinutes());
        out.put("computerDays", props.computerDays());
        out.put("canEdit", canEdit);
        return out;
    }

    /**
     * Removes a computer: its secret stops at once (sign-in, paper and sync refuse it). A candidate writing on it is stopped like a move:
     * her token stops, her clock pauses until she signs in on another set-up computer, and an incident is logged. Changes that computer
     * saved before now are still accepted when it sends them (with its old token); anything typed on it after now is refused.
     */
    @Transactional
    public Map<String, Object> remove(CurrentUser cu, UUID sittingId, UUID computerId, ReasonIn in) {
        Sitting st = sitting(sittingId);
        access.centre(cu, st.getCentreId(), st.getCentreName(), Access.What.CONSOLE);
        HallComputer c = computers.lock(computerId).filter(x -> x.getRoomId().equals(st.getRoomId()))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "That computer is not set up for this room. Refresh the list."));
        Instant now = clock.now();
        AuditService.Actor me = access.actor(cu);
        String reason = in == null || in.reason() == null || in.reason().isBlank() ? null : in.reason().trim().length() > 300 ? in.reason().trim().substring(0, 300) : in.reason().trim();
        String what = c.getLabel() == null ? "The computer" : "Computer " + c.getLabel();
        if (c.removed()) {
            Map<String, Object> v = listOf(st, true);
            v.put("message", what + " was already removed.");
            return v;
        }
        c.setRemovedAt(now);
        c.setRemovedByName(me.name());
        c.setRemovedReason(reason);
        List<String> moved = new ArrayList<>();
        for (Attempt a : attempts.inProgressOn(c.getId())) {
            Attempt x = attempts.lock(a.getId()).orElse(a);
            Sitting where = sittings.findInTenant(x.getSittingId()).orElse(st);
            if (x.getPausedAt() == null && where.started()) x.setPausedAt(now);
            if (x.getTokenHash() != null) {
                redis.opsForValue().set("cbt:revoked:" + x.getTokenHash(), "removed:" + x.getId(), Duration.ofDays(2));
                // the removed computer may still send what it saved before now (kept), never what is typed after (refused)
                ComputerRemoval r = new ComputerRemoval();
                r.setTokenHash(x.getTokenHash());
                r.setAttemptId(x.getId());
                r.setComputerId(c.getId());
                r.setRemovedAt(now);
                r.setSeqAtRemoval(removals.maxSeq(x.getId()));
                removals.save(r);
            }
            x.setTokenHash(Tokens.sha256(Tokens.random(32)));
            x.setUpdatedAt(now);
            Candidate who = candidates.findInTenant(x.getCandidateId()).orElse(null);
            if (who != null) {
                moved.add(who.getFullName());
                Incident i = new Incident();
                i.setId(UUID.randomUUID());
                i.setSittingId(where.getId());
                i.setKind(Incident.Kind.COMPUTER_FAULT);
                i.setSeat(who.getSeat());
                i.setCandidateId(who.getId());
                i.setCandidateName(who.getFullName());
                String note = what + " removed from the room" + (reason == null ? "" : " · " + reason) + " · the clock is paused until "
                        + Notifier.firstWord(who.getFullName()) + " signs in on another computer";
                i.setNote(note.length() > 500 ? note.substring(0, 500) : note);
                i.setAt(now);
                i.setByUser(cu.userId());
                i.setByName(me.name());
                incidents.save(i);
            }
        }
        audit.record(new AuditService.Entry(TenantContext.require(), me, "CBT_COMPUTER_REMOVED", "CBT", c.getId(),
                what + " removed from " + st.getCentreName() + " · " + st.getRoomName() + (reason == null ? "" : ": " + reason)
                + (moved.isEmpty() ? "" : " · " + String.join(", ", moved) + " told to move"), null, null));
        Map<String, Object> v = listOf(st, true);
        v.put("message", what + " removed." + (moved.isEmpty() ? " It can no longer be used for exams in this room."
                : " " + String.join(", ", moved) + (moved.size() == 1 ? " was" : " were") + " writing there: the clock is paused until "
                + (moved.size() == 1 ? Notifier.firstWord(moved.get(0)) + " signs" : "they sign") + " in on another set-up computer. Changes saved on it before now are still accepted when it sends them; anything typed on it after now is refused."));
        return v;
    }
}
