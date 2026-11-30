package com.odel.centre.controller;

import com.odel.centre.dto.CentreDtos.*;
import com.odel.centre.dto.PeerDtos.CentreRef;
import com.odel.centre.service.*;
import com.odel.centre.service.CentreAccess.What;
import com.odel.centre.service.StudentRows.Query;
import com.odel.common.security.CurrentUserArg;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * A study centre for its coordinator (and the ODeL office, director and management): the switcher, the dashboard (CD-01), students
 * (CD-02, CD-02b, CD-02c), a student's record and notes (CD-03, CD-03b), payments at the centre (D2 B26), the profile and its change
 * requests (CD-07, CD-07b, CD-07c), messages to students (CD-08, CD-08b) and in-person sessions (CD-05, CD-05b).
 */
@RestController
@RequestMapping("/api/v1/centre/centres")
public class CentreController {
    private final CentreAccess access;
    private final CentreViews views;
    private final CentreStudents students;
    private final ProfileService profiles;
    private final MessageService messages;
    private final SessionService sessions;

    public CentreController(CentreAccess access, CentreViews views, CentreStudents students, ProfileService profiles, MessageService messages,
                            SessionService sessions) {
        this.access = access;
        this.views = views;
        this.students = students;
        this.profiles = profiles;
        this.messages = messages;
        this.sessions = sessions;
    }

    @GetMapping
    public Map<String, Object> centres(CurrentUserArg.Holder cu) {
        return views.centres(access.centres(cu.user()));
    }

    @GetMapping("/{id}/overview")
    public Map<String, Object> overview(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestParam(required = false) UUID semesterId) {
        return views.overview(access.centre(cu.user(), id, What.READ), semesterId);
    }

    @GetMapping("/{id}/students")
    public Map<String, Object> students(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestParam(required = false) String q,
                                        @RequestParam(required = false) UUID programmeId, @RequestParam(required = false) Integer level,
                                        @RequestParam(required = false) String registration, @RequestParam(required = false) String fee,
                                        @RequestParam(required = false) String activity, @RequestParam(required = false) UUID semesterId,
                                        @RequestParam(required = false) String sort, @RequestParam(defaultValue = "0") int page,
                                        @RequestParam(defaultValue = "25") int size) {
        CentreRef c = access.centre(cu.user(), id, What.READ);
        return students.list(c.id(), semesterId, new Query(q, programmeId, level, registration, fee, activity, sort, null), page, size);
    }

    @GetMapping("/{id}/students/export")
    public ResponseEntity<byte[]> export(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestParam(defaultValue = "xlsx") String format,
                                         @RequestParam(required = false) String q, @RequestParam(required = false) UUID programmeId,
                                         @RequestParam(required = false) Integer level, @RequestParam(required = false) String registration,
                                         @RequestParam(required = false) String fee, @RequestParam(required = false) String activity,
                                         @RequestParam(required = false) UUID semesterId, @RequestParam(required = false) String sort,
                                         @RequestParam(required = false) List<UUID> ids) {
        CentreRef c = access.centre(cu.user(), id, What.READ);
        CentreViews.File f = views.export(c, semesterId, new Query(q, programmeId, level, registration, fee, activity, sort,
                ids == null ? null : new HashSet<>(ids)), format, access.actor(cu.user()));
        return file(f);
    }

    static ResponseEntity<byte[]> file(CentreViews.File f) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(f.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(f.name()).build().toString())
                .body(f.bytes());
    }

    @GetMapping("/{id}/students/{studentId}")
    public Map<String, Object> record(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID studentId,
                                      @RequestParam(required = false) UUID semesterId) {
        return views.record(access.centre(cu.user(), id, What.READ), studentId, semesterId);
    }

    @GetMapping("/{id}/students/{studentId}/notes")
    public Map<String, Object> notes(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID studentId) {
        return views.notes(access.centre(cu.user(), id, What.READ), studentId);
    }

    @PostMapping("/{id}/students/{studentId}/notes")
    public ResponseEntity<Map<String, Object>> addNote(CurrentUserArg.Holder cu, @PathVariable UUID id, @PathVariable UUID studentId,
                                                       @RequestBody NoteIn in) {
        CentreRef c = access.centre(cu.user(), id, What.WRITE);
        return ResponseEntity.status(HttpStatus.CREATED).body(views.addNote(c, studentId, in, access.actor(cu.user())));
    }

    @GetMapping("/{id}/payments")
    public Map<String, Object> payments(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestParam(required = false) UUID semesterId,
                                        @RequestParam(required = false) String q, @RequestParam(required = false) String status,
                                        @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return views.payments(access.centre(cu.user(), id, What.READ), semesterId, q, status, page, size);
    }

    @GetMapping("/{id}/profile")
    public Map<String, Object> profile(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return profiles.profile(access.centre(cu.user(), id, What.READ));
    }

    @PostMapping("/{id}/change-requests")
    public ResponseEntity<Map<String, Object>> request(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody ChangeRequestIn in) {
        CentreRef c = access.centre(cu.user(), id, What.WRITE);
        return ResponseEntity.status(HttpStatus.CREATED).body(profiles.request(c, in, access.actor(cu.user())));
    }

    @PostMapping("/{id}/messages")
    public ResponseEntity<Map<String, Object>> message(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody StudentMessageIn in) {
        CentreRef c = access.centre(cu.user(), id, What.MESSAGE);
        return ResponseEntity.status(HttpStatus.CREATED).body(messages.toStudents(c, in, access.actor(cu.user()), cu.user().activeRole()));
    }

    @GetMapping("/{id}/sessions")
    public Map<String, Object> sessions(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestParam(required = false) String when,
                                        @RequestParam(required = false) String kind, @RequestParam(defaultValue = "0") int page,
                                        @RequestParam(defaultValue = "25") int size) {
        CentreRef c = access.centre(cu.user(), id, What.READ);
        return sessions.list(c.id(), when, kind, page, Math.min(100, Math.max(1, size)));
    }

    @PostMapping("/{id}/sessions")
    public ResponseEntity<Map<String, Object>> addSession(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody SessionIn in) {
        CentreRef c = access.centre(cu.user(), id, What.WRITE);
        return ResponseEntity.status(HttpStatus.CREATED).body(sessions.create(c, in, access.actor(cu.user())));
    }
}
