package com.odel.support.controller;

import com.odel.common.PageResponse;
import com.odel.common.security.CurrentUserArg;
import com.odel.support.dto.GroupDtos.*;
import com.odel.support.service.Callers;
import com.odel.support.service.GroupService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

/** The facilitator's groups: students, the inactive ones, one-click messages and what was sent (FG-01 … FG-04). */
@RestController
@RequestMapping("/api/v1/support/groups")
public class GroupController {
    private final Callers callers;
    private final GroupService groups;

    public GroupController(Callers callers, GroupService groups) {
        this.callers = callers;
        this.groups = groups;
    }

    @GetMapping
    public Groups mine(CurrentUserArg.Holder cu) {
        return groups.myGroups(callers.of(cu.user()));
    }

    @GetMapping("/messages")
    public PageResponse<SentRow> sent(CurrentUserArg.Holder cu,
                                      @RequestParam(defaultValue = "0") int page,
                                      @RequestParam(defaultValue = "20") int size) {
        return groups.sentMessages(callers.of(cu.user()), page, size);
    }

    @GetMapping("/messages/{id}")
    public Map<String, Object> sentOne(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return groups.sentMessage(callers.of(cu.user()), id);
    }

    @GetMapping("/{courseId}/centres/{centreId}/students")
    public Members students(CurrentUserArg.Holder cu, @PathVariable UUID courseId, @PathVariable UUID centreId,
                            @RequestParam(required = false) String activity,
                            @RequestParam(required = false) String q,
                            @RequestParam(defaultValue = "0") int page,
                            @RequestParam(defaultValue = "25") int size) {
        return groups.members(callers.of(cu.user()), courseId, centreId, activity, q, page, size);
    }

    @PostMapping("/{courseId}/centres/{centreId}/messages")
    public ResponseEntity<Map<String, Object>> message(CurrentUserArg.Holder cu, @PathVariable UUID courseId, @PathVariable UUID centreId,
                                                       @RequestBody MessageIn in) {
        Map<String, Object> sent = groups.message(callers.of(cu.user()), courseId, centreId, in);
        return ResponseEntity.status(HttpStatus.CREATED).body(sent);
    }
}
