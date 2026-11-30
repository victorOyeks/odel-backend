package com.odel.cbt.service;

import com.odel.cbt.config.CbtClock;
import com.odel.cbt.config.CbtProperties;
import com.odel.cbt.dto.CbtDtos.EnrolIn;
import com.odel.cbt.dto.CbtDtos.SignInIn;
import com.odel.cbt.entity.*;
import com.odel.cbt.repository.*;
import com.odel.common.ApiException;
import com.odel.common.Tokens;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.tenancy.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Hall computers (owner decision of 30 Nov 2026): setup codes run out after 10 minutes and work on several computers until then; a wrong
 * code (and the dev master code) is refused; the computer's secret is kept only as a hash; a removed computer stops at once and stops the
 * exam written on it; sign-in is refused on a computer that is not set up for the room.
 */
class HallComputersTest {
    final UUID tenant = UUID.randomUUID(), roomId = UUID.randomUUID(), centreId = UUID.randomUUID();
    final Instant t0 = Instant.parse("2027-04-12T07:30:00Z");
    final CbtClock clock = new CbtClock(Clock.fixed(t0, ZoneOffset.UTC));
    final CbtProperties props = new CbtProperties("http", null, null, "stub", null, 30, 60, 60, 30, 48, false, true, 30, 10);
    final SlipCodes slipCodes = new SlipCodes(new byte[32]);

    HallComputerRepository computers = mock(HallComputerRepository.class);
    HallSetupCodeRepository codes = mock(HallSetupCodeRepository.class);
    RoomSetupRepository setups = mock(RoomSetupRepository.class);
    SittingRepository sittings = mock(SittingRepository.class);
    AttemptRepository attempts = mock(AttemptRepository.class);
    CandidateRepository candidates = mock(CandidateRepository.class);
    IncidentRepository incidents = mock(IncidentRepository.class);
    ComputerRemovalRepository removals = mock(ComputerRemovalRepository.class);
    Access access = mock(Access.class);
    AuditService audit = mock(AuditService.class);
    StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    ValueOperations<String, String> ops = mock(ValueOperations.class);
    Slips slips = mock(Slips.class);
    HallComputers hc;

    final Map<UUID, HallComputer> savedComputers = new HashMap<>();
    final List<HallSetupCode> savedCodes = new ArrayList<>();
    final Map<String, String> redisValues = new HashMap<>();
    RoomSetup room;
    Sitting sitting;

