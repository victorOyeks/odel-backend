package com.odel.support.controller;

import com.odel.common.security.CurrentUserArg;
import com.odel.support.dto.TicketDtos.*;
import com.odel.support.service.Caller;
import com.odel.support.service.Callers;
import com.odel.support.service.TicketQueries;
import com.odel.support.service.TicketQueries.QueueFilter;
import com.odel.support.service.TicketService;
import com.odel.support.service.TicketViews;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** The university's staff side of tickets: the queues per level (TQ-01, TQ-03) and one ticket with its actions (TQ-02, TQ-04). */
@RestController
@RequestMapping("/api/v1/support/tickets")
public class TicketController {
    private final Callers callers;
    private final TicketService tickets;
    private final TicketQueries queries;
    private final TicketViews views;

    public TicketController(Callers callers, TicketService tickets, TicketQueries queries, TicketViews views) {
        this.callers = callers;
        this.tickets = tickets;
        this.queries = queries;
        this.views = views;
    }

    @GetMapping
    public TicketPage queue(CurrentUserArg.Holder cu,
                            @RequestParam(required = false) String level,
                            @RequestParam(required = false) String status,
                            @RequestParam(required = false) UUID centreId,
                            @RequestParam(required = false) String category,
                            @RequestParam(required = false) String q,
                            @RequestParam(defaultValue = "false") boolean mine,
                            @RequestParam(defaultValue = "false") boolean overdue,
                            @RequestParam(defaultValue = "0") int page,
                            @RequestParam(defaultValue = "25") int size) {
        QueueFilter filter = new QueueFilter(level, status, centreId, category, q, mine, overdue, page, size);
        return queries.queue(callers.of(cu.user()), filter);
    }

    @GetMapping("/{id}")
    public TicketView one(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        Caller caller = callers.of(cu.user());
        return views.forStaff(tickets.staffTicket(caller, id), caller, null);
    }

    @PostMapping("/{id}/messages")
    public TicketView message(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody MessageIn in) {
        return tickets.staffMessage(callers.of(cu.user()), id, in);
    }

    @PostMapping("/{id}/escalate")
    public TicketView escalate(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) NoteIn in) {
        return tickets.escalate(callers.of(cu.user()), id, orEmpty(in));
    }

    @PostMapping("/{id}/send-back")
    public TicketView sendBack(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody NoteIn in) {
        return tickets.sendBack(callers.of(cu.user()), id, in);
    }

    @PostMapping("/{id}/resolve")
    public TicketView resolve(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody ResolveIn in) {
        return tickets.resolve(callers.of(cu.user()), id, in);
    }

    @PutMapping("/{id}/assignee")
    public TicketView assign(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody AssigneeIn in) {
        return tickets.assign(callers.of(cu.user()), id, in);
    }

    @PutMapping("/{id}/category")
    public TicketView category(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody CategoryIn in) {
        return tickets.changeCategory(callers.of(cu.user()), id, in);
    }

    static NoteIn orEmpty(NoteIn in) {
        if (in == null) {
            return new NoteIn(null, null);
        }
        return in;
    }
}
