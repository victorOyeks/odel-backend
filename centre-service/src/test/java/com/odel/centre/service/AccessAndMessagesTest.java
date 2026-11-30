package com.odel.centre.service;

import com.odel.centre.client.PeerClient;
import com.odel.centre.client.ReportingClient;
import com.odel.centre.dto.CentreDtos.*;
import com.odel.centre.dto.PeerDtos.*;
import com.odel.centre.entity.CentreMessage;
import com.odel.centre.entity.MessageRecipient;
import com.odel.centre.repository.MessageRecipientRepository;
import com.odel.centre.repository.MessageRepository;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.security.SessionData;
import com.odel.common.tenancy.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Role scope (a coordinator sees exactly her centres, management changes nothing, the director reads and messages) and messages:
 * recipients worked out on the server (ticked students, a filter, the lecturer with the HOD copied, the coordinator), another centre's
 * student refused, nobody to send to refused.
 */
class AccessAndMessagesTest {
    final UUID tenant = UUID.randomUUID(), akure = UUID.randomUUID(), ondo = UUID.randomUUID(), lagos = UUID.randomUUID(), sem = UUID.randomUUID();
    final UUID session = UUID.randomUUID(), bisi = UUID.randomUUID(), femi = UUID.randomUUID(), course = UUID.randomUUID(), dept = UUID.randomUUID();
    final UUID bello = UUID.randomUUID(), adeyemi = UUID.randomUUID();
    PeerClient peers = mock(PeerClient.class);
    ReportingClient reporting = mock(ReportingClient.class);
    MessageRepository messages = mock(MessageRepository.class);
    MessageRecipientRepository recipients = mock(MessageRecipientRepository.class);
    Notifier notifier = mock(Notifier.class);
    CentreAccess access;
    MessageService service;
    final List<StudentRef> roster = new ArrayList<>();
    final List<MessageRecipient> saved = new ArrayList<>();
    StudentRef adeola, dayo, kola;

