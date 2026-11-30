package com.odel.tenant.controller;

import com.odel.tenant.dto.PlatformDtos;

import com.odel.tenant.dto.PlatformDtos.*;

import com.odel.tenant.service.TenantSetupService;
import com.odel.tenant.service.CustomDomainService;
import com.odel.tenant.service.Contrast;

import com.odel.common.*;
import com.odel.common.tenancy.*;
import com.odel.common.security.*;
import com.odel.common.audit.*;
import com.odel.common.files.*;

import com.odel.common.audit.AuditService;
import com.odel.common.ApiException;
import com.odel.common.PageResponse;
import com.odel.common.files.StorageService;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.CurrentUserArg;
import com.odel.tenant.controller.PublicContextController;
import com.odel.tenant.entity.Tenant;
import com.odel.common.tenancy.TenantContext;
import com.odel.tenant.repository.TenantRepository;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.odel.common.internal.InternalClient;

/** Provider console (role SUPER_ADMIN on the console host): universities and the platform audit trail. */
@RestController
@RequestMapping("/api/v1/platform")
public class PlatformController {
    private static final long MAX_LOGO_BYTES = 2 * 1024 * 1024;

    private final TenantRepository tenants;
    private final TenantSetupService setup;
    private final StorageService storage;
    private final PublicContextController branding;
    private final JdbcTemplate jdbc;
    private final InternalClient internal;
    private final CustomDomainService domains;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final com.odel.common.OdelProperties props;

    public PlatformController(TenantRepository tenants, TenantSetupService setup, StorageService storage,
                              PublicContextController branding, JdbcTemplate jdbc, TransactionTemplate tx, Clock clock, InternalClient internal,
                              @org.springframework.context.annotation.Lazy CustomDomainService domains, com.odel.common.OdelProperties props) {
        this.props = props;
        this.domains = domains;
        this.internal = internal;
        this.tenants = tenants;
        this.setup = setup;
        this.storage = storage;
        this.branding = branding;
        this.jdbc = jdbc;
        this.tx = tx;
        this.clock = clock;
    }

    /** SA-01: universities, newest first, with a search on name, short name or slug and a status filter (paged). */
    @GetMapping("/tenants")
    public com.odel.tenant.dto.OperationsDtos.UniversityPage list(@RequestParam(required = false) String q,
                                                                  @RequestParam(required = false) String status,
                                                                  @RequestParam(defaultValue = "0") int page,
                                                                  @RequestParam(defaultValue = "25") int size) {
        int pageSize = Math.min(Math.max(size, 1), 100);
        int pageNumber = Math.max(page, 0);
        String pattern = "%" + (q == null ? "" : q.trim().toLowerCase(java.util.Locale.ROOT)) + "%";
        List<Tenant.Status> statuses = statuses(status);
        var found = tenants.search(pattern, statuses, org.springframework.data.domain.PageRequest.of(pageNumber, pageSize));
        List<TenantRow> rows = new ArrayList<>();
        // One identity call per row for the first admin: a page holds at most 100 universities.
        for (Tenant t : found.getContent()) {
            rows.add(new TenantRow(t.getId(), t.getName(), t.getShortName(), t.getSlug(), t.getWebAddress(), t.getStatus().name(),
                    0, 0, t.getCreatedAt(), admin(t)));
        }
        Map<String, Long> counts = new java.util.LinkedHashMap<>();
        for (Tenant.Status s : Tenant.Status.values()) {
            counts.put(s.name(), 0L);
        }
        for (Object[] row : tenants.countByStatus()) {
            counts.put(((Tenant.Status) row[0]).name(), (Long) row[1]);
        }
        return new com.odel.tenant.dto.OperationsDtos.UniversityPage(rows, pageNumber, pageSize, found.getTotalElements(), counts);
    }

