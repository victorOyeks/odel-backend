package com.odel.results.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.tenancy.TenantContext;
import com.odel.results.dto.MiscDtos.*;
import com.odel.results.dto.PeerDtos.*;
import com.odel.results.entity.*;
import com.odel.results.repository.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.*;
import java.util.stream.Collectors;

/** For other services (B7 centres and dashboards, B8 coursework, academic-service's weight check). Published results only, except the CA hook. */
@Service
public class InternalResultsService {
    private final SheetRepository sheets;
    private final SheetRowRepository rows;
    private final TermRepository terms;
    private final TermService termService;
    private final SheetService sheetService;
    private final Directory directory;
    private final AuditService audit;
    private final Clock clock;

    public InternalResultsService(SheetRepository sheets, SheetRowRepository rows, TermRepository terms, TermService termService, SheetService sheetService,
                                  Directory directory, AuditService audit, Clock clock) {
        this.sheets = sheets;
        this.rows = rows;
        this.terms = terms;
        this.termService = termService;
        this.sheetService = sheetService;
        this.directory = directory;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public StudentResults student(UUID studentId) {
        List<Term> ts = terms.forStudent(studentId);
        List<TermBrief> briefs = ts.stream().map(t -> new TermBrief(t.getSemesterId(), Directory.label(t.getSessionName(), t.getSemesterNumber()),
                "RELEASED".equals(t.getStatus()) ? t.getGpa() : null, "RELEASED".equals(t.getStatus()) ? t.getCgpa() : null, t.getStanding(), t.getStatus())).toList();
        Set<UUID> released = ts.stream().filter(t -> "RELEASED".equals(t.getStatus())).map(Term::getSemesterId).collect(Collectors.toSet());
        List<CourseBrief> courses = new ArrayList<>();
        for (SheetRow r : rows.forStudent(studentId)) {
            Sheet s = sheets.findInTenant(r.getSheetId()).orElse(null);
            if (s == null || s.getStatus() != Sheet.Status.PUBLISHED || !released.contains(s.getSemesterId())) continue;
            courses.add(new CourseBrief(s.getCourseCode(), s.getSemesterId(), r.getTotal(), r.getGrade(), r.getPoint()));
        }
        TermService.Worked w = termService.work(List.of(studentId), null, null).get(studentId);
        List<String> carry = w == null || w.terms().isEmpty() ? List.of() : w.terms().get(w.terms().size() - 1).carryOversOutstanding();
        BigDecimal cgpa = ts.stream().filter(t -> "RELEASED".equals(t.getStatus())).reduce((a, b) -> b).map(Term::getCgpa).orElse(null);
        return new StudentResults(studentId, briefs, cgpa, carry, courses);
    }

    @Transactional(readOnly = true)
    public CourseResults course(UUID courseId, UUID semesterId) {
        Sheet s = sheets.find(courseId, semesterId).orElseThrow(ApiException::notFound);
        List<CourseRow> list = s.getStatus() != Sheet.Status.PUBLISHED ? List.of() : rows.forSheet(s.getId()).stream()
                .map(r -> new CourseRow(r.getStudentId(), r.getMatricNumber(), r.getCa(), r.getExam(), r.getTotal(), r.getGrade(), r.getPoint())).toList();
        return new CourseResults(new SheetBrief(s.getId(), s.getStatus().name()), list);
    }

    @Transactional(readOnly = true)
    public CentreResults centre(UUID centreId, UUID semesterId) {
        SemesterItem sem = directory.require(semesterId);
        List<Sheet> semSheets = sheets.forSemester(sem.id());
        List<SheetRow> rs = rows.forSheets(semSheets.stream().map(Sheet::getId).toList()).stream().filter(r -> centreId.equals(r.getCentreId())).toList();
        Set<UUID> published = semSheets.stream().filter(s -> s.getStatus() == Sheet.Status.PUBLISHED).map(Sheet::getId).collect(Collectors.toSet());
        Set<UUID> students = rs.stream().map(SheetRow::getStudentId).collect(Collectors.toSet());
        List<SheetRow> pub = rs.stream().filter(r -> published.contains(r.getSheetId()) && r.getPoint() != null).toList();
        long passed = pub.stream().filter(r -> r.getPoint() > 0).count();
        List<Term> ts = terms.forSemester(sem.id()).stream().filter(t -> students.contains(t.getStudentId()) && "RELEASED".equals(t.getStatus())).toList();
        int probation = (int) ts.stream().filter(t -> !"GOOD".equals(t.getStanding())).count();
        BigDecimal avg = ts.isEmpty() ? null : ts.stream().map(Term::getGpa).reduce(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal.valueOf(ts.size()), 2, RoundingMode.HALF_UP);
        return new CentreResults(students.size(), ts.size(), pub.isEmpty() ? null : (int) Math.round(passed * 100.0 / pub.size()), probation, avg);
    }

    /** B8's gradebook hands coursework over while the sheet can still be edited. */
    @Transactional
    public CaApplied ca(CaIn in) {
        if (in.courseId() == null || in.semesterId() == null) throw ApiException.badRequest("invalid", "courseId and semesterId are needed.");
        SemesterItem sem = directory.semester(in.semesterId());
        Sheet s = sheets.find(in.courseId(), in.semesterId()).orElseGet(() -> directory.course(sem, in.courseId()).map(c -> sheetService.ensure(sem, c)).orElse(null));
        if (s == null) throw ApiException.notFound();
        if (!s.editable()) throw new ApiException(HttpStatus.CONFLICT, "sheet_locked", s.getCourseCode() + " is submitted; coursework can no longer change.");
        GradingInForce g = directory.grading(s.getSessionId());
        Map<UUID, SheetRow> byStudent = rows.forSheet(s.getId()).stream().collect(Collectors.toMap(SheetRow::getStudentId, r -> r));
        int applied = 0, skipped = 0;
        for (CaItem it : in.items() == null ? List.<CaItem>of() : in.items()) {
            SheetRow r = byStudent.get(it.studentId());
            int max = r == null ? 0 : Directory.rulesFor(g, r.getProgrammeId()).caWeight();
            if (r == null || it.score() == null || it.score().signum() < 0 || it.score().compareTo(BigDecimal.valueOf(max)) > 0) { skipped++; continue; }
            r.setCa(it.score().setScale(2, RoundingMode.HALF_UP));
            applied++;
        }
        List<SheetRow> all = new ArrayList<>(byStudent.values());
        sheetService.regrade(s, all, g);
        rows.saveAll(all);
        s.setCaSource(Sheet.CaSource.COURSEWORK);
        s.setUpdatedAt(clock.instant());
        sheets.save(s);
        audit.record(new AuditService.Entry(TenantContext.require(), AuditService.Actor.SYSTEM, "RESULTS_CA_FROM_COURSEWORK", "result_sheet", s.getId(),
                "Coursework from the gradebook for " + s.getCourseCode() + " (" + applied + " scores)", null, SheetService.withRefs(s, Map.of("applied", applied))));
        return new CaApplied(applied, skipped);
    }

    @Transactional(readOnly = true)
    public ScoresExist scoresExist(UUID sessionId, UUID programmeId) {
        List<Sheet> list = sheets.forSession(sessionId);
        int n = 0;
        for (Sheet s : list) {
            boolean any = rows.forSheet(s.getId()).stream().anyMatch(r -> (programmeId == null || programmeId.equals(r.getProgrammeId()))
                    && (r.getCa() != null || r.getExam() != null));
            if (any) n++;
        }
        return new ScoresExist(n > 0, n);
    }
}