    @BeforeEach
    void setUp() {
        TenantContext.set(tenant);
        when(peers.reference()).thenReturn(new Reference(null, List.of(), List.of(), List.of(new CentreRef(akure, "AKR", "Akure Study Centre", null),
                new CentreRef(ondo, "OND", "Ondo (main campus)", null), new CentreRef(lagos, "LAG", "Lagos (Ikeja) Study Centre", null))));
        // Mrs Ade coordinates Akure and Ondo; Lagos has no coordinator.
        when(peers.coordinators()).thenReturn(List.of(new CentreCoordinator(akure, "AKR", "Akure Study Centre", bisi),
                new CentreCoordinator(ondo, "OND", "Ondo (main campus)", bisi)));
        when(peers.semesters()).thenReturn(new Semesters(session, sem, List.of(new SemesterItem(sem, session, "2026/2027", "ACTIVE", 1, "First",
                "2026/2027 · 1st semester", null, null))));
        adeola = st("Adeola Okafor", akure, true);
        dayo = st("Dayo Ige", akure, false);
        kola = st("Kola Obi", lagos, true);
        when(peers.roster()).thenReturn(roster);
        when(peers.registration(any(), anyCollection())).thenReturn(Map.of());
        when(peers.fees(any(), anyCollection())).thenReturn(Map.of());
        when(reporting.activity(akure)).thenReturn(Optional.of(new Activity(List.of(
                new ActivityItem(adeola.id(), Instant.now().minusSeconds(86400L * 16), true, 16, 40),
                new ActivityItem(dayo.id(), Instant.now(), false, 0, 90)), Instant.now())));
        when(peers.teaching(session)).thenReturn(new Teaching(null, List.of(new TaughtCourse(new CourseRef(course, "MTH 211", "Linear Algebra", 3, 200, 1), bello, List.of(), null))));
        when(peers.course(course)).thenReturn(Optional.of(new CourseInfo(course, "MTH 211", "Linear Algebra", 3, 200, 1, "CORE")));
        when(peers.structure(session)).thenReturn(new Structure(List.of(), List.of(new CourseHome(course, "MTH 211", dept, List.of()))));
        when(peers.staff("HOD")).thenReturn(List.of(new StaffMember(adeyemi, "Prof. Adeyemi", "hod@x.test", "ACTIVE", List.of(new StaffRole("HOD", "DEPARTMENT", dept, "Mathematics")))));
        when(peers.user(bello)).thenReturn(new StaffView(bello, "Dr Funmi Bello", "bello@x.test"));
        when(peers.user(adeyemi)).thenReturn(new StaffView(adeyemi, "Prof. Adeyemi", "hod@x.test"));
        when(peers.user(bisi)).thenReturn(new StaffView(bisi, "Mrs Bisi Ade", "bisi@x.test"));
        when(notifier.send(anyList(), anyString(), anyMap(), any())).thenAnswer(i -> ((List<?>) i.getArgument(0)).stream().map(x -> UUID.randomUUID()).toList());
        when(messages.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
        when(recipients.saveAll(anyList())).thenAnswer(i -> {
            saved.addAll(i.getArgument(0));
            return i.getArgument(0);
        });
        access = new CentreAccess(peers);
        Directory directory = new Directory(peers);
        service = new MessageService(messages, recipients, new CentreStudents(peers, reporting, directory, Clock.systemUTC()), directory, peers, notifier,
                mock(AuditService.class), Clock.systemUTC());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    StudentRef st(String name, UUID centre, boolean add) {
        StudentRef s = new StudentRef(UUID.randomUUID(), UUID.randomUUID(), "WU/ODL/24/" + (1000 + roster.size()), name, name.split(" ")[0],
                name.split(" ")[0].toLowerCase() + "@x.test", null, null, null, 200, centre, null, centre.equals(lagos) ? "Lagos (Ikeja) Study Centre" : "Akure Study Centre", "ACTIVE");
        roster.add(s);
        return s;
    }

    CurrentUser as(UUID user, Role role) {
        SessionData d = new SessionData();
        d.userId = user;
        d.tenantId = tenant;
        return new CurrentUser("k", d, role, List.of());
    }

    @Test
    void aCoordinatorSeesExactlyHerCentres() {
        CurrentUser ade = as(bisi, Role.CENTRE_COORDINATOR);
        assertThat(access.centres(ade)).contains(Set.of(akure, ondo));
        assertThat(access.centre(ade, akure, CentreAccess.What.WRITE).name()).isEqualTo("Akure Study Centre");
        assertThat(access.centre(ade, ondo, CentreAccess.What.READ).name()).isEqualTo("Ondo (main campus)");
        assertThatThrownBy(() -> access.centre(ade, lagos, CentreAccess.What.READ)).extracting("code").isEqualTo("not_your_centre");
        assertThatThrownBy(() -> access.centre(ade, UUID.randomUUID(), CentreAccess.What.READ)).extracting("code").isEqualTo("not_found");
        CurrentUser other = as(femi, Role.CENTRE_COORDINATOR);
        assertThat(access.centres(other)).contains(Set.of());
        assertThatThrownBy(() -> access.centre(other, akure, CentreAccess.What.READ)).extracting("code").isEqualTo("not_your_centre");
    }

    @Test
    void managementReadsEverywhereAndChangesNothingTheDirectorReadsAndMessages() {
        CurrentUser mg = as(UUID.randomUUID(), Role.MANAGEMENT);
        assertThat(access.centres(mg)).isEmpty();
        assertThat(access.centre(mg, lagos, CentreAccess.What.READ).name()).isEqualTo("Lagos (Ikeja) Study Centre");
        assertThatThrownBy(() -> access.centre(mg, lagos, CentreAccess.What.WRITE)).extracting("code").isEqualTo("read_only");
        assertThatThrownBy(() -> access.centre(mg, lagos, CentreAccess.What.MESSAGE)).extracting("code").isEqualTo("read_only");
        assertThatThrownBy(() -> access.requireAdmin(mg)).extracting("code").isEqualTo("read_only");
        CurrentUser dir = as(UUID.randomUUID(), Role.ODEL_DIRECTOR);
        assertThat(access.centre(dir, ondo, CentreAccess.What.MESSAGE).name()).isEqualTo("Ondo (main campus)");
        assertThatThrownBy(() -> access.centre(dir, ondo, CentreAccess.What.WRITE)).extracting("code").isEqualTo("read_only");
        assertThatThrownBy(() -> access.staff(as(UUID.randomUUID(), Role.LECTURER))).extracting("code").isEqualTo("forbidden");
        assertThatThrownBy(() -> access.staff(as(UUID.randomUUID(), Role.STUDENT))).extracting("code").isEqualTo("forbidden");
    }

    AuditService.Actor ade() {
        return new AuditService.Actor(bisi, tenant, "Mrs Bisi Ade", "CENTRE_COORDINATOR");
    }

    CentreRef akureRef() {
        return new CentreRef(akure, "AKR", "Akure Study Centre", null);
    }

    @Test
    void theInactiveFilterResolvesOnTheServer() {
        Map<String, Object> out = service.toStudents(akureRef(), new StudentMessageIn(new Recipients(null,
                new Filter(null, null, null, null, null, "INACTIVE")), "We miss you", "Come to Saturday's tutorial."), ade(), Role.CENTRE_COORDINATOR);
        assertThat(out.get("count")).isEqualTo(1);
        assertThat(out.get("audience")).isEqualTo("1 students · inactive 14+ days");
        assertThat(out.get("message")).isEqualTo("Message sent to Adeola Okafor");
        assertThat(saved).extracting(MessageRecipient::getPersonId).containsExactly(adeola.id());
        verify(notifier).send(argThat(l -> l.size() == 1 && l.get(0).userId().equals(adeola.userId()) && "adeola@x.test".equals(l.get(0).email())),
                eq("centre.message"), anyMap(), eq("/"));
    }

    @Test
    void tickedStudentsMustBeOfThisCentre() {
        Map<String, Object> out = service.toStudents(akureRef(), new StudentMessageIn(new Recipients(List.of(adeola.id(), dayo.id()), null),
                "Tutorial", "See you Saturday."), ade(), Role.CENTRE_COORDINATOR);
        assertThat(out.get("count")).isEqualTo(2);
        assertThatThrownBy(() -> service.toStudents(akureRef(), new StudentMessageIn(new Recipients(List.of(adeola.id(), kola.id()), null),
                "Tutorial", "See you Saturday."), ade(), Role.CENTRE_COORDINATOR))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> {
                    assertThat(((ApiException) e).code()).isEqualTo("not_your_centre");
                    assertThat(e.getMessage()).isEqualTo("Kola Obi is a student at Lagos (Ikeja) Study Centre, not Akure Study Centre.");
                });
        assertThatThrownBy(() -> service.toStudents(akureRef(), new StudentMessageIn(new Recipients(null, null), "x", "y"), ade(), Role.CENTRE_COORDINATOR))
                .extracting("code").isEqualTo("invalid");
        assertThatThrownBy(() -> service.toStudents(akureRef(), new StudentMessageIn(new Recipients(null,
                new Filter("nobody", null, null, null, null, null)), "x", "y"), ade(), Role.CENTRE_COORDINATOR)).extracting("code").isEqualTo("no_recipient");
        assertThatThrownBy(() -> service.toStudents(akureRef(), new StudentMessageIn(new Recipients(List.of(adeola.id()), null), " ", "y"), ade(), Role.CENTRE_COORDINATOR))
                .extracting("code").isEqualTo("invalid");
    }

    @Test
    void theDirectorWritesToTheLecturerWithTheHodCopiedToTheHodAndToACoordinator() {
        AuditService.Actor afolabi = new AuditService.Actor(UUID.randomUUID(), tenant, "Dr Ronke Afolabi", "ODEL_DIRECTOR");
        Map<String, Object> l = service.toStaff(new StaffMessageIn("LECTURER", course, null, true, "MTH 211 content", "Week 5 is empty."), afolabi, Role.ODEL_DIRECTOR);
        assertThat(l.get("audience")).isEqualTo("Dr Funmi Bello (lecturer, MTH 211) · copy: Prof. Adeyemi (HOD)");
        assertThat(saved).hasSize(2);
        assertThat(saved.get(1).isCopy()).isTrue();
        saved.clear();
        Map<String, Object> h = service.toStaff(new StaffMessageIn("HOD", course, null, null, "MTH 211", "Please follow up."), afolabi, Role.ODEL_DIRECTOR);
        assertThat(h.get("audience")).isEqualTo("Prof. Adeyemi (HOD, MTH 211) · copy: Dr Funmi Bello (lecturer)");
        saved.clear();
        Map<String, Object> c = service.toStaff(new StaffMessageIn("COORDINATOR", null, akure, null, "Help requests", "9 are waiting."), afolabi, Role.ODEL_DIRECTOR);
        assertThat(c.get("audience")).isEqualTo("Mrs Bisi Ade (coordinator, Akure Study Centre)");
        assertThatThrownBy(() -> service.toStaff(new StaffMessageIn("COORDINATOR", null, lagos, null, "x", "y"), afolabi, Role.ODEL_DIRECTOR))
                .extracting("code").isEqualTo("no_recipient");
        when(peers.teaching(session)).thenReturn(new Teaching(null, List.of()));
        assertThatThrownBy(() -> service.toStaff(new StaffMessageIn("LECTURER", course, null, null, "x", "y"), afolabi, Role.ODEL_DIRECTOR))
                .extracting("code").isEqualTo("no_recipient");
    }

    @Test
    void deliveryIsReadPerRecipient() {
        CentreMessage m = new CentreMessage();
        m.setId(UUID.randomUUID());
        m.setSubject("s");
        m.setBody("b");
        m.setAudience("2 students");
        m.setRecipientCount(2);
        m.setCreatedAt(Instant.now());
        m.setSenderRole("CENTRE_COORDINATOR");
        UUID e1 = UUID.randomUUID(), e2 = UUID.randomUUID();
        MessageRecipient a = new MessageRecipient();
        a.setName("Adeola Okafor");
        a.setEmail("adeola@x.test");
        a.setEmailMessageId(e1);
        MessageRecipient b = new MessageRecipient();
        b.setName("Dayo Ige");
        b.setEmail("dayo@x.test");
        b.setEmailMessageId(e2);
        when(recipients.forMessage(m.getId())).thenReturn(List.of(a, b));
        when(peers.delivery(anyCollection())).thenReturn(Map.of(e1, new DeliveryStatus(e1, "SENT", null, Instant.now()),
                e2, new DeliveryStatus(e2, "FAILED", "Mailbox full", null)));
        Map<String, Object> d = service.detail(m);
        assertThat(d.get("delivery")).isEqualTo(Map.of("sent", 1, "queued", 0, "failed", 1, "notSent", 0));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rs = (List<Map<String, Object>>) d.get("recipients");
        assertThat(rs.get(0).get("email")).isEqualTo("a•••@x.test");
        assertThat(rs.get(1).get("error")).isEqualTo("Mailbox full");
        assertThat(((Map<?, ?>) d.get("from")).get("role")).isEqualTo("Centre coordinator");
    }

    @Test
    void theConfirmationNamesTheStaffAndTheCopy() {
        MessageService.Person lecturer = new MessageService.Person(MessageRecipient.Kind.STAFF, UUID.randomUUID(), UUID.randomUUID(), "Dr Funmi Bello", "Dr Funmi Bello", null, "Lecturer", false, null);
        MessageService.Person hod = new MessageService.Person(MessageRecipient.Kind.STAFF, UUID.randomUUID(), UUID.randomUUID(), "Prof. Kehinde Adeyemi", "Prof. Kehinde Adeyemi", null, "HOD", true, null);
        assertThat(MessageService.sentMessage(List.of(lecturer, hod))).isEqualTo("Message sent to Dr Funmi Bello · copy to Prof. Kehinde Adeyemi");
        assertThat(MessageService.sentMessage(List.of(lecturer))).isEqualTo("Message sent to Dr Funmi Bello");
    }
}
