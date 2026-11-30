package com.odel.identity.controller.internal;

import com.odel.common.tenancy.TenantContext;
import com.odel.identity.entity.User;
import com.odel.identity.repository.StudentUserRepository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * reporting-service (B7): each student's last sign-in, one of the four kinds of activity behind "inactive for 14 days". Read only;
 * X-Internal-Key; the university in X-Odel-Tenant-Id (the query is filtered to it like every tenant-scoped query).
 */
@RestController
@RequestMapping("/internal/students")
public class SignInsInternalController {
    private final StudentUserRepository users;

    public SignInsInternalController(StudentUserRepository users) {
        this.users = users;
    }

    public record SignIn(UUID studentId, UUID userId, Instant lastSignInAt) {}

    public record SignIns(List<SignIn> items) {}

    @GetMapping("/sign-ins")
    @Transactional(readOnly = true)
    public SignIns signIns() {
        TenantContext.require();
        return of(users.studentsSignedIn());
    }

    static SignIns of(List<User> list) {
        return new SignIns(list.stream().filter(u -> u.getStudentId() != null && u.getLastSignInAt() != null)
                .map(u -> new SignIn(u.getStudentId(), u.getId(), u.getLastSignInAt())).toList());
    }
}
