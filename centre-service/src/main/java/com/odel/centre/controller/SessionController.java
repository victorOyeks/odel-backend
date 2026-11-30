package com.odel.centre.controller;

import com.odel.centre.dto.CentreDtos.*;
import com.odel.centre.dto.PeerDtos.CentreRef;
import com.odel.centre.entity.CentreSession;
import com.odel.centre.repository.SessionStudentRepository;
import com.odel.centre.service.*;
import com.odel.centre.service.CentreAccess.What;
import com.odel.common.security.CurrentUserArg;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

/**
 * One in-person session: edit or cancel (CD-05c), the register (CD-06, CD-06d, CD-06e), offline batches (CD-06b), corrections and the
 * past register (CD-05d), the check-in QR (CD-06c, CD-06f, CD-06g) and exports. The session's centre decides who may.
 */
@RestController
@RequestMapping("/api/v1/centre/sessions/{id}")
public class SessionController {
    private final CentreAccess access;
    private final SessionService sessions;
    private final AttendanceService attendance;
    private final CentreViews views;
    private final SessionStudentRepository list;
    private final java.time.Clock clock;

    public SessionController(CentreAccess access, SessionService sessions, AttendanceService attendance, CentreViews views, SessionStudentRepository list,
                             java.time.Clock clock) {
        this.clock = clock;
        this.access = access;
        this.sessions = sessions;
        this.attendance = attendance;
        this.views = views;
        this.list = list;
    }

    private record At(CentreSession s, CentreRef centre) {}

    private At at(CurrentUserArg.Holder cu, UUID id, What what) {
        CentreSession s = sessions.get(id);
        return new At(s, access.centre(cu.user(), s.getCentreId(), what));
    }

    @GetMapping
    public Map<String, Object> get(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        At a = at(cu, id, What.READ);
        return sessions.view(a.s(), list.forSession(id), clock.instant());
    }

    @PutMapping
    public Map<String, Object> update(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody SessionIn in) {
        At a = at(cu, id, What.WRITE);
        return sessions.update(a.s(), a.centre(), in, access.actor(cu.user()));
    }

    @PostMapping("/cancel")
    public Map<String, Object> cancel(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody CancelIn in) {
        At a = at(cu, id, What.WRITE);
        return sessions.cancel(a.s(), in, access.actor(cu.user()));
    }

    @GetMapping("/attendance")
    public Map<String, Object> attendance(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return attendance.attendance(at(cu, id, What.READ).s());
    }

    @PutMapping("/attendance")
    public Map<String, Object> save(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody SaveIn in) {
        At a = at(cu, id, What.WRITE);
        return attendance.save(a.s(), in, access.actor(cu.user()));
    }

    @PostMapping("/attendance/offline")
    public Map<String, Object> offline(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody OfflineIn in) {
        At a = at(cu, id, What.WRITE);
        return attendance.offline(a.s(), in, access.actor(cu.user()));
    }

    @PostMapping("/attendance/corrections")
    public Map<String, Object> correct(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody CorrectionIn in) {
        At a = at(cu, id, What.WRITE);
        return attendance.correct(a.s(), in, access.actor(cu.user()));
    }

    @GetMapping("/attendance/export")
    public ResponseEntity<byte[]> export(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestParam(defaultValue = "xlsx") String format) {
        At a = at(cu, id, What.READ);
        return CentreController.file(views.registerExport(a.s(), list.forSession(id), format));
    }

    @PostMapping("/check-in/open")
    public Map<String, Object> open(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) CheckInOpenIn in) {
        At a = at(cu, id, What.WRITE);
        return attendance.openCheckIn(a.s(), in, access.actor(cu.user()));
    }

    @GetMapping("/check-in")
    public Map<String, Object> checkIn(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        At a = at(cu, id, What.WRITE);
        return attendance.checkIn(a.s());
    }

    @PostMapping("/check-in/close")
    public Map<String, Object> close(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        At a = at(cu, id, What.WRITE);
        return attendance.closeCheckIn(a.s(), access.actor(cu.user()));
    }
}
