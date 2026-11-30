package com.odel.centre.controller;

import com.odel.centre.dto.CentreDtos.StaffMessageIn;
import com.odel.centre.entity.CentreMessage;
import com.odel.centre.service.CentreAccess;
import com.odel.centre.service.CentreAccess.What;
import com.odel.centre.service.MessageService;
import com.odel.common.ApiException;
import com.odel.common.PageResponse;
import com.odel.common.security.CurrentUserArg;
import com.odel.common.security.Role;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Sent messages and their delivery (CD-08, DR-05), and the director's messages to staff (DR-05, DR-05b, DR-05c). */
@RestController
@RequestMapping("/api/v1/centre/messages")
public class MessageController {
    private final CentreAccess access;
    private final MessageService messages;

    public MessageController(CentreAccess access, MessageService messages) {
        this.access = access;
        this.messages = messages;
    }

    @PostMapping("/staff")
    public ResponseEntity<Map<String, Object>> toStaff(CurrentUserArg.Holder cu, @RequestBody StaffMessageIn in) {
        access.staff(cu.user());
        Role r = cu.user().activeRole();
        if (r == Role.MANAGEMENT) throw CentreAccess.readOnly();
        if (r != Role.ODEL_DIRECTOR && r != Role.ODEL_ADMIN) throw ApiException.forbidden();
        return ResponseEntity.status(HttpStatus.CREATED).body(messages.toStaff(in, access.actor(cu.user()), r));
    }

    @GetMapping
    public PageResponse<Map<String, Object>> list(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID centreId,
                                                  @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        if (centreId != null) access.centre(cu.user(), centreId, What.READ);
        return messages.list(access.centres(cu.user()), centreId, page, size);
    }

    @GetMapping("/{id}")
    public Map<String, Object> get(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        CentreMessage m = messages.get(id);
        Optional<Set<UUID>> mine = access.centres(cu.user());
        if (mine.isPresent() && (m.getCentreId() == null || !mine.get().contains(m.getCentreId())))
            throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that message.");
        return messages.detail(m);
    }
}
