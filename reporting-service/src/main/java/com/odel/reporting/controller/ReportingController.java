package com.odel.reporting.controller;

import com.odel.common.security.CurrentUserArg;
import com.odel.reporting.dto.ViewDtos.*;
import com.odel.reporting.service.*;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** Dashboards, lists and reports (docs/api-b7-reporting.md): CD-01, CD-09, DR-01 … DR-08, MG-01 … MG-05. Read only, except refresh and settings. */
@RestController
@RequestMapping("/api/v1/reporting")
public class ReportingController {
    private final DashboardService dashboards;
    private final ListService lists;
    private final ReportService reports;
    private final ControlService control;

    private final com.odel.reporting.service.NucPackService packs;

    public ReportingController(DashboardService dashboards, ListService lists, ReportService reports, ControlService control,
                               com.odel.reporting.service.NucPackService packs) {
        this.packs = packs;
        this.dashboards = dashboards;
        this.lists = lists;
        this.reports = reports;
        this.control = control;
    }

    // ---- coordinator
    @GetMapping("/coordinator/centres")
    public CentreList myCentres(CurrentUserArg.Holder cu) {
        return dashboards.myCentres(cu.user());
    }

    @GetMapping("/coordinator/dashboard")
    public CoordinatorDashboard coordinator(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID centreId) {
        return dashboards.coordinator(cu.user(), centreId);
    }

    // ---- lists
    @GetMapping("/students")
    public StudentPage students(CurrentUserArg.Holder cu, @RequestParam(required = false) UUID centreId, @RequestParam(required = false) UUID programmeId,
                                @RequestParam(required = false) Integer level, @RequestParam(required = false) String fee,
                                @RequestParam(required = false) String registered, @RequestParam(required = false) String active,
                                @RequestParam(required = false) String inactive, @RequestParam(required = false) String q,
                                @RequestParam(required = false) String sort, @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return lists.students(cu.user(), centreId, programmeId, level, fee, registered, active, inactive, q, sort, page, size);
    }

    @GetMapping("/centres")
    public CentrePage centres(CurrentUserArg.Holder cu, @RequestParam(required = false) String sort, @RequestParam(required = false) String dir,
                              @RequestParam(required = false) String status, @RequestParam(required = false) String q,
                              @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return lists.centres(cu.user(), sort, dir, status, q, page, size);
    }

    @GetMapping("/centres/{centreId}")
    public CentreDetail centre(CurrentUserArg.Holder cu, @PathVariable UUID centreId) {
        return dashboards.centre(cu.user(), centreId);
    }

    @GetMapping("/centres/{centreId}/courses")
    public CentreCoursePage centreCourses(CurrentUserArg.Holder cu, @PathVariable UUID centreId, @RequestParam(required = false) String q,
                                          @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return lists.centreCourses(cu.user(), centreId, q, page, size);
    }

    @GetMapping("/courses")
    public CoursePage courses(CurrentUserArg.Holder cu, @RequestParam(required = false) String filter, @RequestParam(required = false) String q,
                              @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return lists.courses(cu.user(), filter, q, page, size);
    }

    @GetMapping("/courses/{courseId}")
    public CourseDetail course(CurrentUserArg.Holder cu, @PathVariable UUID courseId) {
        return dashboards.course(cu.user(), courseId);
    }

    @GetMapping("/programmes")
    public ProgrammePage programmes(CurrentUserArg.Holder cu, @RequestParam(required = false) String sort, @RequestParam(required = false) String dir,
                                    @RequestParam(required = false) String q, @RequestParam(required = false) Integer page,
                                    @RequestParam(required = false) Integer size) {
        return lists.programmes(cu.user(), sort, dir, q, page, size);
    }

    // ---- director, management
    @GetMapping("/director/dashboard")
    public DirectorDashboard director(CurrentUserArg.Holder cu) {
        return dashboards.director(cu.user());
    }

    @GetMapping("/management/overview")
    public ManagementOverview management(CurrentUserArg.Holder cu) {
        return dashboards.management(cu.user());
    }

