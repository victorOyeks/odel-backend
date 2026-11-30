package com.odel.notification.controller;

import com.odel.common.ApiException;
import com.odel.common.PageResponse;
import com.odel.common.audit.AuditService;
import com.odel.common.internal.InternalClient;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.CurrentUserArg;
import com.odel.common.security.Role;
import com.odel.notification.dto.TemplateDtos.*;
import com.odel.notification.service.TemplateEditor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.Locale;
import java.util.Map;

/**
 * The template editor (NT-01, NT-02): the ODeL admin edits the university's email and bell templates; the director and university
 * management may look (any change → 403 read_only).
 */
@RestController
@RequestMapping("/api/v1/notifications/templates")
public class TemplateController {
    private final TemplateEditor editor;
    private final InternalClient internal;

    public TemplateController(TemplateEditor editor, InternalClient internal) {
        this.editor = editor;
        this.internal = internal;
    }

    @GetMapping
    public PageResponse<TemplateRow> list(CurrentUserArg.Holder cu,
                                          @RequestParam(required = false) String q,
                                          @RequestParam(required = false) String category,
                                          @RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "25") int size) {
        requireReader(cu.user());
        return editor.list(q, category, page, size);
    }

    @GetMapping("/{key}")
    public TemplateView get(CurrentUserArg.Holder cu, @PathVariable String key) {
        requireReader(cu.user());
        return editor.get(key);
    }

    @PutMapping("/{key}/{channel}")
    public TemplateView save(CurrentUserArg.Holder cu, @PathVariable String key, @PathVariable String channel, @RequestBody TemplateIn in) {
        requireEditor(cu.user());
        AuditService.Actor actor = actor(cu.user());
        return editor.save(key, channel.toUpperCase(Locale.ROOT), in, actor);
    }

    @PostMapping("/{key}/{channel}/preview")
    public Preview preview(CurrentUserArg.Holder cu, @PathVariable String key, @PathVariable String channel, @RequestBody TemplateIn in) {
        requireReader(cu.user());
        return editor.preview(key, channel.toUpperCase(Locale.ROOT), in);
    }

    @DeleteMapping("/{key}/{channel}")
    public TemplateView reset(CurrentUserArg.Holder cu, @PathVariable String key, @PathVariable String channel) {
        requireEditor(cu.user());
        AuditService.Actor actor = actor(cu.user());
        return editor.reset(key, channel.toUpperCase(Locale.ROOT), actor);
    }

    private static void requireReader(CurrentUser user) {
        Role role = user.activeRole();
        if (role != Role.ODEL_ADMIN && role != Role.ODEL_DIRECTOR && role != Role.MANAGEMENT) {
            throw ApiException.forbidden();
        }
    }

    private static void requireEditor(CurrentUser user) {
        requireReader(user);
        if (user.activeRole() != Role.ODEL_ADMIN) {
            throw new ApiException(HttpStatus.FORBIDDEN, "read_only", "You can view this but not change it.");
        }
    }

    /** Who made the change, for the audit log (the name from identity-service; read before any transaction opens). */
    private AuditService.Actor actor(CurrentUser user) {
        String name = "ODeL admin";
        try {
            Map<?, ?> found = internal.get(InternalClient.Service.IDENTITY, "/internal/users/" + user.userId(), Map.class);
            if (found != null && found.get("fullName") != null) {
                name = String.valueOf(found.get("fullName"));
            }
        } catch (RuntimeException e) {
            // The change still goes through; the audit row says "ODeL admin".
        }
        return new AuditService.Actor(user.userId(), user.tenantId(), name, user.activeRole().name());
    }
}
