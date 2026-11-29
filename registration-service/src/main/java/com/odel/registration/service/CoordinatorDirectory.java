package com.odel.registration.service;

import com.odel.common.tenancy.TenantContext;
import com.odel.registration.client.AcademicClient;
import com.odel.registration.dto.PeerDtos.CentreCoordinator;
import com.odel.registration.dto.PeerDtos.Coordinators;
import org.springframework.stereotype.Service;

import java.util.*;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * Who coordinates each centre in the current session (academic-service Staffing). Asked once per request, never kept longer:
 * a coordinator replaced on the Centres page loses the centre's requests on her very next click.
 */
@Service
public class CoordinatorDirectory {
    private final AcademicClient academic;
    public CoordinatorDirectory(AcademicClient academic) {
        this.academic = academic;
    }

    private static final String KEY = CoordinatorDirectory.class.getName();

    public Coordinators all() {
        UUID t = TenantContext.require();
        RequestAttributes req = RequestContextHolder.getRequestAttributes();
        if (req != null && req.getAttribute(KEY + t, RequestAttributes.SCOPE_REQUEST) instanceof Coordinators c) return c;
        Coordinators v = academic.coordinators();
        if (v == null || v.items() == null) v = new Coordinators(null, List.of());
        if (req != null) req.setAttribute(KEY + t, v, RequestAttributes.SCOPE_REQUEST);
        return v;
    }

    /** centre id → coordinator user id (centres without one are left out). */
    public Map<UUID, UUID> byCentre() {
        Map<UUID, UUID> m = new HashMap<>();
        for (CentreCoordinator c : all().items()) if (c.userId() != null) m.put(c.centreId(), c.userId());
        return m;
    }

    public Optional<UUID> coordinatorOf(UUID centreId) {
        return centreId == null ? Optional.empty() : Optional.ofNullable(byCentre().get(centreId));
    }
}
