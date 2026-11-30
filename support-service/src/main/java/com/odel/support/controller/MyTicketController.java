package com.odel.support.controller;

import com.odel.common.security.CurrentUserArg;
import com.odel.support.dto.TicketDtos.*;
import com.odel.support.service.AttachmentService;
import com.odel.support.service.Callers;
import com.odel.support.service.Category;
import com.odel.support.service.TicketQueries;
import com.odel.support.service.TicketService;
import com.odel.support.service.TicketViews;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The person's own tickets (students H-04 … H-08b; any staff member SH-01 … SH-03), categories, and files on tickets. */
@RestController
@RequestMapping("/api/v1/support")
public class MyTicketController {
    private final Callers callers;
    private final TicketService tickets;
    private final TicketQueries queries;
    private final TicketViews views;
    private final AttachmentService attachments;

    public MyTicketController(Callers callers, TicketService tickets, TicketQueries queries, TicketViews views, AttachmentService attachments) {
        this.callers = callers;
        this.tickets = tickets;
        this.queries = queries;
        this.views = views;
        this.attachments = attachments;
    }

    @GetMapping("/categories")
    public Map<String, List<CategoryView>> categories() {
        List<CategoryView> items = new ArrayList<>();
        for (Category category : Category.values()) {
            items.add(new CategoryView(category.name(), category.label()));
        }
        return Map.of("items", items);
    }

    @PostMapping("/attachments/upload-link")
    public UploadLink uploadLink(CurrentUserArg.Holder cu, @RequestBody UploadLinkIn in) {
        callers.of(cu.user());
        return attachments.uploadLink(in);
    }

    @GetMapping("/attachments/{id}")
    public FileLink attachment(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return tickets.attachmentLink(callers.of(cu.user()), id);
    }

    @PostMapping("/my/tickets")
    public ResponseEntity<TicketView> raise(CurrentUserArg.Holder cu, @RequestBody NewTicketIn in) {
        TicketView view = tickets.raise(callers.of(cu.user()), in);
        return ResponseEntity.status(HttpStatus.CREATED).body(view);
    }

    @GetMapping("/my/tickets")
    public TicketPage mine(CurrentUserArg.Holder cu,
                           @RequestParam(required = false) String status,
                           @RequestParam(defaultValue = "0") int page,
                           @RequestParam(defaultValue = "20") int size) {
        return queries.mine(callers.of(cu.user()), status, page, size);
    }

    @GetMapping("/my/tickets/{id}")
    public TicketView one(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        var caller = callers.of(cu.user());
        return views.forRaiser(tickets.raiserTicket(caller, id), caller, null);
    }

    @PostMapping("/my/tickets/{id}/messages")
    public TicketView message(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody MessageIn in) {
        return tickets.raiserMessage(callers.of(cu.user()), id, in);
    }

    @PostMapping("/my/tickets/{id}/close")
    public TicketView close(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) CloseIn in) {
        CloseIn body = in;
        if (body == null) {
            body = new CloseIn(null, null);
        }
        return tickets.close(callers.of(cu.user()), id, body);
    }

    @PostMapping("/my/tickets/{id}/reopen")
    public TicketView reopen(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody ReopenIn in) {
        return tickets.reopen(callers.of(cu.user()), id, in);
    }
}
