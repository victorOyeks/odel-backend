package com.odel.cbt.controller;

import com.odel.cbt.dto.CbtDtos.*;
import com.odel.cbt.service.*;
import com.odel.common.security.CurrentUserArg;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

/**
 * A room's computers over time (B7 · CD-04d back in service, CD-04g record a check, the Out of service column and its history). The
 * coordinator of the room's centre and the ODeL admin change; everyone who may read the centre reads.
 */
@RestController
@RequestMapping("/api/v1/cbt/rooms/{roomId}")
public class RoomComputersController {
    private final RoomComputers computers;
    private final Rooms rooms;
    private final Access access;

    public RoomComputersController(RoomComputers computers, Rooms rooms, Access access) {
        this.computers = computers;
        this.rooms = rooms;
        this.access = access;
    }

    @PostMapping("/seats/{seat}/back-in-service")
    public Map<String, Object> backInService(CurrentUserArg.Holder cu, @PathVariable UUID roomId, @PathVariable String seat,
                                             @RequestBody(required = false) BackInServiceIn in) {
        var c = rooms.centreOfRoom(roomId);
        access.centre(cu.user(), c.id(), c.name(), Access.What.SEATS);
        return computers.backInService(roomId, seat, in, access.actor(cu.user()));
    }

    @PostMapping("/checks")
    public Map<String, Object> check(CurrentUserArg.Holder cu, @PathVariable UUID roomId, @RequestBody(required = false) RoomCheckIn in) {
        var c = rooms.centreOfRoom(roomId);
        access.centre(cu.user(), c.id(), c.name(), Access.What.SEATS);
        return computers.check(roomId, in, access.actor(cu.user()));
    }

    @GetMapping("/checks")
    public Map<String, Object> checks(CurrentUserArg.Holder cu, @PathVariable UUID roomId) {
        var c = rooms.centreOfRoom(roomId);
        access.centre(cu.user(), c.id(), c.name(), Access.What.READ);
        return computers.checks(roomId);
    }

    @GetMapping("/faults")
    public Map<String, Object> faults(CurrentUserArg.Holder cu, @PathVariable UUID roomId, @RequestParam(required = false) Boolean open) {
        var c = rooms.centreOfRoom(roomId);
        access.centre(cu.user(), c.id(), c.name(), Access.What.READ);
        return computers.faults(roomId, open);
    }
}
