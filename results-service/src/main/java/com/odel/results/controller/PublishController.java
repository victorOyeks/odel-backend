package com.odel.results.controller;

import com.odel.common.security.CurrentUserArg;
import com.odel.results.dto.PublishDtos.*;
import com.odel.results.service.PublishService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** RS-15 … RS-15g: publishing now or later, and holds (conduct or the university's request; never fees). */
@RestController
@RequestMapping("/api/v1/results")
public class PublishController {
    private final PublishService publish;

    public PublishController(PublishService publish) {
        this.publish = publish;
    }

    @GetMapping("/publish")
    public PublishView preview(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId) {
        return publish.preview(cu.user(), semesterId);
    }

    @PostMapping("/publish")
    public PublicationView publish(CurrentUserArg.Holder cu, @RequestBody PublishIn in) {
        return publish.publish(cu.user(), in);
    }

    @DeleteMapping("/publish/{id}")
    public ResponseEntity<Void> cancel(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        publish.cancel(cu.user(), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/holds")
    public HoldList holds(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId) {
        return publish.holds(cu.user(), semesterId);
    }

    @GetMapping("/holds/students")
    public StudentHits findStudents(CurrentUserArg.Holder cu, @RequestParam(required = false) String q, @RequestParam(required = false) UUID semesterId,
                                    @RequestParam(required = false) Integer size) {
        return publish.findStudents(cu.user(), q, semesterId, size);
    }

    @PostMapping("/holds")
    public ResponseEntity<HoldView> hold(CurrentUserArg.Holder cu, @RequestBody HoldIn in) {
        return ResponseEntity.status(HttpStatus.CREATED).body(publish.hold(cu.user(), in));
    }

    @PostMapping("/holds/{id}/release")
    public HoldView release(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return publish.release(cu.user(), id);
    }
}
