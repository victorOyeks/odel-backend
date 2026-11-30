package com.odel.identity.service;

import com.odel.common.ApiException;
import com.odel.common.PageResponse;
import com.odel.common.audit.AuditService;
import com.odel.common.internal.InternalClient;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import com.odel.identity.dto.SupportViewDtos.Account;
import com.odel.identity.dto.SupportViewDtos.AccountRow;
import com.odel.identity.dto.SupportViewDtos.Accounts;
import com.odel.identity.dto.SupportViewDtos.Activity;
import com.odel.identity.dto.SupportViewDtos.Banner;
import com.odel.identity.dto.SupportViewDtos.RoleView;
import com.odel.identity.dto.SupportViewDtos.StartIn;
import com.odel.identity.dto.SupportViewDtos.University;
import com.odel.identity.dto.SupportViewDtos.View;
import com.odel.identity.dto.SupportViewDtos.ViewRow;
import com.odel.identity.dto.TenantInfo;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * SA-08 support view: the provider looks at one account of any university, read-only, for at most 30 minutes, after giving a reason and
 * the support ticket it is for. It shows the account's details, roles and recent activity, never its screens, and nothing can be changed
 * through it. Starting, every read and ending are written to the audit log under the account's university (so the university sees them
 * on its own trail) as well as the provider's.
 */
