package com.odel.results.controller;

import com.odel.common.security.CurrentUserArg;
import com.odel.results.dto.SyncDtos.*;
import com.odel.results.service.SyncService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** RS-16 … RS-16d: the university portal sync, its records, retries and the portal file. */
@RestController
@RequestMapping("/api/v1/results/sync")
public class SyncController {
    private final SyncService sync;

    public SyncController(SyncService sync) {
        this.sync = sync;
    }

    @GetMapping
    public SyncList list(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId) {
        return sync.list(cu.user(), semesterId);
    }

    @GetMapping("/batches/{id}")
    public BatchView batch(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestParam(required = false) String status) {
        return sync.batchView(cu.user(), id, status);
    }

    @PostMapping("/batches/{id}/retry")
    public BatchView retryBatch(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return sync.retryBatch(cu.user(), id);
    }

    @GetMapping(value = "/batches/{id}/portal.csv", produces = "text/csv")
    public ResponseEntity<String> csv(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return ApprovalController.csv(sync.csv(cu.user(), id), "portal-results.csv");
    }

    @GetMapping("/records/{id}")
    public RecordDetail record(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return sync.record(cu.user(), id);
    }

    @PostMapping("/records/{id}/retry")
    public RecordView retryRecord(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return sync.retryRecord(cu.user(), id);
    }
}
