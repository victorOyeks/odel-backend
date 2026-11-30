package com.odel.reporting.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.reporting.client.PeerClient;
import com.odel.reporting.dto.PeerDtos.CentreCoordinator;
import com.odel.reporting.dto.PeerDtos.Coordinators;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Who sees what. The ODeL director, the ODeL admin and management see the whole university (management read-only: 403 read_only on
 * any write). A centre coordinator sees exactly the centres academic-service's staffing gives her this session (read fresh, never
 * from the store). Anyone else: 403.
 */
@Service
public class AccessService {
    public static final Set<Role> WIDE = EnumSet.of(Role.ODEL_DIRECTOR, Role.ODEL_ADMIN, Role.MANAGEMENT);
    private final PeerClient peers;

    public AccessService(PeerClient peers) {
        this.peers = peers;
    }

    /** What the caller may see: all centres (centreIds null) or her centres. */
    public record Scope(Role role, Set<UUID> centreIds, List<CentreCoordinator> mine) {
        public boolean wide() {
            return centreIds == null;
        }

        public boolean sees(UUID centreId) {
            return centreIds == null || centreIds.contains(centreId);
        }
    }

    public Scope scope(CurrentUser cu) {
        Role r = cu.activeRole();
        if (r != null && WIDE.contains(r)) return new Scope(r, null, List.of());
        if (r != Role.CENTRE_COORDINATOR) throw ApiException.forbidden();
        Coordinators c = peers.coordinatorsNow();
        List<CentreCoordinator> mine = (c == null || c.items() == null ? List.<CentreCoordinator>of() : c.items()).stream()
                .filter(x -> cu.userId().equals(x.userId()) && x.centreId() != null).toList();
        if (mine.isEmpty()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "no_centre", "You do not coordinate a study centre this session. Ask the ODeL office to name you on Staffing.");
        }
        Set<UUID> ids = new LinkedHashSet<>();
        for (CentreCoordinator m : mine) ids.add(m.centreId());
        return new Scope(r, ids, mine);
    }

    /** The director-wide pages (DR-01, DR-03, DR-08, MG-*): no coordinator. */
    public Scope requireWide(CurrentUser cu) {
        Scope s = scope(cu);
        if (!s.wide()) throw notYourCentre(s, null);
        return s;
    }

    /** One centre: any for the wide roles, one of hers for a coordinator. */
    public Scope requireCentre(CurrentUser cu, UUID centreId) {
        Scope s = scope(cu);
        if (!s.sees(centreId)) throw notYourCentre(s, centreId);
        return s;
    }

    public static ApiException notYourCentre(Scope s, UUID asked) {
        String name = s.mine().isEmpty() ? "Your centre" : s.mine().get(0).centreName();
        String only = s.mine().size() == 1 ? name + " is the only centre you coordinate." : "You coordinate " + s.mine().size() + " centres; this is not one of them.";
        return new ApiException(HttpStatus.FORBIDDEN, "not_your_centre", only + " Ask the ODeL office if you also look after another centre.");
    }

    public static ApiException readOnly() {
        return new ApiException(HttpStatus.FORBIDDEN, "read_only", "You can view this but not change it.");
    }

    /** Refresh now: the ODeL admin and the ODeL director (one 5-minute limit per university); management is told it is read-only. */
    public void requireRefresh(CurrentUser cu) {
        Role r = cu.activeRole();
        if (r == Role.ODEL_ADMIN || r == Role.ODEL_DIRECTOR) return;
        if (r == Role.MANAGEMENT) throw readOnly();
        throw ApiException.forbidden();
    }

    /** Settings: the ODeL admin only; management is told it is read-only. */
    public void requireAdminWrite(CurrentUser cu) {
        Role r = cu.activeRole();
        if (r == Role.ODEL_ADMIN) return;
        if (r == Role.MANAGEMENT) throw readOnly();
        throw ApiException.forbidden();
    }

    public AuditService.Actor actor(CurrentUser cu) {
        String name = peers.name(cu.userId());
        return new AuditService.Actor(cu.userId(), cu.tenantId(), name == null ? "Unknown" : name, cu.activeRole() == null ? null : cu.activeRole().name());
    }
}