@Service
public class SupportViewService {
    private static final ZoneId LAGOS = ZoneId.of("Africa/Lagos");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);

    /** One saved view as read from support_views. */
    record Saved(UUID id, UUID userId, UUID userTenantId, String userName, String reason, String ticket, String startedByName,
                 Instant startedAt, Instant expiresAt, Instant endedAt) {}

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final InternalClient internal;
    private final TransactionTemplate tx;
    private final Clock clock;

    public SupportViewService(JdbcTemplate jdbc, AuditService audit, InternalClient internal, TransactionTemplate tx, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.internal = internal;
        this.tx = tx;
        this.clock = clock;
    }

    /** SA-08 "Find an account": by name, email or matric number across every university (at most 20). */
    public Accounts search(String q) {
        String typed = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        if (typed.length() < 2) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Type at least 2 letters.",
                    Map.of("q", "Type at least 2 letters of the name, email or matric number."));
        }
        String pattern = "%" + typed + "%";
        List<AccountRow> rows = jdbc.query("""
                select id, tenant_id, full_name, email, matric_number, student_id, status from users
                where tenant_id <> ? and (lower(full_name) like ? or lower(email) like ? or lower(coalesce(matric_number, '')) like ?)
                order by full_name limit 20""",
                (row, index) -> accountRow(row),
                TenantContext.PLATFORM_TENANT_ID, pattern, pattern, pattern);
        Map<UUID, String> names = universityNames();
        List<AccountRow> named = new ArrayList<>();
        for (AccountRow row : rows) {
            University university = new University(row.university().id(), names.get(row.university().id()));
            named.add(new AccountRow(row.id(), row.fullName(), row.email(), row.matricNumber(), row.kind(), row.status(), university));
        }
        return new Accounts(named);
    }

    /** SA-08b: starts a view of one account, with a reason and the ticket it is for (both required). */
    public View start(CurrentUser cu, StartIn in) {
        Map<String, String> problems = new HashMap<>();
        if (in == null || in.userId() == null) {
            problems.put("userId", "Choose the account to look at.");
        }
        if (in == null || !SupportViewRules.reasonOk(in.reason())) {
            problems.put("reason", "Say why you need to see this account (at least 10 characters).");
        }
        if (in == null || !SupportViewRules.ticketOk(in.ticket())) {
            problems.put("ticket", "Give the support ticket this is for, for example TK-2047.");
        }
        if (!problems.isEmpty()) {
            String first = problems.containsKey("reason") ? problems.get("reason") : problems.values().iterator().next();
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "reason_required", first, problems);
        }
        Account account = account(in.userId());
        String reason = trim(in.reason(), 500);
        String ticket = trim(in.ticket(), 60);
        Instant now = clock.instant();
        Instant expiresAt = now.plus(Duration.ofMinutes(SupportViewRules.minutes(in.minutes())));
        UUID id = UUID.randomUUID();
        String adminName = name(cu.userId());
        AuditService.Actor actor = actor(cu, adminName);
        tx.executeWithoutResult(status -> {
            jdbc.update("""
                    insert into support_views (id, user_id, user_tenant_id, user_name, reason, ticket, started_by, started_by_name, started_at, expires_at)
                    values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                    id, account.id(), account.university().id(), account.fullName(), reason, ticket, cu.userId(), adminName,
                    Timestamp.from(now), Timestamp.from(expiresAt));
            audit.record(new AuditService.Entry(account.university().id(), actor, "SUPPORT_VIEW_STARTED", "user", account.id(),
                    adminName + " started a read-only support view of " + account.fullName() + " (" + ticket + ")", null,
                    Map.of("supportViewId", id.toString(), "reason", reason, "ticket", ticket, "expiresAt", expiresAt.toString())));
        });
        Saved saved = new Saved(id, account.id(), account.university().id(), account.fullName(), reason, ticket, adminName, now, expiresAt, null);
        return view(saved, account, activity(account.id()), now);
    }

    /** SA-08c: the account and its recent activity while the view is open; an ended view answers 410 view_ended (SA-08d). */
    public View read(CurrentUser cu, UUID id) {
        Saved saved = saved(id);
        Instant now = clock.instant();
        requireOpen(saved, now);
        Account account = account(saved.userId());
        String adminName = name(cu.userId());
        tx.executeWithoutResult(status -> audit.record(new AuditService.Entry(saved.userTenantId(), actor(cu, adminName), "SUPPORT_VIEW_READ",
                "user", saved.userId(), adminName + " looked at " + saved.userName() + "'s account (support view, " + saved.ticket() + ")", null,
                Map.of("supportViewId", id.toString()))));
        return view(saved, account, activity(saved.userId()), now);
    }

    /** "End view": closes it now (audited). Ending an ended view changes nothing. */
    public ViewRow end(CurrentUser cu, UUID id) {
        Saved saved = saved(id);
        Instant now = clock.instant();
        if (!SupportViewRules.status(saved.expiresAt(), saved.endedAt(), now).equals("ACTIVE")) {
            return row(saved, universityNames(), now);
        }
        String adminName = name(cu.userId());
        tx.executeWithoutResult(status -> {
            jdbc.update("update support_views set ended_at = ? where id = ? and ended_at is null", Timestamp.from(now), id);
            audit.record(new AuditService.Entry(saved.userTenantId(), actor(cu, adminName), "SUPPORT_VIEW_ENDED", "user", saved.userId(),
                    adminName + " ended the support view of " + saved.userName(), null, Map.of("supportViewId", id.toString())));
        });
        Saved ended = new Saved(saved.id(), saved.userId(), saved.userTenantId(), saved.userName(), saved.reason(), saved.ticket(),
                saved.startedByName(), saved.startedAt(), saved.expiresAt(), now);
        return row(ended, universityNames(), now);
    }

    /** Past and open views, newest first (optionally of one account). */
    public PageResponse<ViewRow> list(UUID userId, int page, int size) {
        int pageSize = Math.min(Math.max(size, 1), 100);
        int pageNumber = Math.max(page, 0);
        List<Object> args = new ArrayList<>();
        String where = "";
        if (userId != null) {
            where = "where user_id = ?";
            args.add(userId);
        }
        Long total = jdbc.queryForObject("select count(*) from support_views " + where, Long.class, args.toArray());
        args.add(pageSize);
        args.add((long) pageNumber * pageSize);
        List<Saved> found = jdbc.query("select * from support_views " + where + " order by started_at desc limit ? offset ?",
                (row, index) -> saved(row), args.toArray());
        Map<UUID, String> names = universityNames();
        Instant now = clock.instant();
        List<ViewRow> rows = new ArrayList<>();
        for (Saved saved : found) {
            rows.add(row(saved, names, now));
        }
        return new PageResponse<>(rows, pageNumber, pageSize, total == null ? 0 : total);
    }

    /** Dev only: makes a view run out now, so the journey test can see "View ended" without waiting 30 minutes. */
    public void expireNow(UUID id) {
        saved(id);
        jdbc.update("update support_views set expires_at = ? where id = ?", Timestamp.from(clock.instant()), id);
    }

    static void requireOpen(Saved saved, Instant now) {
        String status = SupportViewRules.status(saved.expiresAt(), saved.endedAt(), now);
        if (status.equals("ACTIVE")) {
            return;
        }
        Instant endedAt = status.equals("ENDED") ? saved.endedAt() : saved.expiresAt();
        throw new ApiException(HttpStatus.GONE, "view_ended", "This support view ended at " + time(endedAt)
                + ". Start a new one with a reason if you still need to look.");
    }

    private View view(Saved saved, Account account, List<Activity> activity, Instant now) {
        long left = SupportViewRules.minutesLeft(saved.expiresAt(), now);
        String text = "Support view of " + account.fullName() + " · read-only · ends " + time(saved.expiresAt()) + " · every view is logged";
        Banner banner = new Banner(text, saved.expiresAt(), time(saved.expiresAt()), left);
        String status = SupportViewRules.status(saved.expiresAt(), saved.endedAt(), now);
        return new View(
                saved.id(),
                status,
                saved.reason(),
                saved.ticket(),
                saved.startedByName(),
                saved.startedAt(),
                saved.expiresAt(),
                saved.endedAt(),
                banner,
                account,
                activity);
    }

    private ViewRow row(Saved saved, Map<UUID, String> names, Instant now) {
        University university = new University(saved.userTenantId(), names.get(saved.userTenantId()));
        String status = SupportViewRules.status(saved.expiresAt(), saved.endedAt(), now);
        return new ViewRow(
                saved.id(),
                saved.userId(),
                saved.userName(),
                university,
                saved.reason(),
                saved.ticket(),
                saved.startedByName(),
                saved.startedAt(),
                saved.expiresAt(),
                saved.endedAt(),
                status);
    }

    private Account account(UUID userId) {
        List<Account> found = jdbc.query("""
                select id, tenant_id, full_name, email, matric_number, student_id, status, last_sign_in_at, mfa_enabled_at,
                       locked_until, consent_at, created_at
                from users where id = ? and tenant_id <> ?""",
                (row, index) -> accountDetail(row),
                userId, TenantContext.PLATFORM_TENANT_ID);
        if (found.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that account.");
        }
        Account account = found.get(0);
        List<RoleView> roles = jdbc.query("select role, scope_label from role_assignments where user_id = ? order by created_at",
                (row, index) -> roleView(row.getString(1), row.getString(2)), userId);
        String universityName = universityNames().get(account.university().id());
        return new Account(
                account.id(),
                account.fullName(),
                account.email(),
                account.matricNumber(),
                account.kind(),
                account.status(),
                new University(account.university().id(), universityName),
                roles,
                account.lastSignInAt(),
                account.twoStepSetUp(),
                account.lockedNow(),
                account.consentAt(),
                account.createdAt());
    }

    static RoleView roleView(String role, String scope) {
        String label = role;
        try {
            label = Role.valueOf(role).label();
        } catch (IllegalArgumentException ignored) {
            // A role this build does not know keeps its code as the label.
        }
        return new RoleView(role, label, scope);
    }

    private List<Activity> activity(UUID userId) {
        return jdbc.query("select created_at, action, summary from app.audit_log where actor_user_id = ? order by created_at desc limit 20",
                (row, index) -> new Activity(row.getTimestamp(1).toInstant(), row.getString(2), row.getString(3)), userId);
    }

    private AccountRow accountRow(ResultSet row) throws SQLException {
        String kind = row.getObject("student_id") == null ? "STAFF" : "STUDENT";
        University university = new University(row.getObject("tenant_id", UUID.class), null);
        return new AccountRow(
                row.getObject("id", UUID.class),
                row.getString("full_name"),
                row.getString("email"),
                row.getString("matric_number"),
                kind,
                row.getString("status"),
                university);
    }

    private Account accountDetail(ResultSet row) throws SQLException {
        String kind = row.getObject("student_id") == null ? "STAFF" : "STUDENT";
        Timestamp lockedUntil = row.getTimestamp("locked_until");
        boolean locked = lockedUntil != null && lockedUntil.toInstant().isAfter(clock.instant());
        return new Account(
                row.getObject("id", UUID.class),
                row.getString("full_name"),
                row.getString("email"),
                row.getString("matric_number"),
                kind,
                row.getString("status"),
                new University(row.getObject("tenant_id", UUID.class), null),
                List.of(),
                instant(row.getTimestamp("last_sign_in_at")),
                row.getTimestamp("mfa_enabled_at") != null,
                locked,
                instant(row.getTimestamp("consent_at")),
                instant(row.getTimestamp("created_at")));
    }

    private Saved saved(UUID id) {
        List<Saved> found = jdbc.query("select * from support_views where id = ?", (row, index) -> saved(row), id);
        if (found.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that support view.");
        }
        return found.get(0);
    }

    private static Saved saved(ResultSet row) throws SQLException {
        return new Saved(
                row.getObject("id", UUID.class),
                row.getObject("user_id", UUID.class),
                row.getObject("user_tenant_id", UUID.class),
                row.getString("user_name"),
                row.getString("reason"),
                row.getString("ticket"),
                row.getString("started_by_name"),
                row.getTimestamp("started_at").toInstant(),
                row.getTimestamp("expires_at").toInstant(),
                instant(row.getTimestamp("ended_at")));
    }

    /** Every university's name, in one call to tenant-service. */
    private Map<UUID, String> universityNames() {
        Map<UUID, String> names = new HashMap<>();
        try {
            TenantInfo[] universities = internal.get(InternalClient.Service.TENANT, "/internal/tenants", TenantInfo[].class);
            if (universities == null) {
                return names;
            }
            for (TenantInfo university : universities) {
                names.put(university.id(), university.name());
            }
        } catch (RuntimeException e) {
            // Names are a nicety: the view still opens without them.
        }
        return names;
    }

    private String name(UUID userId) {
        List<String> names = jdbc.query("select full_name from users where id = ?", (row, index) -> row.getString(1), userId);
        if (names.isEmpty()) {
            return "Platform admin";
        }
        return names.get(0);
    }

    private static AuditService.Actor actor(CurrentUser cu, String name) {
        String role = cu.activeRole() == null ? null : cu.activeRole().name();
        return new AuditService.Actor(cu.userId(), cu.tenantId(), name, role);
    }

    static String time(Instant at) {
        return TIME.format(at.atZone(LAGOS)).toLowerCase(Locale.ROOT);
    }

    private static Instant instant(Timestamp timestamp) {
        if (timestamp == null) {
            return null;
        }
        return timestamp.toInstant();
    }

    private static String trim(String text, int max) {
        String trimmed = text.trim();
        if (trimmed.length() > max) {
            return trimmed.substring(0, max);
        }
        return trimmed;
    }
}
