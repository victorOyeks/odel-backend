package com.odel.identity.controller;

import com.odel.common.PageResponse;
import com.odel.common.security.CurrentUserArg;
import com.odel.identity.dto.SupportViewDtos.Accounts;
import com.odel.identity.dto.SupportViewDtos.StartIn;
import com.odel.identity.dto.SupportViewDtos.View;
import com.odel.identity.dto.SupportViewDtos.ViewRow;
import com.odel.identity.service.SupportViewService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Provider console (SUPER_ADMIN on the console host, B10 SA-08): a read-only support view of any account, with a reason, a ticket and a
 * 30-minute limit. The gateway sends /api/v1/platform/support-views/** here, ahead of tenant-service's /api/v1/platform/**.
 */
@RestController
@RequestMapping("/api/v1/platform/support-views")
public class SupportViewController {
    private final SupportViewService views;

    public SupportViewController(SupportViewService views) {
        this.views = views;
    }

    @GetMapping("/accounts")
    public Accounts accounts(@RequestParam(required = false) String q) {
        return views.search(q);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public View start(CurrentUserArg.Holder cu, @RequestBody(required = false) StartIn in) {
        return views.start(cu.user(), in);
    }

    @GetMapping
    public PageResponse<ViewRow> list(@RequestParam(required = false) UUID userId, @RequestParam(defaultValue = "0") int page,
                                      @RequestParam(defaultValue = "25") int size) {
        return views.list(userId, page, size);
    }

    @GetMapping("/{id}")
    public View read(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return views.read(cu.user(), id);
    }

    @PostMapping("/{id}/end")
    public ViewRow end(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return views.end(cu.user(), id);
    }
}
