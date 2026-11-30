package com.odel.support.service;

import com.odel.common.audit.AuditService;
import com.odel.common.tenancy.TenantContext;
import com.odel.support.config.SupportProperties;
import com.odel.support.entity.Ticket;
import com.odel.support.entity.Ticket.Level;
import com.odel.support.entity.Ticket.Status;
import com.odel.support.entity.TicketEvent;
import com.odel.support.repository.TicketEventRepository;
import com.odel.support.repository.TicketRepository;
import com.odel.support.service.Notifier.Notice;
import com.odel.support.service.Notifier.Recipient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * The 48-hour clock, every 5 minutes. Never one query per ticket: first the universities that have work (one query each kind), then
 * per university one batch query, one short transaction for the whole batch, and one bulk message call.
 * 1. Open tickets whose time ran out move up a level on their own; the person, the level it left and the level it reached are told.
 * 2. Six hours before the end the current level is reminded once.
 * 3. A fixed ticket nobody confirmed, and a question nobody answered, close on their own after 7 days.
 */
@Service
public class TicketJobs {
    private static final Logger log = LoggerFactory.getLogger(TicketJobs.class);
    static final int BATCH = 500;
    static final AuditService.Actor CLOCK = new AuditService.Actor(null, null, "The 48-hour clock", null);

    private final TicketRepository tickets;
    private final TicketEventRepository events;
    private final TicketPeople people;
    private final Notifier notifier;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final SupportProperties props;
    private final Clock clock;

    public TicketJobs(TicketRepository tickets, TicketEventRepository events, TicketPeople people, Notifier notifier, AuditService audit,
                      JdbcTemplate jdbc, TransactionTemplate transactions, SupportProperties props, Clock clock) {
        this.tickets = tickets;
        this.events = events;
        this.people = people;
        this.notifier = notifier;
        this.audit = audit;
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.props = props;
        this.clock = clock;
    }

    public record Ran(int escalated, int warned, int closed) {}

    @Scheduled(fixedDelayString = "${odel.support.job-interval:PT5M}", initialDelayString = "PT1M")
    public void tick() {
        try {
            run(clock.instant());
        } catch (RuntimeException e) {
            log.warn("Ticket clock failed: {}", e.getMessage(), e);
        }
    }

    /** One run of the clock as at {@code now}, for every university with work to do. */
    public Ran run(Instant now) {
        int escalated = 0;
        for (UUID tenantId : tenantsWithOverdueTickets(now)) {
            escalated += forUniversity(tenantId, () -> escalateOverdue(now));
        }
        int warned = 0;
        for (UUID tenantId : tenantsWithTicketsDueSoon(now)) {
            warned += forUniversity(tenantId, () -> remindDueSoon(now));
        }
        int closed = 0;
        for (UUID tenantId : tenantsWithTicketsLeftWaiting(now)) {
            closed += forUniversity(tenantId, () -> closeLeftWaiting(now));
        }
        return new Ran(escalated, warned, closed);
    }

    /** Runs one university's part; a failure there is logged and the other universities still run. */
    private int forUniversity(UUID tenantId, java.util.function.Supplier<Integer> work) {
        try {
            Integer done = TenantContext.runAs(tenantId, work);
            return done;
        } catch (RuntimeException e) {
            log.warn("Ticket clock failed for university {}: {}", tenantId, e.getMessage());
            return 0;
        }
    }

    // ------------------------------------------------------------------ which universities have work

    private List<UUID> tenantsWithOverdueTickets(Instant now) {
        return jdbc.queryForList("select distinct tenant_id from tickets where status = 'OPEN' and level <> 'PROVIDER' and due_at <= ?",
                UUID.class, Timestamp.from(now));
    }

    private List<UUID> tenantsWithTicketsDueSoon(Instant now) {
        Instant until = now.plus(Duration.ofHours(props.remindHours()));
        return jdbc.queryForList("select distinct tenant_id from tickets where status = 'OPEN' and due_warned = false and due_at > ? and due_at <= ?",
                UUID.class, Timestamp.from(now), Timestamp.from(until));
    }

    private List<UUID> tenantsWithTicketsLeftWaiting(Instant now) {
        Timestamp before = Timestamp.from(now.minus(Duration.ofDays(props.reopenDays())));
        return jdbc.queryForList("""
                select distinct tenant_id from tickets
                where (status = 'RESOLVED' and resolved_at <= ?) or (status = 'WAITING' and paused_at <= ?)""",
                UUID.class, before, before);
    }

    // ------------------------------------------------------------------ 1. move overdue tickets up

