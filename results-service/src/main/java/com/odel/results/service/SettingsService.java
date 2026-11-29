package com.odel.results.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import com.odel.results.client.PortalGateway;
import com.odel.results.dto.SettingsDtos.*;
import com.odel.results.entity.Settings;
import com.odel.results.repository.SettingsRepository;
import com.odel.results.repository.SheetRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.*;

/** The university's approval chain: default HOD → faculty board → ODeL director → Senate; the ODeL admin may change it between batches. */
@Service
public class SettingsService {
    private final SettingsRepository settings;
    private final SheetRepository sheets;
    private final AccessService access;
    private final AuditService audit;
    private final PortalGateway portal;
    private final Clock clock;

    public SettingsService(SettingsRepository settings, SheetRepository sheets, AccessService access, AuditService audit, PortalGateway portal, Clock clock) {
        this.settings = settings;
        this.sheets = sheets;
        this.access = access;
        this.audit = audit;
        this.portal = portal;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<String> steps() {
        return settings.current().stream().findFirst().map(s -> List.of(s.getSteps().split(","))).orElse(Chain.DEFAULT);
    }

    @Transactional(readOnly = true)
    public SettingsView view(CurrentUser cu) {
        access.requireStaff(cu);
        return view();
    }

    SettingsView view() {
        return new SettingsView(steps().stream().map(k -> new StepRef(k, Chain.label(k))).toList(), Chain.KINDS, List.of("REGISTRY", "ODEL_ADMIN"),
                "ODEL_DIRECTOR", portal.mode());
    }

    @Transactional
    public SettingsView save(CurrentUser cu, SettingsIn in) {
        AccessService.requireAny(cu, Role.ODEL_ADMIN);
        List<String> steps = in.steps() == null ? null : in.steps().stream().map(s -> s == null ? "" : s.trim().toUpperCase(Locale.ROOT)).toList();
        String problem = Chain.check(steps);
        if (problem != null) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", problem, Map.of("steps", problem));
        long inChain = sheets.inChain().size();
        if (inChain > 0) {
            throw new ApiException(HttpStatus.CONFLICT, "in_progress", Labels.plural(inChain, "sheet is", "sheets are")
                    + " being approved. Change the order when they are approved or returned.");
        }
        AuditService.Actor actor = access.actor(cu);
        List<String> before = steps();
        Settings s = settings.current().stream().findFirst().orElseGet(() -> {
            Settings n = new Settings();
            n.setId(UUID.randomUUID());
            return n;
        });
        s.setSteps(String.join(",", steps));
        s.setUpdatedAt(clock.instant());
        s.setUpdatedByName(actor.name());
        settings.save(s);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "RESULTS_SETTINGS_CHANGED", "results_settings", s.getId(),
                actor.name() + " set the results approval order: " + String.join(" → ", steps.stream().map(Chain::label).toList()),
                Map.of("steps", before), Map.of("steps", steps)));
        return view();
    }
}