    static List<Tenant.Status> statuses(String status) {
        if (status == null || status.isBlank() || status.equalsIgnoreCase("ALL")) {
            return List.of(Tenant.Status.values());
        }
        try {
            return List.of(Tenant.Status.valueOf(status.trim().toUpperCase(java.util.Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose a status: SETTING_UP, LIVE or SUSPENDED.",
                    Map.of("status", "Choose SETTING_UP, LIVE or SUSPENDED."));
        }
    }

    @GetMapping("/tenants/address-available")
    public Map<String, PlatformDtos.Availability> available(@RequestParam(required = false) String webAddress,
                                                                  @RequestParam(required = false) String slug,
                                                                  @RequestParam(required = false) String name) {
        return setup.availability(webAddress, slug, name);
    }

    @PostMapping("/tenants")
    public ResponseEntity<TenantDetail> create(CurrentUserArg.Holder cu, @RequestBody PlatformDtos.NewUniversity body) {
        if (body.branding() != null && body.branding().logoKey() != null) {
            var size = storage.size(body.branding().logoKey());
            if (size.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "The logo did not upload.", Map.of("logoKey", "Upload the logo again."));
            if (size.getAsLong() > MAX_LOGO_BYTES) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "The logo is too large.", Map.of("logoKey", "Use a file under 2 MB."));
        }
        Tenant t = setup.create(body, actor(cu.user()));
        return ResponseEntity.status(HttpStatus.CREATED).body(detail(t));
    }

    @GetMapping("/tenants/{id}")
    public TenantDetail get(@PathVariable UUID id) {
        return detail(tenants.findById(id).filter(t -> !t.isPlatform()).orElseThrow(ApiException::notFound));
    }

    @PatchMapping("/tenants/{id}")
    public TenantDetail update(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody PlatformDtos.Changes body) {
        if (body.branding() != null && body.branding().logoKey() != null && !body.branding().logoKey().isEmpty()) {
            var size = storage.size(body.branding().logoKey());
            if (size.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "The logo did not upload.", Map.of("logoKey", "Upload the logo again."));
            if (size.getAsLong() > MAX_LOGO_BYTES) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "The logo is too large.", Map.of("logoKey", "Use a file under 2 MB."));
        }
        return detail(setup.update(id, body, actor(cu.user())));
    }

    /** "Check now" on the university page: looks the own domain up straight away instead of waiting for the 5-minute check. */
    @PostMapping("/tenants/{id}/custom-domain/check")
    public TenantDetail checkDomain(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return detail(domains.check(id, actor(cu.user())));
    }

