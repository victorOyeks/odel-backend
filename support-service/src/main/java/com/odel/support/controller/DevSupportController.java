package com.odel.support.controller;

import com.odel.common.ApiException;
import com.odel.common.security.CurrentUserArg;
import com.odel.common.security.Role;
import com.odel.support.config.SupportProperties;
import com.odel.support.entity.Ticket;
import com.odel.support.repository.TicketRepository;
import com.odel.support.service.TicketJobs;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/**
 * Development only (profile dev): move a ticket's clock back so the 48 hours can run out "now", run the clock job at once instead of
 * waiting up to 5 minutes, and move a closed ticket's closing time back (to try reopening too late). The ODeL admin of the university.
 */
@RestController
@RequestMapping("/api/v1/dev/support")
public class DevSupportController {
    private final SupportProperties props;
    private final TicketRepository tickets;
    private final TicketJobs jobs;

    public DevSupportController(SupportProperties props, TicketRepository tickets, TicketJobs jobs) {
        this.props = props;
        this.tickets = tickets;
        this.jobs = jobs;
    }

    public record HoursIn(Integer hours) {}

    public record DaysIn(Integer days) {}

    @PostMapping("/tickets/{id}/age")
    @Transactional
    public Map<String, Object> age(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody HoursIn in) {
        Ticket ticket = devTicket(cu, id);
        int hours = in.hours() == null ? 0 : in.hours();
        if (hours < 0 || hours > 24 * 30) {
            throw ApiException.badRequest("invalid", "Age by 0 to 720 hours.");
        }
        Duration back = Duration.ofHours(hours);
        ticket.setLevelSince(ticket.getLevelSince().minus(back));
        ticket.setDueAt(ticket.getDueAt().minus(back));
        if (ticket.getPausedAt() != null) {
            ticket.setPausedAt(ticket.getPausedAt().minus(back));
        }
        if (ticket.getResolvedAt() != null) {
            ticket.setResolvedAt(ticket.getResolvedAt().minus(back));
        }
        return Map.of("id", ticket.getId(), "dueAt", ticket.getDueAt());
    }

    @PostMapping("/tickets/{id}/closed-days-ago")
    @Transactional
    public Map<String, Object> closedDaysAgo(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody DaysIn in) {
        Ticket ticket = devTicket(cu, id);
        if (ticket.getClosedAt() == null) {
            throw new ApiException(HttpStatus.CONFLICT, "not_closed", "The ticket is not closed.");
        }
        int days = in.days() == null ? 0 : in.days();
        ticket.setClosedAt(ticket.getClosedAt().minus(Duration.ofDays(days)));
        return Map.of("id", ticket.getId(), "closedAt", ticket.getClosedAt());
    }

    @PostMapping("/sla/run")
    public TicketJobs.Ran run(CurrentUserArg.Holder cu) {
        if (!props.devEndpoints()) {
            throw ApiException.notFound();
        }
        requireAdmin(cu);
        return jobs.run(java.time.Instant.now());
    }

    private Ticket devTicket(CurrentUserArg.Holder cu, UUID id) {
        if (!props.devEndpoints()) {
            throw ApiException.notFound();
        }
        requireAdmin(cu);
        return tickets.findInTenant(id).orElseThrow(ApiException::notFound);
    }

    private static void requireAdmin(CurrentUserArg.Holder cu) {
        Role role = cu.user().activeRole();
        if (role != Role.ODEL_ADMIN && role != Role.SUPER_ADMIN) {
            throw ApiException.forbidden();
        }
    }
}
