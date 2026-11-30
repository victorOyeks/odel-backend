package com.odel.tenant.controller;

import com.odel.common.audit.AuditService;
import com.odel.common.internal.InternalClient;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.CurrentUserArg;
import com.odel.tenant.dto.OperationsDtos.FeatureIn;
import com.odel.tenant.dto.OperationsDtos.FeatureView;
import com.odel.tenant.dto.OperationsDtos.Features;
import com.odel.tenant.dto.OperationsDtos.PlatformHealth;
import com.odel.tenant.service.FeatureSwitchService;
import com.odel.tenant.service.PlatformHealthService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

/** Provider console (SUPER_ADMIN on the console host, B10): feature switches per university (SA-07, SA-07b) and platform health (SA-06). */
@RestController
@RequestMapping("/api/v1/platform")
public class OperationsController {
    private final FeatureSwitchService features;
    private final PlatformHealthService health;
    private final InternalClient internal;

    public OperationsController(FeatureSwitchService features, PlatformHealthService health, InternalClient internal) {
        this.features = features;
        this.health = health;
        this.internal = internal;
    }

    @GetMapping("/tenants/{id}/features")
    public Features features(@PathVariable UUID id) {
        return features.list(id);
    }

    @PutMapping("/tenants/{id}/features/{feature}")
    public FeatureView switchFeature(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable String feature, @RequestBody FeatureIn in) {
        return features.change(id, feature, in, actor(cu.user()));
    }

    @GetMapping("/health")
    public PlatformHealth health() {
        return health.view();
    }

    /** "Check now": asks every service at once instead of waiting for the minute check. */
    @PostMapping("/health/check")
    public PlatformHealth checkNow() {
        health.checkNow();
        return health.view();
    }

    private AuditService.Actor actor(CurrentUser cu) {
        Map<?, ?> user = internal.get(InternalClient.Service.IDENTITY, "/internal/users/" + cu.userId(), Map.class);
        String name = user == null || user.get("fullName") == null ? "Platform admin" : user.get("fullName").toString();
        String role = cu.activeRole() == null ? null : cu.activeRole().name();
        return new AuditService.Actor(cu.userId(), cu.tenantId(), name, role);
    }
}
