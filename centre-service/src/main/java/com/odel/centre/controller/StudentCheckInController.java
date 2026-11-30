package com.odel.centre.controller;

import com.odel.centre.dto.CentreDtos.CheckInIn;
import com.odel.centre.service.AttendanceService;
import com.odel.centre.service.CentreAccess;
import com.odel.common.security.CurrentUserArg;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** The student's side of an in-person session (CI-01 … CI-04): her sessions on Home, and checking in by scan or typed code. */
@RestController
@RequestMapping("/api/v1/centre/me")
public class StudentCheckInController {
    private final CentreAccess access;
    private final AttendanceService attendance;

    public StudentCheckInController(CentreAccess access, AttendanceService attendance) {
        this.access = access;
        this.attendance = attendance;
    }

    @GetMapping("/sessions")
    public Map<String, Object> sessions(CurrentUserArg.Holder cu) {
        return attendance.mySessions(access.student(cu.user()));
    }

    @PostMapping("/check-ins")
    public Map<String, Object> checkIn(CurrentUserArg.Holder cu, @RequestBody CheckInIn in) {
        return attendance.checkInAsStudent(access.student(cu.user()), cu.user().userId(), in);
    }
}
