package com.odel.centre.service;

import com.odel.centre.client.PeerClient;
import com.odel.centre.client.ReportingClient;
import com.odel.centre.dto.PeerDtos.*;
import com.odel.centre.repository.*;
import com.odel.centre.service.StudentRows.Query;
import com.odel.common.audit.AuditService;
import com.odel.common.tenancy.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.time.*;
import java.util.*;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.*;

/**
 * The centre's students (CD-02, CD-02c) joined from four services, and the 3,500-student fixture: the list, the dashboard and an
 * export each well under 3 seconds. Activity that cannot be read leaves the page working.
 */
class CentreStudentsTest {
    final UUID tenant = UUID.randomUUID(), akure = UUID.randomUUID(), lagos = UUID.randomUUID(), sem = UUID.randomUUID();
    final UUID bsc = UUID.randomUUID(), bed = UUID.randomUUID();
    final Instant now = Instant.parse("2027-02-09T09:00:00Z");
    final Clock clock = Clock.fixed(now, ZoneOffset.UTC);

    PeerClient peers = mock(PeerClient.class);
    ReportingClient reporting = mock(ReportingClient.class);
    CentreStudents students;
    final List<StudentRef> roster = new ArrayList<>();
    final Map<UUID, RegStatus> reg = new HashMap<>();
    final Map<UUID, FeeStatus> fees = new HashMap<>();
    final List<ActivityItem> activity = new ArrayList<>();

