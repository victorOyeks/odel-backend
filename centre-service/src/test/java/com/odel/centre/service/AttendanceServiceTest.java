package com.odel.centre.service;

import com.odel.centre.client.PeerClient;
import com.odel.centre.config.CentreProperties;
import com.odel.centre.dto.CentreDtos.*;
import com.odel.centre.dto.PeerDtos.*;
import com.odel.centre.entity.*;
import com.odel.centre.entity.SessionStudent.Mark;
import com.odel.centre.repository.*;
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
 * The register and the check-in QR against in-memory repositories: "some not marked" (CD-06d), offline batches sent twice (CD-06b),
 * corrections only with a reason once saved (CD-05d), and the student's check-in: present, late, already, expired (CI-02b), not on the
 * list and logged (CI-02c), closed (CI-02d), a typed code (CI-02e) and too many wrong codes.
 */
class AttendanceServiceTest {
    final UUID tenant = UUID.randomUUID(), akure = UUID.randomUUID(), lagos = UUID.randomUUID();
    final Instant start = Instant.parse("2027-02-13T09:00:00Z");
    final MutableClock clock = new MutableClock(start.plusSeconds(4 * 60));
    final AuditService.Actor ade = new AuditService.Actor(UUID.randomUUID(), tenant, "Bisi Ade", "CENTRE_COORDINATOR");
    final CentreProperties props = new CentreProperties(null, null, null, 20, 15, true);

    SessionRepository sessions = mock(SessionRepository.class);
    SessionStudentRepository list = mock(SessionStudentRepository.class);
    AttendanceCorrectionRepository corrections = mock(AttendanceCorrectionRepository.class);
    OfflineBatchRepository batches = mock(OfflineBatchRepository.class);
    CheckInRefusalRepository refusals = mock(CheckInRefusalRepository.class);
    PeerClient peers = mock(PeerClient.class);
    AuditService audit = mock(AuditService.class);
    AttendanceService service;

    final Map<UUID, CentreSession> sessionRows = new HashMap<>();
    final List<SessionStudent> studentRows = new ArrayList<>();
    final List<OfflineBatch> batchRows = new ArrayList<>();
    final List<CheckInRefusal> refusalRows = new ArrayList<>();
    CentreSession tutorial;
    StudentRef adeola, dayo, kola;

