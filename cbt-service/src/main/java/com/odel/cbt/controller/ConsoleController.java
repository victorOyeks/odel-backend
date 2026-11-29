package com.odel.cbt.controller;

import com.odel.cbt.dto.CbtDtos.*;
import com.odel.cbt.service.*;
import com.odel.common.security.CurrentUserArg;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/** The exam-day console (invigilator, coordinator, ODeL admin; exam officer reads): CO-04 … CO-06b, XO-10, XO-10b. */
@RestController
@RequestMapping("/api/v1/cbt")
public class ConsoleController {
    private final ConsoleService console;

    public ConsoleController(ConsoleService console) {
        this.console = console;
    }

    @GetMapping("/console/sittings")
    public Map<String, Object> today(CurrentUserArg.Holder cu, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                     @RequestParam(required = false) UUID centreId) {
        return console.today(cu.user(), date, centreId);
    }

    @GetMapping("/console/sittings/{id}")
    public Map<String, Object> get(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return console.console(cu.user(), id);
    }

    @PostMapping("/console/sittings/{id}/start")
    public Map<String, Object> start(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) ConfirmIn in) {
        return console.start(cu.user(), id, in);
    }

    @PostMapping("/console/sittings/{id}/pause")
    public Map<String, Object> pause(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) ReasonIn in) {
        return console.pause(cu.user(), id, in);
    }

    @PostMapping("/console/sittings/{id}/resume")
    public Map<String, Object> resume(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return console.resume(cu.user(), id);
    }

    @PostMapping("/console/sittings/{id}/extra-time")
    public Map<String, Object> roomExtra(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody MinutesIn in) {
        return console.roomExtraTime(cu.user(), id, in);
    }

    @PostMapping("/console/candidates/{id}/extra-time")
    public Map<String, Object> extra(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody MinutesIn in) {
        return console.candidateExtraTime(cu.user(), id, in);
    }

    @PostMapping("/console/candidates/{id}/move")
    public Map<String, Object> move(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody MoveIn in) {
        return console.move(cu.user(), id, in);
    }

    @PostMapping("/console/candidates/{id}/end")
    public Map<String, Object> endCandidate(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) ReasonIn in) {
        return console.endCandidate(cu.user(), id, in);
    }

    @PostMapping("/console/sittings/{id}/incidents")
    public IncidentView incident(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody IncidentIn in) {
        return console.incident(cu.user(), id, in);
    }

    @PostMapping("/console/sittings/{id}/end")
    public Map<String, Object> end(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) ConfirmIn in) {
        return console.end(cu.user(), id, in);
    }

    @GetMapping("/console/sittings/{id}/report")
    public Map<String, Object> report(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return console.report(cu.user(), id);
    }

    @GetMapping("/console/sittings/{id}/report.pdf")
    public ResponseEntity<byte[]> reportPdf(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"session-report.pdf\"").body(console.reportPdf(cu.user(), id));
    }

    @GetMapping("/console/sittings/{id}/report.csv")
    public ResponseEntity<String> reportCsv(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"session-report.csv\"").body(console.reportCsv(cu.user(), id));
    }

    @GetMapping("/exam-day")
    public Map<String, Object> examDay(CurrentUserArg.Holder cu, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                       @RequestParam(required = false) Instant slotStartsAt) {
        return console.examDay(cu.user(), date, slotStartsAt);
    }
}
