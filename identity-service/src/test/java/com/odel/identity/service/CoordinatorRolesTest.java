package com.odel.identity.service;

import com.odel.common.security.Role;
import com.odel.common.security.ScopeType;
import com.odel.identity.dto.SessionView;
import com.odel.identity.entity.RoleAssignment;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** A coordinator of two centres has one Centre coordinator choice at sign-in, naming both centres. */
class CoordinatorRolesTest {
    static RoleAssignment role(Role r, ScopeType t, String label) {
        RoleAssignment a = new RoleAssignment();
        a.setId(UUID.randomUUID());
        a.setRole(r);
        a.setScopeType(t);
        a.setScopeId(t == ScopeType.UNIVERSITY ? null : UUID.randomUUID());
        a.setScopeLabel(label);
        return a;
    }

    @Test
    void twoCentresAreOneChoice() {
        RoleAssignment akure = role(Role.CENTRE_COORDINATOR, ScopeType.CENTRE, "Akure Study Centre");
        RoleAssignment lagos = role(Role.CENTRE_COORDINATOR, ScopeType.CENTRE, "Lagos (Ikeja) Study Centre");
        assertThat(SignInService.choices(List.of(akure, lagos))).isEqualTo(1);
        List<SessionView.RoleView> v = SignInService.collapse(List.of(akure, lagos), lagos.getId(), "Wesley University");
        assertThat(v).hasSize(1);
        assertThat(v.get(0).id()).as("the active one").isEqualTo(lagos.getId());
        assertThat(v.get(0).scopeLabel()).isEqualTo("Akure Study Centre · Lagos (Ikeja) Study Centre");
    }

    @Test
    void otherRolesStaySeparate() {
        RoleAssignment lect = role(Role.LECTURER, ScopeType.UNIVERSITY, "Wesley University");
        RoleAssignment akure = role(Role.CENTRE_COORDINATOR, ScopeType.CENTRE, "Akure Study Centre");
        assertThat(SignInService.choices(List.of(lect, akure))).isEqualTo(2);
        List<SessionView.RoleView> v = SignInService.collapse(List.of(lect, akure), null, "Wesley University");
        assertThat(v).extracting(SessionView.RoleView::scopeLabel).containsExactly("Whole university", "Akure Study Centre");
        assertThat(v.get(1).id()).isEqualTo(akure.getId());
        assertThat(v.get(1).scopeId()).isEqualTo(akure.getScopeId());
    }
}
