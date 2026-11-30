package com.odel.centre.controller;

import com.odel.centre.dto.OperationsDtos.Booked;
import com.odel.centre.dto.OperationsDtos.BookingIn;
import com.odel.centre.dto.OperationsDtos.BookingView;
import com.odel.centre.dto.OperationsDtos.CancelIn;
import com.odel.centre.dto.OperationsDtos.Cancelled;
import com.odel.centre.dto.OperationsDtos.IssueDetail;
import com.odel.centre.dto.OperationsDtos.IssueIn;
import com.odel.centre.dto.OperationsDtos.IssuePage;
import com.odel.centre.dto.OperationsDtos.IssueUpdateIn;
import com.odel.centre.dto.OperationsDtos.OutOfUseIn;
import com.odel.centre.dto.OperationsDtos.RoomState;
import com.odel.centre.dto.OperationsDtos.Timetable;
import com.odel.centre.service.IssueService;
import com.odel.centre.service.TimetableService;
import com.odel.common.security.CurrentUserArg;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

/** B10 centre tools: the room timetable and bookings (CT-01 … CT-02b) and the centre issues log (CT-03 … CT-05b). */
@RestController
@RequestMapping("/api/v1/centre")
public class OperationsController {
    private final TimetableService timetable;
    private final IssueService issues;

    public OperationsController(TimetableService timetable, IssueService issues) {
        this.timetable = timetable;
        this.issues = issues;
    }

    // ---- timetable

    @GetMapping("/centres/{id}/timetable")
    public Timetable week(CurrentUserArg.Holder cu, @PathVariable UUID id,
                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate weekOf) {
        return timetable.week(cu.user(), id, weekOf);
    }

    @PostMapping("/centres/{id}/bookings")
    @ResponseStatus(HttpStatus.CREATED)
    public Booked book(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) BookingIn in) {
        return timetable.book(cu.user(), id, in);
    }

    @PutMapping("/bookings/{id}")
    public BookingView move(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) BookingIn in) {
        return timetable.move(cu.user(), id, in);
    }

    @PostMapping("/bookings/{id}/cancel")
    public Cancelled cancel(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) CancelIn in) {
        return timetable.cancel(cu.user(), id, in);
    }

    @PostMapping("/centres/{id}/rooms/{roomId}/out-of-use")
    public RoomState outOfUse(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID roomId, @RequestBody(required = false) OutOfUseIn in) {
        return timetable.outOfUse(cu.user(), id, roomId, in);
    }

    @PostMapping("/centres/{id}/rooms/{roomId}/back-in-use")
    public RoomState backInUse(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID roomId) {
        return timetable.backInUse(cu.user(), id, roomId);
    }

    // ---- issues

    @GetMapping("/centres/{id}/issues")
    public IssuePage centreIssues(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestParam(required = false) String status,
                                  @RequestParam(required = false) String q, @RequestParam(defaultValue = "0") int page,
                                  @RequestParam(defaultValue = "25") int size) {
        return issues.list(cu.user(), id, status, null, q, page, size);
    }

    @GetMapping("/issues")
    public IssuePage allIssues(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID centreId, @RequestParam(required = false) String status,
                               @RequestParam(required = false) Boolean affectsExams, @RequestParam(required = false) String q,
                               @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return issues.list(cu.user(), centreId, status, affectsExams, q, page, size);
    }

    @PostMapping("/centres/{id}/issues")
    @ResponseStatus(HttpStatus.CREATED)
    public IssueDetail log(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) IssueIn in) {
        return issues.log(cu.user(), id, in);
    }

    @GetMapping("/issues/{id}")
    public IssueDetail issue(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return issues.one(cu.user(), id);
    }

    @PostMapping("/issues/{id}/updates")
    public IssueDetail update(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) IssueUpdateIn in) {
        return issues.update(cu.user(), id, in);
    }
}