    @BeforeEach
    void setUp() {
        TenantContext.set(tenant);
        when(peers.semesters()).thenReturn(new Semesters(UUID.randomUUID(), sem, List.of(new SemesterItem(sem, UUID.randomUUID(), "2026/2027", "ACTIVE", 1,
                "First", "2026/2027 · 1st semester", LocalDate.parse("2026-11-01"), LocalDate.parse("2027-03-31")))));
        when(peers.reference()).thenReturn(new Reference(null, List.of(), List.of(
                new ProgrammeRef(bsc, "BSC-CSC", "B.Sc. Computer Science", List.of(100, 200, 300, 400), null, null, null),
                new ProgrammeRef(bed, "BED-MTH", "B.Ed. Mathematics", List.of(100, 200, 300, 400), null, null, null)),
                List.of(new CentreRef(akure, "AKR", "Akure Study Centre", "0803 412 7712"), new CentreRef(lagos, "LAG", "Lagos (Ikeja) Study Centre", null))));
        when(peers.roster()).thenReturn(roster);
        when(peers.registration(any(), anyCollection())).thenReturn(reg);
        when(peers.fees(any(), anyCollection())).thenReturn(fees);
        when(peers.look()).thenReturn(new TenantLook("Wesley University", "WU", "#1A2368"));
        when(reporting.activity(akure)).thenAnswer(i -> Optional.of(new Activity(activity, now.minusSeconds(600))));
        students = new CentreStudents(peers, reporting, new Directory(peers), clock);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    /** n students at Akure (plus one at Lagos): every 11th inactive, every 17th not paid, every 9th not registered, alternating programmes. */
    void seed(int n) {
        for (int i = 1; i <= n; i++) {
            UUID id = UUID.randomUUID();
            String name = (i == 154 ? "Adeola Okafor" : "Student " + String.format("%04d", i));
            roster.add(new StudentRef(id, UUID.randomUUID(), String.format("WU/ODL/24/%04d", i), name, name.split(" ")[0], "s" + i + "@x.test",
                    i % 2 == 0 ? bsc : bed, i % 2 == 0 ? "BSC-CSC" : "BED-MTH", i % 2 == 0 ? "B.Sc. Computer Science" : "B.Ed. Mathematics",
                    100 * (1 + i % 4), akure, "AKR", "Akure Study Centre", "ACTIVE"));
            reg.put(id, new RegStatus(id, i % 9 != 0, i % 9 != 0 ? 7 : 0, i % 9 != 0 ? 18 : 0));
            fees.put(id, new FeeStatus(id, sem, "2026/2027 · 1st semester", i % 17 == 0 ? "NOT_PAID" : "PAID", null, i % 17 != 0,
                    i % 17 == 0 ? null : now.minusSeconds(86400L * 30), "WU-PF-" + i, java.math.BigDecimal.valueOf(15000)));
            boolean inactive = i % 11 == 0;
            activity.add(new ActivityItem(id, inactive ? now.minusSeconds(86400L * 16) : now.minusSeconds(3600), inactive, inactive ? 16 : 0, 50 + i % 50));
        }
        roster.add(new StudentRef(UUID.randomUUID(), UUID.randomUUID(), "WU/ODL/25/0310", "Kola Obi", "Kola", "k@x.test", bsc, "BSC-CSC",
                "B.Sc. Computer Science", 200, lagos, "LAG", "Lagos (Ikeja) Study Centre", "ACTIVE"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchFiltersCountsAndPaging() {
        seed(412);
        Map<String, Object> all = students.list(akure, null, Query.all(), 0, 25);
        assertThat(all.get("total")).isEqualTo(412);
        assertThat(all.get("showing")).isEqualTo("Showing 1–25 of 412");
        Map<String, Object> counts = (Map<String, Object>) all.get("counts");
        assertThat(counts.get("inactive")).isEqualTo(37);
        assertThat(counts.get("notPaid")).isEqualTo(24);
        assertThat(counts.get("notRegistered")).isEqualTo(45);
        Map<String, Object> inactive = students.list(akure, null, new Query(null, null, null, null, null, "INACTIVE", "lastActive", null), 0, 25);
        assertThat(inactive.get("total")).isEqualTo(37);
        Map<String, Object> adeola = students.list(akure, null, new Query("okafor", null, null, null, null, null, null, null), 0, 25);
        assertThat(adeola.get("total")).isEqualTo(1);
        Map<String, Object> first = ((List<Map<String, Object>>) adeola.get("items")).get(0);
        assertThat(((Map<String, Object>) first.get("registration")).get("label")).isEqualTo("Registered · 7 courses");
        assertThat(((Map<String, Object>) first.get("fee")).get("label")).isEqualTo("Paid");
        assertThat(students.list(akure, null, new Query("0154", null, null, null, null, null, null, null), 0, 25).get("total")).isEqualTo(1);
        Map<String, Object> bedL2 = students.list(akure, null, new Query(null, bed, 200, null, null, null, null, null), 0, 25);
        assertThat((int) bedL2.get("total")).isPositive();
        Map<String, Object> none = students.list(akure, null, new Query("nobody", null, null, null, null, null, null, null), 0, 25);
        assertThat(none.get("empty")).isEqualTo("No students match. Clear the search or a filter.");
        assertThat(((List<?>) ((Map<String, Object>) all.get("filters")).get("programmes"))).hasSize(2);
        assertThatThrownBy(() -> students.list(akure, null, new Query(null, null, null, null, null, "SLEEPY", null, null), 0, 25))
                .extracting("code").isEqualTo("invalid");
        // Only Akure's students: Kola (Lagos) is never in Akure's list.
        assertThat(students.list(akure, null, new Query("kola", null, null, null, null, null, null, null), 0, 25).get("total")).isEqualTo(0);
    }

    @Test
    @SuppressWarnings("unchecked")
    void reportingDownStillLoadsWithActivityMarkedUnavailable() {
        seed(10);
        when(reporting.activity(akure)).thenReturn(Optional.empty());
        Map<String, Object> out = students.list(akure, null, Query.all(), 0, 25);
        assertThat(out.get("total")).isEqualTo(10);
        assertThat(((Map<String, Object>) out.get("activity")).get("available")).isEqualTo(false);
        assertThat(((Map<String, Object>) out.get("counts")).get("inactive")).isEqualTo(0);
    }

    @Test
    void anotherCentresStudentIsRefused() {
        seed(3);
        UUID kola = roster.get(roster.size() - 1).id();
        assertThatThrownBy(() -> students.student(akure, "Akure Study Centre", kola)).extracting("code").isEqualTo("not_your_centre");
        assertThatThrownBy(() -> students.student(akure, "Akure Study Centre", UUID.randomUUID())).extracting("code").isEqualTo("not_found");
    }

    @Test
    @SuppressWarnings("unchecked")
    void threeThousandFiveHundredStudentsListDashboardAndExportUnderThreeSeconds() throws Exception {
        seed(3500);
        SessionRepository sessions = mock(SessionRepository.class);
        when(sessions.forCentreBetween(any(), any(), any())).thenReturn(List.of());
        ChangeRequestRepository requests = mock(ChangeRequestRepository.class);
        when(peers.coordinators()).thenReturn(List.of());
        when(peers.centreRooms(akure)).thenReturn(Optional.of(new CentreRooms(List.of(new RoomView(UUID.randomUUID(), "CBT Room 1", "A", 40, 40, List.of("A-27"), 39)), null)));
        when(peers.centresWithRooms()).thenReturn(List.of(new CbtCentre(akure, "AKR", "Akure Study Centre", true, List.of(new CbtRoom(UUID.randomUUID(), "CBT Room 1", 40, 40)))));
        when(reporting.summary(akure)).thenReturn(Optional.of(new ActivitySummary(3500, 318, 71, now)));
        CentreViews views = new CentreViews(students, sessions, mock(SessionStudentRepository.class), requests, mock(NoteRepository.class),
                mock(SessionService.class), new Directory(peers), peers, reporting, mock(AuditService.class), clock);
        CentreRef centre = new CentreRef(akure, "AKR", "Akure Study Centre", null);

        long t0 = System.nanoTime();
        Map<String, Object> list = students.list(akure, null, new Query(null, null, null, null, "NOT_PAID", null, "lastActive", null), 3, 25);
        long t1 = System.nanoTime();
        Map<String, Object> overview = views.overview(centre, null);
        long t2 = System.nanoTime();
        CentreViews.File xlsx = views.export(centre, null, Query.all(), "xlsx", new AuditService.Actor(null, tenant, "Bisi Ade", "CENTRE_COORDINATOR"));
        long t3 = System.nanoTime();
        CentreViews.File pdf = views.export(centre, null, new Query(null, null, null, null, null, "INACTIVE", null, null), "pdf",
                new AuditService.Actor(null, tenant, "Bisi Ade", "CENTRE_COORDINATOR"));
        long t4 = System.nanoTime();

        assertThat(list.get("total")).isEqualTo(205);
        Map<String, Object> cards = (Map<String, Object>) overview.get("cards");
        assertThat(((Map<String, Object>) cards.get("students")).get("count")).isEqualTo(3500);
        assertThat(((Map<String, Object>) cards.get("inactive")).get("count")).isEqualTo(318);
        assertThat(((Map<String, Object>) cards.get("inactive")).get("filter")).isEqualTo(Map.of("activity", "INACTIVE"));
        assertThat(((Map<String, Object>) cards.get("active")).get("percent")).isEqualTo(71);
        assertThat(((Map<String, Object>) overview.get("computers")).get("label")).isEqualTo("1 computer out of service");
        assertThat(xlsx.name()).isEqualTo("akure-students.xlsx");
        assertThat(pdf.bytes()).startsWith("%PDF".getBytes());
        int sheetRows = 0;
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(xlsx.bytes()))) {
            for (var e = z.getNextEntry(); e != null; e = z.getNextEntry()) {
                if (e.getName().equals("xl/worksheets/sheet1.xml")) sheetRows = new String(z.readAllBytes()).split("<row ").length - 1;
            }
        }
        assertThat(sheetRows).isEqualTo(3501);
        System.out.printf("3,500 students: list %d ms, dashboard %d ms, xlsx %d ms, pdf (inactive) %d ms%n",
                (t1 - t0) / 1_000_000, (t2 - t1) / 1_000_000, (t3 - t2) / 1_000_000, (t4 - t3) / 1_000_000);
        assertThat((t1 - t0) / 1_000_000).isLessThan(3000);
        assertThat((t2 - t1) / 1_000_000).isLessThan(3000);
        assertThat((t3 - t2) / 1_000_000).isLessThan(3000);
    }

    @Test
    void xlsxEscapesAndColumns() {
        assertThat(Xlsx.col(0)).isEqualTo("A");
        assertThat(Xlsx.col(25)).isEqualTo("Z");
        assertThat(Xlsx.col(26)).isEqualTo("AA");
        assertThat(Xlsx.esc("A & B <c> \"d\"\u0001")).isEqualTo("A &amp; B &lt;c&gt; &quot;d&quot;");
        assertThat(StudentRows.showing(16, 25, 412)).isEqualTo("Showing 401–412 of 412");
        assertThat(StudentRows.showing(0, 25, 0)).isEqualTo("Showing 0 of 0");
    }
}
