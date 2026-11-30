package com.odel.cbt.controller;

import com.odel.cbt.dto.CbtDtos.*;
import com.odel.cbt.service.HallComputers;
import com.odel.cbt.service.HallService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * The exam hall (no session): setting up a computer for the room, the room, sign-in at the seat, the paper, the answer sync and the
 * receipt. The set-up computer's secret travels in X-Cbt-Computer, the attempt token in X-Cbt-Token.
 */
@RestController
@RequestMapping("/api/v1/cbt/hall")
public class HallController {
    public static final String TOKEN = "X-Cbt-Token";
    public static final String COMPUTER = HallComputers.HEADER;
    private final HallService hall;
    private final HallComputers computers;

    public HallController(HallService hall, HallComputers computers) {
        this.hall = hall;
        this.computers = computers;
    }

    @PostMapping("/computers")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> enrol(@RequestHeader(value = COMPUTER, required = false) String computer, @RequestBody EnrolIn in) {
        return computers.enrol(in, computer);
    }

    @GetMapping("/rooms/{hallKey}")
    public Map<String, Object> room(@RequestHeader(value = COMPUTER, required = false) String computer, @PathVariable String hallKey) {
        return hall.room(hallKey, computer);
    }

    @PostMapping("/sign-in")
    public Map<String, Object> signIn(@RequestHeader(value = COMPUTER, required = false) String computer, @RequestBody SignInIn in) {
        return hall.signIn(in, computer);
    }

    @GetMapping("/paper")
    public Map<String, Object> paper(@RequestHeader(value = TOKEN, required = false) String token, @RequestHeader(value = COMPUTER, required = false) String computer) {
        return hall.paper(token, computer);
    }

    @PostMapping("/sync")
    public SyncOut sync(@RequestHeader(value = TOKEN, required = false) String token, @RequestHeader(value = COMPUTER, required = false) String computer,
                        @RequestBody(required = false) SyncIn in) {
        return hall.sync(token, computer, in);
    }

    @GetMapping("/receipt")
    public Map<String, Object> receipt(@RequestHeader(value = TOKEN, required = false) String token) {
        return hall.receipt(token);
    }
}
