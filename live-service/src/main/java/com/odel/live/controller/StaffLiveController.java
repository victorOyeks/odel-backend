package com.odel.live.controller;

import com.odel.common.security.CurrentUserArg;
import com.odel.live.dto.LiveDtos.*;
import com.odel.live.service.AttendanceService;
import com.odel.live.service.RecordingService;
import com.odel.live.service.ScheduleService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** Staff: courses, scheduling, the class list and page, edit/move/cancel, the link, attendance and recordings (docs/api-b4-live.md 2, 3, 6, 7). */
@RestController
@RequestMapping("/api/v1/live")
public class StaffLiveController {
    private final ScheduleService schedule;
    private final AttendanceService attendance;
    private final RecordingService recordings;

    public StaffLiveController(ScheduleService schedule, AttendanceService attendance, RecordingService recordings) {
        this.schedule = schedule;
        this.attendance = attendance;
        this.recordings = recordings;
    }

    @GetMapping("/courses")
    public CourseList courses(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId) {
        return schedule.courses(cu.user(), semesterId);
    }

    @PostMapping("/classes/preview")
    public Preview preview(CurrentUserArg.Holder cu, @RequestBody ScheduleIn in) {
        return schedule.preview(cu.user(), in);
    }

    @PostMapping("/classes")
    @ResponseStatus(HttpStatus.CREATED)
    public Scheduled schedule(CurrentUserArg.Holder cu, @RequestBody ScheduleIn in) {
        return schedule.schedule(cu.user(), in);
    }

    @GetMapping("/classes")
    public ClassList list(CurrentUserArg.Holder cu, @RequestParam(defaultValue = "upcoming") String tab, @RequestParam(required = false) UUID courseId,
                          @RequestParam(required = false) UUID semesterId) {
        return schedule.list(cu.user(), tab, courseId, semesterId);
    }

    @GetMapping("/classes/{id}")
    public ClassView get(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return schedule.get(cu.user(), id);
    }

    @PatchMapping("/classes/{id}")
    public ClassView edit(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody EditIn in) {
        return schedule.edit(cu.user(), id, in);
    }

    @PostMapping("/classes/{id}/start")
    public StartOut start(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return schedule.start(cu.user(), id);
    }

    @PostMapping("/classes/{id}/move")
    public Changed move(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody MoveIn in) {
        return schedule.move(cu.user(), id, in);
    }

    @PostMapping("/classes/{id}/cancel")
    public Changed cancel(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody CancelIn in) {
        return schedule.cancel(cu.user(), id, in);
    }

    @PostMapping("/classes/{id}/restore")
    public ClassView restore(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return schedule.restore(cu.user(), id);
    }

    @PostMapping("/classes/{id}/link/retry")
    public ClassView retryLink(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return schedule.retryLink(cu.user(), id);
    }

    @PutMapping("/classes/{id}/link")
    public ClassView pasteLink(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody LinkIn in) {
        return schedule.pasteLink(cu.user(), id, in);
    }

    // ---- attendance

    @GetMapping("/classes/{id}/attendance")
    public AttendanceList attendance(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestParam(required = false) String status,
                                     @RequestParam(required = false) UUID centreId, @RequestParam(required = false) String q) {
        return attendance.list(cu.user(), id, status, centreId, q);
    }

    @GetMapping("/classes/{id}/attendance/names")
    public NameList names(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return attendance.names(cu.user(), id);
    }

    @PostMapping("/classes/{id}/attendance/names/match")
    public MatchOut match(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody MatchIn in) {
        return attendance.match(cu.user(), id, in);
    }

    @PostMapping("/classes/{id}/attendance/names/{nameId}/dismiss")
    public ResponseEntity<Void> dismiss(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID nameId) {
        attendance.dismiss(cu.user(), id, nameId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/classes/{id}/attendance/{studentId}")
    public AttendanceRow change(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID studentId, @RequestBody ChangeIn in) {
        return attendance.change(cu.user(), id, studentId, in);
    }

    @PostMapping("/classes/{id}/attendance/refresh")
    public AttendanceList refresh(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return attendance.refresh(cu.user(), id);
    }

    @PostMapping("/classes/{id}/attendance/uploads")
    public UploadLink upload(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody UploadIn in) {
        return attendance.uploadLink(cu.user(), id, in);
    }

    @PostMapping("/classes/{id}/attendance/csv")
    public CsvResult csv(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody CsvIn in) {
        return attendance.importCsv(cu.user(), id, in);
    }

    @GetMapping("/classes/{id}/attendance.csv")
    public ResponseEntity<byte[]> export(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"attendance.csv\"").body(attendance.exportCsv(cu.user(), id));
    }

    @GetMapping("/attendance/by-student")
    public ByStudent byStudent(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID courseId, @RequestParam(required = false) UUID semesterId,
                               @RequestParam(required = false) UUID centreId, @RequestParam(required = false) String q) {
        return attendance.byStudent(cu.user(), courseId, semesterId, centreId, q);
    }

    // ---- recordings

    @PostMapping("/classes/{id}/recording/hide")
    public ClassView hide(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return recordings.hide(cu.user(), id, true);
    }

    @PostMapping("/classes/{id}/recording/show")
    public ClassView show(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return recordings.hide(cu.user(), id, false);
    }

    @PostMapping("/classes/{id}/recording/not-recorded")
    public ClassView notRecorded(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return recordings.notRecorded(cu.user(), id);
    }

    @PostMapping("/classes/{id}/recording/retry")
    public ClassView retry(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return recordings.retry(cu.user(), id);
    }

    @PutMapping("/classes/{id}/recording")
    public ClassView attach(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody AttachIn in) {
        return recordings.attach(cu.user(), id, in);
    }
}
