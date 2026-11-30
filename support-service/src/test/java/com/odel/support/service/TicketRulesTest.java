package com.odel.support.service;

import com.odel.common.security.Role;
import com.odel.support.dto.TicketDtos.ClockView;
import com.odel.support.entity.Ticket;
import com.odel.support.entity.Ticket.Level;
import com.odel.support.entity.Ticket.Status;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class TicketRulesTest {
    final Instant monday = Instant.parse("2027-02-15T09:12:00Z");

    Ticket ticketAt(Level level, Instant since) {
        Ticket ticket = new Ticket();
        ticket.setNumber(2047);
        TicketRules.moveTo(ticket, level, since, 48);
        return ticket;
    }

    @Test
    void aStudentsTicketStartsWithHerCoordinatorOrTheOfficeWhenTheCentreHasNone() {
        assertThat(TicketRules.firstLevel(Role.STUDENT, true)).isEqualTo(Level.COORDINATOR);
        assertThat(TicketRules.firstLevel(Role.STUDENT, false)).isEqualTo(Level.ODEL_OFFICE);
    }

    @Test
    void staffTicketsStartAtTheOfficeAndTheOfficesOwnAtThePlatformTeam() {
        assertThat(TicketRules.firstLevel(Role.CENTRE_COORDINATOR, true)).isEqualTo(Level.ODEL_OFFICE);
        assertThat(TicketRules.firstLevel(Role.LECTURER, false)).isEqualTo(Level.ODEL_OFFICE);
        assertThat(TicketRules.firstLevel(Role.ODEL_ADMIN, false)).isEqualTo(Level.PROVIDER);
    }

    @Test
    void levelsGoUpAndDownOneStepAtATime() {
        assertThat(TicketRules.above(Level.COORDINATOR)).isEqualTo(Level.ODEL_OFFICE);
        assertThat(TicketRules.above(Level.ODEL_OFFICE)).isEqualTo(Level.PROVIDER);
        assertThat(TicketRules.above(Level.PROVIDER)).isNull();
        assertThat(TicketRules.below(Level.PROVIDER)).isEqualTo(Level.ODEL_OFFICE);
        assertThat(TicketRules.below(Level.ODEL_OFFICE)).isEqualTo(Level.COORDINATOR);
        assertThat(TicketRules.below(Level.COORDINATOR)).isNull();
    }

    @Test
    void eachLevelHasFortyEightHours() {
        Ticket ticket = ticketAt(Level.COORDINATOR, monday);
        assertThat(ticket.getDueAt()).isEqualTo(monday.plus(Duration.ofHours(48)));
        assertThat(ticket.getStatus()).isEqualTo(Status.OPEN);

        ClockView fresh = TicketRules.clock(ticket, monday.plus(Duration.ofHours(7)));
        assertThat(fresh.hoursLeft()).isEqualTo(41);
        assertThat(fresh.label()).isEqualTo("41 h left");
        assertThat(fresh.overdue()).isFalse();
        // A coordinator who answers within the 48 hours: the clock has not run out, so nothing moves.
        assertThat(TicketRules.overdue(ticket, monday.plus(Duration.ofHours(47)))).isFalse();

        ClockView late = TicketRules.clock(ticket, monday.plus(Duration.ofHours(49)));
        assertThat(late.overdue()).isTrue();
        assertThat(late.label()).isEqualTo("Overdue 1 h");
        assertThat(TicketRules.overdue(ticket, monday.plus(Duration.ofHours(48)))).isTrue();
    }

    @Test
    void aQuestionPausesTheClockAndTheAnswerAddsThePausedTimeBack() {
        Ticket ticket = ticketAt(Level.PROVIDER, monday);
        Instant asked = monday.plus(Duration.ofHours(10));
        TicketRules.pause(ticket, asked);
        assertThat(ticket.getStatus()).isEqualTo(Status.WAITING);
        ClockView paused = TicketRules.clock(ticket, asked.plus(Duration.ofDays(3)));
        assertThat(paused.paused()).isTrue();
        assertThat(paused.hoursLeft()).isEqualTo(38);
        assertThat(TicketRules.overdue(ticket, asked.plus(Duration.ofDays(3)))).isFalse();

        TicketRules.resume(ticket, asked.plus(Duration.ofHours(5)));
        assertThat(ticket.getStatus()).isEqualTo(Status.OPEN);
        assertThat(ticket.getDueAt()).isEqualTo(monday.plus(Duration.ofHours(53)));
    }

    @Test
    void movingUpStartsANewClockAndClearsThePause() {
        Ticket ticket = ticketAt(Level.COORDINATOR, monday);
        TicketRules.pause(ticket, monday.plus(Duration.ofHours(1)));
        Instant later = monday.plus(Duration.ofHours(30));
        TicketRules.moveTo(ticket, Level.ODEL_OFFICE, later, 48);
        assertThat(ticket.getLevel()).isEqualTo(Level.ODEL_OFFICE);
        assertThat(ticket.getStatus()).isEqualTo(Status.OPEN);
        assertThat(ticket.getPausedAt()).isNull();
        assertThat(ticket.getDueAt()).isEqualTo(later.plus(Duration.ofHours(48)));
        assertThat(ticket.isDueWarned()).isFalse();
    }

    @Test
    void reopeningIsAllowedWhenFixedAndForSevenDaysAfterClosing() {
        Ticket ticket = ticketAt(Level.PROVIDER, monday);
        ticket.setStatus(Status.RESOLVED);
        assertThat(TicketRules.canReopen(ticket, monday.plus(Duration.ofDays(20)), 7)).isTrue();

        ticket.setStatus(Status.CLOSED);
        ticket.setClosedAt(monday);
        assertThat(TicketRules.canReopen(ticket, monday.plus(Duration.ofDays(6)), 7)).isTrue();
        assertThat(TicketRules.canReopen(ticket, monday.plus(Duration.ofDays(7)), 7)).isFalse();
        assertThat(TicketRules.canReopen(ticket, monday.plus(Duration.ofDays(8)), 7)).isFalse();

        ticket.setStatus(Status.OPEN);
        assertThat(TicketRules.canReopen(ticket, monday, 7)).isFalse();
    }

    @Test
    void theStatusChipSpeaksToWhoeverReadsIt() {
        Ticket ticket = ticketAt(Level.ODEL_OFFICE, monday);
        TicketRules.pause(ticket, monday);
        assertThat(TicketRules.statusLabel(ticket, true)).isEqualTo("Waiting for your answer");
        assertThat(TicketRules.statusLabel(ticket, false)).isEqualTo("Waiting for the student");
        ticket.setStatus(Status.OPEN);
        ticket.setLastAction("SENT_BACK");
        assertThat(TicketRules.statusLabel(ticket, false)).isEqualTo("Sent back");
        assertThat(TicketRules.ratingLabel(5)).isEqualTo("Very good");
        assertThat(TicketRules.ratingLabel(null)).isNull();
    }
}
