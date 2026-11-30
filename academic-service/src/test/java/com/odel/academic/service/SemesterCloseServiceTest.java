package com.odel.academic.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.odel.academic.client.ExamClient;
import com.odel.academic.client.RegistrationClient;
import com.odel.academic.client.ResultsClient;
import com.odel.academic.client.TeachingClient;
import com.odel.academic.dto.CloseDtos.*;
import com.odel.academic.entity.AcademicSession;
import com.odel.academic.entity.Semester;
import com.odel.academic.repository.SemesterRepository;
import com.odel.academic.repository.SessionRepository;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.tenancy.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** The close: refused while something blocks, needs confirm, applies each effect once, and a second close is already_closed. */
class SemesterCloseServiceTest {
    final SemesterRepository semesters = mock(SemesterRepository.class);
    final SessionRepository sessions = mock(SessionRepository.class);
    final RegistrationClient registration = mock(RegistrationClient.class);
    final ResultsClient results = mock(ResultsClient.class);
    final ExamClient exams = mock(ExamClient.class);
    final TeachingClient teaching = mock(TeachingClient.class);
    final CloseNotifier notifier = mock(CloseNotifier.class);
    final AuditService audit = mock(AuditService.class);
    final TransactionTemplate tx = mock(TransactionTemplate.class);
    final Clock clock = Clock.fixed(Instant.parse("2027-03-12T10:00:00Z"), ZoneOffset.UTC);
    final AuditService.Actor director = new AuditService.Actor(UUID.randomUUID(), null, "Dr Ronke Afolabi", "ODEL_DIRECTOR");
    final AcademicSession session = new AcademicSession();
    final Semester first = new Semester();
    final UUID csc201 = UUID.randomUUID();
    final UUID adeola = UUID.randomUUID();
    SemesterCloseService service;

