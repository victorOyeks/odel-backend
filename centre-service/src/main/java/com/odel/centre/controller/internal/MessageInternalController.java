package com.odel.centre.controller.internal;

import com.odel.centre.dto.CentreDtos.Recipients;
import com.odel.centre.dto.CentreDtos.StudentMessageIn;
import com.odel.centre.dto.PeerDtos.CentreRef;
import com.odel.centre.entity.CentreMessage;
import com.odel.centre.service.CentreAccess;
import com.odel.centre.service.MessageService;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * For support-service (B9 facilitator groups): a facilitator's message to students of one centre is sent and kept exactly like a
 * coordinator's (CD-08), so there is one place for messages and their delivery. support-service has already checked that the
 * facilitator looks after these students; the same "students of this centre" check still applies here.
 */
@RestController
@RequestMapping("/internal/centre")
public class MessageInternalController {
    private final CentreAccess access;
    private final MessageService messages;

    public MessageInternalController(CentreAccess access, MessageService messages) {
        this.access = access;
        this.messages = messages;
    }

    public record Sender(UUID userId, String name, String role) {}

    public record StudentsMessageIn(List<UUID> studentIds, String subject, String body, Sender sender) {}

    @PostMapping("/centres/{centreId}/messages")
    public ResponseEntity<Map<String, Object>> toStudents(@PathVariable UUID centreId, @RequestBody StudentsMessageIn in) {
        UUID tenantId = TenantContext.require();
        CentreRef centre = access.find(centreId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that study centre."));
        Role role = senderRole(in.sender());
        AuditService.Actor actor = new AuditService.Actor(in.sender().userId(), tenantId, in.sender().name(), role.name());
        StudentMessageIn message = new StudentMessageIn(new Recipients(in.studentIds(), null), in.subject(), in.body());
        Map<String, Object> sent = messages.toStudents(centre, message, actor, role);
        return ResponseEntity.status(HttpStatus.CREATED).body(sent);
    }

    @GetMapping("/messages/{id}")
    public Map<String, Object> message(@PathVariable UUID id) {
        TenantContext.require();
        CentreMessage message = messages.get(id);
        return messages.detail(message);
    }

    private static Role senderRole(Sender sender) {
        if (sender == null || sender.userId() == null || sender.name() == null || sender.role() == null) {
            throw ApiException.badRequest("invalid", "Say who sends the message.");
        }
        try {
            return Role.valueOf(sender.role());
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("invalid", "Unknown sender role.");
        }
    }
}
