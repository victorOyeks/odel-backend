package com.odel.cbt.controller;

import com.odel.cbt.dto.CbtDtos.*;
import com.odel.cbt.service.*;
import com.odel.common.security.CurrentUserArg;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Seats at a centre (coordinator, ODeL admin; invigilators read): CO-01, CO-02, CO-02b, CO-02c, CO-03, CO-07, B9. */
@RestController
@RequestMapping("/api/v1/cbt")
public class SeatsController {
    private final SeatingService seating;
    private final SemesterDirectory calendar;

    public SeatsController(SeatingService seating, SemesterDirectory calendar) {
        this.seating = seating;
        this.calendar = calendar;
    }

    @GetMapping("/centre/slots")
    public Map<String, Object> centreSlots(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID centreId, @RequestParam(required = false) UUID semesterId) {
        return seating.centreSlots(cu.user(), centreId, semesterId, calendar);
    }

    @GetMapping("/slots/{slotId}/centres/{centreId}")
    public Map<String, Object> plan(CurrentUserArg.Holder cu, @PathVariable UUID slotId, @PathVariable UUID centreId) {
        return seating.plan(cu.user(), slotId, centreId);
    }

    @PostMapping("/slots/{slotId}/centres/{centreId}/seat")
    public Map<String, Object> allocate(CurrentUserArg.Holder cu, @PathVariable UUID slotId, @PathVariable UUID centreId, @RequestBody(required = false) SeatAllocIn in) {
        return seating.allocate(cu.user(), slotId, centreId, in);
    }

    @PostMapping("/slots/{slotId}/centres/{centreId}/confirm")
    public Map<String, Object> confirm(CurrentUserArg.Holder cu, @PathVariable UUID slotId, @PathVariable UUID centreId) {
        return seating.confirm(cu.user(), slotId, centreId);
    }

    @GetMapping("/sittings/{id}/seats")
    public Map<String, Object> seats(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return seating.seats(cu.user(), id);
    }

    @PutMapping("/candidates/{id}/seat")
    public CandidateView seat(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody SeatIn in) {
        return seating.moveSeat(cu.user(), id, in);
    }

    @GetMapping("/centres/{centreId}/invigilators")
    public Map<String, Object> invigilators(CurrentUserArg.Holder cu, @PathVariable UUID centreId) {
        return Map.of("items", seating.invigilators(cu.user(), centreId));
    }

    @PutMapping("/sittings/{id}/invigilators")
    public Map<String, Object> setInvigilators(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody InvigilatorsIn in) {
        return seating.setInvigilators(cu.user(), id, in);
    }

    @GetMapping("/sittings/{id}/attendance-sheet.pdf")
    public ResponseEntity<byte[]> sheet(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"attendance-sheet.pdf\"").body(seating.attendanceSheet(cu.user(), id));
    }

    @PutMapping("/sittings/{id}/attendance")
    public Map<String, Object> attendance(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody AttendanceIn in) {
        return seating.paperAttendance(cu.user(), id, in);
    }
}
