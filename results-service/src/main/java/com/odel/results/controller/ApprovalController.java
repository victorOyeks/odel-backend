package com.odel.results.controller;

import com.odel.common.files.Csv;
import com.odel.common.security.CurrentUserArg;
import com.odel.results.dto.ApprovalDtos.*;
import com.odel.results.dto.SheetDtos.SheetView;
import com.odel.results.service.ApprovalService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** RS-08 … RS-13c and RS-17 …: approvals, returns, Senate, broadsheets and summaries. */
@RestController
@RequestMapping("/api/v1/results")
public class ApprovalController {
    private final ApprovalService approvals;

    public ApprovalController(ApprovalService approvals) {
        this.approvals = approvals;
    }

    @GetMapping("/approvals")
    public Inbox inbox(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId) {
        return approvals.inbox(cu.user(), semesterId);
    }

    @PostMapping("/sheets/{id}/approve")
    public SheetView approve(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody(required = false) CommentIn in) {
        return approvals.approve(cu.user(), id, in);
    }

    @PostMapping("/sheets/{id}/return")
    public SheetView returnOne(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody CommentIn in) {
        return approvals.returnOne(cu.user(), id, in);
    }

    @PostMapping("/approvals/approve")
    public BulkApproved approveAll(CurrentUserArg.Holder cu, @RequestBody BulkApproveIn in) {
        return approvals.approveAll(cu.user(), in);
    }

    @PostMapping("/approvals/return")
    public BulkReturned returnMany(CurrentUserArg.Holder cu, @RequestBody BulkReturnIn in) {
        return approvals.returnMany(cu.user(), in);
    }

    @GetMapping("/senate")
    public SenateView senate(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId) {
        return approvals.senate(cu.user(), semesterId);
    }

    @GetMapping("/senate/waiting")
    public SenateWaiting senateWaiting(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId) {
        return approvals.senateWaiting(cu.user(), semesterId);
    }

    @PostMapping("/senate/decisions")
    public SenateDecisionView decide(CurrentUserArg.Holder cu, @RequestBody SenateIn in) {
        return approvals.decide(cu.user(), in);
    }

    @PostMapping("/senate/changes/note")
    public Noted note(CurrentUserArg.Holder cu, @RequestBody NoteIn in) {
        return approvals.note(cu.user(), in);
    }

    /** RS-09: a department's broadsheet at a level, or (B10) one programme's: departmentId or programmeId. */
    @GetMapping("/broadsheet")
    public Broadsheet broadsheet(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId,
                                 @RequestParam(required = false) UUID departmentId, @RequestParam(required = false) UUID programmeId,
                                 @RequestParam(required = false) Integer level) {
        return approvals.broadsheet(cu.user(), semesterId, departmentId, programmeId, level);
    }

    /** B10: the same broadsheet as an Excel file. */
    @GetMapping("/broadsheet.xlsx")
    public ResponseEntity<byte[]> broadsheetXlsx(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId,
                                                 @RequestParam(required = false) UUID departmentId, @RequestParam(required = false) UUID programmeId,
                                                 @RequestParam(required = false) Integer level) {
        Broadsheet sheet = approvals.broadsheet(cu.user(), semesterId, departmentId, programmeId, level);
        byte[] body = com.odel.results.service.XlsxWriter.write("Broadsheet", com.odel.results.service.BroadsheetFiles.header(sheet),
                com.odel.results.service.BroadsheetFiles.rows(sheet));
        return file(body, com.odel.results.service.BroadsheetFiles.fileName(sheet, "xlsx"),
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    }

    /** B10: the same broadsheet as an A4 landscape PDF. */
    @GetMapping("/broadsheet.pdf")
    public ResponseEntity<byte[]> broadsheetPdf(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId,
                                                @RequestParam(required = false) UUID departmentId, @RequestParam(required = false) UUID programmeId,
                                                @RequestParam(required = false) Integer level) {
        Broadsheet sheet = approvals.broadsheet(cu.user(), semesterId, departmentId, programmeId, level);
        String programmeName = approvals.programmeName(sheet.semester().id(), programmeId);
        String title = com.odel.results.service.BroadsheetFiles.title(sheet, programmeName);
        String subtitle = sheet.students().size() + " students" + (sheet.cards().passRate() == null ? "" : " · pass rate " + sheet.cards().passRate() + "%");
        byte[] body = com.odel.results.service.PdfTable.write(approvals.universityName(), title, subtitle,
                com.odel.results.service.BroadsheetFiles.header(sheet), com.odel.results.service.BroadsheetFiles.rows(sheet), null);
        return file(body, com.odel.results.service.BroadsheetFiles.fileName(sheet, "pdf"), "application/pdf");
    }

    static ResponseEntity<byte[]> file(byte[] body, String fileName, String contentType) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(contentType))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fileName + "\"")
                .body(body);
    }

    @GetMapping(value = "/broadsheet.csv", produces = "text/csv")
    public ResponseEntity<String> broadsheetCsv(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId, @RequestParam UUID departmentId,
                                                @RequestParam(required = false) Integer level) {
        Broadsheet b = approvals.broadsheet(cu.user(), semesterId, departmentId, level);
        List<String> head = new ArrayList<>(List.of("matric_number", "full_name", "centre", "programme"));
        for (BroadCourse c : b.courses()) head.add(c.code());
        head.addAll(List.of("units", "gpa", "cgpa", "standing", "flags"));
        StringBuilder sb = new StringBuilder(Csv.line(head));
        for (BroadStudent s : b.students()) {
            List<String> row = new ArrayList<>(List.of(s.matricNumber(), s.fullName(), nz(s.centre()), nz(s.programme())));
            for (BroadCourse c : b.courses()) {
                Cell cell = s.cells().stream().filter(x -> x.courseId().equals(c.id())).findFirst().orElse(null);
                row.add(cell == null ? "" : cell.grade() == null ? "missing" : (cell.total() == null ? "" : cell.total() + " ") + cell.grade());
            }
            row.addAll(List.of(Integer.toString(s.units()), s.gpa() == null ? "" : s.gpa().toPlainString(), s.cgpa() == null ? "" : s.cgpa().toPlainString(),
                    s.standing(), String.join("; ", s.flags())));
            sb.append(Csv.line(row));
        }
        return csv(sb.toString(), "broadsheet.csv");
    }

    @GetMapping(value = "/graduation.csv", produces = "text/csv")
    public ResponseEntity<String> graduationCsv(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId, @RequestParam UUID departmentId,
                                                @RequestParam(required = false) Integer level) {
        Broadsheet b = approvals.broadsheet(cu.user(), semesterId, departmentId, level);
        StringBuilder sb = new StringBuilder(Csv.line(List.of("matric_number", "full_name", "programme", "cgpa", "status", "class_of_degree", "reasons")));
        for (BroadStudent s : b.students()) {
            if (s.graduation() == null) continue;
            sb.append(Csv.line(List.of(s.matricNumber(), s.fullName(), nz(s.programme()), s.cgpa() == null ? "" : s.cgpa().toPlainString(), s.graduation().status(),
                    nz(s.graduation().degreeClass()), String.join("; ", s.graduation().reasons()))));
        }
        return csv(sb.toString(), "graduation-list.csv");
    }

    @GetMapping("/summary")
    public Summary summary(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID semesterId, @RequestParam(required = false) UUID facultyId) {
        return approvals.summary(cu.user(), semesterId, facultyId);
    }

    static String nz(String s) {
        return s == null ? "" : s;
    }

    static ResponseEntity<String> csv(String body, String name) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(MediaType.parseMediaType("text/csv")).body(body);
    }
}
