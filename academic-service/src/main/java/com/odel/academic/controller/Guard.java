package com.odel.academic.controller;

import com.odel.common.ApiException;
import com.odel.common.security.Access;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import org.springframework.http.HttpStatus;

/** Who may do what in academic setup. */
final class Guard {
    private Guard() {}

    /** Changes: the ODeL admin. */
    static void write(CurrentUser cu) {
        Access.require(cu, Role.ODEL_ADMIN);
    }

    /**
     * Who teaches and who coordinates: the ODeL admin, and the director too, who reviews the next session's copied staffing
     * in the B11 wizard (its "Fix" links open Staffing); management may look but never change.
     */
    static void staffingWrite(CurrentUser cu) {
        closeWrite(cu);
    }

    /** Setup screens: the ODeL admin and the director. */
    static void read(CurrentUser cu) {
        Access.require(cu, Role.ODEL_ADMIN, Role.ODEL_DIRECTOR);
    }

    /** B11 close and next session: the ODeL director or the ODeL admin; management may look but never change (403 read_only). */
    static void closeWrite(CurrentUser cu) {
        if (cu.activeRole() == Role.MANAGEMENT) {
            throw new ApiException(HttpStatus.FORBIDDEN, "read_only", "Management can view this but not change it.");
        }
        Access.require(cu, Role.ODEL_DIRECTOR, Role.ODEL_ADMIN);
    }

    /** B11 checklists, previews and the wizard's steps: the director, the admin and management (read-only). */
    static void closeRead(CurrentUser cu) {
        Access.require(cu, Role.ODEL_DIRECTOR, Role.ODEL_ADMIN, Role.MANAGEMENT);
    }

    /** Lists other screens need (sessions, structure, courses, centres): any university staff role. */
    static void staff(CurrentUser cu) {
        Access.require(cu, Role.MANAGEMENT, Role.ODEL_DIRECTOR, Role.ODEL_ADMIN, Role.CENTRE_COORDINATOR, Role.LECTURER,
                Role.FACILITATOR, Role.EXAM_OFFICER, Role.HOD, Role.DEAN, Role.REGISTRY, Role.COUNSELLOR, Role.INVIGILATOR);
    }
}
