package com.odel.support.service;

import com.odel.common.ApiException;
import com.odel.common.security.Role;
import com.odel.support.dto.TicketDtos.TicketPage;
import com.odel.support.dto.TicketDtos.TicketRow;
import com.odel.support.entity.Ticket;
import com.odel.support.entity.Ticket.Level;
import com.odel.support.entity.Ticket.Status;
import com.odel.support.repository.TicketRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

/**
 * Ticket lists: the person's own (H-06, SH-01), the staff queue per level with filters and counts (TQ-01, TQ-03), and the platform
 * team's queue across universities (TQ-05). Filtered, counted and paged in the database.
 */
@Service
public class TicketQueries {
    /** A centre id that matches nothing, so "in (:centres)" is never an empty list. */
    static final UUID NO_CENTRE = new UUID(0, 0);

    private final TicketRepository tickets;
    private final TicketViews views;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public TicketQueries(TicketRepository tickets, TicketViews views, JdbcTemplate jdbc, Clock clock) {
        this.tickets = tickets;
        this.views = views;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** The person's tickets: OPEN (everything not closed) or CLOSED, newest first, with both counts. */
    @Transactional(readOnly = true)
    public TicketPage mine(Caller caller, String status, int page, int size) {
        List<Status> open = List.of(Status.OPEN, Status.WAITING, Status.RESOLVED);
        List<Status> closed = List.of(Status.CLOSED);
        List<Status> wanted = open;
        if ("CLOSED".equalsIgnoreCase(status)) {
            wanted = closed;
        }
        Page<Ticket> found = tickets.raisedBy(caller.userId(), wanted, pageRequest(page, size));
        List<TicketRow> items = new ArrayList<>();
        for (Ticket ticket : found.getContent()) {
            items.add(views.row(ticket, true, false));
        }
        Map<String, Long> counts = new LinkedHashMap<>();
        counts.put("open", tickets.countRaisedBy(caller.userId(), open));
        counts.put("closed", tickets.countRaisedBy(caller.userId(), closed));
        return new TicketPage(items, found.getNumber(), found.getSize(), found.getTotalElements(), counts);
    }

    /** What the staff queue was asked for. */
    public record QueueFilter(
            String level,
            String status,
            UUID centreId,
            String category,
            String q,
            boolean mine,
            boolean overdue,
            int page,
            int size) {}

    /** The staff queue (TQ-01 centre, TQ-03 ODeL office): oldest clock first; a coordinator only ever sees her centres. */
    @Transactional(readOnly = true)
    public TicketPage queue(Caller caller, QueueFilter filter) {
        requireStaff(caller);
        List<Level> levels = levels(caller, filter.level());
        List<Status> statuses = statuses(filter.status());
        boolean allCentres = true;
        Set<UUID> centres = new HashSet<>();
        if (caller.is(Role.CENTRE_COORDINATOR)) {
            allCentres = false;
            centres.addAll(caller.centres());
        }
        if (filter.centreId() != null) {
            if (!allCentres && !centres.contains(filter.centreId())) {
                throw new ApiException(HttpStatus.FORBIDDEN, "not_your_centre", "You can only see the tickets of the centres you coordinate.");
            }
            allCentres = false;
            centres = Set.of(filter.centreId());
        }
        if (centres.isEmpty()) {
            centres = Set.of(NO_CENTRE);
        }
        Instant now = clock.instant();
        UUID assignee = null;
        if (filter.mine()) {
            assignee = caller.userId();
        }
        String category = categoryCode(filter.category());
        Page<Ticket> found = tickets.queue(levels, statuses, allCentres, centres, category, assignee, filter.overdue(), now, like(filter.q()),
                pageRequest(filter.page(), filter.size()));
        List<TicketRow> items = new ArrayList<>();
        for (Ticket ticket : found.getContent()) {
            items.add(views.row(ticket, false, false));
        }
        Map<String, Long> counts = counts(tickets.countByStatus(levels, allCentres, centres));
        counts.put("overdue", tickets.countOverdue(levels, allCentres, centres, now));
        counts.put("mine", tickets.countAssigned(levels, allCentres, centres, caller.userId()));
        return new TicketPage(items, found.getNumber(), found.getSize(), found.getTotalElements(), counts);
    }

    private static void requireStaff(Caller caller) {
        Role role = caller.role();
        if (role != Role.CENTRE_COORDINATOR && role != Role.ODEL_ADMIN && role != Role.ODEL_DIRECTOR && role != Role.MANAGEMENT) {
            throw ApiException.forbidden();
        }
    }

    /** The levels a queue shows: the caller's own by default, or one named level, or ALL. */
    static List<Level> levels(Caller caller, String level) {
        if (level == null || level.isBlank()) {
            if (caller.is(Role.CENTRE_COORDINATOR)) {
                return List.of(Level.COORDINATOR);
            }
            return List.of(Level.ODEL_OFFICE);
        }
        if (level.equalsIgnoreCase("ALL")) {
            return List.of(Level.values());
        }
        try {
            return List.of(Level.valueOf(level.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("invalid", "Use level COORDINATOR, ODEL_OFFICE, PROVIDER or ALL.");
        }
    }

    /** ACTIVE (default: open, waiting and fixed), one status, or ALL. */
    static List<Status> statuses(String status) {
        if (status == null || status.isBlank() || status.equalsIgnoreCase("ACTIVE")) {
            return List.of(Status.OPEN, Status.WAITING, Status.RESOLVED);
        }
        if (status.equalsIgnoreCase("ALL")) {
            return List.of(Status.values());
        }
        try {
            return List.of(Status.valueOf(status.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("invalid", "Use status ACTIVE, OPEN, WAITING, RESOLVED, CLOSED or ALL.");
        }
    }

    private static Map<String, Long> counts(List<Object[]> byStatus) {
        Map<String, Long> counts = new LinkedHashMap<>();
        counts.put("open", 0L);
        counts.put("waiting", 0L);
        counts.put("resolved", 0L);
        counts.put("closed", 0L);
        for (Object[] row : byStatus) {
            Status status = (Status) row[0];
            counts.put(status.name().toLowerCase(Locale.ROOT), (Long) row[1]);
        }
        return counts;
    }

    // ------------------------------------------------------------------ the platform team, across universities

    /**
     * Tickets at the platform team of every university (TQ-05), with the same filters and counts as a university's queue (mine: assigned
     * to the caller; overdue: the clock ran out). The tenant filter cannot span universities, so this one list is read with plain SQL;
     * opening a ticket then works inside its own university.
     */
    public TicketPage platformQueue(Caller caller, String status, String q, boolean mine, boolean overdue, int page, int size) {
        if (!caller.isProvider()) {
            throw ApiException.forbidden();
        }
        List<Status> statuses = statuses(status);
        String[] statusNames = new String[statuses.size()];
        for (int i = 0; i < statuses.size(); i++) {
            statusNames[i] = statuses.get(i).name();
        }
        String search = like(q);
        Timestamp now = Timestamp.from(clock.instant());
        PageRequest request = pageRequest(page, size);
        String where = """
                where level = 'PROVIDER' and status = any (?)
                  and (lower(subject) like ? or lower(raised_by_name) like ? or 'tk-' || number like ?)
                  and (? = false or assigned_to_id = ?)
                  and (? = false or (status = 'OPEN' and due_at <= ?))""";
        List<Ticket> found = jdbc.query("select * from tickets " + where + " order by due_at limit ? offset ?",
                TicketQueries::ticketFromRow,
                statusNames, search, search, search, mine, caller.userId(), overdue, now, request.getPageSize(), request.getOffset());
        Long total = jdbc.queryForObject("select count(*) from tickets " + where, Long.class,
                statusNames, search, search, search, mine, caller.userId(), overdue, now);
        List<TicketRow> items = new ArrayList<>();
        for (Ticket ticket : found) {
            items.add(views.row(ticket, false, true));
        }
        return new TicketPage(items, request.getPageNumber(), request.getPageSize(), total, platformCounts(caller, now));
    }

    /** The platform queue's chips: per status, overdue, and assigned to the caller (open tickets). */
    private Map<String, Long> platformCounts(Caller caller, Timestamp now) {
        Map<String, Long> counts = new LinkedHashMap<>();
        counts.put("open", 0L);
        counts.put("waiting", 0L);
        counts.put("resolved", 0L);
        counts.put("closed", 0L);
        jdbc.query("select status, count(*) as n from tickets where level = 'PROVIDER' group by status", row -> {
            counts.put(row.getString("status").toLowerCase(Locale.ROOT), row.getLong("n"));
        });
        Long overdue = jdbc.queryForObject("select count(*) from tickets where level = 'PROVIDER' and status = 'OPEN' and due_at <= ?",
                Long.class, now);
        Long mine = jdbc.queryForObject("select count(*) from tickets where level = 'PROVIDER' and status <> 'CLOSED' and assigned_to_id = ?",
                Long.class, caller.userId());
        counts.put("overdue", overdue);
        counts.put("mine", mine);
        return counts;
    }

    /** The university a ticket belongs to, for a platform-team call (only tickets at the platform team); else 404. */
    public UUID platformTicketTenant(UUID ticketId) {
        List<UUID> found = jdbc.queryForList("select tenant_id from tickets where id = ? and level = 'PROVIDER'", UUID.class, ticketId);
        if (found.isEmpty()) {
            throw TicketAccess.notFound();
        }
        return found.get(0);
    }

    /** The university an attachment's ticket belongs to (platform team only); else 404. */
    public UUID platformAttachmentTenant(UUID attachmentId) {
        List<UUID> found = jdbc.queryForList("""
                select t.tenant_id from ticket_attachments a join tickets t on t.id = a.ticket_id where a.id = ? and t.level = 'PROVIDER'""",
                UUID.class, attachmentId);
        if (found.isEmpty()) {
            throw TicketAccess.notFound();
        }
        return found.get(0);
    }

    /** A ticket row read with plain SQL (not managed by Hibernate; used only to show it). */
    static Ticket ticketFromRow(ResultSet row, int index) throws SQLException {
        Ticket ticket = new Ticket();
        ticket.setId(row.getObject("id", UUID.class));
        ticket.setTenantId(row.getObject("tenant_id", UUID.class));
        ticket.setNumber(row.getInt("number"));
        ticket.setRaisedById(row.getObject("raised_by_id", UUID.class));
        ticket.setRaisedByName(row.getString("raised_by_name"));
        ticket.setRaisedByRole(row.getString("raised_by_role"));
        ticket.setMatricNumber(row.getString("matric_number"));
        ticket.setCentreId(row.getObject("centre_id", UUID.class));
        ticket.setCentreName(row.getString("centre_name"));
        ticket.setCourseId(row.getObject("course_id", UUID.class));
        ticket.setCourseCode(row.getString("course_code"));
        ticket.setCategory(row.getString("category"));
        ticket.setSubject(row.getString("subject"));
        ticket.setLevel(Level.valueOf(row.getString("level")));
        ticket.setStatus(Status.valueOf(row.getString("status")));
        ticket.setLastAction(row.getString("last_action"));
        ticket.setAssignedToId(row.getObject("assigned_to_id", UUID.class));
        ticket.setAssignedToName(row.getString("assigned_to_name"));
        ticket.setLevelSince(instant(row, "level_since"));
        ticket.setDueAt(instant(row, "due_at"));
        ticket.setPausedAt(instant(row, "paused_at"));
        ticket.setResolvedAt(instant(row, "resolved_at"));
        ticket.setClosedAt(instant(row, "closed_at"));
        ticket.setCreatedAt(instant(row, "created_at"));
        ticket.setUpdatedAt(instant(row, "updated_at"));
        return ticket;
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        Timestamp value = row.getTimestamp(column);
        if (value == null) {
            return null;
        }
        return value.toInstant();
    }

    // ------------------------------------------------------------------ small helpers

    static PageRequest pageRequest(int page, int size) {
        return PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)));
    }

    /** "%text%" in lower case for a LIKE; "%" (everything) for no search. */
    static String like(String q) {
        if (q == null || q.isBlank()) {
            return "%";
        }
        return "%" + q.trim().toLowerCase(Locale.ROOT) + "%";
    }

    /** The category code in capitals, or "" for every category. */
    private static String categoryCode(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        return text.trim().toUpperCase(Locale.ROOT);
    }
}
