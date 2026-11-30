package com.odel.support.service;

import com.odel.common.audit.AuditService;
import com.odel.common.security.Role;
import com.odel.support.dto.PeerDtos.StudentRef;

import java.util.Set;
import java.util.UUID;

/**
 * Who is calling, worked out once per request before anything else: the active role, the name and email (from the student record or
 * identity-service), the student record for a student, and the centres a coordinator coordinates.
 */
public record Caller(
        UUID userId,
        UUID tenantId,
        Role role,
        String name,
        String email,
        StudentRef student,
        Set<UUID> centres) {

    public boolean is(Role wanted) {
        return role == wanted;
    }

    public boolean isProvider() {
        return role == Role.SUPER_ADMIN || role == Role.PLATFORM_SUPPORT;
    }

    /** The director and university management read; they never change anything. */
    public boolean readsOnly() {
        return role == Role.ODEL_DIRECTOR || role == Role.MANAGEMENT;
    }

    public AuditService.Actor actor() {
        return new AuditService.Actor(userId, tenantId, name, role.name());
    }
}