    @GetMapping("/management/overview.pdf")
    public ResponseEntity<byte[]> managementPdf(CurrentUserArg.Holder cu) {
        return file(reports.overviewPdf(cu.user(), dashboards.management(cu.user())));
    }

    @GetMapping("/results")
    public ResultsView results(CurrentUserArg.Holder cu) {
        return dashboards.results(cu.user());
    }

    // ---- reports
    @GetMapping("/reports")
    public ReportTypes reportTypes(CurrentUserArg.Holder cu) {
        return reports.types(cu.user());
    }

    @GetMapping("/reports/{type}")
    public ReportPreview preview(CurrentUserArg.Holder cu, @PathVariable String type, @RequestParam(required = false) String groupBy,
                                 @RequestParam(required = false) UUID centreId, @RequestParam(required = false) UUID programmeId,
                                 @RequestParam(required = false) Integer level, @RequestParam(required = false) String fee,
                                 @RequestParam(required = false) String registered, @RequestParam(required = false) String active,
                                 @RequestParam(required = false) String inactive, @RequestParam(required = false) String filter,
                                 @RequestParam(required = false) String status, @RequestParam(required = false) String q) {
        return reports.preview(cu.user(), type, new ReportService.Params(groupBy, centreId, programmeId, level, fee, registered, active, inactive, filter, status, q));
    }

    @GetMapping("/reports/{type}/download")
    public ResponseEntity<byte[]> download(CurrentUserArg.Holder cu, @PathVariable String type, @RequestParam(required = false) String format,
                                           @RequestParam(required = false) String groupBy, @RequestParam(required = false) UUID centreId,
                                           @RequestParam(required = false) UUID programmeId, @RequestParam(required = false) Integer level,
                                           @RequestParam(required = false) String fee, @RequestParam(required = false) String registered,
                                           @RequestParam(required = false) String active, @RequestParam(required = false) String inactive,
                                           @RequestParam(required = false) String filter, @RequestParam(required = false) String status,
                                           @RequestParam(required = false) String q) {
        return file(reports.download(cu.user(), type, format,
                new ReportService.Params(groupBy, centreId, programmeId, level, fee, registered, active, inactive, filter, status, q)));
    }

    static ResponseEntity<byte[]> file(ReportService.File f) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(f.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(f.fileName()).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(f.bytes());
    }

    // ---- B10 NUC report pack (RP-04, RP-06)
    /** Builds the pack now and downloads it (a zip of PDFs and Excel files); it is kept under Past packs. */
    @PostMapping("/nuc-packs")
    public ResponseEntity<byte[]> buildPack(CurrentUserArg.Holder cu) {
        return file(packs.build(cu.user()));
    }

    @GetMapping("/nuc-packs")
    public com.odel.common.PageResponse<com.odel.reporting.service.NucPackService.Pack> pastPacks(CurrentUserArg.Holder cu,
                                                                                                @RequestParam(defaultValue = "0") int page,
                                                                                                @RequestParam(defaultValue = "25") int size) {
        return packs.list(cu.user(), page, size);
    }

    @GetMapping("/nuc-packs/{id}/download")
    public ResponseEntity<byte[]> downloadPack(CurrentUserArg.Holder cu, @PathVariable UUID id) {
        return file(packs.download(cu.user(), id));
    }

    // ---- freshness and settings
    @GetMapping("/status")
    public Status status(CurrentUserArg.Holder cu) {
        return control.status(cu.user());
    }

    @PostMapping("/refresh")
    public ResponseEntity<Started> refresh(CurrentUserArg.Holder cu) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(control.refreshNow(cu.user()));
    }

    @GetMapping("/settings")
    public SettingsView settings(CurrentUserArg.Holder cu) {
        return control.settings(cu.user());
    }

    @PutMapping("/settings")
    public SettingsView saveSettings(CurrentUserArg.Holder cu, @RequestBody SettingsView in) {
        return control.saveSettings(cu.user(), in);
    }
}
