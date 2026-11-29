package com.odel.cbt.controller;

import com.odel.cbt.dto.CbtDtos.*;
import com.odel.cbt.service.HallService;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** The exam hall (no session): the room, sign-in at the seat, the paper, the answer sync and the receipt. Token in X-Cbt-Token. */
@RestController
@RequestMapping("/api/v1/cbt/hall")
public class HallController {
    public static final String TOKEN = "X-Cbt-Token";
    private final HallService hall;

    public HallController(HallService hall) {
        this.hall = hall;
    }

    @GetMapping("/rooms/{hallKey}")
    public Map<String, Object> room(@PathVariable String hallKey) {
        return hall.room(hallKey);
    }

    @PostMapping("/sign-in")
    public Map<String, Object> signIn(@RequestBody SignInIn in) {
        return hall.signIn(in);
    }

    @GetMapping("/paper")
    public Map<String, Object> paper(@RequestHeader(value = TOKEN, required = false) String token) {
        return hall.paper(token);
    }

    @PostMapping("/sync")
    public SyncOut sync(@RequestHeader(value = TOKEN, required = false) String token, @RequestBody(required = false) SyncIn in) {
        return hall.sync(token, in);
    }

    @GetMapping("/receipt")
    public Map<String, Object> receipt(@RequestHeader(value = TOKEN, required = false) String token) {
        return hall.receipt(token);
    }
}