    @BeforeEach
    void setUp() {
        TenantContext.set(tenant);
        room = new RoomSetup();
        room.setRoomId(roomId);
        room.setCentreId(centreId);
        room.setHallKey("hall-key-1");
        sitting = new Sitting();
        sitting.setId(UUID.randomUUID());
        sitting.setRoomId(roomId);
        sitting.setCentreId(centreId);
        sitting.setCentreName("Akure Study Centre");
        sitting.setRoomName("Room 1");
        sitting.setCreatedAt(t0);
        when(slips.codes()).thenReturn(slipCodes);
        when(setups.byHallKey("hall-key-1")).thenReturn(Optional.of(room));
        when(sittings.forRoom(roomId)).thenReturn(List.of(sitting));
        when(sittings.findInTenant(sitting.getId())).thenReturn(Optional.of(sitting));
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenAnswer(i -> redisValues.get(i.<String>getArgument(0)));
        when(ops.increment(anyString())).thenAnswer(i -> {
            String k = i.getArgument(0);
            long n = Long.parseLong(redisValues.getOrDefault(k, "0")) + 1;
            redisValues.put(k, Long.toString(n));
            return n;
        });
        doAnswer(i -> redisValues.put(i.getArgument(0), i.getArgument(1))).when(ops).set(anyString(), anyString(), any(Duration.class));
        when(codes.saveAndFlush(any())).thenAnswer(i -> {
            savedCodes.add(i.getArgument(0));
            return i.getArgument(0);
        });
        when(codes.byHash(eq(roomId), anyString())).thenAnswer(i -> savedCodes.stream().filter(c -> c.getCodeHash().equals(i.getArgument(1))).toList());
        when(computers.saveAndFlush(any())).thenAnswer(i -> {
            HallComputer c = i.getArgument(0);
            savedComputers.put(c.getId(), c);
            return c;
        });
        when(computers.bySecret(anyString())).thenAnswer(i -> savedComputers.values().stream().filter(c -> c.getSecretHash().equals(i.getArgument(0))).findFirst());
        when(computers.lock(any())).thenAnswer(i -> Optional.ofNullable(savedComputers.get(i.<UUID>getArgument(0))));
        when(computers.forRoom(roomId)).thenAnswer(i -> savedComputers.values().stream().filter(c -> !c.removed()).toList());
        when(access.actor(any())).thenReturn(new AuditService.Actor(UUID.randomUUID(), tenant, "Mr Dele Ojo", "INVIGILATOR"));
        hc = new HallComputers(computers, codes, setups, sittings, attempts, candidates, incidents, removals, mock(Rooms.class), slips, access, audit, redis, clock, props);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    String code() {
        return hc.issue(room, UUID.randomUUID(), "Mr Dele Ojo", clock.now()).code();
    }

    static String errorOf(Runnable r) {
        try {
            r.run();
        } catch (ApiException e) {
            return e.code();
        }
        return null;
    }

    @Test
    void aSetupCodeIsSixEasyCharactersKeptOnlyAsAHash() {
        String c = code();
        assertThat(c).hasSize(6).matches("[" + SlipCodes.ALPHABET + "]{6}");
        assertThat(SlipCodes.showSetup(c)).isEqualTo(c.substring(0, 3) + " " + c.substring(3));
        HallSetupCode stored = savedCodes.get(0);
        assertThat(stored.getCodeHash()).isNotEqualTo(c).doesNotContain(c).hasSize(64).isEqualTo(slipCodes.setupHash(roomId, c));
        assertThat(stored.getExpiresAt()).isEqualTo(t0.plus(Duration.ofMinutes(10)));
        // a setup hash never matches the same characters as a slip code in the same room
        assertThat(slipCodes.setupHash(roomId, c)).isNotEqualTo(slipCodes.hash(roomId, c));
    }

    @Test
    void oneCodeSetsUpSeveralComputersUntilItRunsOut() {
        String c = code();
        Map<String, Object> first = hc.enrol(new EnrolIn("hall-key-1", SlipCodes.showSetup(c).toLowerCase(), "a14"), null);
        Map<String, Object> second = hc.enrol(new EnrolIn("hall-key-1", c, null), null);
        assertThat(first.get("computerSecret")).isNotEqualTo(second.get("computerSecret"));
        assertThat(savedComputers).hasSize(2);
        assertThat(savedCodes.get(0).getUses()).isEqualTo(2);
        @SuppressWarnings("unchecked") Map<String, Object> pc = (Map<String, Object>) first.get("computer");
        assertThat(pc.get("label")).isEqualTo("A-14");
        assertThat(pc.get("expiresAt")).isEqualTo(t0.plus(Duration.ofDays(30)));
        assertThat((String) first.get("message")).startsWith("This computer is set up for Akure Study Centre · Room 1 (A-14) until ");
        // 9 minutes 59 later it still works; at 10 minutes it has run out
        clock.advance(Duration.ofSeconds(599));
        hc.enrol(new EnrolIn("hall-key-1", c, "A-15"), null);
        clock.advance(Duration.ofSeconds(1));
        ApiException e = catchApi(() -> hc.enrol(new EnrolIn("hall-key-1", c, "A-16"), null));
        assertThat(e.code()).isEqualTo("setup_code_expired");
        assertThat(e.getMessage()).isEqualTo("That setup code has run out (a code works for 10 minutes). Ask the invigilator for a new code.");
        assertThat(savedComputers).hasSize(3);
    }

    @Test
    void aWrongCodeAndTheDevMasterCodeAreRefusedAndCounted() {
        code();
        ApiException wrong = catchApi(() -> hc.enrol(new EnrolIn("hall-key-1", "ZZZZZZ", null), null));
        assertThat(wrong.code()).isEqualTo("wrong_setup_code");
        assertThat(wrong.getMessage()).isEqualTo("That setup code is not right. Check it on the invigilator's screen and type it again.");
        assertThat(errorOf(() -> hc.enrol(new EnrolIn("hall-key-1", "159753", null), null))).as("the dev master code is never a setup code").isEqualTo("wrong_setup_code");
        assertThat(errorOf(() -> hc.enrol(new EnrolIn("hall-key-1", "", null), null))).isEqualTo("invalid");
        assertThat(errorOf(() -> hc.enrol(new EnrolIn("nope", "ZZZZZZ", null), null))).isEqualTo("not_set_up");
        assertThat(savedComputers).isEmpty();
        // ten wrong codes for the room in ten minutes, then even the right one waits
        for (int i = 0; i < 8; i++) assertThat(errorOf(() -> hc.enrol(new EnrolIn("hall-key-1", "ZZZZZZ", null), null))).isEqualTo("wrong_setup_code");
        String good = code();
        assertThat(errorOf(() -> hc.enrol(new EnrolIn("hall-key-1", good, null), null))).isEqualTo("too_many_tries");
    }

    @Test
    void theSecretIsLongRandomAndStoredOnlyAsItsHash() {
        Map<String, Object> out = hc.enrol(new EnrolIn("hall-key-1", code(), "A-14"), null);
        String secret = (String) out.get("computerSecret");
        assertThat(secret).hasSizeGreaterThanOrEqualTo(43);
        HallComputer c = savedComputers.values().iterator().next();
        assertThat(c.getSecretHash()).isEqualTo(Tokens.sha256(secret)).isNotEqualTo(secret);
        assertThat(hc.require(secret, roomId, clock.now(), true).getId()).isEqualTo(c.getId());
        // set up again with a new code: same computer, new secret, the old one stops
        Map<String, Object> again = hc.enrol(new EnrolIn("hall-key-1", code(), null), secret);
        assertThat(again.get("renewed")).isEqualTo(true);
        assertThat(savedComputers).hasSize(1);
        assertThat(c.getLabel()).isEqualTo("A-14");
        assertThat(errorOf(() -> hc.require(secret, roomId, clock.now(), true))).isEqualTo("computer_not_set_up");
        assertThat(hc.require((String) again.get("computerSecret"), roomId, clock.now(), true).getId()).isEqualTo(c.getId());
    }

    @Test
    void refusals() {
        HallComputer c = new HallComputer();
        c.setRoomId(roomId);
        c.setExpiresAt(t0.plus(Duration.ofDays(30)));
        assertThat(HallComputers.refusal(null, roomId, t0, true)).isEqualTo("computer_not_set_up");
        assertThat(HallComputers.refusal(c, roomId, t0, true)).isNull();
        assertThat(HallComputers.refusal(c, UUID.randomUUID(), t0, true)).isEqualTo("computer_other_room");
        Instant later = t0.plus(Duration.ofDays(30));
        assertThat(HallComputers.refusal(c, roomId, later, true)).isEqualTo("computer_expired");
        assertThat(HallComputers.refusal(c, roomId, later, false)).as("an exam already being written carries on").isNull();
        c.setRemovedAt(t0);
        assertThat(HallComputers.refusal(c, roomId, t0, false)).isEqualTo("computer_removed");
        assertThat(HallComputers.countLabel(0)).isEqualTo("No computers set up yet");
        assertThat(HallComputers.countLabel(1)).isEqualTo("1 computer set up");
        assertThat(HallComputers.countLabel(18)).isEqualTo("18 computers set up");
        assertThat(HallComputers.label(" a-7 ")).isEqualTo("A-07");
        assertThat(HallComputers.label("pc 12")).isEqualTo("PC-12");
        assertThat(HallComputers.label("Front desk 2")).isEqualTo("FRONT DESK 2");
        assertThat(errorOf(() -> HallComputers.label("<script>"))).isEqualTo("invalid");
    }

    @Test
    void aRemovedComputerStopsAndTheCandidateOnItIsToldToMove() {
        String secret = (String) hc.enrol(new EnrolIn("hall-key-1", code(), "A-14"), null).get("computerSecret");
        HallComputer pc = savedComputers.values().iterator().next();
        sitting.setStatus(Sitting.Status.RUNNING);
        sitting.setStartedAt(t0);
        Candidate who = new Candidate();
        who.setId(UUID.randomUUID());
        who.setFullName("Adeola Okafor");
        who.setSeat("A-14");
        Attempt a = new Attempt();
        a.setId(UUID.randomUUID());
        a.setCandidateId(who.getId());
        a.setSittingId(sitting.getId());
        a.setComputerId(pc.getId());
        a.setStatus(Attempt.Status.IN_PROGRESS);
        a.setTokenHash("old-token-hash");
        when(attempts.inProgressOn(pc.getId())).thenReturn(List.of(a));
        when(attempts.inProgressOn(anyCollection())).thenReturn(List.of());
        when(attempts.lock(a.getId())).thenReturn(Optional.of(a));
        when(candidates.findInTenant(who.getId())).thenReturn(Optional.of(who));
        when(removals.maxSeq(a.getId())).thenReturn(17);
        clock.advance(Duration.ofMinutes(40));

        Map<String, Object> out = hc.remove(mock(CurrentUser.class), sitting.getId(), pc.getId(), null);
        assertThat((String) out.get("message")).isEqualTo("Computer A-14 removed. Adeola Okafor was writing there: the clock is paused until Adeola signs in on "
                + "another set-up computer. Changes saved on it before now are still accepted when it sends them; anything typed on it after now is refused.");
        assertThat(out.get("count")).isEqualTo(0);
        assertThat(pc.getRemovedAt()).isEqualTo(clock.now());
        assertThat(a.getPausedAt()).isEqualTo(clock.now());
        assertThat(a.getTokenHash()).isNotEqualTo("old-token-hash");
        assertThat(redisValues.get("cbt:revoked:old-token-hash")).isEqualTo("removed:" + a.getId());
        // the removal is kept against the token the removed computer still holds, with the attempt's seq at that moment
        verify(removals).save(argThat(r -> r.getTokenHash().equals("old-token-hash") && r.getAttemptId().equals(a.getId())
                && r.getComputerId().equals(pc.getId()) && r.getRemovedAt().equals(clock.now()) && r.getSeqAtRemoval() == 17));
        verify(incidents).save(argThat(i -> i.getKind() == Incident.Kind.COMPUTER_FAULT && i.getNote().startsWith("Computer A-14 removed from the room")));
        verify(audit).record(argThat(e -> e.action().equals("CBT_COMPUTER_REMOVED")));
        assertThat(errorOf(() -> hc.require(secret, roomId, clock.now(), false))).isEqualTo("computer_removed");
    }

    @Test
    void signInIsRefusedWithoutASetUpComputer() {
        TransactionTemplate tx = mock(TransactionTemplate.class);
        doAnswer(i -> {
            i.<Consumer<TransactionStatus>>getArgument(0).accept(null);
            return null;
        }).when(tx).executeWithoutResult(any());
        HallService hall = new HallService(hc, setups, sittings, mock(SlotRepository.class), candidates, attempts, slips, null, null, null, audit, redis,
                null, tx, null, clock, props, removals);
        SignInIn in = new SignInIn("hall-key-1", "WU/ODL/24/0153", "K7Q-2MX", "A-14", "pc");
        ApiException e = catchApi(() -> hall.signIn(in, null));
        assertThat(e.code()).isEqualTo("computer_not_set_up");
        assertThat(e.getMessage()).isEqualTo("This computer is not set up for this room. Ask the invigilator to set it up.");
        assertThat(e.extra()).containsEntry("room", Map.of("centre", "Akure Study Centre", "room", "Room 1"));
        assertThat(errorOf(() -> hall.signIn(in, "made-up-secret"))).isEqualTo("computer_not_set_up");
        // the slip code was never tried: no wrong-try count for her matric number
        verify(candidates, never()).bookedByMatric(any());
        assertThat(redisValues.keySet()).noneMatch(k -> k.startsWith("cbt:tries:"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aRemovedComputerStillSendsWhatItSavedBeforeTheRemovalAndHearsItWasRemoved() throws Exception {
        String secret = (String) hc.enrol(new EnrolIn("hall-key-1", code(), "A-14"), null).get("computerSecret");
        HallComputer pc = savedComputers.values().iterator().next();
        sitting.setStatus(Sitting.Status.RUNNING);
        sitting.setStartedAt(t0);
        sitting.setSlotId(UUID.randomUUID());
        ExamSlot slot = new ExamSlot();
        slot.setDurationMinutes(90);
        SlotRepository slots = mock(SlotRepository.class);
        when(slots.findInTenant(sitting.getSlotId())).thenReturn(Optional.of(slot));
        Candidate who = new Candidate();
        who.setId(UUID.randomUUID());
        who.setFullName("Adeola Okafor");
        Attempt a = new Attempt();
        a.setId(UUID.randomUUID());
        a.setCandidateId(who.getId());
        a.setSittingId(sitting.getId());
        a.setComputerId(pc.getId());
        a.setStatus(Attempt.Status.IN_PROGRESS);
        a.setQuestionIds("q1\nq2\nq3");
        a.setTokenHash("new-token-hash");
        clock.advance(Duration.ofMinutes(40));
        Instant removedAt = clock.now();
        pc.setRemovedAt(removedAt);
        ComputerRemoval rm = new ComputerRemoval();
        rm.setTokenHash(Tokens.sha256("old-token"));
        rm.setAttemptId(a.getId());
        rm.setComputerId(pc.getId());
        rm.setRemovedAt(removedAt);
        rm.setSeqAtRemoval(20);
        when(removals.byToken(rm.getTokenHash())).thenReturn(Optional.of(rm));
        when(removals.forAttempt(a.getId())).thenReturn(List.of(rm));
        when(attempts.lockByToken(anyString())).thenReturn(Optional.empty());
        when(attempts.lock(a.getId())).thenReturn(Optional.of(a));
        when(candidates.findInTenant(who.getId())).thenReturn(Optional.of(who));
        clock.advance(Duration.ofMinutes(3)); // the computer comes back and sends what it kept

        TransactionTemplate tx = mock(TransactionTemplate.class);
        when(tx.execute(any())).thenAnswer(i -> i.<org.springframework.transaction.support.TransactionCallback<Object>>getArgument(0).doInTransaction(null));
        org.springframework.jdbc.core.JdbcTemplate jdbc = mock(org.springframework.jdbc.core.JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(1);
        HallService hall = new HallService(hc, setups, sittings, slots, candidates, attempts, slips, null, null, null, audit, redis,
                jdbc, tx, new com.fasterxml.jackson.databind.ObjectMapper(), clock, props, removals);
        var om = new com.fasterxml.jackson.databind.ObjectMapper();
        var in = new com.odel.cbt.dto.CbtDtos.SyncIn(List.of(
                new com.odel.cbt.dto.CbtDtos.SyncEvent(21, "q1", om.readTree("{\"optionIds\":[\"o3\"]}"), removedAt.minusSeconds(30), null),
                new com.odel.cbt.dto.CbtDtos.SyncEvent(22, "q2", om.readTree("{\"optionIds\":[\"o1\"]}"), removedAt.plusSeconds(5), null)), 22, false, null, null);

        ApiException e = catchApi(() -> hall.sync("old-token", secret, in));
        assertThat(e.status().value()).isEqualTo(401);
        assertThat(e.code()).isEqualTo("computer_removed");
        assertThat(e.extra()).containsEntry("acked", List.of(21)).containsEntry("kept", 1).containsEntry("afterRemoval", 1)
                .containsEntry("removedAt", removedAt).containsEntry("submitted", false);
        assertThat((List<com.odel.cbt.dto.CbtDtos.Rejected>) e.extra().get("rejected")).containsExactly(new com.odel.cbt.dto.CbtDtos.Rejected(22, "changes_after_removal"));
        // logged once (both), and the kept one written to her answers; her answer count recounted
        verify(jdbc, times(2)).update(any(org.springframework.jdbc.core.PreparedStatementCreator.class));
        assertThat(a.getAnswered()).isEqualTo(1);

        // only that computer, in her room: an unknown secret keeps its 403, another set-up computer takes nothing
        assertThat(errorOf(() -> hall.sync("old-token", "made-up-secret", in))).isEqualTo("computer_not_set_up");
        String other = (String) hc.enrol(new EnrolIn("hall-key-1", code(), "A-15"), null).get("computerSecret");
        ApiException e2 = catchApi(() -> hall.sync("old-token", other, in));
        assertThat(e2.code()).isEqualTo("computer_removed");
        assertThat(e2.extra()).isNull();
        verify(jdbc, times(2)).update(any(org.springframework.jdbc.core.PreparedStatementCreator.class));
    }

    static ApiException catchApi(Runnable r) {
        try {
            r.run();
        } catch (ApiException e) {
            return e;
        }
        throw new AssertionError("expected an ApiException");
    }
}