    static final class MutableClock extends Clock {
        Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    @BeforeEach
    void setUp() {
        TenantContext.set(tenant);
        adeola = student("Adeola Okafor", "WU/ODL/24/0153", akure);
        dayo = student("Dayo Ige", "WU/ODL/24/0058", akure);
        kola = student("Kola Obi", "WU/ODL/25/0310", lagos);
        when(peers.roster()).thenReturn(List.of(adeola, dayo, kola));
        when(peers.portal()).thenReturn("https://wesley.test");
        when(peers.name(any())).thenReturn("Bisi Ade");
        when(peers.coordinators()).thenReturn(List.of(new CentreCoordinator(akure, "AKR", "Akure Study Centre", ade.userId())));
        tutorial = new CentreSession();
        tutorial.setId(UUID.randomUUID());
        tutorial.setCentreId(akure);
        tutorial.setCentreName("Akure Study Centre");
        tutorial.setKind(CentreSession.Kind.TUTORIAL);
        tutorial.setCourseId(UUID.randomUUID());
        tutorial.setCourseCode("MTH 211");
        tutorial.setCourseTitle("Linear Algebra");
        tutorial.setStartsAt(start);
        tutorial.setEndsAt(start.plusSeconds(7200));
        tutorial.setLateAfterMinutes(15);
        tutorial.setStatus(CentreSession.Status.SCHEDULED);
        tutorial.setQrKey(CheckInCodes.newKey());
        sessionRows.put(tutorial.getId(), tutorial);
        onList(adeola);
        onList(dayo);
        when(sessions.findInTenant(any())).thenAnswer(i -> Optional.ofNullable(sessionRows.get(i.<UUID>getArgument(0))));
        when(sessions.checkInOpen()).thenAnswer(i -> sessionRows.values().stream().filter(CentreSession::isCheckInOpen).toList());
        when(sessions.checkInClosedSince(any())).thenAnswer(i -> sessionRows.values().stream()
                .filter(s -> !s.isCheckInOpen() && s.getCheckInClosedAt() != null && !s.getCheckInClosedAt().isBefore(i.getArgument(0)))
                .toList());
        when(sessions.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
        when(list.forSession(any())).thenAnswer(i -> studentRows.stream().filter(x -> x.getSessionId().equals(i.getArgument(0))).toList());
        when(list.one(any(), any())).thenAnswer(i -> studentRows.stream().filter(x -> x.getSessionId().equals(i.getArgument(0))
                && x.getStudentId().equals(i.getArgument(1))).findFirst());
        when(batches.byBatchId(any())).thenAnswer(i -> batchRows.stream().filter(b -> b.getBatchId().equals(i.getArgument(0))).findFirst());
        when(batches.saveAndFlush(any())).thenAnswer(i -> {
            batchRows.add(i.getArgument(0));
            return i.getArgument(0);
        });
        when(refusals.saveAndFlush(any())).thenAnswer(i -> {
            refusalRows.add(i.getArgument(0));
            return i.getArgument(0);
        });
        when(refusals.forSession(any())).thenAnswer(i -> List.copyOf(refusalRows));
        when(corrections.forSession(any())).thenReturn(List.of());
        Directory directory = new Directory(peers);
        SessionService ss = new SessionService(sessions, list, peers, directory, mock(Notifier.class), audit, props, clock, mock(TimetableService.class));
        service = new AttendanceService(sessions, list, corrections, batches, refusals, ss, directory, peers, audit, props, clock);
        when(peers.classList(any(), any())).thenReturn(List.of());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    StudentRef student(String name, String matric, UUID centre) {
        return new StudentRef(UUID.randomUUID(), UUID.randomUUID(), matric, name, name.split(" ")[0], name.split(" ")[0].toLowerCase() + "@x.test",
                UUID.randomUUID(), "BSC-CSC", "B.Sc. Computer Science", 200, centre, "AKR", centre.equals(akure) ? "Akure Study Centre" : "Lagos (Ikeja) Study Centre", "ACTIVE");
    }

    void onList(StudentRef s) {
        SessionStudent x = new SessionStudent();
        x.setId(UUID.randomUUID());
        x.setSessionId(tutorial.getId());
        x.setStudentId(s.id());
        x.setUserId(s.userId());
        x.setMatricNumber(s.matricNumber());
        x.setFullName(s.fullName());
        studentRows.add(x);
    }

    SessionStudent row(StudentRef s) {
        return studentRows.stream().filter(x -> x.getStudentId().equals(s.id())).findFirst().orElseThrow();
    }

    @Test
    void savingWithSomeNotMarkedAsksFirstThenMarksThemAbsent() {
        SaveIn in = new SaveIn(List.of(new MarkIn(adeola.id(), "PRESENT", null)), null);
        assertThatThrownBy(() -> service.save(tutorial, in, ade)).isInstanceOf(ApiException.class)
                .satisfies(e -> {
                    ApiException a = (ApiException) e;
                    assertThat(a.code()).isEqualTo("some_not_marked");
                    assertThat(a.extra()).containsEntry("notMarked", 1);
                });
        Map<String, Object> out = service.save(tutorial, new SaveIn(List.of(new MarkIn(adeola.id(), "PRESENT", null)), "ABSENT"), ade);
        assertThat(out.get("message")).isEqualTo("Attendance saved · 1 of 2 present");
        assertThat(row(dayo).getMark()).isEqualTo(Mark.ABSENT);
        assertThat(tutorial.saved()).isTrue();
        assertThatThrownBy(() -> service.save(tutorial, in, ade)).extracting("code").isEqualTo("already_saved");
    }

    @Test
    void anotherCentresStudentOrSomeoneNotOnTheListCannotBeMarked() {
        assertThatThrownBy(() -> service.save(tutorial, new SaveIn(List.of(new MarkIn(kola.id(), "PRESENT", null)), "LEAVE"), ade))
                .extracting("code").isEqualTo("not_your_centre");
        assertThatThrownBy(() -> service.save(tutorial, new SaveIn(List.of(new MarkIn(UUID.randomUUID(), "PRESENT", null)), "LEAVE"), ade))
                .extracting("code").isEqualTo("invalid");
    }

    @Test
    void anOfflineBatchSentTwiceChangesNothingTheSecondTime() {
        UUID batch = UUID.randomUUID();
        OfflineIn in = new OfflineIn(batch, List.of(new OfflineMark(adeola.id(), "PRESENT", start.plusSeconds(60), null),
                new OfflineMark(kola.id(), "PRESENT", start.plusSeconds(60), null)), false);
        Map<String, Object> first = service.offline(tutorial, in, ade);
        assertThat(first.get("applied")).isEqualTo(1);
        assertThat(first.get("ignored")).isEqualTo(1);
        assertThat(first.get("message")).isEqualTo("Back online · attendance sent");
        row(adeola).setMark(Mark.LATE);
        row(adeola).setMarkedAt(start.plusSeconds(120));
        Map<String, Object> again = service.offline(tutorial, in, ade);
        assertThat(again).isEqualTo(first);
        assertThat(row(adeola).getMark()).isEqualTo(Mark.LATE);
        assertThat(batchRows).hasSize(1);
    }

    @Test
    void aCorrectionNeedsASavedRegisterAndAReason() {
        assertThatThrownBy(() -> service.correct(tutorial, new CorrectionIn(dayo.id(), "PRESENT", "late arrival"), ade)).extracting("code").isEqualTo("not_saved");
        service.save(tutorial, new SaveIn(List.of(new MarkIn(adeola.id(), "PRESENT", null)), "ABSENT"), ade);
        assertThatThrownBy(() -> service.correct(tutorial, new CorrectionIn(dayo.id(), "PRESENT", " "), ade)).extracting("code").isEqualTo("invalid");
        service.correct(tutorial, new CorrectionIn(dayo.id(), "PRESENT", "Arrived after the register was taken"), ade);
        assertThat(row(dayo).getMark()).isEqualTo(Mark.PRESENT);
        assertThat(row(dayo).getSource()).isEqualTo(SessionStudent.Source.CORRECTION);
        verify(corrections).save(any());
    }

    @Test
    void theStudentScansPresentThenAlreadyThenLateForTheNextOne() {
        service.openCheckIn(tutorial, null, ade);
        Map<String, Object> qr = service.checkIn(tutorial);
        assertThat(qr.get("open")).isEqualTo(true);
        assertThat((String) qr.get("url")).startsWith("https://wesley.test/check-in?t=");
        Map<String, Object> r = service.checkInAsStudent(adeola, adeola.userId(), new CheckInIn((String) qr.get("token"), null));
        assertThat(r.get("result")).isEqualTo("PRESENT");
        assertThat(row(adeola).getSource()).isEqualTo(SessionStudent.Source.QR);
        Map<String, Object> again = service.checkInAsStudent(adeola, adeola.userId(), new CheckInIn((String) qr.get("token"), null));
        assertThat(again.get("result")).isEqualTo("ALREADY");
        clock.now = start.plusSeconds(20 * 60);
        String token = (String) service.checkIn(tutorial).get("token");
        assertThat(service.checkInAsStudent(dayo, dayo.userId(), new CheckInIn(token, null)).get("result")).isEqualTo("LATE");
        assertThat(service.checkIn(tutorial).get("label")).isEqualTo("2 of 2 checked in");
    }

    @Test
    void anOldCodeHasExpiredAndASessionNotOursIsRefused() {
        service.openCheckIn(tutorial, null, ade);
        String token = (String) service.checkIn(tutorial).get("token");
        clock.now = clock.now.plusSeconds(45);
        assertThatThrownBy(() -> service.checkInAsStudent(adeola, adeola.userId(), new CheckInIn(token, null)))
                .extracting("code").isEqualTo("qr_expired");
        String other = CheckInCodes.token(CheckInCodes.newKey(), tutorial.getId(), CheckInCodes.window(clock.now, 20));
        assertThatThrownBy(() -> service.checkInAsStudent(adeola, adeola.userId(), new CheckInIn(other, null)))
                .extracting("code").isEqualTo("wrong_code");
    }

    @Test
    void someoneNotOnTheListIsRefusedAndShownToTheCoordinator() {
        service.openCheckIn(tutorial, null, ade);
        String token = (String) service.checkIn(tutorial).get("token");
        assertThatThrownBy(() -> service.checkInAsStudent(kola, kola.userId(), new CheckInIn(token, null)))
                .extracting("code").isEqualTo("not_on_list");
        assertThat(refusalRows).hasSize(1);
        assertThat((List<?>) service.checkIn(tutorial).get("refused")).hasSize(1);
    }

    @Test
    void closedCheckInSaysWhenAndWhoToAsk() {
        service.openCheckIn(tutorial, null, ade);
        String token = (String) service.checkIn(tutorial).get("token");
        service.closeCheckIn(tutorial, ade);
        assertThatThrownBy(() -> service.checkInAsStudent(adeola, adeola.userId(), new CheckInIn(token, null)))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> {
                    assertThat(((ApiException) e).code()).isEqualTo("check_in_closed");
                    assertThat(e.getMessage()).contains("Ask Bisi Ade");
                });
    }

    @Test
    void aCodeTypedJustAfterClosingSaysClosed() {
        service.openCheckIn(tutorial, null, ade);
        String code = (String) service.checkIn(tutorial).get("codeLabel");
        service.closeCheckIn(tutorial, ade);
        clock.now = clock.now.plusSeconds(30);
        assertThatThrownBy(() -> service.checkInAsStudent(adeola, adeola.userId(), new CheckInIn(null, code)))
                .extracting("code").isEqualTo("check_in_closed");
        assertThatThrownBy(() -> service.checkInAsStudent(adeola, adeola.userId(), new CheckInIn(null, "ZZZ ZZZ")))
                .extracting("code").isEqualTo("wrong_code");
    }

    @Test
    void theTypedCodeWorksAndFiveWrongCodesWait() {
        service.openCheckIn(tutorial, null, ade);
        String code = (String) service.checkIn(tutorial).get("codeLabel");
        assertThat(service.checkInAsStudent(adeola, adeola.userId(), new CheckInIn(null, code.toLowerCase())).get("result")).isEqualTo("PRESENT");
        assertThat(row(adeola).getSource()).isEqualTo(SessionStudent.Source.CODE);
        for (int i = 0; i < 5; i++)
            assertThatThrownBy(() -> service.checkInAsStudent(dayo, dayo.userId(), new CheckInIn(null, "ZZZ ZZZ"))).extracting("code").isEqualTo("wrong_code");
        assertThatThrownBy(() -> service.checkInAsStudent(dayo, dayo.userId(), new CheckInIn(null, "ZZZ ZZZ"))).extracting("code").isEqualTo("too_many_tries");
    }

    @Test
    void checkInCannotOpenMoreThanAnHourEarlyOrAfterTheEnd() {
        clock.now = start.minusSeconds(2 * 3600);
        assertThatThrownBy(() -> service.openCheckIn(tutorial, null, ade)).extracting("code").isEqualTo("too_early");
        clock.now = start.plusSeconds(3 * 3600);
        assertThatThrownBy(() -> service.openCheckIn(tutorial, null, ade)).extracting("code").isEqualTo("session_closed");
    }

    @Test
    void reportingReadsEveryMarkSince() {
        service.save(tutorial, new SaveIn(List.of(new MarkIn(adeola.id(), "PRESENT", null)), "ABSENT"), ade);
        when(list.markedSince(any(), any())).thenAnswer(i -> studentRows.stream().filter(x -> x.getMark() != null).toList());
        when(sessions.byIds(any())).thenReturn(List.of(tutorial));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) service.marksSince(start).get("items");
        assertThat(items).hasSize(2);
        assertThat(items.get(0)).containsKeys("studentId", "centreId", "sessionId", "kind", "status", "at");
        assertThat(items.get(0).get("kind")).isEqualTo("TUTORIAL");
    }
}
