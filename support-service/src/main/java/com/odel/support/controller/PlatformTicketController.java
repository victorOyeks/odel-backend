package com.odel.support.controller;

import com.odel.common.ApiException;
import com.odel.common.security.CurrentUserArg;
import com.odel.common.tenancy.TenantContext;
import com.odel.support.dto.TicketDtos.*;
import com.odel.support.service.Caller;
import com.odel.support.service.Callers;
import com.odel.support.service.TicketQueries;
import com.odel.support.service.TicketService;
import com.odel.support.service.TicketViews;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * The platform team on the provider console (TQ-05 … TQ-07): tickets at the platform team of every university. The caller is worked
 * out on the platform first; each ticket is then read and changed inside its own university.
 */
@RestController
@RequestMapping("/api/v1/support/platform")
public class PlatformTicketController {
    private final Callers callers;
    private final TicketService tickets;
    private final TicketQueries queries;
    private final TicketViews views;

    public PlatformTicketController(Callers callers, TicketService tickets, TicketQueries queries, TicketViews views) {
        this.callers = callers;
        this.tickets = tickets;
        this.queries = queries;
        this.views = views;
    }

    @GetMapping("/tickets")
    public TicketPage queue(CurrentUserArg.Holder cu,
                            @RequestParam(required = false) String status,
                            @RequestParam(required = false) String q,
                            @RequestParam(defaultValue = "false") boolean mine,
                            @RequestParam(defaultValue = "false") boolean overdue,
                            @RequestParam(defaultValue = "0") int page,
                            @RequestParam(defaultValue = "25") int size) {
        return queries.platformQueue(platformCaller(cu), status, q, mine, overdue, page, size);
    }

    @GetMapping("/tickets/{id}")
    public TicketView one(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        Caller caller = platformCaller(cu);
        return inTicketsUniversity(id, () -> views.forStaff(tickets.staffTicket(caller, id), caller, null));
    }

    @PostMapping("/tickets/{id}/messages")
    public TicketView message(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody MessageIn in) {
        Caller caller = platformCaller(cu);
        return inTicketsUniversity(id, () -> tickets.staffMessage(caller, id, in));
    }

    @PostMapping("/tickets/{id}/send-back")
    public TicketView sendBack(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody NoteIn in) {
        Caller caller = platformCaller(cu);
        return inTicketsUniversity(id, () -> tickets.sendBack(caller, id, in));
    }

    @PostMapping("/tickets/{id}/resolve")
    public TicketView resolve(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody ResolveIn in) {
        Caller caller = platformCaller(cu);
        return inTicketsUniversity(id, () -> tickets.resolve(caller, id, in));
    }

    @PutMapping("/tickets/{id}/assignee")
    public TicketView assign(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody AssigneeIn in) {
        Caller caller = platformCaller(cu);
        return inTicketsUniversity(id, () -> tickets.assign(caller, id, in));
    }

    @GetMapping("/attachments/{id}")
    public FileLink attachment(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        Caller caller = platformCaller(cu);
        UUID tenantId = queries.platformAttachmentTenant(id);
        return TenantContext.runAs(tenantId, () -> tickets.attachmentLink(caller, id));
    }

    private Caller platformCaller(CurrentUserArg.Holder cu) {
        Caller caller = callers.of(cu.user());
        if (!caller.isProvider()) {
            throw ApiException.forbidden();
        }
        return caller;
    }

    private <T> T inTicketsUniversity(UUID ticketId, Supplier<T> work) {
        UUID tenantId = queries.platformTicketTenant(ticketId);
        return TenantContext.runAs(tenantId, work);
    }
}
