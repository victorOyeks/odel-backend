package com.odel.results.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.files.StorageService;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.security.SessionData;
import com.odel.common.tenancy.TenantContext;
import com.odel.results.client.FakePortal;
import com.odel.results.client.PeerClient;
import com.odel.results.dto.ApprovalDtos.CommentIn;
import com.odel.results.dto.ChangeDtos.ChangeIn;
import com.odel.results.dto.ChangeDtos.DeclineIn;
import com.odel.results.dto.PeerDtos.*;
import com.odel.results.dto.PublishDtos.HoldIn;
import com.odel.results.dto.PublishDtos.PublishIn;
import com.odel.results.entity.*;
import com.odel.results.repository.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Service rules without a database (repositories mocked): the approval state machine (approve moves on and locks, the last step approves,
 * a return goes to the lecturer), change requests (only after submission, one open at a time, the right person decides), holds (never
 * for fees), scheduled publishing (in the future, one at a time) and the portal retry.
 */
class ServiceRulesTest {
    static final UUID TENANT = UUID.randomUUID();
    final Clock clock = Clock.fixed(Instant.parse("2027-06-27T10:00:00Z"), ZoneOffset.UTC);

    @BeforeEach
    void tenant() {
        TenantContext.set(TENANT);
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    static CurrentUser user(Role role) {
        SessionData d = new SessionData();
        d.userId = UUID.randomUUID();
        d.tenantId = TENANT;
        d.activeRole = role;
        return new CurrentUser("k", d, role, List.of());
    }

    static Sheet sheet(Sheet.Status status, int step) {
        Sheet s = new Sheet();
        s.setId(UUID.randomUUID());
        s.setCourseId(UUID.randomUUID());
        s.setCourseCode("CSC 201");
        s.setCourseTitle("Data Structures");
        s.setSemesterId(UUID.randomUUID());
        s.setSessionId(UUID.randomUUID());
        s.setSessionName("2026/2027");
        s.setSemesterNumber(1);
        s.setDepartmentId(UUID.randomUUID());
        s.setFacultyId(UUID.randomUUID());
        s.setLecturerId(UUID.randomUUID());
        s.setStatus(status);
        s.setStep(step);
        s.setCaSource(Sheet.CaSource.TYPED);
        return s;
    }

    // ------------------------------------------------------------------ approvals

    record Approvals(ApprovalService service, SheetService sheets, SettingsService settings, AccessService access, Notifier notifier, SheetRepository repo) {}

    Approvals approvals(List<String> steps) {
        SheetRepository repo = mock(SheetRepository.class);
        SheetService sheets = mock(SheetService.class);
        SettingsService settings = mock(SettingsService.class);
        when(settings.steps()).thenReturn(steps);
        AccessService access = mock(AccessService.class);
        when(access.actor(any())).thenReturn(new AuditService.Actor(UUID.randomUUID(), TENANT, "Prof. Kehinde Adeyemi", "HOD"));
        Notifier notifier = mock(Notifier.class);
        ApprovalService a = new ApprovalService(repo, mock(SheetRowRepository.class), mock(SenateDecisionRepository.class), mock(ChangeRequestRepository.class),
                sheets, mock(ChangeService.class), settings, mock(TermService.class), mock(Directory.class), access, mock(PeerClient.class), notifier,
                mock(AuditService.class), clock);
        return new Approvals(a, sheets, settings, access, notifier, repo);
    }

    @Test
    void anApprovalMovesTheSheetToTheNextStepAndTellsItsApprovers() {
        Approvals x = approvals(Chain.DEFAULT);
        Sheet s = sheet(Sheet.Status.SUBMITTED, 0);
        when(x.sheets().sheet(s.getId())).thenReturn(s);
        when(x.access().actsAt(any(), eq("HOD"), eq(s))).thenReturn(true);
        x.service().approve(user(Role.HOD), s.getId(), new CommentIn(null));
        assertThat(s.getStatus()).isEqualTo(Sheet.Status.SUBMITTED);
        assertThat(s.getStep()).isEqualTo(1);
        verify(x.sheets()).event(eq(s), eq("APPROVED"), eq("HOD"), isNull(), isNull(), any());
        verify(x.sheets()).tellStep(s, "FACULTY_BOARD");
    }

    @Test
    void theLastStepApprovesTheSheetAndNobodyIsToldToApproveAgain() {
        Approvals x = approvals(List.of("HOD", "DIRECTOR"));
        Sheet s = sheet(Sheet.Status.SUBMITTED, 1);
        when(x.sheets().sheet(s.getId())).thenReturn(s);
        when(x.access().actsAt(any(), eq("DIRECTOR"), eq(s))).thenReturn(true);
        x.service().approve(user(Role.ODEL_DIRECTOR), s.getId(), null);
        assertThat(s.getStatus()).isEqualTo(Sheet.Status.APPROVED);
        assertThat(s.getApprovedAt()).isEqualTo(clock.instant());
        verify(x.sheets(), never()).tellStep(any(), any());
    }

    @Test
    void onlyThePersonAtTheStepActsAndSenateIsRecordedNotApproved() {
        Approvals x = approvals(Chain.DEFAULT);
        Sheet s = sheet(Sheet.Status.SUBMITTED, 0);
        when(x.sheets().sheet(s.getId())).thenReturn(s);
        when(x.access().actsAt(any(), any(), any())).thenReturn(false);
        assertThatThrownBy(() -> x.service().approve(user(Role.DEAN), s.getId(), null)).isInstanceOf(ApiException.class)
                .hasMessage("CSC 201 is with the HOD. You can act on it when it reaches the faculty board.");
        Sheet senate = sheet(Sheet.Status.SUBMITTED, 3);
        when(x.sheets().sheet(senate.getId())).thenReturn(senate);
        assertThatThrownBy(() -> x.service().approve(user(Role.REGISTRY), senate.getId(), null))
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo("use_senate_decision"));
        Sheet draft = sheet(Sheet.Status.DRAFT, 0);
        when(x.sheets().sheet(draft.getId())).thenReturn(draft);
        when(x.sheets().statusLabel(any(), any())).thenReturn("Draft");
        assertThatThrownBy(() -> x.service().approve(user(Role.HOD), draft.getId(), null))
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo("not_waiting"));
    }

    @Test
    void aReturnFromAnyStepGoesToTheLecturerAndUnfreezesTheRules() {
        Approvals x = approvals(Chain.DEFAULT);
        Sheet s = sheet(Sheet.Status.SUBMITTED, 2);
        s.setRules("{\"default\":{}}");
        when(x.sheets().sheet(s.getId())).thenReturn(s);
        when(x.access().actsAt(any(), eq("DIRECTOR"), eq(s))).thenReturn(true);
        assertThatThrownBy(() -> x.service().returnOne(user(Role.ODEL_DIRECTOR), s.getId(), new CommentIn("no"))).isInstanceOf(ApiException.class);
        x.service().returnOne(user(Role.ODEL_DIRECTOR), s.getId(), new CommentIn("Confirm the GST 201 exam total."));
        assertThat(s.getStatus()).isEqualTo(Sheet.Status.RETURNED);
        assertThat(s.getStep()).as("climbs from the first step when resubmitted").isZero();
        assertThat(s.getRules()).isNull();
        assertThat(s.editable()).isTrue();
        verify(x.notifier()).toStaff(eq(List.of(s.getLecturerId())), eq("results.returned"), anyMap(), anyString());
    }

    // ------------------------------------------------------------------ change requests

    ChangeService changes(SheetService sheets, SheetRowRepository rows, ChangeRequestRepository repo, AccessService access) {
        return new ChangeService(repo, mock(SheetRepository.class), rows, sheets, mock(PublishService.class), mock(Directory.class), access, mock(PeerClient.class),
                mock(Notifier.class), mock(AuditService.class), mock(StorageService.class), clock);
    }

    @Test
    void aChangeIsOnlyAskedAfterSubmissionAndOnlyOneAtATime() {
        SheetService sheets = mock(SheetService.class);
        SheetRowRepository rows = mock(SheetRowRepository.class);
        ChangeRequestRepository repo = mock(ChangeRequestRepository.class);
        AccessService access = mock(AccessService.class);
        ChangeService c = changes(sheets, rows, repo, access);
        Sheet draft = sheet(Sheet.Status.DRAFT, 0);
        when(sheets.sheet(draft.getId())).thenReturn(draft);
        ChangeIn in = new ChangeIn(UUID.randomUUID(), "EXAM", new BigDecimal("42"), "Question 3 was re-marked.", "Script page 4", null);
        assertThatThrownBy(() -> c.create(user(Role.LECTURER), draft.getId(), in)).satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo("sheet_editable"));
        Sheet published = sheet(Sheet.Status.PUBLISHED, 3);
        when(sheets.sheet(published.getId())).thenReturn(published);
        SheetRow r = new SheetRow();
        r.setStudentId(in.studentId());
        r.setFullName("Adeola Okafor");
        when(rows.find(published.getId(), in.studentId())).thenReturn(Optional.of(r));
        when(repo.open(published.getId(), in.studentId())).thenReturn(Optional.of(new ChangeRequest()));
        assertThatThrownBy(() -> c.create(user(Role.LECTURER), published.getId(), in)).satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo("change_open"));
    }

    @Test
    void theHodDecidesFirstThenOnlyTheDirector() {
        SheetService sheets = mock(SheetService.class);
        SheetRowRepository rows = mock(SheetRowRepository.class);
        ChangeRequestRepository repo = mock(ChangeRequestRepository.class);
        AccessService access = mock(AccessService.class);
        when(access.actor(any())).thenReturn(new AuditService.Actor(UUID.randomUUID(), TENANT, "Dr Ronke Afolabi", "ODEL_DIRECTOR"));
        ChangeService c = changes(sheets, rows, repo, access);
        Sheet s = sheet(Sheet.Status.PUBLISHED, 3);
        ChangeRequest cr = new ChangeRequest();
        cr.setId(UUID.randomUUID());
        cr.setSheetId(s.getId());
        cr.setStudentId(UUID.randomUUID());
        cr.setPart("EXAM");
        cr.setRequestedBy(UUID.randomUUID());
        cr.setStatus(ChangeRequest.Status.WAITING_DIRECTOR);
        when(repo.findInTenant(cr.getId())).thenReturn(Optional.of(cr));
        when(sheets.sheet(s.getId())).thenReturn(s);
        SheetRow r = new SheetRow();
        r.setFullName("Adeola Okafor");
        r.setStudentId(cr.getStudentId());
        when(rows.find(s.getId(), cr.getStudentId())).thenReturn(Optional.of(r));
        // The HOD cannot approve again, nor sign off; the director declines with a reason.
        assertThatThrownBy(() -> c.approve(user(Role.HOD), cr.getId())).satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo("not_waiting"));
        assertThatThrownBy(() -> c.signOff(user(Role.HOD), cr.getId())).satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo("not_your_step"));
        assertThatThrownBy(() -> c.decline(user(Role.ODEL_DIRECTOR), cr.getId(), new DeclineIn("no"))).isInstanceOf(ApiException.class);
        c.decline(user(Role.ODEL_DIRECTOR), cr.getId(), new DeclineIn("Question 3 was already counted in the exam total."));
        assertThat(cr.getStatus()).isEqualTo(ChangeRequest.Status.DECLINED);
        assertThat(cr.getDeclinedStep()).isEqualTo("DIRECTOR");
        assertThatThrownBy(() -> c.decline(user(Role.ODEL_DIRECTOR), cr.getId(), new DeclineIn("Again, declined."))).satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo("not_waiting"));
    }

    // ------------------------------------------------------------------ holds and scheduled publishing

    record Publishing(PublishService service, PublicationRepository publications, SheetRepository sheets, Directory directory, HoldRepository holds) {}

    Publishing publishing() {
        PublicationRepository pubs = mock(PublicationRepository.class);
        SheetRepository sheets = mock(SheetRepository.class);
        Directory directory = mock(Directory.class);
        HoldRepository holds = mock(HoldRepository.class);
        SettingsService settings = mock(SettingsService.class);
        when(settings.steps()).thenReturn(Chain.DEFAULT);
        AccessService access = mock(AccessService.class);
        when(access.actor(any())).thenReturn(new AuditService.Actor(UUID.randomUUID(), TENANT, "Dr Ronke Afolabi", "ODEL_DIRECTOR"));
        PublishService p = new PublishService(sheets, mock(SheetRowRepository.class), pubs, holds, mock(TermRepository.class), mock(TermService.class),
                mock(SheetService.class), settings, mock(SyncService.class), directory, access, mock(PeerClient.class), mock(Notifier.class), mock(AuditService.class), clock);
        return new Publishing(p, pubs, sheets, directory, holds);
    }

    static SemesterItem semester() {
        return new SemesterItem(UUID.randomUUID(), UUID.randomUUID(), "2026/2027", "ACTIVE", 1, "First", "2026/2027 · 1st semester", null, null);
    }

    @Test
    void resultsAreNeverHeldForFees() {
        Publishing x = publishing();
        for (String reason : List.of("FEE", "FEES", "UNPAID", "")) {
            assertThatThrownBy(() -> x.service().hold(user(Role.ODEL_DIRECTOR), new HoldIn(UUID.randomUUID(), UUID.randomUUID(), reason, "Tuition")))
                    .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo("no_fee_holds"))
                    .hasMessage("Results are held only for a conduct case or at the university's request, never for fees.");
        }
        assertThatThrownBy(() -> x.service().hold(user(Role.LECTURER), new HoldIn(UUID.randomUUID(), UUID.randomUUID(), "CONDUCT", "Case 14")))
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo("read_only"));
    }

    @Test
    void publishingLaterIsInTheFutureWithinSixtyDaysAndOneAtATime() {
        Publishing x = publishing();
        SemesterItem sem = semester();
        when(x.directory().require(sem.id())).thenReturn(sem);
        Sheet approved = sheet(Sheet.Status.APPROVED, 3);
        when(x.sheets().forSemester(sem.id())).thenReturn(List.of(approved));
        CurrentUser director = user(Role.ODEL_DIRECTOR);
        assertThatThrownBy(() -> x.service().publish(director, new PublishIn(sem.id(), "LATER", clock.instant().minusSeconds(60), true)))
                .satisfies(e -> assertThat(((ApiException) e).fields()).containsEntry("at", "Choose a time in the future."));
        assertThatThrownBy(() -> x.service().publish(director, new PublishIn(sem.id(), "LATER", clock.instant().plus(Duration.ofDays(61)), true)))
                .satisfies(e -> assertThat(((ApiException) e).fields()).containsEntry("at", "Choose a time within the next 60 days."));
        Instant at = clock.instant().plus(Duration.ofHours(22));
        var view = x.service().publish(director, new PublishIn(sem.id(), "LATER", at, true));
        assertThat(view.status()).isEqualTo("SCHEDULED");
        ArgumentCaptor<Publication> saved = ArgumentCaptor.forClass(Publication.class);
        verify(x.publications()).save(saved.capture());
        assertThat(saved.getValue().getScheduledFor()).isEqualTo(at);
        when(x.publications().scheduled(sem.id())).thenReturn(Optional.of(saved.getValue()));
        assertThatThrownBy(() -> x.service().publish(director, new PublishIn(sem.id(), "LATER", at, true)))
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo("already_scheduled"));
        // Nothing approved: nothing to publish.
        when(x.sheets().forSemester(sem.id())).thenReturn(List.of(sheet(Sheet.Status.SUBMITTED, 1)));
        assertThatThrownBy(() -> x.service().publish(director, new PublishIn(sem.id(), "NOW", null, true)))
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo("nothing_to_publish"));
    }

    // ------------------------------------------------------------------ the portal retry

    @Test
    void aRetryReadsTheCurrentMatricNumberAndLogsEveryAttempt() {
        SyncBatchRepository batches = mock(SyncBatchRepository.class);
        SyncRecordRepository records = mock(SyncRecordRepository.class);
        SheetRepository sheets = mock(SheetRepository.class);
        SheetRowRepository rows = mock(SheetRowRepository.class);
        Directory directory = mock(Directory.class);
        AccessService access = mock(AccessService.class);
        when(access.actor(any())).thenReturn(new AuditService.Actor(UUID.randomUUID(), TENANT, "Mr Tunde Adewale", "REGISTRY"));
        FakePortal portal = new FakePortal();
        SyncService sync = new SyncService(batches, records, sheets, rows, mock(TermRepository.class), mock(HoldRepository.class), portal, mock(PeerClient.class),
                directory, access, mock(AuditService.class), new ObjectMapper().findAndRegisterModules(), clock);
        Sheet s = sheet(Sheet.Status.PUBLISHED, 3);
        SheetRow r = new SheetRow();
        r.setStudentId(UUID.randomUUID());
        r.setSheetId(s.getId());
        r.setMatricNumber("WU/ODL/24/031");
        r.setFullName("Bode Ajayi");
        when(sheets.findInTenant(s.getId())).thenReturn(Optional.of(s));
        when(sheets.findAllInTenant(any())).thenReturn(List.of(s));
        when(rows.find(s.getId(), r.getStudentId())).thenReturn(Optional.of(r));
        StudentRef before = new StudentRef(r.getStudentId(), null, "WU/ODL/24/031", "Bode Ajayi", "Bode", null, null, null, null, 200, null, null, null, "ACTIVE");
        when(directory.roster()).thenReturn(Map.of(r.getStudentId(), before));
        List<SyncRecord> saved = new ArrayList<>();
        when(records.saveAll(anyList())).thenAnswer(i -> { saved.addAll(i.getArgument(0)); return i.getArgument(0); });
        SyncBatch b = sync.batch(s.getSemesterId(), "RELEASE", "Released", List.of(r));
        SyncRecord rec = saved.get(0);
        assertThat(rec.getStatus()).isEqualTo("REJECTED");
        assertThat(rec.getFix()).isEqualTo("Correct the matric number in Students, then retry.");
        when(batches.findInTenant(b.getId())).thenReturn(Optional.of(b));
        when(records.forBatch(b.getId())).thenReturn(saved);
        StudentRef fixed = new StudentRef(r.getStudentId(), null, "WU/ODL/24/0310", "Bode Ajayi", "Bode", null, null, null, null, 200, null, null, null, "ACTIVE");
        when(directory.roster()).thenReturn(Map.of(r.getStudentId(), fixed));
        var after = sync.retryBatch(user(Role.REGISTRY), b.getId());
        assertThat(rec.getStatus()).isEqualTo("ACCEPTED");
        assertThat(rec.getMatricNumber()).isEqualTo("WU/ODL/24/0310");
        assertThat(rec.getAttempts()).isEqualTo(2);
        assertThat(sync.attempts(rec)).extracting(SyncDtosAttempt::status).containsExactly("REJECTED", "ACCEPTED");
        assertThat(after.message()).isEqualTo("1 record accepted");
        assertThat(sync.retryBatch(user(Role.REGISTRY), b.getId()).message()).isEqualTo("Nothing to send · all 1 accepted");
    }

    /** Shorthand for the extractor above. */
    interface SyncDtosAttempt {
        static String status(com.odel.results.dto.SyncDtos.Attempt a) {
            return a.status();
        }
    }
}
