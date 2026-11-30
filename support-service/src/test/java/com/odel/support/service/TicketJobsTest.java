package com.odel.support.service;

import com.odel.common.audit.AuditService;
import com.odel.common.tenancy.TenantContext;
import com.odel.support.config.SupportProperties;
import com.odel.support.entity.Ticket;
import com.odel.support.entity.Ticket.Level;
import com.odel.support.entity.Ticket.Status;
import com.odel.support.repository.TicketEventRepository;
import com.odel.support.repository.TicketRepository;
import com.odel.support.service.Notifier.Notice;
import com.odel.support.service.Notifier.Recipient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** The 48-hour clock job: one batch query, everything moved up one level, everyone involved told in one bulk call per place. */
class TicketJobsTest {
    final Instant now = Instant.parse("2027-02-17T10:00:00Z");
    final UUID wesley = UUID.randomUUID();
    final SupportProperties props = new SupportProperties(null, null, null, 48, 6, 7, true);

    TicketRepository tickets;
    TicketEventRepository events;
    TicketPeople people;
    Notifier notifier;
    AuditService audit;
    TicketJobs jobs;

    @BeforeEach
    void setUp() {
        TenantContext.set(wesley);
        tickets = mock(TicketRepository.class);
        events = mock(TicketEventRepository.class);
        people = mock(TicketPeople.class);
        notifier = mock(Notifier.class);
        audit = mock(AuditService.class);
        TransactionTemplate transactions = new TransactionTemplate(mock(PlatformTransactionManager.class));
        jobs = new TicketJobs(tickets, events, people, notifier, audit, null, transactions, props, Clock.fixed(now, ZoneOffset.UTC));
        when(people.raiser(any())).thenReturn(new Recipient(UUID.randomUUID(), "adeola@students.test", "Adeola", "/help/tickets/x"));
        when(people.atLevel(any(), eq(Level.COORDINATOR))).thenReturn(List.of(new Recipient(UUID.randomUUID(), "ade@wesley.test", "Mrs Ade", "/staff")));
        when(people.atLevel(any(), eq(Level.ODEL_OFFICE))).thenReturn(List.of(new Recipient(UUID.randomUUID(), "ekpo@wesley.test", "Mrs Ekpo", "/staff")));
        when(people.platformTeam(any())).thenReturn(List.of(new Recipient(UUID.randomUUID(), "ifeoma@odel.test", "Ifeoma", "/support")));
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    Ticket overdueAt(Level level, int number) {
        Ticket ticket = new Ticket();
        ticket.setId(UUID.randomUUID());
        ticket.setNumber(number);
        ticket.setSubject("Videos will not play");
        ticket.setRaisedByName("Adeola Okafor");
        TicketRules.moveTo(ticket, level, now.minus(Duration.ofHours(49)), 48);
        return ticket;
    }

    @Test
    void overdueTicketsMoveUpOneLevelWithANewClock() {
        Ticket atCentre = overdueAt(Level.COORDINATOR, 2044);
        Ticket atOffice = overdueAt(Level.ODEL_OFFICE, 2045);
        when(tickets.overdue(eq(now), any(Pageable.class))).thenReturn(List.of(atCentre, atOffice));

        int moved = jobs.escalateOverdue(now);

        assertThat(moved).isEqualTo(2);
        assertThat(atCentre.getLevel()).isEqualTo(Level.ODEL_OFFICE);
        assertThat(atOffice.getLevel()).isEqualTo(Level.PROVIDER);
        assertThat(atCentre.getDueAt()).isEqualTo(now.plus(Duration.ofHours(48)));
        assertThat(atCentre.getStatus()).isEqualTo(Status.OPEN);
        assertThat(atCentre.getLastAction()).isEqualTo("ESCALATED_AUTOMATICALLY");
        // One batch query, one batch of history lines, one audit row per ticket.
        verify(tickets, times(1)).overdue(eq(now), any(Pageable.class));
        verify(events, times(1)).saveAll(anyList());
        verify(audit, times(2)).record(any());
    }

    @Test
    void everyoneInvolvedIsToldInOneCallPerPlace() {
        Ticket atCentre = overdueAt(Level.COORDINATOR, 2044);
        Ticket atOffice = overdueAt(Level.ODEL_OFFICE, 2045);
        when(tickets.overdue(eq(now), any(Pageable.class))).thenReturn(List.of(atCentre, atOffice));

        jobs.escalateOverdue(now);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Notice>> university = ArgumentCaptor.forClass(List.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Notice>> platform = ArgumentCaptor.forClass(List.class);
        verify(notifier, times(1)).send(university.capture());
        verify(notifier, times(1)).sendOnPlatform(platform.capture());
        // TK-2044: Adeola, Mrs Ade (the level it left), Mrs Ekpo (the level it reached).
        // TK-2045: Adeola, Mrs Ekpo (the level it left); the platform team on the console.
        assertThat(university.getValue()).hasSize(5);
        assertThat(platform.getValue()).hasSize(1);
        for (Notice notice : university.getValue()) {
            assertThat(notice.template()).isEqualTo("support.ticket_overdue");
        }
        assertThat(university.getValue().get(0).vars()).containsEntry("from", "the centre coordinator").containsEntry("to", "the ODeL office");
    }

    @Test
    void nothingOverdueMeansNothingMovesAndNobodyIsTold() {
        when(tickets.overdue(eq(now), any(Pageable.class))).thenReturn(List.of());
        assertThat(jobs.escalateOverdue(now)).isZero();
        verify(audit, never()).record(any());
    }

    @Test
    void sixHoursBeforeTheEndTheLevelIsRemindedOnce() {
        Ticket soon = overdueAt(Level.COORDINATOR, 2046);
        soon.setDueAt(now.plus(Duration.ofHours(5)));
        when(tickets.dueSoon(eq(now), eq(now.plus(Duration.ofHours(6))), any(Pageable.class))).thenReturn(List.of(soon));

        assertThat(jobs.remindDueSoon(now)).isEqualTo(1);
        assertThat(soon.isDueWarned()).isTrue();
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Notice>> told = ArgumentCaptor.forClass(List.class);
        verify(notifier).send(told.capture());
        assertThat(told.getValue()).hasSize(1);
        assertThat(told.getValue().get(0).vars()).containsEntry("hoursLeft", 5L);
    }

    @Test
    void anUnconfirmedFixAndAnUnansweredQuestionCloseOnTheirOwnAfterSevenDays() {
        Ticket fixed = overdueAt(Level.PROVIDER, 2047);
        fixed.setStatus(Status.RESOLVED);
        fixed.setResolvedAt(now.minus(Duration.ofDays(8)));
        Ticket waiting = overdueAt(Level.ODEL_OFFICE, 2048);
        TicketRules.pause(waiting, now.minus(Duration.ofDays(8)));
        when(tickets.leftWaiting(eq(now.minus(Duration.ofDays(7))), any(Pageable.class))).thenReturn(List.of(fixed, waiting));

        assertThat(jobs.closeLeftWaiting(now)).isEqualTo(2);
        assertThat(fixed.getStatus()).isEqualTo(Status.CLOSED);
        assertThat(fixed.isClosedAutomatically()).isTrue();
        assertThat(waiting.getStatus()).isEqualTo(Status.CLOSED);
        assertThat(waiting.getClosedAt()).isEqualTo(now);
    }
}
