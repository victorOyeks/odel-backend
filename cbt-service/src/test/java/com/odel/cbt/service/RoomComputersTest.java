package com.odel.cbt.service;

import com.odel.cbt.client.ExamClient;
import com.odel.cbt.client.FeeCheck;
import com.odel.cbt.client.PeerClient;
import com.odel.cbt.config.CbtClock;
import com.odel.cbt.config.CbtProperties;
import com.odel.cbt.dto.CbtDtos.*;
import com.odel.cbt.dto.PeerDtos.CbtCentre;
import com.odel.cbt.dto.PeerDtos.CbtRoom;
import com.odel.cbt.entity.*;
import com.odel.cbt.repository.*;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.tenancy.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * B7 computers (CD-04b, CD-04d, CD-04g) on top of B5's out-of-order seats: two computers out → Room 1's capacity 30 → 28; one back in
 * service → 29 with its fault closed (who, when, note); a check adds faulty seats and is kept; "back in service" of a working seat is
 * refused; a seat given to a candidate in a sitting not yet ended cannot be taken out (B5 behaviour kept).
 */
class RoomComputersTest {
    final UUID tenant = UUID.randomUUID(), centreId = UUID.randomUUID(), roomId = UUID.randomUUID();
    final Instant now = Instant.parse("2027-02-09T09:00:00Z");
    final CbtClock clock = new CbtClock(Clock.fixed(now, ZoneOffset.UTC));
    final AuditService.Actor ade = new AuditService.Actor(UUID.randomUUID(), tenant, "Bisi Ade", "CENTRE_COORDINATOR");

    PeerClient peers = mock(PeerClient.class);
    RoomSetupRepository setups = mock(RoomSetupRepository.class);
    SeatFaultRepository faults = mock(SeatFaultRepository.class);
    RoomCheckRepository checks = mock(RoomCheckRepository.class);
    SittingRepository sittings = mock(SittingRepository.class);
    CandidateRepository candidates = mock(CandidateRepository.class);
    SlotRepository slots = mock(SlotRepository.class);
    AuditService audit = mock(AuditService.class);
    RoomSetup setup;
    final List<SeatFault> savedFaults = new ArrayList<>();
    final List<RoomCheck> savedChecks = new ArrayList<>();
    RoomComputers computers;
    TimetableService timetable;