    /** Moves this university's overdue tickets up one level (a batch at a time) and tells everyone involved. */
    int escalateOverdue(Instant now) {
        List<Ticket> moved = transactions.execute(status -> {
            List<Ticket> overdue = tickets.overdue(now, PageRequest.of(0, BATCH));
            List<TicketEvent> lines = new ArrayList<>();
            for (Ticket ticket : overdue) {
                Level from = ticket.getLevel();
                Level to = TicketRules.above(from);
                TicketRules.moveTo(ticket, to, now, props.slaHours());
                ticket.setLastAction("ESCALATED_AUTOMATICALLY");
                String label = "Passed " + props.slaHours() + " hours with " + TicketAccess.withWhom(from) + " · moved up to " + TicketAccess.withWhom(to);
                lines.add(event(ticket, "ESCALATED_AUTOMATICALLY", label, now));
                audit.record(new AuditService.Entry(TenantContext.require(), CLOCK, "TICKET_ESCALATED_AUTOMATICALLY", "TICKET", ticket.getId(),
                        ticket.label() + " " + label, null, Map.of("from", from.name(), "to", to.name())));
            }
            events.saveAll(lines);
            return overdue;
        });
        tellAboutEscalations(moved);
        return moved.size();
    }

    /** One bulk call for the university's people, one on the console for the platform team. */
    private void tellAboutEscalations(List<Ticket> moved) {
        List<Notice> university = new ArrayList<>();
        List<Notice> platform = new ArrayList<>();
        for (Ticket ticket : moved) {
            Level from = TicketRules.below(ticket.getLevel());
            Map<String, Object> vars = TicketPeople.vars(ticket);
            vars.put("from", TicketAccess.withWhom(from));
            vars.put("to", TicketAccess.withWhom(ticket.getLevel()));
            university.add(new Notice(people.raiser(ticket), "support.ticket_overdue", vars));
            for (Recipient person : people.atLevel(ticket, from)) {
                university.add(new Notice(person, "support.ticket_overdue", vars));
            }
            if (ticket.getLevel() == Level.PROVIDER) {
                for (Recipient person : people.platformTeam(ticket)) {
                    platform.add(new Notice(person, "support.ticket_overdue", vars));
                }
            } else {
                for (Recipient person : people.atLevel(ticket, ticket.getLevel())) {
                    university.add(new Notice(person, "support.ticket_overdue", vars));
                }
            }
        }
        notifier.send(university);
        notifier.sendOnPlatform(platform);
    }

    // ------------------------------------------------------------------ 2. six hours left

    int remindDueSoon(Instant now) {
        Instant until = now.plus(Duration.ofHours(props.remindHours()));
        List<Ticket> due = transactions.execute(status -> {
            List<Ticket> found = tickets.dueSoon(now, until, PageRequest.of(0, BATCH));
            for (Ticket ticket : found) {
                ticket.setDueWarned(true);
            }
            return found;
        });
        List<Notice> university = new ArrayList<>();
        List<Notice> platform = new ArrayList<>();
        for (Ticket ticket : due) {
            Map<String, Object> vars = TicketPeople.vars(ticket);
            vars.put("hoursLeft", Math.max(1, TicketRules.hoursBetween(now, ticket.getDueAt())));
            if (ticket.getLevel() == Level.PROVIDER) {
                for (Recipient person : people.platformTeam(ticket)) {
                    platform.add(new Notice(person, "support.ticket_due_soon", vars));
                }
            } else {
                for (Recipient person : people.atLevel(ticket, ticket.getLevel())) {
                    university.add(new Notice(person, "support.ticket_due_soon", vars));
                }
            }
        }
        notifier.send(university);
        notifier.sendOnPlatform(platform);
        return due.size();
    }

    // ------------------------------------------------------------------ 3. close what waited 7 days

    int closeLeftWaiting(Instant now) {
        Instant before = now.minus(Duration.ofDays(props.reopenDays()));
        List<Ticket> closed = transactions.execute(status -> {
            List<Ticket> found = tickets.leftWaiting(before, PageRequest.of(0, BATCH));
            List<TicketEvent> lines = new ArrayList<>();
            for (Ticket ticket : found) {
                String label = closingLabel(ticket);
                ticket.setStatus(Status.CLOSED);
                ticket.setClosedAt(now);
                ticket.setClosedAutomatically(true);
                ticket.setPausedAt(null);
                ticket.setUpdatedAt(now);
                lines.add(event(ticket, "CLOSED_AUTOMATICALLY", label, now));
            }
            events.saveAll(lines);
            return found;
        });
        return closed.size();
    }

    private String closingLabel(Ticket ticket) {
        if (ticket.getStatus() == Status.WAITING) {
            return "Closed on its own · no answer in " + props.reopenDays() + " days";
        }
        return "Closed on its own · fixed and not reopened in " + props.reopenDays() + " days";
    }

    private static TicketEvent event(Ticket ticket, String action, String label, Instant now) {
        TicketEvent event = new TicketEvent();
        event.setId(UUID.randomUUID());
        event.setTicketId(ticket.getId());
        event.setAction(action);
        event.setLabel(label);
        event.setByName(CLOCK.name());
        event.setCreatedAt(now);
        return event;
    }
}