    @PostMapping("/tenants/{id}/resend-invitation")
    public ResponseEntity<Void> resend(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        setup.resendInvitation(id, actor(cu.user()));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/logo-uploads")
    public Map<String, Object> logoUpload(@RequestBody LogoUploadRequest body) {
        String ext = switch (body.contentType() == null ? "" : body.contentType()) {
            case "image/svg+xml" -> "svg";
            case "image/png" -> "png";
            default -> throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Use an SVG or PNG logo.", Map.of("file", "Use an SVG or PNG logo."));
        };
        if (body.size() == null || body.size() <= 0 || body.size() > MAX_LOGO_BYTES) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "The logo must be under 2 MB.", Map.of("file", "Use a file under 2 MB."));
        }
        String key = "logos/" + UUID.randomUUID() + "." + ext;
        Duration ttl = Duration.ofMinutes(15);
        return Map.of("key", key, "uploadUrl", storage.presignPut(key, ttl), "method", "PUT",
                "headers", Map.of("Content-Type", body.contentType()), "expiresAt", clock.instant().plus(ttl));
    }

    @GetMapping("/logo-uploads/preview")
    public Map<String, String> logoPreview(@RequestParam String key) {
        if (!key.matches("logos/[a-f0-9-]{36}\\.(svg|png)")) throw ApiException.notFound();
        return Map.of("url", storage.presignGet(key, Duration.ofMinutes(30)));
    }

    @GetMapping("/audit")
    public PageResponse<AuditRow> audit(@RequestParam(required = false) UUID tenantId, @RequestParam(defaultValue = "0") int page,
                                        @RequestParam(defaultValue = "50") int size) {
        int s = Math.min(Math.max(size, 1), 200), p = Math.max(page, 0);
        List<Object> args = new ArrayList<>();
        String where = "";
        if (tenantId != null) { where = "where a.tenant_id = ?"; args.add(tenantId); }
        Long total = jdbc.queryForObject("select count(*) from app.audit_log a " + where, Long.class, args.toArray());
        args.add(s);
        args.add((long) p * s);
        List<AuditRow> rows = jdbc.query("""
                select a.id, a.created_at, a.actor_name, a.actor_role, a.action, a.summary, a.tenant_id, t.name, a.ip
                from app.audit_log a join tenants t on t.id = a.tenant_id %s order by a.created_at desc limit ? offset ?""".formatted(where),
                (rs, i) -> new AuditRow(rs.getObject(1, UUID.class), rs.getTimestamp(2).toInstant(),
                        nullSafe("fullName", rs.getString(3), "role", rs.getString(4)), rs.getString(5), rs.getString(6),
                        Map.of("id", rs.getObject(7, UUID.class), "name", rs.getString(8)), rs.getString(9)),
                args.toArray());
        return new PageResponse<>(rows, p, s, total == null ? 0 : total);
    }

    private static Map<String, String> nullSafe(String k1, String v1, String k2, String v2) {
        Map<String, String> m = new java.util.LinkedHashMap<>();
        if (v1 != null) m.put(k1, v1);
        if (v2 != null) m.put(k2, v2);
        return m;
    }

    private TenantDetail detail(Tenant t) {
        AdminView admin = admin(t);
        String createdBy = t.getCreatedByName();
        var b = branding.branding(t);
        boolean readable = Contrast.ratio(t.getPrimaryColor(), "#FFFFFF") >= Contrast.MIN;
        String platform = setup.platformUrl(t);
        CustomDomain custom = t.getWebAddress() == null ? null
                : new CustomDomain(t.getWebAddress(), t.getWebAddressStatus().name(), "CNAME", platform.replaceFirst("^https?://", "").replaceFirst(":\\d+$", ""),
                        t.getWebAddressCheckedAt(), t.getWebAddressError(), t.getWebAddressLiveAt());
        List<NextStep> steps = new java.util.ArrayList<>();
        steps.add(new NextStep("University created with its own data, kept apart from every other university", true));
        steps.add(new NextStep("Live at " + platform, true));
        if (custom != null) {
            steps.add(switch (t.getWebAddressStatus()) {
                case LIVE -> new NextStep("Own domain live: https://" + t.getWebAddress(), true);
                case DNS_FOUND -> new NextStep(t.getWebAddress() + " points to the platform; issuing its certificate (a few minutes)", false);
                default -> new NextStep("Waiting for the university's IT team: a CNAME record for " + t.getWebAddress() + " pointing to " + custom.pointTo(), false);
            });
        }
        if (PublicContextController.staffSignIn(t) == com.odel.common.security.StaffSignIn.MICROSOFT && !props.google().devStub()
                && (props.microsoft() == null || props.microsoft().clientId() == null || props.microsoft().clientId().isBlank())) {
            steps.add(new NextStep("Waiting: Microsoft sign-in is not switched on for the platform yet (the platform's Microsoft app"
                    + " is not registered), so staff cannot sign in until it is", false));
        }
        steps.add(admin == null ? new NextStep("First admin not invited yet", false)
                : admin.accepted() ? new NextStep(admin.fullName() + " accepted the invitation and signed in", true)
                : new NextStep("Invitation emailed to " + admin.fullName() + "; waiting for the first sign-in", false));
        steps.add(new NextStep("Waiting: " + (admin == null ? "the first admin" : admin.fullName()) + " completes the setup checklist", false));
        return new TenantDetail(t.getId(), t.getName(), t.getShortName(), t.getSlug(), t.getWebAddress(), setup.portalUrl(t),
                platform, custom, t.getStaffEmailDomain(), PublicContextController.staffSignIn(t).name(),
                PublicContextController.staffSignIn(t).label(), t.getStaffEmailDomain(), t.getStatus().name(), t.getCreatedAt(), createdBy == null ? null : Map.of("fullName", createdBy),
                new BrandingView(t.getPrimaryColor(), t.getAccentColor(), b.logoUrl(), readable), admin, steps);
    }

    private AdminView admin(Tenant t) {
        return setup.firstAdmin(t)
                .map(a -> new AdminView(a.fullName(), a.email(), a.invitedAt(), a.accepted(), a.acceptedAt()))
                .orElse(null);
    }

    private AuditService.Actor actor(CurrentUser cu) {
        String name = internal.get(InternalClient.Service.IDENTITY, "/internal/users/" + cu.userId(), Map.class).get("fullName").toString();
        return new AuditService.Actor(cu.userId(), cu.tenantId(), name, cu.activeRole() == null ? null : cu.activeRole().name());
    }
}
