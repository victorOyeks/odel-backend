package com.odel.support.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import com.odel.support.client.PeerClient;
import com.odel.support.config.SupportProperties;
import com.odel.support.dto.PeerDtos.CourseInfo;
import com.odel.support.dto.TicketDtos.*;
import com.odel.support.entity.Ticket;
import com.odel.support.entity.Ticket.Level;
import com.odel.support.entity.Ticket.Status;
import com.odel.support.entity.TicketAttachment;
import com.odel.support.entity.TicketEvent;
import com.odel.support.entity.TicketMessage;
import com.odel.support.repository.TicketEventRepository;
import com.odel.support.repository.TicketMessageRepository;
import com.odel.support.repository.TicketRepository;
import com.odel.support.service.AttachmentService.StoredFile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Raising a ticket and everything done to it afterwards: replies, notes, questions that pause the clock, moving it up or sending it
 * back, marking it fixed, closing with a rating, reopening within 7 days, assigning and changing the category.
 * Every action follows the same three steps: read what is needed from other services, change the ticket in one short transaction
 * (with its history line and audit row), then tell the people concerned.
 */
@Service
public class TicketService {
    private final TicketRepository tickets;
    private final TicketMessageRepository messages;
    private final TicketEventRepository events;
    private final AttachmentService attachments;
    private final TicketPeople people;
    private final TicketViews views;
    private final Notifier notifier;
    private final PeerClient peers;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final SupportProperties props;
    private final Clock clock;

