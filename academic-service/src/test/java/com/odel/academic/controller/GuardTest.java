package com.odel.academic.controller;

import com.odel.common.ApiException;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** B11 roles: the director or admin close and start; management only looks (read_only); everyone else is refused. */
class GuardTest {
    CurrentUser as(Role role) {
        CurrentUser user = mock(CurrentUser.class);
        when(user.activeRole()).thenReturn(role);
        return user;
    }

    @Test
    void theDirectorAndTheAdminMayCloseAndStart() {
        assertThatCode(() -> Guard.closeWrite(as(Role.ODEL_DIRECTOR))).doesNotThrowAnyException();
        assertThatCode(() -> Guard.closeWrite(as(Role.ODEL_ADMIN))).doesNotThrowAnyException();
    }

    @Test
    void managementIsReadOnly() {
        assertThatCode(() -> Guard.closeRead(as(Role.MANAGEMENT))).doesNotThrowAnyException();
        assertThatThrownBy(() -> Guard.closeWrite(as(Role.MANAGEMENT)))
                .isInstanceOfSatisfying(ApiException.class, e -> org.assertj.core.api.Assertions.assertThat(e.code()).isEqualTo("read_only"));
    }

    @Test
    void lecturersCoordinatorsAndStudentsAreRefused() {
        for (Role role : new Role[]{Role.LECTURER, Role.CENTRE_COORDINATOR, Role.HOD, Role.STUDENT}) {
            assertThatThrownBy(() -> Guard.closeWrite(as(role))).isInstanceOf(ApiException.class);
            assertThatThrownBy(() -> Guard.closeRead(as(role))).isInstanceOf(ApiException.class);
        }
    }
}
