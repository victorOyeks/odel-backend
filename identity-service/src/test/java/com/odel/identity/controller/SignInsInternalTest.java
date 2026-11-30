package com.odel.identity.controller;

import com.odel.common.tenancy.TenantContext;
import com.odel.identity.controller.internal.SignInsInternalController;
import com.odel.identity.entity.User;
import com.odel.identity.repository.StudentUserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

/** GET /internal/students/sign-ins: student accounts with a sign-in only; staff and never-signed-in accounts are left out; needs a university. */
class SignInsInternalTest {
    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    static User user(UUID studentId, Instant last) {
        User u = new User();
        u.setId(UUID.randomUUID());
        u.setStudentId(studentId);
        u.setLastSignInAt(last);
        return u;
    }

    @Test
    void listsStudentsWithASignIn() {
        StudentUserRepository repo = mock(StudentUserRepository.class);
        UUID adeola = UUID.randomUUID();
        Instant at = Instant.parse("2027-02-09T08:14:00Z");
        when(repo.studentsSignedIn()).thenReturn(List.of(user(adeola, at), user(null, at), user(UUID.randomUUID(), null)));
        TenantContext.set(UUID.randomUUID());
        var out = new SignInsInternalController(repo).signIns();
        assertThat(out.items()).hasSize(1);
        assertThat(out.items().get(0).studentId()).isEqualTo(adeola);
        assertThat(out.items().get(0).lastSignInAt()).isEqualTo(at);
    }

    @Test
    void needsAUniversity() {
        StudentUserRepository repo = mock(StudentUserRepository.class);
        assertThatThrownBy(() -> new SignInsInternalController(repo).signIns()).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(repo);
    }
}
