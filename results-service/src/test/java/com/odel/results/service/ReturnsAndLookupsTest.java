package com.odel.results.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.files.StorageService;
import com.odel.common.files.StoredFiles;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import com.odel.results.client.PeerClient;
import com.odel.results.dto.ApprovalDtos.*;
import com.odel.results.dto.PeerDtos.*;
import com.odel.results.dto.SheetDtos.RowView;
import com.odel.results.dto.SheetDtos.SemesterRef;
import com.odel.results.entity.Hold;
import com.odel.results.entity.Sheet;
import com.odel.results.entity.SheetRow;
import com.odel.results.repository.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

import static com.odel.results.service.ServiceRulesTest.sheet;
import static com.odel.results.service.ServiceRulesTest.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * The gaps the web build found: rows changed since a return (old → new, kept for the approvers), the inbox's semester, Senate's waiting
 * list by faculty and department, and the student lookup for placing a hold.
 */
class ReturnsAndLookupsTest {
    final Clock clock = Clock.fixed(Instant.parse("2027-04-22T10:00:00Z"), ZoneOffset.UTC);

    @BeforeEach
    void tenant() {
        TenantContext.set(ServiceRulesTest.TENANT);
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    static SheetRow row(UUID sheetId, String matric, String name, String ca, String exam, String examMax, Integer total, String grade) {
        SheetRow r = new SheetRow();
        r.setId(UUID.randomUUID());
        r.setSheetId(sheetId);
        r.setStudentId(UUID.randomUUID());
        r.setMatricNumber(matric);
        r.setFullName(name);
        r.setCa(ca == null ? null : new BigDecimal(ca));
        r.setExam(exam == null ? null : new BigDecimal(exam));
        r.setExamMax(examMax == null ? null : new BigDecimal(examMax));
        r.setExamSource(exam == null ? "NONE" : "EXAM");
        r.setExamStatus(exam == null ? "NONE" : "SCORED");
        r.setTotal(total);
        r.setGrade(grade);
        return r;
    }

    // ------------------------------------------------------------------ changed since the return (RS-06b)

    @Test
    void aRowNeverReturnedOrUntouchedSinceTheReturnIsNotChanged() {
        SheetRow r = row(UUID.randomUUID(), "WU/ODL/24/021", "Adeola Okafor", "21", "48", "70", 69, "B");
        assertThat(SheetService.changedSinceReturn(r)).as("never returned").isFalse();
        SheetService.snapshot(r, clock.instant());
        assertThat(SheetService.changedSinceReturn(r)).as("returned, nothing typed").isFalse();
        assertThat(SheetService.was(r, ResultMathTest.RULES)).isNull();
        // Typing the same value again (24.00 vs 24) is not a change.
        r.setCa(new BigDecimal("21.00"));
        assertThat(SheetService.changedSinceReturn(r)).isFalse();
    }

    @Test
    void aFixAfterTheReturnShowsTheOldValuesAndTheChangedFlag() {
        SheetRow r = row(UUID.randomUUID(), "WU/ODL/24/021", "Adeola Okafor", "21", "48", "70", 69, "B");
        SheetService.snapshot(r, clock.instant());
        r.setCa(new BigDecimal("24"));
        r.setTotal(72);
        r.setGrade("A");
        assertThat(SheetService.changedSinceReturn(r)).isTrue();
        var was = SheetService.was(r, ResultMathTest.RULES);
        assertThat(was.ca()).isEqualByComparingTo("21");
        assertThat(was.exam()).isEqualByComparingTo("48");
        assertThat(was.total()).isEqualTo(69);
        assertThat(was.grade()).isEqualTo("B");
        assertThat(was.at()).isEqualTo(clock.instant());
    }

    @Test
    void aDecisionOrAnExamTypedWhereNoneWasCountsAsAChangeAndTheOldExamIsScaled() {
        SheetRow absent = row(UUID.randomUUID(), "WU/ODL/24/044", "Chinedu Okeke", "18", null, null, null, null);
        SheetService.snapshot(absent, clock.instant());
        absent.setDecision("ABSENT");
        assertThat(SheetService.changedSinceReturn(absent)).as("a decision is a change").isTrue();
        SheetRow makeUp = row(UUID.randomUUID(), "WU/ODL/24/045", "Ngozi Eze", null, null, null, null, null);
        SheetService.snapshot(makeUp, clock.instant());
        makeUp.setExam(new BigDecimal("51"));
        assertThat(SheetService.changedSinceReturn(makeUp)).as("CA still missing: total and grade unchanged, the exam is").isTrue();
        SheetRow scaled = row(UUID.randomUUID(), "WU/ODL/24/046", "Ifeanyi Obi", "20", "80", "100", 76, "A");
        SheetService.snapshot(scaled, clock.instant());
        scaled.setCa(new BigDecimal("10"));
        assertThat(SheetService.was(scaled, ResultMathTest.RULES).exam()).as("80 of 100 shown on the 70 scale").isEqualByComparingTo("56");
    }

    SheetService sheetService(SheetRowRepository rows, SheetEventRepository events, Directory directory, SettingsService settings) {
        return new SheetService(mock(SheetRepository.class), rows, events, mock(CaUploadRepository.class), directory, mock(PeerClient.class),
                mock(AccessService.class), settings, mock(Notifier.class), mock(AuditService.class), mock(StorageService.class), mock(StoredFiles.class),
                new ObjectMapper(), clock);
    }

    @Test
    void aReturnKeepsEveryRowAsItIsAndTheRowViewMarksWhatChangedSince() {
        SheetRowRepository rows = mock(SheetRowRepository.class);
        SheetService service = sheetService(rows, mock(SheetEventRepository.class), mock(Directory.class), mock(SettingsService.class));
        Sheet s = sheet(Sheet.Status.SUBMITTED, 0);
        SheetRow fixed = row(s.getId(), "WU/ODL/24/021", "Adeola Okafor", "21", "48", "70", 69, "B");
        SheetRow same = row(s.getId(), "WU/ODL/24/022", "Bode Ajayi", "25", "50", "70", 75, "A");
        when(rows.forSheet(s.getId())).thenReturn(List.of(fixed, same));
        service.markReturned(s);
        verify(rows).saveAll(List.of(fixed, same));
        assertThat(fixed.getWasAt()).isEqualTo(clock.instant());
        fixed.setCa(new BigDecimal("24"));
        fixed.setTotal(72);
        fixed.setGrade("A");
        RowView v = service.rowView(fixed, ResultMathTest.RULES);
        assertThat(v.changed()).isTrue();
        assertThat(v.was().total()).isEqualTo(69);
        RowView u = service.rowView(same, ResultMathTest.RULES);
        assertThat(u.changed()).isFalse();
        assertThat(u.was()).isNull();
        // A change request's flag stays on its own.
        same.setChanged(true);
        assertThat(service.rowView(same, ResultMathTest.RULES).changed()).isTrue();
    }

    @Test
    void everyReturnTakesTheSnapshotBeforeTheRulesAreUnfrozen() {
        SheetService sheets = mock(SheetService.class);
        AccessService access = mock(AccessService.class);
        when(access.actor(any())).thenReturn(new AuditService.Actor(UUID.randomUUID(), ServiceRulesTest.TENANT, "Prof. Kehinde Adeyemi", "HOD"));
        when(access.actsAt(any(), any(), any())).thenReturn(true);
        SettingsService settings = mock(SettingsService.class);
        when(settings.steps()).thenReturn(Chain.DEFAULT);
        ApprovalService a = new ApprovalService(mock(SheetRepository.class), mock(SheetRowRepository.class), mock(SenateDecisionRepository.class),
                mock(ChangeRequestRepository.class), sheets, mock(ChangeService.class), settings, mock(TermService.class), mock(Directory.class), access,
                mock(PeerClient.class), mock(Notifier.class), mock(AuditService.class), clock);
        Sheet s = sheet(Sheet.Status.SUBMITTED, 0);
        s.setRules("{\"default\":{}}");
        when(sheets.sheet(s.getId())).thenReturn(s);
        doAnswer(i -> {
            assertThat(((Sheet) i.getArgument(0)).getRules()).as("graded with the frozen rules at the return").isNotNull();
            return null;
        }).when(sheets).markReturned(s);
        a.returnOne(user(Role.HOD), s.getId(), new CommentIn("Okeke's make-up exam is missing."));
        verify(sheets).markReturned(s);
        assertThat(s.getRules()).isNull();
    }

    // ------------------------------------------------------------------ the inbox carries its semester

    @Test
    void theInboxCarriesTheSemesterAndFlagsSheetsChangedSinceTheReturn() {
        SheetRepository sheetRepo = mock(SheetRepository.class);
        SheetRowRepository rows = mock(SheetRowRepository.class);
        Directory directory = mock(Directory.class);
        SettingsService settings = mock(SettingsService.class);
        when(settings.steps()).thenReturn(Chain.DEFAULT);
        AccessService access = mock(AccessService.class);
        when(access.actsAt(any(), eq("HOD"), any())).thenReturn(true);
        ChangeService changes = mock(ChangeService.class);
        when(changes.waitingFor(any())).thenReturn(List.of());
        ApprovalService a = new ApprovalService(sheetRepo, rows, mock(SenateDecisionRepository.class), mock(ChangeRequestRepository.class),
                mock(SheetService.class), changes, settings, mock(TermService.class), directory, access, mock(PeerClient.class), mock(Notifier.class),
                mock(AuditService.class), clock);
        SemesterItem sem = ServiceRulesTest.semester();
        when(directory.require(sem.id())).thenReturn(sem);
        Sheet s = sheet(Sheet.Status.SUBMITTED, 0);
        s.setSemesterId(sem.id());
        s.setUpdatedAt(clock.instant().minus(Duration.ofDays(1)));
        DepartmentRef dept = new DepartmentRef(s.getDepartmentId(), "Computer Science", "CSC", s.getFacultyId());
        when(directory.grading(sem.sessionId())).thenReturn(new GradingInForce(null, ResultMathTest.RULES, List.of(), List.of(dept),
                List.of(new FacultyRef(s.getFacultyId(), "Faculty of Science", "SCI")), List.of()));
        when(sheetRepo.forSemester(sem.id())).thenReturn(List.of(s));
        SheetRow fixed = row(s.getId(), "WU/ODL/24/021", "Adeola Okafor", "21", "48", "70", 69, "B");
        SheetService.snapshot(fixed, clock.instant().minus(Duration.ofDays(2)));
        fixed.setTotal(72);
        when(rows.forSheets(any())).thenReturn(List.of(fixed, row(s.getId(), "WU/ODL/24/022", "Bode Ajayi", "25", "50", "70", 75, "A")));
        Inbox inbox = a.inbox(user(Role.HOD), sem.id());
        assertThat(inbox.semester()).isEqualTo(new SemesterRef(sem.id(), "2026/2027 · 1st semester"));
        Group g = inbox.groups().get(0);
        assertThat(g.semesterId()).isEqualTo(sem.id());
        assertThat(g.semesterLabel()).isEqualTo("2026/2027 · 1st semester");
        assertThat(g.sheets().get(0).flags()).containsExactly("Changed since the return: 1 student");
    }

    // ------------------------------------------------------------------ Senate's waiting list (RS-17a)

    @Test
    void senatesWaitingListGroupsByFacultyAndDepartmentWithCounts() {
        UUID sci = UUID.randomUUID(), edu = UUID.randomUUID(), csc = UUID.randomUUID(), mth = UUID.randomUUID(), ted = UUID.randomUUID();
        Map<UUID, DepartmentRef> depts = Map.of(csc, new DepartmentRef(csc, "Computer Science", "CSC", sci), mth, new DepartmentRef(mth, "Mathematics", "MTH", sci),
                ted, new DepartmentRef(ted, "Teacher Education", "TED", edu));
        Map<UUID, FacultyRef> facs = Map.of(sci, new FacultyRef(sci, "Faculty of Science", "SCI"), edu, new FacultyRef(edu, "Faculty of Education", "EDU"));
        Sheet csc203 = waiting("CSC 203", sci, csc), csc201 = waiting("CSC 201", sci, csc), mth211 = waiting("MTH 211", sci, mth), edu201 = waiting("EDU 201", edu, ted);
        Map<UUID, List<SheetRow>> rows = new HashMap<>();
        SheetRow adeola = row(csc201.getId(), "WU/ODL/24/021", "Adeola Okafor", "24", "48", "70", 72, "A");
        SheetRow bode = row(csc201.getId(), "WU/ODL/24/022", "Bode Ajayi", "10", "20", "70", 30, "F");
        adeola.setPoint(5);
        bode.setPoint(0);
        rows.put(csc201.getId(), List.of(adeola, bode));
        SheetRow again = row(csc203.getId(), "WU/ODL/24/021", "Adeola Okafor", "20", "40", "70", 60, "B");
        again.setStudentId(adeola.getStudentId());
        rows.put(csc203.getId(), List.of(again));
        rows.put(edu201.getId(), List.of(row(edu201.getId(), "WU/ODL/24/090", "Kemi Bakare", "22", "44", "70", 66, "B")));
        SenateWaiting w = ApprovalService.senateWaiting(new SemesterRef(UUID.randomUUID(), "2026/2027 · 1st semester"), List.of(csc203, mth211, edu201, csc201),
                rows, depts, facs, id -> "Dr Funmi Bello", clock.instant());
        assertThat(w.sheets()).isEqualTo(4);
        assertThat(w.students()).as("Adeola counted once").isEqualTo(3);
        assertThat(w.summary()).isEqualTo("4 course sheets · 3 students · 2 faculties");
        assertThat(w.faculties()).extracting(WaitingFaculty::name).containsExactly("Faculty of Education", "Faculty of Science");
        WaitingFaculty science = w.faculties().get(1);
        assertThat(science.count()).isEqualTo(3);
        assertThat(science.students()).isEqualTo(2);
        assertThat(science.departments()).extracting(WaitingDepartment::name).containsExactly("Computer Science", "Mathematics");
        WaitingDepartment cs = science.departments().get(0);
        assertThat(cs.count()).isEqualTo(2);
        assertThat(cs.sheets()).extracting(x -> x.course().code()).containsExactly("CSC 201", "CSC 203");
        assertThat(cs.sheets().get(0).passRate()).isEqualTo(50);
        assertThat(cs.sheets().get(0).waitingLabel()).isEqualTo("1 day");
        assertThat(science.departments().get(1).students()).as("a sheet with no rows yet").isZero();
        SenateWaiting none = ApprovalService.senateWaiting(new SemesterRef(UUID.randomUUID(), "x"), List.of(), Map.of(), depts, facs, id -> null, clock.instant());
        assertThat(none.summary()).isEqualTo("Nothing waiting for Senate");
        assertThat(none.faculties()).isEmpty();
    }

    Sheet waiting(String code, UUID faculty, UUID dept) {
        Sheet s = sheet(Sheet.Status.SUBMITTED, 3);
        s.setCourseCode(code);
        s.setFacultyId(faculty);
        s.setDepartmentId(dept);
        s.setUpdatedAt(clock.instant().minus(Duration.ofHours(30)));
        return s;
    }

    @Test
    void onlyThoseWhoSeeEverySheetReadSenatesWaitingList() {
        ApprovalService a = new ApprovalService(mock(SheetRepository.class), mock(SheetRowRepository.class), mock(SenateDecisionRepository.class),
                mock(ChangeRequestRepository.class), mock(SheetService.class), mock(ChangeService.class), mock(SettingsService.class), mock(TermService.class),
                mock(Directory.class), mock(AccessService.class), mock(PeerClient.class), mock(Notifier.class), mock(AuditService.class), clock);
        for (Role r : List.of(Role.HOD, Role.DEAN, Role.LECTURER)) {
            assertThatThrownBy(() -> a.senateWaiting(user(r), null)).satisfies(e -> assertThat(((ApiException) e).status().value()).isEqualTo(403));
        }
    }

    // ------------------------------------------------------------------ the student lookup for a hold (RS-15g)

    static StudentRef student(String matric, String name) {
        return new StudentRef(UUID.randomUUID(), UUID.randomUUID(), matric, name, name.split(" ")[0], "x@example.com", UUID.randomUUID(), "BSC-CSC-ODL",
                "BSc Computer Science", 200, UUID.randomUUID(), "AKR", "Akure Study Centre", "ACTIVE");
    }

    @Test
    void theLookupMatchesMatricNumbersAndNamesExactMatricFirst() {
        StudentRef adeola = student("WU/ODL/24/021", "Adeola Okafor");
        StudentRef bode = student("WU/ODL/24/0210", "Bode Ajayi");
        StudentRef ade = student("WU/ODL/24/300", "Adebayo Okafor-Lawal");
        List<StudentRef> roster = List.of(bode, ade, adeola);
        assertThat(PublishService.match(roster, "wu/odl/24/021", 8)).as("exact first, case ignored").containsExactly(adeola, bode);
        assertThat(PublishService.match(roster, "WU / ODL / 24 / 021", 8)).as("spaces ignored").containsExactly(adeola, bode);
        assertThat(PublishService.match(roster, "okafor ade", 8)).as("every word, any order").containsExactly(adeola, ade);
        assertThat(PublishService.match(roster, "Okafor", 1)).hasSize(1);
        assertThat(PublishService.match(roster, "Musa", 8)).isEmpty();
    }

    @Test
    void theLookupIsForThoseWhoPlaceHoldsAndReturnsOnlyWhatTheDialogShows() {
        Directory directory = mock(Directory.class);
        HoldRepository holds = mock(HoldRepository.class);
        AccessService access = mock(AccessService.class);
        PublishService p = new PublishService(mock(SheetRepository.class), mock(SheetRowRepository.class), mock(PublicationRepository.class), holds,
                mock(TermRepository.class), mock(TermService.class), mock(SheetService.class), mock(SettingsService.class), mock(SyncService.class), directory,
                access, mock(PeerClient.class), mock(Notifier.class), mock(AuditService.class), clock);
        StudentRef adeola = student("WU/ODL/24/021", "Adeola Okafor");
        when(directory.roster()).thenReturn(Map.of(adeola.id(), adeola));
        SemesterItem sem = ServiceRulesTest.semester();
        when(directory.require(sem.id())).thenReturn(sem);
        when(holds.active(adeola.id(), sem.id())).thenReturn(Optional.of(new Hold()));
        for (Role r : List.of(Role.ODEL_DIRECTOR, Role.ODEL_ADMIN, Role.REGISTRY)) {
            var hits = p.findStudents(user(r), "adeola", sem.id(), null).items();
            assertThat(hits).hasSize(1);
            assertThat(hits.get(0).matricNumber()).isEqualTo("WU/ODL/24/021");
            assertThat(hits.get(0).centre()).isEqualTo("Akure Study Centre");
            assertThat(hits.get(0).held()).isTrue();
        }
        assertThat(p.findStudents(user(Role.REGISTRY), "021", null, 50).items().get(0).held()).as("no semester: not checked").isFalse();
        assertThatThrownBy(() -> p.findStudents(user(Role.REGISTRY), " a ", null, null))
                .satisfies(e -> assertThat(((ApiException) e).fields()).containsKey("q"));
        for (Role r : List.of(Role.LECTURER, Role.HOD, Role.MANAGEMENT)) {
            assertThatThrownBy(() -> p.findStudents(user(r), "adeola", null, null)).satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo("read_only"));
        }
        verify(directory, atLeastOnce()).roster();
    }
}
