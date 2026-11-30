package com.odel.cbt.controller;

import com.odel.cbt.dto.CbtDtos.ReasonIn;
import com.odel.cbt.service.HallComputers;
import com.odel.common.security.CurrentUserArg;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

/**
 * Hall computers on the exam-day console (invigilator, the centre's coordinator, ODeL admin; others read): the room's set-up computers,
 * a new setup code to set up more, and removing one. Enrolment belongs to the sitting's room, so every sitting in that room shares it.
 */
@RestController
@RequestMapping("/api/v1/cbt/console/sittings/{id}")
public class ComputersController {
    private final HallComputers computers;

    public ComputersController(HallComputers computers) {
        this.computers = computers;
    }

    @GetMapping("/computers")
    public Map<String, Object> list(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return computers.list(cu.user(), id);
    }

    @PostMapping("/setup-code")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> code(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return computers.newCode(cu.user(), id);
    }

    @PostMapping("/computers/{computerId}/remove")
    public Map<String, Object> remove(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID computerId, @RequestBody(required = false) ReasonIn in) {
        return computers.remove(cu.user(), id, computerId, in);
    }
}
