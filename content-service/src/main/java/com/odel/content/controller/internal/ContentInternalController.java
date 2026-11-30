package com.odel.content.controller.internal;

import com.odel.common.tenancy.TenantContext;
import com.odel.content.dto.ContentDtos.HiddenIn;
import com.odel.content.dto.ContentDtos.RecordingIn;
import com.odel.content.dto.ContentDtos.RecordingView;
import com.odel.content.dto.ContentDtos.StudentSummary;
import com.odel.content.service.ArchiveService;
import com.odel.content.service.RecordingService;
import com.odel.content.service.StudentContentService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.UUID;

/** Called by other services only (X-Internal-Key; the university in X-Odel-Tenant-Id). */
@RestController
@RequestMapping("/internal/content")
public class ContentInternalController {
    private final StudentContentService student;
    private final RecordingService recordings;
    private final com.odel.content.service.ReportingFeed reporting;
    private final ArchiveService archive;

    public ContentInternalController(StudentContentService student, RecordingService recordings, com.odel.content.service.ReportingFeed reporting,
                                     ArchiveService archive) {
        this.student = student;
        this.recordings = recordings;
        this.reporting = reporting;
        this.archive = archive;
    }

    /** academic-service (B11): the semester is closed; its courses become a read-only archive. */
    @PostMapping("/semesters/{semesterId}/archive")
    public ArchiveService.Archived archive(@PathVariable UUID semesterId) {
        TenantContext.require();
        return archive.archiveSemester(semesterId);
    }

    /** reporting-service (B7): the latest content activity per student per course of the semester. */
    @GetMapping("/activity")
    public com.odel.content.service.ReportingFeed.Activities activity(@RequestParam UUID semesterId) {
        TenantContext.require();
        return reporting.activity(semesterId);
    }

    /** reporting-service (B7): each course's weeks and how many items a student can open in each (course readiness). */
    @GetMapping("/readiness")
    public com.odel.content.service.ReportingFeed.Readiness readiness(@RequestParam UUID semesterId) {
        TenantContext.require();
        return reporting.readiness(semesterId);
    }

    /** Home and later phases: a student's progress per course in a semester. */
    @GetMapping("/students/{studentId}/summary")
    public StudentSummary summary(@PathVariable UUID studentId, @RequestParam(required = false) UUID semesterId) {
        TenantContext.require();
        return student.summary(studentId, semesterId);
    }

    /** live-service (B4): the video item a class recording goes into (the same one again for the same sourceRef). */
    @PostMapping("/recordings")
    @ResponseStatus(HttpStatus.CREATED)
    public RecordingView createRecording(@RequestBody RecordingIn in) {
        TenantContext.require();
        return recordings.create(in);
    }

    /** live-service streams the Drive download here; it goes straight on to the video host. */
    @PutMapping(value = "/recordings/{itemId}/file", consumes = MediaType.ALL_VALUE)
    public RecordingView uploadRecording(@PathVariable UUID itemId, HttpServletRequest request) throws IOException {
        TenantContext.require();
        return recordings.upload(itemId, request.getInputStream(), request.getContentLengthLong());
    }

    @GetMapping("/recordings/{itemId}")
    public RecordingView recording(@PathVariable UUID itemId) {
        TenantContext.require();
        return recordings.get(itemId);
    }

    @PutMapping("/recordings/{itemId}/hidden")
    public RecordingView hidden(@PathVariable UUID itemId, @RequestBody HiddenIn in) {
        TenantContext.require();
        return recordings.hidden(itemId, in.hidden());
    }
}
