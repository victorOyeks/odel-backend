package com.odel.support.service;

import com.odel.common.security.Role;
import com.odel.support.client.PeerClient;
import com.odel.support.config.SupportProperties;
import com.odel.support.dto.TicketDtos.*;
import com.odel.support.entity.Ticket;
import com.odel.support.entity.TicketAttachment;
import com.odel.support.entity.TicketEvent;
import com.odel.support.entity.TicketMessage;
import com.odel.support.repository.TicketAttachmentRepository;
import com.odel.support.repository.TicketEventRepository;
import com.odel.support.repository.TicketMessageRepository;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.*;

/** Turns tickets into what the screens show: a queue row, or the whole ticket for the person or for staff. */
@Service
public class TicketViews {
    /** What the person who raised a ticket sees in its history (staff-only steps such as assignment are left out). */
    static final Set<String> RAISER_EVENTS = Set.of("RAISED", "ESCALATED", "ESCALATED_AUTOMATICALLY", "SENT_BACK", "RESOLVED", "CLOSED",
            "CLOSED_AUTOMATICALLY", "REOPENED");

    private final TicketMessageRepository messages;
    private final TicketAttachmentRepository attachments;
    private final TicketEventRepository events;
    private final TicketPeople people;
    private final PeerClient peers;
    private final SupportProperties props;
    private final Clock clock;

    public TicketViews(TicketMessageRepository messages, TicketAttachmentRepository attachments, TicketEventRepository events,
                       TicketPeople people, PeerClient peers, SupportProperties props, Clock clock) {
        this.messages = messages;
        this.attachments = attachments;
        this.events = events;
        this.people = people;
        this.peers = peers;
        this.props = props;
        this.clock = clock;
    }

    /** A queue row. withUniversity: the platform team's queue names the university. */
    public TicketRow row(Ticket ticket, boolean forRaiser, boolean withUniversity) {
        Instant now = clock.instant();
        String role = roleOfRaiser(ticket);
        Person raisedBy = new Person(ticket.getRaisedByName(), role, ticket.getMatricNumber());
        Ref centre = null;
        if (ticket.getCentreId() != null) {
            centre = new Ref(ticket.getCentreId(), ticket.getCentreName());
        }
        CourseBrief course = null;
        if (ticket.getCourseId() != null) {
            course = new CourseBrief(ticket.getCourseId(), ticket.getCourseCode());
        }
        Ref assignedTo = null;
        if (ticket.getAssignedToId() != null && !forRaiser) {
            assignedTo = new Ref(ticket.getAssignedToId(), ticket.getAssignedToName());
        }
        Ref university = null;
        if (withUniversity) {
            university = new Ref(ticket.getTenantId(), peers.universityName(ticket.getTenantId()));
        }
        return new TicketRow(
                ticket.getId(),
                ticket.label(),
                ticket.getSubject(),
                ticket.getCategory(),
                Category.labelOf(ticket.getCategory()),
                ticket.getLevel().name(),
                TicketRules.levelLabel(ticket.getLevel()),
                ticket.getStatus().name(),
                TicketRules.statusLabel(ticket, forRaiser),
                raisedBy,
                centre,
                course,
                assignedTo,
                university,
                TicketRules.clock(ticket, now),
                ticket.getCreatedAt(),
                Labels.at(ticket.getCreatedAt()),
                ticket.getUpdatedAt(),
                Labels.at(ticket.getUpdatedAt()));
    }

    /** The whole ticket for the person who raised it: no internal notes, no staff-only history. */
    public TicketView forRaiser(Ticket ticket, Caller caller, String message) {
        Can can = TicketAccess.raiserCan(ticket, clock.instant(), props.reopenDays());
        return view(ticket, caller, false, can, message, false);
    }

    /** The whole ticket for staff: notes, the full history and the buttons they may use. */
    public TicketView forStaff(Ticket ticket, Caller caller, String message) {
        Can can = TicketAccess.staffCan(caller, ticket);
        return view(ticket, caller, true, can, message, caller.isProvider());
    }

    private TicketView view(Ticket ticket, Caller caller, boolean staff, Can can, String message, boolean withUniversity) {
        List<MessageView> conversation = conversation(ticket, caller, staff);
        List<EventView> history = new ArrayList<>();
        for (TicketEvent event : events.forTicket(ticket.getId())) {
            if (!staff && !RAISER_EVENTS.contains(event.getAction())) {
                continue;
            }
            String note = staff ? event.getNote() : null;
            history.add(new EventView(event.getAction(), event.getLabel(), event.getByName(), note, event.getCreatedAt(), Labels.at(event.getCreatedAt())));
        }
        String who = whoHasIt(ticket);
        Instant reopenUntil = null;
        if (ticket.getStatus() == Ticket.Status.CLOSED) {
            reopenUntil = TicketRules.reopenUntil(ticket, props.reopenDays());
        }
        return new TicketView(
                row(ticket, !staff, withUniversity),
                conversation,
                history,
                who,
                ticket.getRating(),
                TicketRules.ratingLabel(ticket.getRating()),
                ticket.getRatingComment(),
                reopenUntil,
                can,
                message);
    }

    /** Messages in order with their files (two queries); notes only for staff. */
    private List<MessageView> conversation(Ticket ticket, Caller caller, boolean staff) {
        Map<UUID, List<AttachmentView>> filesByMessage = new HashMap<>();
        for (TicketAttachment file : attachments.forTicket(ticket.getId())) {
            AttachmentView view = new AttachmentView(file.getId(), file.getFileName(), file.getSizeBytes());
            filesByMessage.computeIfAbsent(file.getMessageId(), key -> new ArrayList<>()).add(view);
        }
        List<MessageView> out = new ArrayList<>();
        for (TicketMessage message : messages.forTicket(ticket.getId())) {
            if (message.isInternalNote() && !staff) {
                continue;
            }
            String kind = message.isInternalNote() ? "NOTE" : "MESSAGE";
            boolean mine = caller.userId().equals(message.getAuthorId());
            Person author = new Person(message.getAuthorName(), message.getAuthorRole(), null);
            List<AttachmentView> files = filesByMessage.getOrDefault(message.getId(), List.of());
            out.add(new MessageView(message.getId(), kind, author, mine, message.getBody(), files, message.getCreatedAt(), Labels.at(message.getCreatedAt())));
        }
        return out;
    }

    /** "With Mrs Bisi Ade at Akure Study Centre", "Closed". */
    private String whoHasIt(Ticket ticket) {
        if (ticket.getStatus() == Ticket.Status.CLOSED) {
            return "Closed";
        }
        if (ticket.getStatus() == Ticket.Status.RESOLVED) {
            Ticket.Level fixedBy = ticket.getResolvedLevel();
            if (fixedBy == null) {
                fixedBy = ticket.getLevel();
            }
            return "Fixed by " + TicketAccess.withWhom(fixedBy);
        }
        return "With " + people.who(ticket);
    }

    static String roleOfRaiser(Ticket ticket) {
        try {
            return Role.valueOf(ticket.getRaisedByRole()).label();
        } catch (IllegalArgumentException e) {
            return ticket.getRaisedByRole();
        }
    }
}