    @BeforeEach
    void setUp() {
        TenantContext.set(UUID.randomUUID());
        session.setId(UUID.randomUUID());
        session.setName("2026/2027");
        session.setStatus(AcademicSession.Status.ACTIVE);
        first.setId(UUID.randomUUID());
        first.setSessionId(session.getId());
        first.setNumber(1);
        when(tx.execute(any())).thenAnswer(call -> ((TransactionCallback<?>) call.getArgument(0)).doInTransaction(null));
        when(semesters.findById(first.getId())).thenReturn(Optional.of(first));
        when(semesters.lockById(first.getId())).thenReturn(Optional.of(first));
        when(semesters.findBySessionIdOrderByNumber(session.getId())).thenReturn(List.of(first));
        when(sessions.findById(session.getId())).thenReturn(Optional.of(session));
        when(notifier.people()).thenReturn(new CloseNotifier.People(List.of(), List.of()));
        when(exams.exams(any())).thenReturn(new Exams(List.of()));
        when(exams.unsynced()).thenReturn(new Unsynced(List.of()));
        when(teaching.liveUpcoming(any(), any())).thenReturn(new LiveUpcoming(0, List.of()));
        when(teaching.tutorialsUpcoming(any(), any())).thenReturn(new TutorialsUpcoming(0, List.of()));
        when(teaching.archiveContent(any())).thenReturn(new TeachingClient.Archived(1));
        when(teaching.cancelLiveClasses(any(), any(), any(), any())).thenReturn(new TeachingClient.Cancelled(0));
        when(teaching.cancelTutorials(any(), any(), any())).thenReturn(new TeachingClient.Cancelled(0));
        when(registration.closeData(any())).thenReturn(new RegistrationClose(first.getId(), 1,
                List.of(new RegisteredCourse(csc201, "STA 201", "Statistics", 1)), 0, 0, 0));
        service = new SemesterCloseService(semesters, sessions, registration, results, exams, teaching, notifier, audit, tx, new ObjectMapper(), clock);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    void resultsSheet(String status) {
        CarryCourse failed = new CarryCourse(csc201, "STA 201", "Statistics", 3, 1, "FAILED");
        Outcome outcome = new Outcome(adeola, "WU/ODL/24/0153", "Adeola Okafor", 200, new BigDecimal("3.28"), new BigDecimal("3.50"), "GOOD",
                List.of(failed), null, null, List.of());
        when(results.closeData(any())).thenReturn(new ResultsClose(first.getId(), List.of(new ResultSheet(csc201, "STA 201", status)), 0,
                List.of(), List.of(outcome)));
    }

    @Test
    void aBlockingItemRefusesTheCloseWithTheList() {
        resultsSheet("APPROVED");
        assertThatThrownBy(() -> service.close(first.getId(), false, new CloseIn(true), director))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.code()).isEqualTo("not_ready");
                    assertThat(e.getMessage()).contains("Results published");
                });
        verify(teaching, never()).archiveContent(any());
        assertThat(first.closed()).isFalse();
    }

    @Test
    void theCloseNeedsConfirm() {
        resultsSheet("PUBLISHED");
        assertThatThrownBy(() -> service.close(first.getId(), false, new CloseIn(null), director))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("confirm_needed"));
    }

    @Test
    void thePreviewChangesNothing() {
        resultsSheet("PUBLISHED");
        CloseResult preview = service.close(first.getId(), true, null, director);
        assertThat(preview.result()).isEqualTo("preview");
        assertThat(preview.canClose()).isTrue();
        assertThat(preview.effects().carryOverStudents()).isEqualTo(1);
        verify(teaching, never()).archiveContent(any());
        verify(registration, never()).openCarryOvers(any(), any());
        assertThat(first.closed()).isFalse();
    }

    @Test
    void theCloseAppliesEachEffectOnceAndASecondCloseIsAlreadyClosed() {
        resultsSheet("PUBLISHED");
        CloseResult closed = service.close(first.getId(), false, new CloseIn(true), director);
        assertThat(closed.result()).isEqualTo("closed");
        assertThat(first.closed()).isTrue();
        assertThat(first.getClosedByName()).isEqualTo("Dr Ronke Afolabi");
        verify(registration).openCarryOvers(eq("2026/2027"), argThat(items -> items.size() == 1 && items.get(0).studentId().equals(adeola)));
        verify(teaching).archiveContent(first.getId());
        verify(audit).record(argThat(entry -> entry.action().equals("SEMESTER_CLOSED")));
        verify(notifier).semesterClosed(any(), eq("2026/2027 · 1st semester"), eq("12 Mar 2027"), eq("Dr Ronke Afolabi"), eq(""), any());

        CloseResult again = service.close(first.getId(), false, new CloseIn(true), director);
        assertThat(again.result()).isEqualTo("already_closed");
        assertThat(again.message()).isEqualTo("2026/2027 · 1st semester was already closed on 12 Mar 2027 by Dr Ronke Afolabi.");
        assertThat(again.effects().carryOverCourses()).isEqualTo(1);
        verify(teaching, times(1)).archiveContent(any());
        verify(registration, times(1)).openCarryOvers(any(), any());
    }

    @Test
    void theSecondSemesterWaitsForTheFirst() {
        Semester second = new Semester();
        second.setNumber(2);
        assertThat(SemesterCloseService.orderProblem(new SemesterCloseService.Loaded(session, second, List.of(first, second))))
                .isEqualTo("Close the 1st semester of 2026/2027 first.");
        first.setStatus(Semester.Status.CLOSED);
        assertThat(SemesterCloseService.orderProblem(new SemesterCloseService.Loaded(session, second, List.of(first, second)))).isNull();
        session.setStatus(AcademicSession.Status.ARCHIVED);
        assertThat(SemesterCloseService.orderProblem(new SemesterCloseService.Loaded(session, second, List.of(first, second))))
                .isEqualTo("2026/2027 is not the active session, so its semesters cannot be closed.");
    }

    @Test
    void carryOversAreEveryFailedOrIncompleteCourse() {
        CarryCourse failed = new CarryCourse(csc201, "STA 201", "Statistics", 3, 1, "FAILED");
        CarryCourse incomplete = new CarryCourse(UUID.randomUUID(), "CSC 203", "Architecture", 3, 1, "INCOMPLETE");
        Outcome outcome = new Outcome(adeola, "WU/1", "Adeola", 200, null, null, "GOOD", List.of(failed, incomplete), null, null, List.of());
        List<RegistrationClient.CarryItem> items = SemesterCloseService.carryItems(List.of(outcome));
        assertThat(items).extracting(RegistrationClient.CarryItem::courseCode).containsExactly("STA 201", "CSC 203");
        assertThat(items).allMatch(RegistrationClient.CarryItem::failed);
    }
}
