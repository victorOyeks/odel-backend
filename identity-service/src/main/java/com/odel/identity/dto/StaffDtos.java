package com.odel.identity.dto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** What identity-service answers other services about staff (/internal/staff). */
public final class StaffDtos {
    private StaffDtos() {}

    public record StaffRole(String role, String scopeType, UUID scopeId, String scopeLabel) {}

    public record StaffMember(UUID id, String fullName, String email, String status, List<StaffRole> roles) {}

    public record StaffSummary(long total, long invited, long active, long suspended, Map<String, Long> byRole) {}

    // ---- Centre coordinators, kept in step with academic-service's staffing

    public record ActorIn(UUID userId, String name, String role) {}

    public record CentreLabel(UUID id, String label) {}

    /** A person's Centre coordinator roles as they must be: one per centre they coordinate. */
    public record CoordinatorRoles(UUID userId, List<CentreLabel> centres) {}

    /** academic-service's answer; applied=false: no session to staff yet, so the roles stay as asked. */
    public record CoordinatorMirror(boolean applied, List<CoordinatorRoles> items) {}

    public record CoordinatorSyncIn(List<CoordinatorRoles> items, ActorIn actor) {}

    public record CoordinatorSetIn(String fullName, List<UUID> centreIds, ActorIn actor, Boolean sendNotice) {}

    /** From academic-service. */
    public record Scope(String scopeType, UUID id, String label) {}

    /** From tenant-service. */
    /** staffSignInHow: "Sign in with your Microsoft work account (your @wesleyuni.edu.ng address)". */
    public record TenantLook(UUID id, String name, String shortName, String staffEmailDomain, String staffSignIn, String staffSignInHow,
                             String primaryColor, String portalUrl) {
        public com.odel.common.security.StaffSignIn method() {
            return com.odel.common.security.StaffSignIn.orGoogle(staffSignIn);
        }

        public String signInHow() {
            return staffSignInHow != null ? staffSignInHow : method().how(staffEmailDomain);
        }
    }
}
