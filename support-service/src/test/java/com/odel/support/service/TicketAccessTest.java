package com.odel.support.service;

import com.odel.common.ApiException;
import com.odel.common.security.Role;
import com.odel.support.dto.TicketDtos.Can;
import com.odel.support.entity.Ticket;
import com.odel.support.entity.Ticket.Level;
import com.odel.support.entity.Ticket.Status;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TicketAccessTest {
    final UUID akure = UUID.randomUUID();
    final UUID lagos = UUID.randomUUID();

    Caller caller(Role role, Set<UUID> centres) {
        return new Caller(UUID.randomUUID(), UUID.randomUUID(), role, "Someone", null, null, centres);
    }

    Ticket ticket(UUID centreId, Level level) {
        Ticket ticket = new Ticket();
        ticket.setNumber(1001);
        ticket.setCentreId(centreId);
        ticket.setCentreName("Akure Study Centre");
        TicketRules.moveTo(ticket, level, Instant.now(), 48);
        return ticket;
    }

    @Test
    void aCoordinatorSeesOnlyHerCentresTickets() {
        Caller ade = caller(Role.CENTRE_COORDINATOR, Set.of(akure));
        assertThat(TicketAccess.canRead(ade, ticket(akure, Level.COORDINATOR))).isTrue();
        assertThat(TicketAccess.canRead(ade, ticket(akure, Level.PROVIDER))).isTrue();
        assertThat(TicketAccess.canRead(ade, ticket(lagos, Level.COORDINATOR))).isFalse();
        assertThat(TicketAccess.canRead(ade, ticket(null, Level.ODEL_OFFICE))).isFalse();
    }

    @Test
    void aCoordinatorActsOnlyAtHerLevelButMayStillAddWhatSheKnows() {
        Caller ade = caller(Role.CENTRE_COORDINATOR, Set.of(akure));
        Ticket movedUp = ticket(akure, Level.ODEL_OFFICE);
        assertThatThrownBy(() -> TicketAccess.requireActing(ade, movedUp))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code()).isEqualTo("not_your_level");
        assertThat(TicketAccess.canNote(ade, movedUp)).isTrue();
        Can can = TicketAccess.staffCan(ade, ticket(akure, Level.COORDINATOR));
        assertThat(can.reply()).isTrue();
        assertThat(can.escalate()).isTrue();
        assertThat(can.sendBack()).isFalse();
        assertThat(can.resolve()).isTrue();
    }

    @Test
    void theOfficeActsAtTheCentreAndOfficeLevelsButNotThePlatformTeams() {
        Caller ekpo = caller(Role.ODEL_ADMIN, Set.of());
        assertThat(TicketAccess.actsAt(ekpo, Level.COORDINATOR)).isTrue();
        assertThat(TicketAccess.actsAt(ekpo, Level.ODEL_OFFICE)).isTrue();
        assertThat(TicketAccess.actsAt(ekpo, Level.PROVIDER)).isFalse();
        Can atOffice = TicketAccess.staffCan(ekpo, ticket(akure, Level.ODEL_OFFICE));
        assertThat(atOffice.sendBack()).isTrue();
        // A ticket from a centre-less raiser cannot be sent back to a centre.
        assertThat(TicketAccess.staffCan(ekpo, ticket(null, Level.ODEL_OFFICE)).sendBack()).isFalse();
    }

    @Test
    void theDirectorAndManagementOnlyRead() {
        for (Role role : new Role[]{Role.ODEL_DIRECTOR, Role.MANAGEMENT}) {
            Caller reader = caller(role, Set.of());
            Ticket ticket = ticket(akure, Level.ODEL_OFFICE);
            assertThat(TicketAccess.canRead(reader, ticket)).isTrue();
            assertThatThrownBy(() -> TicketAccess.requireActing(reader, ticket))
                    .extracting(e -> ((ApiException) e).code()).isEqualTo("read_only");
            assertThat(TicketAccess.canNote(reader, ticket)).isFalse();
        }
    }

    @Test
    void thePlatformTeamSeesOnlyTicketsAtItsLevel() {
        Caller ifeoma = caller(Role.PLATFORM_SUPPORT, Set.of());
        assertThat(TicketAccess.canRead(ifeoma, ticket(akure, Level.PROVIDER))).isTrue();
        assertThat(TicketAccess.canRead(ifeoma, ticket(akure, Level.ODEL_OFFICE))).isFalse();
        Can can = TicketAccess.staffCan(ifeoma, ticket(akure, Level.PROVIDER));
        assertThat(can.escalate()).isFalse();
        assertThat(can.sendBack()).isTrue();
    }

    @Test
    void lecturersAndStudentsDoNotReadTheQueue() {
        assertThat(TicketAccess.canRead(caller(Role.LECTURER, Set.of()), ticket(akure, Level.COORDINATOR))).isFalse();
        assertThat(TicketAccess.canRead(caller(Role.STUDENT, Set.of()), ticket(akure, Level.COORDINATOR))).isFalse();
    }

    @Test
    void aClosedTicketTakesNoMoreActions() {
        Caller ade = caller(Role.CENTRE_COORDINATOR, Set.of(akure));
        Ticket closed = ticket(akure, Level.COORDINATOR);
        closed.setStatus(Status.CLOSED);
        assertThatThrownBy(() -> TicketAccess.requireActing(ade, closed))
                .extracting(e -> ((ApiException) e).code()).isEqualTo("ticket_closed");
        assertThat(TicketAccess.raiserCan(closed, Instant.now(), 7).close()).isFalse();
    }
}
