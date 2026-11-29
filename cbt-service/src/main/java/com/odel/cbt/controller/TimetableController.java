package com.odel.cbt.controller;

import com.odel.cbt.dto.CbtDtos.*;
import com.odel.cbt.service.*;
import com.odel.common.security.CurrentUserArg;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.*;

/** The exam timetable (exam officer, ODeL admin; others read): XO-07 … XO-08c, B24, absentees and make-ups, centres that run CBT. */
@RestController
@RequestMapping("/api/v1/cbt")
public class TimetableController {
    private final TimetableService timetable;
    private final Access access;
    private final Rooms rooms;
    private final com.odel.cbt.repository.CandidateRepository candidates;

    public TimetableController(TimetableService timetable, Access access, Rooms rooms, com.odel.cbt.repository.CandidateRepository candidates) {
        this.timetable = timetable;
        this.access = access;
        this.rooms = rooms;
        this.candidates = candidates;
    }

    @GetMapping("/exams")
    public Map<String, Object> exams(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId) {
        access.staff(cu.user());
        return Map.of("items", timetable.exams(semesterId));
    }

    @GetMapping("/centres")
    public Map<String, Object> centres(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId) {
        return Map.of("items", timetable.centres(semesterId, access.centres(cu.user())));
    }

    @PutMapping("/rooms/{roomId}/out-of-order")
    public RoomView outOfOrder(CurrentUserArg.Holder cu, @PathVariable UUID roomId, @RequestBody OutOfOrderIn in) {
        var c = rooms.centreOfRoom(roomId);
        access.centre(cu.user(), c.id(), c.name(), Access.What.SEATS);
        return timetable.outOfOrder(roomId, in, access.actor(cu.user()));
    }

    @PostMapping("/slots/check")
    public Map<String, Object> check(CurrentUserArg.Holder cu, @RequestBody SlotIn in) {
        access.timetable(cu.user());
        return timetable.check(in);
    }

    @PostMapping("/slots")
    public ResponseEntity<SlotCreated> create(CurrentUserArg.Holder cu, @RequestBody SlotIn in) {
        access.timetable(cu.user());
        return ResponseEntity.status(HttpStatus.CREATED).body(timetable.create(in, access.actor(cu.user())));
    }

    @GetMapping("/slots")
    public Map<String, Object> list(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId,
                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                    @RequestParam(required = false) UUID examId) {
        access.staff(cu.user());
        return Map.of("items", timetable.list(semesterId, from, to, examId));
    }

    @GetMapping("/slots/{id}")
    public SlotView get(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        access.staff(cu.user());
        return timetable.view(timetable.slot(id), true);
    }

    @PatchMapping("/slots/{id}")
    public Map<String, Object> move(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody SlotPatch in) {
        access.timetable(cu.user());
        SlotView v = timetable.move(id, in, access.actor(cu.user()));
        return Map.of("slot", v, "message", "Moved to " + v.label() + (v.status().equals("PUBLISHED") ? " · " + v.candidates() + " students told" : ""));
    }

    @DeleteMapping("/slots/{id}")
    public ResponseEntity<Void> cancel(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) CancelIn in) {
        access.timetable(cu.user());
        timetable.cancel(id, in, access.actor(cu.user()));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/slots/{id}/publish")
    public Map<String, Object> publish(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        access.timetable(cu.user());
        return timetable.publish(id, access.actor(cu.user()));
    }

    @GetMapping("/absentees")
    public Map<String, Object> absentees(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId, @RequestParam(required = false) UUID examId) {
        access.staff(cu.user());
        return Map.of("items", timetable.absentees(semesterId, examId));
    }

    @PutMapping("/candidates/{id}/absence")
    public CandidateView absence(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody AbsenceIn in) {
        var c = candidates.findInTenant(id).orElseThrow(com.odel.common.ApiException::notFound);
        if (!access.canTimetable(cu.user())) access.centre(cu.user(), c.getCentreId(), c.getCentreName(), Access.What.CONSOLE);
        return timetable.absence(id, in, access.actor(cu.user()));
    }

    @PostMapping("/candidates/{id}/rebook")
    public CandidateView rebook(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody RebookIn in) {
        access.timetable(cu.user());
        return timetable.rebook(id, in, access.actor(cu.user()));
    }
}
