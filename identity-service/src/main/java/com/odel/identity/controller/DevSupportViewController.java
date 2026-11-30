package com.odel.identity.controller;

import com.odel.common.security.Access;
import com.odel.common.security.CurrentUserArg;
import com.odel.common.security.Role;
import com.odel.identity.service.SupportViewService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Development only: ends a support view's time now, so the journey test sees "View ended" without waiting 30 minutes. */
@RestController
@ConditionalOnProperty(name = "odel.google.dev-stub", havingValue = "true")
public class DevSupportViewController {
    private final SupportViewService views;

    public DevSupportViewController(SupportViewService views) {
        this.views = views;
    }

    @PostMapping("/api/v1/dev/support-views/{id}/expire")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void expire(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        Access.require(cu.user(), Role.SUPER_ADMIN);
        views.expireNow(id);
    }
}
