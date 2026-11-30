package com.odel.support.service;

import com.odel.common.ApiException;
import com.odel.common.security.Role;
import com.odel.support.dto.TicketDtos.Can;
import com.odel.support.entity.Ticket;
import com.odel.support.entity.Ticket.Level;
import com.odel.support.entity.Ticket.Status;
import org.springframework.http.HttpStatus;

import java.time.Instant;

/**
 * Who may see and do what with a ticket (docs/api-b9-support.md "Who may call"). A coordinator reads her centres' tickets and acts
 * at the centre level; the ODeL admin reads every ticket and acts at the centre and office levels; the platform team acts at its own
 * level; the director and management only read.
 */
public final class TicketAccess {
    private TicketAccess() {}

    /** May this member of staff open the ticket on the staff screens? */
    public static boolean canRead(Caller caller, Ticket ticket) {
        Role role = caller.role();
        if (role == Role.CENTRE_COORDINATOR) {
            return ticket.getCentreId() != null && caller.centres().contains(ticket.getCentreId());
        }
        if (role == Role.ODEL_ADMIN || role == Role.ODEL_DIRECTOR || role == Role.MANAGEMENT) {
            return true;
        }
        if (caller.isProvider()) {
            return ticket.getLevel() == Level.PROVIDER;
        }
        return false;
    }

    /** Does this caller answer tickets at that level? */
    public static boolean actsAt(Caller caller, Level level) {
        Role role = caller.role();
        if (role == Role.CENTRE_COORDINATOR) {
            return level == Level.COORDINATOR;
        }
        if (role == Role.ODEL_ADMIN) {
            return level == Level.COORDINATOR || level == Level.ODEL_OFFICE;
        }
        if (caller.isProvider()) {
            return level == Level.PROVIDER;
        }
        return false;
    }

    /** Throws unless the caller may act on the ticket now: read-only staff, the wrong level, or a closed ticket are refused. */
    public static void requireActing(Caller caller, Ticket ticket) {
        if (caller.readsOnly()) {
            throw Callers.readOnly();
        }
        if (ticket.getStatus() == Status.CLOSED) {
            throw closed(ticket);
        }
        if (!actsAt(caller, ticket.getLevel())) {
            throw new ApiException(HttpStatus.CONFLICT, "not_your_level",
                    "This ticket is with " + withWhom(ticket.getLevel()) + " now. You can still add a note.");
        }
    }

    /** A note may be added by anyone who acts on the ticket, and by the coordinator of its centre at any level ("Add what you know"). */
    public static boolean canNote(Caller caller, Ticket ticket) {
        if (caller.readsOnly() || ticket.getStatus() == Status.CLOSED) {
            return false;
        }
        if (actsAt(caller, ticket.getLevel())) {
            return true;
        }
        return caller.role() == Role.CENTRE_COORDINATOR && canRead(caller, ticket);
    }

    /** The buttons on a staff ticket screen. */
    public static Can staffCan(Caller caller, Ticket ticket) {
        boolean acting = !caller.readsOnly() && actsAt(caller, ticket.getLevel());
        Status status = ticket.getStatus();
        boolean active = status == Status.OPEN || status == Status.WAITING;
        boolean notClosed = status != Status.CLOSED;
        Level up = TicketRules.above(ticket.getLevel());
        Level down = TicketRules.below(ticket.getLevel());
        boolean canGoDown = down != null && (down != Level.COORDINATOR || ticket.getCentreId() != null);
        return new Can(
                acting && notClosed,
                canNote(caller, ticket),
                acting && status == Status.OPEN,
                acting && active && up != null,
                acting && active && canGoDown,
                acting && active,
                acting && notClosed,
                acting && notClosed,
                false,
                false);
    }

    /** The buttons the person who raised it sees. */
    public static Can raiserCan(Ticket ticket, Instant now, int reopenDays) {
        Status status = ticket.getStatus();
        boolean active = status == Status.OPEN || status == Status.WAITING;
        return new Can(
                active,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                status != Status.CLOSED,
                TicketRules.canReopen(ticket, now, reopenDays));
    }

    /** "the centre coordinator", "the ODeL office", "the platform team". */
    public static String withWhom(Level level) {
        if (level == Level.COORDINATOR) {
            return "the centre coordinator";
        }
        if (level == Level.ODEL_OFFICE) {
            return "the ODeL office";
        }
        return "the platform team";
    }

    public static ApiException closed(Ticket ticket) {
        return new ApiException(HttpStatus.CONFLICT, "ticket_closed", ticket.label() + " is closed. Raise a new ticket if you still need help.");
    }

    public static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that ticket.");
    }
}
