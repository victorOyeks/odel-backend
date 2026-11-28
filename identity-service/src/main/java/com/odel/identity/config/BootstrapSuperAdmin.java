package com.odel.identity.config;

import com.odel.identity.entity.User;
import com.odel.identity.entity.RoleAssignment;
import com.odel.identity.repository.UserRepository;
import com.odel.identity.repository.RoleAssignmentRepository;

import com.odel.common.*;
import com.odel.common.tenancy.*;
import com.odel.common.security.*;
import com.odel.common.audit.*;
import com.odel.common.files.*;

import com.odel.common.OdelProperties;
import com.odel.common.tenancy.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/**
 * On an empty platform, creates the first platform admin from ODEL_BOOTSTRAP_SUPER_ADMIN_EMAIL and emails them an invitation
 * to the provider console: a link to "Set your password" (a code to the address, a new password), then the authenticator
 * set-up. This is the only way a platform team member is created (the console has no team screen yet).
 */
@Component
public class BootstrapSuperAdmin implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(BootstrapSuperAdmin.class);
    private final OdelProperties props;
    private final UserRepository users;
    private final RoleAssignmentRepository roles;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final com.odel.identity.service.ConsoleAuthService console;
    private final com.odel.common.internal.InternalClient internal;

    public BootstrapSuperAdmin(OdelProperties props, UserRepository users, RoleAssignmentRepository roles,
                               TransactionTemplate tx, Clock clock, com.odel.identity.service.ConsoleAuthService console,
                               com.odel.common.internal.InternalClient internal) {
        this.console = console;
        this.internal = internal;
        this.props = props;
        this.users = users;
        this.roles = roles;
        this.tx = tx;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        String email = props.bootstrap().superAdminEmail();
        if (email == null || email.isBlank()) return;
        User invited = TenantContext.runAs(TenantContext.PLATFORM_TENANT_ID, () -> tx.execute(s -> {
            if (roles.existsByRole(Role.SUPER_ADMIN)) return null;
            Instant now = clock.instant();
            User u = users.findByEmail(email).orElseGet(() -> {
                User n = new User();
                n.setId(UUID.randomUUID());
                n.setEmail(email.trim().toLowerCase());
                n.setFullName(props.bootstrap().superAdminName());
                n.setAuthType(User.AuthType.GOOGLE);
                n.setStatus(User.Status.INVITED);
                n.setInvitedAt(now);
                n.setCreatedAt(now);
                n.setUpdatedAt(now);
                return users.save(n);
            });
            RoleAssignment r = new RoleAssignment();
            r.setId(UUID.randomUUID());
            r.setUserId(u.getId());
            r.setRole(Role.SUPER_ADMIN);
            r.setScopeType(ScopeType.PLATFORM);
            r.setScopeLabel("ODeL Platform");
            r.setCreatedAt(now);
            roles.save(r);
            log.info("Created the first platform admin {}", u.getEmail());
            return u;
        }));
        if (invited != null) invite(invited);
    }

    /**
     * The invitation, sent in the background: at start-up notification-service may not be up yet, so it is tried for about two
     * minutes. If it never goes, the admin can still open the console and choose "Forgot password?" with the same address.
     */
    private void invite(User u) {
        Thread t = new Thread(() -> {
            java.util.Map<String, Object> vars = java.util.Map.of("fullName", u.getFullName(), "roleLabel", Role.SUPER_ADMIN.label(),
                    "setPasswordUrl", console.setPasswordLink(u.getEmail()), "signInUrl", console.consoleUrl() + "/sign-in");
            java.util.Map<String, Object> msg = java.util.Map.of("userId", u.getId(), "email", u.getEmail(), "templateKey", "console.invitation",
                    "vars", vars, "tenant", java.util.Map.of("name", "ODeL", "shortName", "ODeL", "primaryColor", "#1A2368"));
            for (int i = 0; i < 24; i++) {
                try {
                    TenantContext.runAs(TenantContext.PLATFORM_TENANT_ID, () -> internal.post(com.odel.common.internal.InternalClient.Service.NOTIFICATION,
                            "/internal/messages", msg, java.util.Map.class));
                    log.info("Emailed the console invitation to {}", u.getEmail());
                    return;
                } catch (Exception e) {
                    try { Thread.sleep(5_000); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); return; }
                }
            }
            log.warn("Could not email the console invitation to {}; they can use Forgot password? on the console sign-in page", u.getEmail());
        }, "console-invitation");
        t.setDaemon(true);
        t.start();
    }
}
