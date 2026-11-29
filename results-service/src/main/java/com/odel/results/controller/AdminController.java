package com.odel.results.controller;

import com.odel.common.security.CurrentUserArg;
import com.odel.results.dto.MiscDtos.*;
import com.odel.results.dto.SettingsDtos.*;
import com.odel.results.dto.SheetDtos.UploadLink;
import com.odel.results.dto.SheetDtos.UploadLinkIn;
import com.odel.results.service.AuditTrailService;
import com.odel.results.service.HistoryService;
import com.odel.results.service.SettingsService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.UUID;

/** Settings (approval order), the audit trail (RS-14) and earlier results. */
@RestController
@RequestMapping("/api/v1/results")
public class AdminController {
    private final SettingsService settings;
    private final AuditTrailService audit;
    private final HistoryService history;

    public AdminController(SettingsService settings, AuditTrailService audit, HistoryService history) {
        this.settings = settings;
        this.audit = audit;
        this.history = history;
    }

    @GetMapping("/settings")
    public SettingsView settings(CurrentUserArg.Holder cu) {
        return settings.view(cu.user());
    }

    @PutMapping("/settings")
    public SettingsView save(CurrentUserArg.Holder cu, @RequestBody SettingsIn in) {
        return settings.save(cu.user(), in);
    }

    @GetMapping("/audit")
    public AuditPage audit(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId, @RequestParam(required = false) UUID courseId,
                           @RequestParam(required = false) UUID actorId, @RequestParam(required = false) String action,
                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                           @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return audit.trail(cu.user(), semesterId, courseId, actorId, action, from, to, page, size);
    }

    @PostMapping("/history/upload-link")
    public UploadLink historyLink(CurrentUserArg.Holder cu, @RequestBody UploadLinkIn in) {
        return history.uploadLink(cu.user(), in);
    }

    @PostMapping("/history/imports")
    public HistoryResult importHistory(CurrentUserArg.Holder cu, @RequestBody HistoryIn in) {
        return history.importRows(cu.user(), in);
    }
}
