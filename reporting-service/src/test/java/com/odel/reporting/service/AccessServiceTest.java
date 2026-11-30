package com.odel.reporting.service;

import com.odel.common.ApiException;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.security.SessionData;
import com.odel.reporting.client.PeerClient;
import com.odel.reporting.dto.PeerDtos.CentreCoordinator;
import com.odel.reporting.dto.PeerDtos.Coordinators;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

/** Role scope: a coordinator sees exactly her centres (staffing), management reads everything and writes nothing, other roles nothing. */
class AccessServiceTest {
    final PeerClient peers = mock(PeerClient.class);
    final AccessService access = new AccessService(peers);
    final UUID akure = UUID.randomUUID(), lagos = UUID.randomUUID(), ondo = UUID.randomUUID(), ade = UUID.randomUUID();

    static CurrentUser user(UUID id, Role role) {
        SessionData d = new SessionData();
        d.userId = id;
        d.tenantId = UUID.randomUUID();
        return new CurrentUser("k", d, role, List.of());
    }

    void staffing(CentreCoordinator... items) {
        when(peers.coordinatorsNow()).thenReturn(new Coordinators(null, List.of(items)));
    }

    static String code(Runnable r) {
        try {
            r.run();
            return "ok";
        } catch (ApiException e) {
            return e.status().value() + " " + e.code();
        }
    }

    @Test
    void coordinatorSeesExactlyHerCentres() {
        staffing(new CentreCoordinator(akure, "AKR", "Akure Study Centre", ade), new CentreCoordinator(lagos, "LAG", "Lagos (Ikeja)", ade),
                new CentreCoordinator(ondo, "OND", "Ondo", UUID.randomUUID()));
        CurrentUser cu = user(ade, Role.CENTRE_COORDINATOR);
        AccessService.Scope s = access.scope(cu);
        assertThat(s.wide()).isFalse();
        assertThat(s.centreIds()).containsExactly(akure, lagos);
        assertThat(code(() -> access.requireCentre(cu, lagos))).isEqualTo("ok");
        assertThat(code(() -> access.requireCentre(cu, ondo))).isEqualTo("403 not_your_centre");
        assertThat(code(() -> access.requireWide(cu))).isEqualTo("403 not_your_centre");
    }

    @Test
    void coordinatorWithNoCentreThisSession() {
        staffing(new CentreCoordinator(ondo, "OND", "Ondo", UUID.randomUUID()));
        assertThat(code(() -> access.scope(user(ade, Role.CENTRE_COORDINATOR)))).isEqualTo("403 no_centre");
    }

    @Test
    void directorAdminAndManagementSeeEverything() {
        for (Role r : List.of(Role.ODEL_DIRECTOR, Role.ODEL_ADMIN, Role.MANAGEMENT)) {
            AccessService.Scope s = access.scope(user(UUID.randomUUID(), r));
            assertThat(s.wide()).isTrue();
            assertThat(s.sees(ondo)).isTrue();
        }
        verifyNoInteractions(peers);
    }

    @Test
    void otherRolesSeeNothing() {
        for (Role r : List.of(Role.LECTURER, Role.HOD, Role.STUDENT, Role.INVIGILATOR, Role.FACILITATOR)) {
            assertThat(code(() -> access.scope(user(UUID.randomUUID(), r)))).isEqualTo("403 forbidden");
        }
    }

    @Test
    void theAdminAndTheDirectorRefreshNowManagementIsReadOnly() {
        assertThat(code(() -> access.requireRefresh(user(UUID.randomUUID(), Role.ODEL_ADMIN)))).isEqualTo("ok");
        assertThat(code(() -> access.requireRefresh(user(UUID.randomUUID(), Role.ODEL_DIRECTOR)))).isEqualTo("ok");
        assertThat(code(() -> access.requireRefresh(user(UUID.randomUUID(), Role.MANAGEMENT)))).isEqualTo("403 read_only");
        for (Role r : List.of(Role.CENTRE_COORDINATOR, Role.LECTURER, Role.HOD, Role.STUDENT)) {
            assertThat(code(() -> access.requireRefresh(user(UUID.randomUUID(), r)))).isEqualTo("403 forbidden");
        }
    }

    @Test
    void onlyTheOdelAdminWritesAndManagementIsToldItIsReadOnly() {
        assertThat(code(() -> access.requireAdminWrite(user(UUID.randomUUID(), Role.ODEL_ADMIN)))).isEqualTo("ok");
        assertThat(code(() -> access.requireAdminWrite(user(UUID.randomUUID(), Role.MANAGEMENT)))).isEqualTo("403 read_only");
        assertThat(code(() -> access.requireAdminWrite(user(UUID.randomUUID(), Role.ODEL_DIRECTOR)))).isEqualTo("403 forbidden");
        assertThat(code(() -> access.requireAdminWrite(user(UUID.randomUUID(), Role.CENTRE_COORDINATOR)))).isEqualTo("403 forbidden");
    }
}