    @BeforeEach
    void setUp() {
        TenantContext.set(tenant);
        when(peers.centres()).thenReturn(List.of(new CbtCentre(centreId, "AKR", "Akure Study Centre", true,
                List.of(new CbtRoom(roomId, "Room 1", 30, 30)))));
        setup = new RoomSetup();
        setup.setRoomId(roomId);
        setup.setCentreId(centreId);
        setup.setHallKey("k");
        when(setups.findInTenant(roomId)).thenReturn(Optional.of(setup));
        when(setups.forRooms(any())).thenAnswer(i -> List.of(setup));
        when(sittings.forRoom(roomId)).thenReturn(List.of());
        when(faults.save(any())).thenAnswer(i -> {
            savedFaults.add(i.getArgument(0));
            return i.getArgument(0);
        });
        when(faults.openForRoom(roomId)).thenAnswer(i -> savedFaults.stream().filter(SeatFault::open).toList());
        when(faults.forRoom(roomId)).thenAnswer(i -> List.copyOf(savedFaults));
        when(checks.save(any())).thenAnswer(i -> {
            savedChecks.add(0, i.getArgument(0));
            return i.getArgument(0);
        });
        when(checks.forRoom(roomId)).thenAnswer(i -> List.copyOf(savedChecks));
        Rooms rooms = new Rooms(peers, setups, clock);
        SeatFaultLog log = new SeatFaultLog(faults, clock);
        CbtProperties props = new CbtProperties("http", null, null, "stub", null, 30, 60, 60, 30, 48, false, true, 30, 10);
        timetable = new TimetableService(slots, sittings, candidates, mock(AttemptRepository.class), mock(ExamClient.class), peers,
                mock(FeeCheck.class), rooms, mock(SemesterDirectory.class), mock(Notifier.class), audit, clock, props, log);
        computers = new RoomComputers(faults, checks, rooms, timetable, audit, clock);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void twoOutThenOneBackInServiceMovesCapacity30To28To29() {
        RoomView v = timetable.outOfOrder(roomId, new OutOfOrderIn(List.of("a1", "A-02"), "Monitors broken", LocalDate.parse("2027-02-20")), ade);
        assertThat(v.workingSeats()).isEqualTo(28);
        assertThat(v.outOfOrder()).containsExactly("A-01", "A-02");
        assertThat(savedFaults).hasSize(2).allMatch(f -> f.open() && "Bisi Ade".equals(f.getReportedBy()) && f.getBackBy() != null);

        Map<String, Object> back = computers.backInService(roomId, "A-01", new BackInServiceIn(LocalDate.parse("2027-02-08"), "New monitor"), ade);
        RoomView after = (RoomView) back.get("room");
        assertThat(after.workingSeats()).isEqualTo(29);
        assertThat(after.outOfOrder()).containsExactly("A-02");
        assertThat(back.get("message")).isEqualTo("A-01 back in service · Room 1 has 29 working");
        SeatFault a01 = savedFaults.stream().filter(f -> f.getSeat().equals("A-01")).findFirst().orElseThrow();
        assertThat(a01.open()).isFalse();
        assertThat(a01.getFixedOn()).isEqualTo(LocalDate.parse("2027-02-08"));
        assertThat(a01.getFixNote()).isEqualTo("New monitor");
        assertThat(setup.outOfOrderSeats()).containsExactly("A-02");
        verify(audit).record(argThat(e -> e.action().equals("CBT_SEAT_BACK_IN_SERVICE")));

        Map<String, Object> faultList = computers.faults(roomId, true);
        assertThat((List<?>) faultList.get("items")).hasSize(1);
    }

    @Test
    void backInServiceOfAWorkingSeatOrInTheFutureIsRefused() {
        assertThatThrownBy(() -> computers.backInService(roomId, "A-05", null, ade))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("not_out_of_service");
        timetable.outOfOrder(roomId, new OutOfOrderIn(List.of("A-05"), null), ade);
        assertThatThrownBy(() -> computers.backInService(roomId, "A-05", new BackInServiceIn(LocalDate.parse("2027-03-01"), null), ade))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("invalid");
    }

    @Test
    void aCheckAddsFaultySeatsAndIsKeptAllWorkingChangesNothing() {
        timetable.outOfOrder(roomId, new OutOfOrderIn(List.of("A-27"), null), ade);
        Map<String, Object> ok = computers.check(roomId, new RoomCheckIn(LocalDate.parse("2027-02-09"), true, null, null), ade);
        assertThat(((RoomView) ok.get("room")).workingSeats()).isEqualTo(29);
        assertThat(ok.get("message")).isEqualTo("Check recorded · 9 Feb");

        Map<String, Object> bad = computers.check(roomId, new RoomCheckIn(LocalDate.parse("2027-02-09"), false, List.of("A-11", "A-12"), "Keyboards"), ade);
        assertThat(((RoomView) bad.get("room")).workingSeats()).isEqualTo(27);
        assertThat(setup.outOfOrderSeats()).containsExactly("A-11", "A-12", "A-27");
        assertThat(savedChecks).hasSize(2);
        assertThat(computers.checks(roomId).get("label")).isEqualTo("Last checked 9 Feb by Bisi Ade");

        assertThatThrownBy(() -> computers.check(roomId, new RoomCheckIn(null, false, List.of(), null), ade))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("invalid");
        assertThatThrownBy(() -> computers.check(roomId, new RoomCheckIn(LocalDate.parse("2027-02-10"), true, null, null), ade))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("invalid");
        assertThatThrownBy(() -> computers.check(roomId, new RoomCheckIn(null, false, List.of("A-31"), null), ade))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("invalid");
    }

    @Test
    void aSeatGivenToACandidateInALiveSittingCannotBeTakenOut() {
        Sitting st = new Sitting();
        st.setId(UUID.randomUUID());
        st.setSlotId(UUID.randomUUID());
        st.setRoomId(roomId);
        when(sittings.forRoom(roomId)).thenReturn(List.of(st));
        Candidate x = mock(Candidate.class);
        when(x.booked()).thenReturn(true);
        when(x.getSeat()).thenReturn("A-14");
        when(x.getFullName()).thenReturn("Adeola Okafor");
        when(candidates.forSitting(st.getId())).thenReturn(List.of(x));
        ExamSlot slot = mock(ExamSlot.class);
        when(slot.live()).thenReturn(true);
        when(slot.getEndsAt()).thenReturn(now.plus(Duration.ofHours(2)));
        when(slot.getCourseCode()).thenReturn("CSC 201");
        when(slots.findInTenant(st.getSlotId())).thenReturn(Optional.of(slot));
        assertThatThrownBy(() -> computers.check(roomId, new RoomCheckIn(null, false, List.of("A-14"), null), ade))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("seat_in_use");
        assertThat(savedChecks).isEmpty();
    }

    @Test
    void aCentresComputersInOneLineForReporting() {
        timetable.outOfOrder(roomId, new OutOfOrderIn(List.of("A-27", "A-28", "A-29"), null), ade);
        assertThat(computers.centreComputers(centreId)).containsExactly(Map.entry("total", 30), Map.entry("working", 27), Map.entry("outOfService", 3));
        assertThat(computers.centreComputers(UUID.randomUUID())).containsEntry("total", 0).containsEntry("outOfService", 0);
    }

    @Test
    void pureRules() {
        var d = SeatFaultRules.diff(Set.of("A-01", "A-02"), Set.of("A-02", "A-03"));
        assertThat(d.added()).containsExactly("A-03");
        assertThat(d.removed()).containsExactly("A-01");
        assertThat(SeatFaultRules.backInService(Set.of("A-01"), "A-02")).isEmpty();
        assertThat(SeatFaultRules.afterCheck(Set.of("A-01"), true, List.of("A-09"))).containsExactly("A-01");
        assertThat(SeatFaultRules.afterCheck(Set.of("A-01"), false, List.of("A-09"))).containsExactly("A-01", "A-09");
        assertThat(SeatFaultRules.working(30, Set.of("A-01", "A-02"))).isEqualTo(28);
    }

    private static <T> T argThat(org.mockito.ArgumentMatcher<T> m) {
        return org.mockito.ArgumentMatchers.argThat(m);
    }
}