    public TicketService(TicketRepository tickets, TicketMessageRepository messages, TicketEventRepository events, AttachmentService attachments,
                         TicketPeople people, TicketViews views, Notifier notifier, PeerClient peers, AuditService audit, JdbcTemplate jdbc,
                         TransactionTemplate transactions, SupportProperties props, Clock clock) {
        this.tickets = tickets;
        this.messages = messages;
        this.events = events;
        this.attachments = attachments;
        this.people = people;
        this.views = views;
        this.notifier = notifier;
        this.peers = peers;
        this.audit = audit;
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.props = props;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ the person who raises it

    /** Raises a ticket (H-04, SH-02): routed by the student's centre, then the person and the level it reached are told. */
    public TicketView raise(Caller caller, NewTicketIn in) {
        Category category = checkNewTicket(in);
        CourseInfo course = courseOf(in.courseId());
        List<StoredFile> files = attachments.check(in.attachments());
        UUID centreId = null;
        String centreName = null;
        if (caller.student() != null) {
            centreId = caller.student().centreId();
            centreName = caller.student().centreName();
        }
        UUID coordinatorId = people.coordinatorId(centreId);
        Level level = TicketRules.firstLevel(caller.role(), coordinatorId != null);
        String routingNote = routingNote(caller, centreName, coordinatorId);
        Ticket ticket = newTicket(caller, in, category, course, centreId, centreName, level);

        transactions.executeWithoutResult(status -> {
            Instant now = ticket.getCreatedAt();
            ticket.setNumber(nextNumber());
            tickets.save(ticket);
            TicketMessage first = addMessage(ticket, caller, in.body(), false, now);
            attachments.save(ticket.getId(), first.getId(), files);
            event(ticket, "RAISED", "Raised · with " + TicketRules.levelInSentence(level), caller.name(), routingNote, now);
            audit(caller.actor(), ticket, "TICKET_RAISED", caller.name() + " raised " + ticket.label() + " (" + ticket.getSubject() + ")");
        });

        String who = people.who(ticket);
        Map<String, Object> raiserVars = TicketPeople.vars(ticket);
        raiserVars.put("who", who);
        people.tellRaiser(notifier, ticket, "support.ticket_received", raiserVars);
        Map<String, Object> staffVars = TicketPeople.vars(ticket);
        staffVars.put("reason", newTicketReason(ticket));
        people.tellLevel(notifier, ticket, level, "support.ticket_new", staffVars);

        String message = "Ticket " + ticket.label() + " sent to " + who;
        if (routingNote != null) {
            message = message + ". " + centreName + " has no coordinator yet.";
        }
        return views.forRaiser(ticket, caller, message);
    }

    /** The person writes on her ticket (H-07); an answer to a question restarts the clock (E-51). */
    public TicketView raiserMessage(Caller caller, UUID ticketId, MessageIn in) {
        String body = checkBody(in.body());
        List<StoredFile> files = attachments.check(in.attachments());
        Ticket ticket = transactions.execute(status -> {
            Ticket found = raiserTicket(caller, ticketId);
            if (found.getStatus() == Status.CLOSED) {
                throw TicketAccess.closed(found);
            }
            if (found.getStatus() == Status.RESOLVED) {
                throw new ApiException(HttpStatus.CONFLICT, "ticket_resolved",
                        found.label() + " is marked fixed. Tell us whether it works, or reopen it if it does not.");
            }
            Instant now = clock.instant();
            if (found.getStatus() == Status.WAITING) {
                TicketRules.resume(found, now);
                event(found, "ANSWERED", "Answered · the clock runs again", caller.name(), null, now);
            }
            found.setUpdatedAt(now);
            TicketMessage message = addMessage(found, caller, body, false, now);
            attachments.save(found.getId(), message.getId(), files);
            return found;
        });
        Map<String, Object> vars = TicketPeople.vars(ticket);
        vars.put("body", excerpt(body));
        people.tellLevel(notifier, ticket, ticket.getLevel(), "support.ticket_answered", vars);
        return views.forRaiser(ticket, caller, "Reply sent");
    }

    /** "Yes, it is fixed" (H-08) with an optional rating (H-08b): the ticket closes. */
    public TicketView close(Caller caller, UUID ticketId, CloseIn in) {
        Integer rating = in.rating();
        String comment = blankToNull(in.comment());
        if (rating != null && (rating < 1 || rating > 5)) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Rate the help from 1 to 5.", Map.of("rating", "Choose 1 to 5."));
        }
        if (comment != null && comment.length() > 1000) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Keep the comment under 1,000 characters.", Map.of("comment", "Up to 1,000 characters."));
        }
        Ticket ticket = transactions.execute(status -> {
            Ticket found = raiserTicket(caller, ticketId);
            if (found.getStatus() == Status.CLOSED) {
                throw TicketAccess.closed(found);
            }
            Instant now = clock.instant();
            found.setStatus(Status.CLOSED);
            found.setClosedAt(now);
            found.setPausedAt(null);
            found.setRating(rating);
            found.setRatingComment(comment);
            found.setUpdatedAt(now);
            event(found, "CLOSED", "Closed by " + caller.name(), caller.name(), null, now);
            audit(caller.actor(), found, "TICKET_CLOSED", caller.name() + " closed " + found.label());
            return found;
        });
        return views.forRaiser(ticket, caller, "Ticket closed · thank you");
    }

    /** "It is still not working" (E-52): back to the level that marked it fixed, with a new 48 hours; refused after 7 days closed. */
    public TicketView reopen(Caller caller, UUID ticketId, ReopenIn in) {
        String body = checkBody(in.body());
        Ticket ticket = transactions.execute(status -> {
            Ticket found = raiserTicket(caller, ticketId);
            Instant now = clock.instant();
            if (found.getStatus() == Status.OPEN || found.getStatus() == Status.WAITING) {
                throw new ApiException(HttpStatus.CONFLICT, "not_fixed", found.label() + " is still open. Write on it instead.");
            }
            if (!TicketRules.canReopen(found, now, props.reopenDays())) {
                throw new ApiException(HttpStatus.CONFLICT, "reopen_too_late", "This ticket closed more than " + props.reopenDays()
                        + " days ago. Raise a new ticket and mention " + found.label() + ".");
            }
            Level back = found.getResolvedLevel();
            if (back == null) {
                back = found.getLevel();
            }
            TicketRules.moveTo(found, back, now, props.slaHours());
            found.setLastAction("REOPENED");
            found.setResolvedAt(null);
            found.setClosedAt(null);
            found.setRating(null);
            found.setRatingComment(null);
            addMessage(found, caller, body, false, now);
            event(found, "REOPENED", "Reopened · back with " + TicketAccess.withWhom(back), caller.name(), null, now);
            audit(caller.actor(), found, "TICKET_REOPENED", caller.name() + " reopened " + found.label());
            return found;
        });
        Map<String, Object> vars = TicketPeople.vars(ticket);
        vars.put("body", excerpt(body));
        people.tellLevel(notifier, ticket, ticket.getLevel(), "support.ticket_reopened", vars);
        return views.forRaiser(ticket, caller, "Ticket reopened · " + TicketAccess.withWhom(ticket.getLevel()) + " has 48 hours");
    }

    // ------------------------------------------------------------------ staff

    /** A reply to the person, a staff-only note, or a question that pauses the clock (TQ-02, TQ-04, TQ-06). */
    public TicketView staffMessage(Caller caller, UUID ticketId, MessageIn in) {
        String body = checkBody(in.body());
        boolean internal = Boolean.TRUE.equals(in.internal());
        boolean ask = Boolean.TRUE.equals(in.askRaiser()) && !internal;
        List<StoredFile> files = attachments.check(in.attachments());
        Ticket ticket = transactions.execute(status -> {
            Ticket found = staffTicket(caller, ticketId);
            if (internal) {
                requireNote(caller, found);
            } else {
                TicketAccess.requireActing(caller, found);
            }
            Instant now = clock.instant();
            TicketMessage message = addMessage(found, caller, body, internal, now);
            attachments.save(found.getId(), message.getId(), files);
            if (ask && found.getStatus() == Status.OPEN) {
                TicketRules.pause(found, now);
                event(found, "ASKED", "Asked " + found.getRaisedByName() + " a question · the clock waits", caller.name(), null, now);
            }
            if (!internal) {
                found.setUpdatedAt(now);
            }
            return found;
        });
        if (internal) {
            return views.forStaff(ticket, caller, "Note added");
        }
        Map<String, Object> vars = TicketPeople.vars(ticket);
        vars.put("author", authorName(caller));
        vars.put("body", excerpt(body));
        if (ask) {
            vars.put("replyBy", Labels.day(clock.instant().plus(Duration.ofDays(props.reopenDays()))));
            people.tellRaiser(notifier, ticket, "support.ticket_question", vars);
            return views.forStaff(ticket, caller, "Question sent · the clock waits for the answer");
        }
        people.tellRaiser(notifier, ticket, "support.ticket_reply", vars);
        return views.forStaff(ticket, caller, "Reply sent");
    }

    /** Moves the ticket up a level (TQ-02b, TQ-04b) with a new 48 hours; the note stays as a staff note. */
    public TicketView escalate(Caller caller, UUID ticketId, NoteIn in) {
        String note = optionalNote(in.note());
        Ticket ticket = transactions.execute(status -> {
            Ticket found = staffTicket(caller, ticketId);
            TicketAccess.requireActing(caller, found);
            requireActive(found);
            Level up = TicketRules.above(found.getLevel());
            if (up == null) {
                throw new ApiException(HttpStatus.CONFLICT, "top_level", "The platform team is the last level. Mark it fixed or send it back.");
            }
            Instant now = clock.instant();
            TicketRules.moveTo(found, up, now, props.slaHours());
            found.setLastAction("ESCALATED");
            if (note != null) {
                addMessage(found, caller, note, true, now);
            }
            event(found, "ESCALATED", "Moved up to " + TicketAccess.withWhom(up), caller.name(), note, now);
            audit(caller.actor(), found, "TICKET_ESCALATED", caller.name() + " moved " + found.label() + " up to " + TicketAccess.withWhom(up));
            return found;
        });
        Map<String, Object> raiserVars = TicketPeople.vars(ticket);
        raiserVars.put("who", people.who(ticket));
        people.tellRaiser(notifier, ticket, "support.ticket_moved", raiserVars);
        Level from = TicketRules.below(ticket.getLevel());
        Map<String, Object> staffVars = TicketPeople.vars(ticket);
        staffVars.put("reason", caller.name() + " (" + TicketAccess.withWhom(from) + ") moved it up to you.");
        people.tellLevel(notifier, ticket, ticket.getLevel(), "support.ticket_new", staffVars);
        return views.forStaff(ticket, caller, "Moved up to " + TicketAccess.withWhom(ticket.getLevel()));
    }

    /** Sends the ticket back down a level with a note (TQ-04c, TQ-06c); the level below gets 48 hours again. */
    public TicketView sendBack(Caller caller, UUID ticketId, NoteIn in) {
        String note = requiredNote(in.note());
        boolean tellRaiser = in.tellRaiser() == null || in.tellRaiser();
        Ticket before = staffTicket(caller, ticketId);
        UUID coordinatorId = people.coordinatorId(before.getCentreId());
        Ticket ticket = transactions.execute(status -> {
            Ticket found = staffTicket(caller, ticketId);
            TicketAccess.requireActing(caller, found);
            requireActive(found);
            Level down = TicketRules.below(found.getLevel());
            if (down == null) {
                throw new ApiException(HttpStatus.CONFLICT, "bottom_level", "The centre is the first level: there is nobody to send it back to.");
            }
            if (down == Level.COORDINATOR && coordinatorId == null) {
                throw new ApiException(HttpStatus.CONFLICT, "no_coordinator", centreOrDefault(found)
                        + " has no coordinator this session, so the ticket stays with the ODeL office. Ask for one on Staffing.");
            }
            Instant now = clock.instant();
            TicketRules.moveTo(found, down, now, props.slaHours());
            found.setLastAction("SENT_BACK");
            addMessage(found, caller, note, true, now);
            event(found, "SENT_BACK", "Sent back to " + TicketAccess.withWhom(down), caller.name(), note, now);
            audit(caller.actor(), found, "TICKET_SENT_BACK", caller.name() + " sent " + found.label() + " back to " + TicketAccess.withWhom(down));
            return found;
        });
        Map<String, Object> staffVars = TicketPeople.vars(ticket);
        staffVars.put("by", caller.name());
        staffVars.put("note", excerpt(note));
        people.tellLevel(notifier, ticket, ticket.getLevel(), "support.ticket_sent_back", staffVars);
        if (tellRaiser) {
            Map<String, Object> raiserVars = TicketPeople.vars(ticket);
            raiserVars.put("who", people.who(ticket));
            people.tellRaiser(notifier, ticket, "support.ticket_moved", raiserVars);
        }
        return views.forStaff(ticket, caller, "Sent back to " + TicketAccess.withWhom(ticket.getLevel()) + " with a note");
    }

    /** Marks the ticket fixed (TQ-06b): the answer goes to the person, who confirms or reopens it. */
    public TicketView resolve(Caller caller, UUID ticketId, ResolveIn in) {
        String body = checkBody(in.body());
        Ticket ticket = transactions.execute(status -> {
            Ticket found = staffTicket(caller, ticketId);
            TicketAccess.requireActing(caller, found);
            requireActive(found);
            Instant now = clock.instant();
            addMessage(found, caller, body, false, now);
            found.setStatus(Status.RESOLVED);
            found.setResolvedAt(now);
            found.setResolvedLevel(found.getLevel());
            found.setResolvedByName(caller.name());
            found.setPausedAt(null);
            found.setUpdatedAt(now);
            event(found, "RESOLVED", "Marked fixed by " + TicketAccess.withWhom(found.getLevel()), caller.name(), null, now);
            audit(caller.actor(), found, "TICKET_RESOLVED", caller.name() + " marked " + found.label() + " fixed");
            return found;
        });
        Map<String, Object> vars = TicketPeople.vars(ticket);
        vars.put("author", authorName(caller));
        vars.put("body", excerpt(body));
        people.tellRaiser(notifier, ticket, "support.ticket_resolved", vars);
        return views.forStaff(ticket, caller, "Marked fixed · " + ticket.getRaisedByName() + " will be asked if it works");
    }

    /** Names who owns the ticket at this level (backlog B4), or clears it. */
    public TicketView assign(Caller caller, UUID ticketId, AssigneeIn in) {
        UUID userId = in.userId();
        String name = null;
        if (userId != null) {
            name = assigneeName(caller, userId);
            if (name == null) {
                throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "We could not find that person.", Map.of("userId", "Choose someone from the list."));
            }
        }
        String assigneeName = name;
        String label = "Nobody assigned";
        if (assigneeName != null) {
            label = "Assigned to " + assigneeName;
        }
        String eventLabel = label;
        Ticket ticket = transactions.execute(status -> {
            Ticket found = staffTicket(caller, ticketId);
            TicketAccess.requireActing(caller, found);
            Instant now = clock.instant();
            found.setAssignedToId(userId);
            found.setAssignedToName(assigneeName);
            found.setUpdatedAt(now);
            event(found, "ASSIGNED", eventLabel, caller.name(), null, now);
            audit(caller.actor(), found, "TICKET_ASSIGNED", caller.name() + ": " + found.label() + " · " + eventLabel);
            return found;
        });
        return views.forStaff(ticket, caller, label);
    }

    /** The platform team assigns among themselves, so their names are read on the platform. */
    private String assigneeName(Caller caller, UUID userId) {
        if (caller.isProvider()) {
            return TenantContext.runAs(TenantContext.PLATFORM_TENANT_ID, () -> peers.name(userId));
        }
        return peers.name(userId);
    }

    /** Corrects the category the person chose (backlog B4). */
    public TicketView changeCategory(Caller caller, UUID ticketId, CategoryIn in) {
        Category category = Category.find(in.category());
        if (category == null) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose a category from the list.", Map.of("category", "Choose a category."));
        }
        Ticket ticket = transactions.execute(status -> {
            Ticket found = staffTicket(caller, ticketId);
            TicketAccess.requireActing(caller, found);
            Instant now = clock.instant();
            found.setCategory(category.name());
            found.setUpdatedAt(now);
            event(found, "CATEGORY_CHANGED", "Category changed to " + category.label(), caller.name(), null, now);
            audit(caller.actor(), found, "TICKET_CATEGORY_CHANGED", caller.name() + ": " + found.label() + " is now " + category.label());
            return found;
        });
        return views.forStaff(ticket, caller, "Category changed to " + category.label());
    }

    /** A 5-minute link to a ticket's file: for the person who raised it (never a note's file), or staff who may read the ticket. */
    public FileLink attachmentLink(Caller caller, UUID attachmentId) {
        TicketAttachment attachment = attachments.find(attachmentId);
        Ticket ticket = tickets.findInTenant(attachment.getTicketId()).orElseThrow(TicketAccess::notFound);
        boolean raiser = caller.userId().equals(ticket.getRaisedById());
        boolean internal = Boolean.TRUE.equals(messages.isInternal(attachment.getMessageId()));
        boolean allowed;
        if (raiser && !internal) {
            allowed = true;
        } else {
            allowed = !caller.is(Role.STUDENT) && TicketAccess.canRead(caller, ticket);
        }
        if (!allowed) {
            throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that file.");
        }
        return attachments.link(attachment);
    }

    // ------------------------------------------------------------------ lookups

    /** The caller's own ticket, else 404 (never another person's). */
    public Ticket raiserTicket(Caller caller, UUID ticketId) {
        Ticket ticket = tickets.findInTenant(ticketId).orElseThrow(TicketAccess::notFound);
        if (!caller.userId().equals(ticket.getRaisedById())) {
            throw TicketAccess.notFound();
        }
        return ticket;
    }

    /** A ticket staff may open, else 404 (another centre's, another university's, or not at the platform team). */
    public Ticket staffTicket(Caller caller, UUID ticketId) {
        if (caller.is(Role.STUDENT)) {
            throw ApiException.forbidden();
        }
        Ticket ticket = tickets.findInTenant(ticketId).orElseThrow(TicketAccess::notFound);
        if (!TicketAccess.canRead(caller, ticket)) {
            throw TicketAccess.notFound();
        }
        return ticket;
    }

    // ------------------------------------------------------------------ steps

    private Category checkNewTicket(NewTicketIn in) {
        Map<String, String> fields = new LinkedHashMap<>();
        Category category = Category.find(in.category());
        if (category == null) {
            fields.put("category", "Choose what it is about.");
        }
        String subject = trimmed(in.subject());
        if (subject.length() < 5 || subject.length() > 150) {
            fields.put("subject", "Write a short subject (5 to 150 characters).");
        }
        String body = trimmed(in.body());
        if (body.length() < 10 || body.length() > 5000) {
            fields.put("body", "Say what happened (10 to 5,000 characters).");
        }
        if (!fields.isEmpty()) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", fields.values().iterator().next(), fields);
        }
        return category;
    }

    private CourseInfo courseOf(UUID courseId) {
        if (courseId == null) {
            return null;
        }
        return peers.course(courseId).orElseThrow(() -> ApiException.fields(HttpStatus.BAD_REQUEST, "invalid",
                "We could not find that course.", Map.of("courseId", "Choose one of your courses, or none.")));
    }

    private Ticket newTicket(Caller caller, NewTicketIn in, Category category, CourseInfo course, UUID centreId, String centreName, Level level) {
        Instant now = clock.instant();
        Ticket ticket = new Ticket();
        ticket.setId(UUID.randomUUID());
        ticket.setRaisedById(caller.userId());
        ticket.setRaisedByName(caller.name());
        ticket.setRaisedByRole(caller.role().name());
        ticket.setRaisedByEmail(caller.email());
        if (caller.student() != null) {
            ticket.setStudentId(caller.student().id());
            ticket.setMatricNumber(caller.student().matricNumber());
        }
        ticket.setCentreId(centreId);
        ticket.setCentreName(centreName);
        if (course != null) {
            ticket.setCourseId(course.id());
            ticket.setCourseCode(course.code());
        }
        ticket.setCategory(category.name());
        ticket.setSubject(in.subject().trim());
        ticket.setCreatedAt(now);
        TicketRules.moveTo(ticket, level, now, props.slaHours());
        ticket.setLastAction("RAISED");
        return ticket;
    }

    /** Why a student's ticket skipped her centre (no coordinator), or null. */
    private static String routingNote(Caller caller, String centreName, UUID coordinatorId) {
        if (caller.student() == null || coordinatorId != null) {
            return null;
        }
        String centre = centreName;
        if (centre == null) {
            centre = "Her study centre";
        }
        return centre + " has no coordinator, so it went straight to the ODeL office.";
    }

    private static String newTicketReason(Ticket ticket) {
        if (ticket.getLevel() == Level.COORDINATOR) {
            return "A new ticket at " + ticket.getCentreName() + ".";
        }
        return "A new ticket for " + TicketAccess.withWhom(ticket.getLevel()) + ".";
    }

    /** Ticket numbers per university in the order raised: TK-1001, TK-1002 … (one row per university, locked by the update). */
    private int nextNumber() {
        Integer number = jdbc.queryForObject("""
                insert into ticket_counters (tenant_id, last_number) values (?, 1001)
                on conflict (tenant_id) do update set last_number = ticket_counters.last_number + 1
                returning last_number""", Integer.class, TenantContext.require());
        return number;
    }

    private TicketMessage addMessage(Ticket ticket, Caller caller, String body, boolean internal, Instant now) {
        TicketMessage message = new TicketMessage();
        message.setId(UUID.randomUUID());
        message.setTicketId(ticket.getId());
        message.setInternalNote(internal);
        message.setAuthorId(caller.userId());
        message.setAuthorName(caller.name());
        message.setAuthorRole(authorRole(caller, ticket));
        message.setBody(body.trim());
        message.setCreatedAt(now);
        return messages.save(message);
    }

    void event(Ticket ticket, String action, String label, String by, String note, Instant now) {
        TicketEvent event = new TicketEvent();
        event.setId(UUID.randomUUID());
        event.setTicketId(ticket.getId());
        event.setAction(action);
        event.setLabel(label);
        event.setByName(by);
        event.setNote(note);
        event.setCreatedAt(now);
        events.save(event);
    }

    private void audit(AuditService.Actor actor, Ticket ticket, String action, String summary) {
        audit.record(new AuditService.Entry(TenantContext.require(), actor, action, "TICKET", ticket.getId(), summary, null,
                Map.of("level", ticket.getLevel().name(), "status", ticket.getStatus().name())));
    }

    /** "Student", "Centre coordinator · Akure Study Centre", "ODeL office", "Platform team". */
    static String authorRole(Caller caller, Ticket ticket) {
        if (caller.is(Role.STUDENT)) {
            return "Student";
        }
        if (caller.is(Role.CENTRE_COORDINATOR) && ticket.getCentreName() != null) {
            return "Centre coordinator · " + ticket.getCentreName();
        }
        if (caller.is(Role.ODEL_ADMIN)) {
            return "ODeL office";
        }
        if (caller.isProvider()) {
            return "Platform team";
        }
        return caller.role().label();
    }

    private static String authorName(Caller caller) {
        if (caller.isProvider()) {
            return caller.name() + " (platform team)";
        }
        return caller.name();
    }

    private void requireNote(Caller caller, Ticket ticket) {
        if (caller.readsOnly()) {
            throw Callers.readOnly();
        }
        if (ticket.getStatus() == Status.CLOSED) {
            throw TicketAccess.closed(ticket);
        }
        if (!TicketAccess.canNote(caller, ticket)) {
            throw new ApiException(HttpStatus.CONFLICT, "not_your_level", "This ticket is with " + TicketAccess.withWhom(ticket.getLevel()) + ".");
        }
    }

    private static void requireActive(Ticket ticket) {
        if (ticket.getStatus() == Status.RESOLVED) {
            throw new ApiException(HttpStatus.CONFLICT, "ticket_resolved", ticket.label() + " is marked fixed and waits for "
                    + ticket.getRaisedByName() + " to confirm.");
        }
    }

    private static String centreOrDefault(Ticket ticket) {
        if (ticket.getCentreName() == null) {
            return "This ticket's centre";
        }
        return ticket.getCentreName();
    }

    static String blankToNull(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        return text.trim();
    }

    static String trimmed(String text) {
        if (text == null) {
            return "";
        }
        return text.trim();
    }

    static String checkBody(String body) {
        String text = trimmed(body);
        if (text.isEmpty() || text.length() > 5000) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Write the message (up to 5,000 characters).",
                    Map.of("body", "Write the message (up to 5,000 characters)."));
        }
        return text;
    }

    private static String optionalNote(String note) {
        if (note == null || note.isBlank()) {
            return null;
        }
        if (note.trim().length() > 2000) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Keep the note under 2,000 characters.", Map.of("note", "Up to 2,000 characters."));
        }
        return note.trim();
    }

    private static String requiredNote(String note) {
        String text = optionalNote(note);
        if (text == null) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Say what the level below should do.", Map.of("note", "Write a note."));
        }
        return text;
    }

    /** The first 300 characters, for an email or bell line. */
    static String excerpt(String text) {
        if (text.length() <= 300) {
            return text;
        }
        return text.substring(0, 297) + "…";
    }
}
