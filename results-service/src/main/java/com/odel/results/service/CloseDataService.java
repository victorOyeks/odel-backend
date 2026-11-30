package com.odel.results.service;

import com.odel.results.dto.CloseDtos.*;
import com.odel.results.dto.PeerDtos.*;
import com.odel.results.entity.Sheet;
import com.odel.results.entity.SheetRow;
import com.odel.results.repository.ChangeRequestRepository;
import com.odel.results.repository.SheetRepository;
import com.odel.results.repository.SheetRowRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * What academic-service needs to check and close a semester (B11): every sheet's status, open change requests, Incomplete grades
 * still open, and each student's published outcome (standing, carry-overs, graduation at the final level).
 */
@Service
public class CloseDataService {
    private final SheetRepository sheets;
    private final SheetRowRepository rows;
    private final ChangeRequestRepository changes;
    private final TermService termService;
    private final Directory directory;

    public CloseDataService(SheetRepository sheets, SheetRowRepository rows, ChangeRequestRepository changes, TermService termService,
                            Directory directory) {
        this.sheets = sheets;
        this.rows = rows;
        this.changes = changes;
        this.termService = termService;
        this.directory = directory;
    }

    /** The semester's sheets, open change requests, open Incomplete grades and every student's published outcome. */
    @Transactional(readOnly = true)
    public CloseData closeData(UUID semesterId) {
        SemesterItem semester = directory.require(semesterId);
        List<Sheet> semesterSheets = sheets.forSemester(semester.id());
        List<CloseSheet> sheetList = new ArrayList<>();
        Map<UUID, Sheet> publishedById = new HashMap<>();
        for (Sheet sheet : semesterSheets) {
            sheetList.add(new CloseSheet(sheet.getCourseId(), sheet.getCourseCode(), sheet.getStatus().name()));
            if (sheet.getStatus() == Sheet.Status.PUBLISHED) {
                publishedById.put(sheet.getId(), sheet);
            }
        }
        List<SheetRow> publishedRows = rows.forSheets(publishedById.keySet());
        int openChanges = (int) changes.countOpenInSemester(semester.id());
        List<Incomplete> incompletes = incompletes(publishedRows, publishedById);
        List<Outcome> outcomes = outcomes(semester, publishedRows, publishedById);
        return new CloseData(semester.id(), sheetList, openChanges, incompletes, outcomes);
    }

    private List<Incomplete> incompletes(List<SheetRow> publishedRows, Map<UUID, Sheet> publishedById) {
        List<Incomplete> out = new ArrayList<>();
        for (SheetRow row : publishedRows) {
            if (!ResultMath.INCOMPLETE_GRADE.equals(row.getGrade())) {
                continue;
            }
            Sheet sheet = publishedById.get(row.getSheetId());
            out.add(new Incomplete(row.getStudentId(), row.getMatricNumber(), row.getFullName(), sheet.getCourseId(), sheet.getCourseCode()));
        }
        return out;
    }

    /** Each student with published rows: the semester worked out under the programme's standing rules. */
    private List<Outcome> outcomes(SemesterItem semester, List<SheetRow> publishedRows, Map<UUID, Sheet> publishedById) {
        Map<UUID, List<SheetRow>> rowsByStudent = new LinkedHashMap<>();
        for (SheetRow row : publishedRows) {
            rowsByStudent.computeIfAbsent(row.getStudentId(), key -> new ArrayList<>()).add(row);
        }
        if (rowsByStudent.isEmpty()) {
            return List.of();
        }
        GradingInForce grading = directory.grading(semester.sessionId());
        Map<UUID, List<UUID>> studentsByProgramme = new HashMap<>();
        for (List<SheetRow> studentRows : rowsByStudent.values()) {
            SheetRow first = studentRows.get(0);
            studentsByProgramme.computeIfAbsent(first.getProgrammeId(), key -> new ArrayList<>()).add(first.getStudentId());
        }
        Map<UUID, TermService.Worked> worked = new HashMap<>();
        for (Map.Entry<UUID, List<UUID>> entry : studentsByProgramme.entrySet()) {
            Standing standing = Directory.rulesFor(grading, entry.getKey()).standing();
            worked.putAll(termService.work(entry.getValue(), null, standing));
        }
        List<Outcome> out = new ArrayList<>();
        for (List<SheetRow> studentRows : rowsByStudent.values()) {
            out.add(outcome(semester, studentRows, publishedById, worked, grading));
        }
        return out;
    }

    private Outcome outcome(SemesterItem semester, List<SheetRow> studentRows, Map<UUID, Sheet> publishedById,
                            Map<UUID, TermService.Worked> worked, GradingInForce grading) {
        SheetRow first = studentRows.get(0);
        List<CarryCourse> carryOvers = carryOvers(studentRows, publishedById);
        TermService.Worked studentWork = worked.get(first.getStudentId());
        ResultMath.TermOut term = null;
        if (studentWork != null) {
            term = studentWork.term(semester.id()).orElse(null);
        }
        if (term == null) {
            return new Outcome(
                    first.getStudentId(),
                    first.getMatricNumber(),
                    first.getFullName(),
                    first.getLevel(),
                    null,
                    null,
                    "GOOD",
                    carryOvers,
                    null,
                    null,
                    List.of());
        }
        ResultMath.Graduation graduation = graduation(semester, first.getProgrammeId(), term, grading);
        return new Outcome(
                first.getStudentId(),
                first.getMatricNumber(),
                first.getFullName(),
                term.level(),
                term.gpa(),
                term.cgpa(),
                term.standing(),
                carryOvers,
                graduation == null ? null : graduation.status(),
                graduation == null ? null : graduation.degreeClass(),
                graduation == null ? List.of() : graduation.reasons());
    }

    /** Failed (0 points) and still-Incomplete courses of the semester: both are taken again. */
    static List<CarryCourse> carryOvers(List<SheetRow> studentRows, Map<UUID, Sheet> publishedById) {
        List<CarryCourse> out = new ArrayList<>();
        for (SheetRow row : studentRows) {
            Sheet sheet = publishedById.get(row.getSheetId());
            boolean failed = row.getPoint() != null && row.getPoint() == 0;
            boolean incomplete = ResultMath.INCOMPLETE_GRADE.equals(row.getGrade());
            if (!failed && !incomplete) {
                continue;
            }
            String reason = "FAILED";
            if (incomplete) {
                reason = "INCOMPLETE";
            }
            out.add(new CarryCourse(
                    sheet.getCourseId(),
                    sheet.getCourseCode(),
                    sheet.getCourseTitle(),
                    sheet.getUnits(),
                    sheet.getSemesterNumber(),
                    reason));
        }
        return out;
    }

    private ResultMath.Graduation graduation(SemesterItem semester, UUID programmeId, ResultMath.TermOut term, GradingInForce grading) {
        ProgrammeRules programme = Directory.programme(grading, programmeId);
        if (programme == null) {
            return null;
        }
        Standing standing = Directory.rulesFor(grading, programmeId).standing();
        boolean carryOverBeforeGraduating = standing != null && Boolean.TRUE.equals(standing.carryOverBeforeGraduating());
        List<DegreeClass> classes = List.of();
        if (standing != null && standing.classes() != null) {
            classes = standing.classes();
        }
        return ResultMath.graduation(
                term.level(),
                programme.finalLevel(),
                programme.minUnitsToGraduate(),
                semester.number(),
                term.cumUnitsPassed(),
                term.cgpa(),
                term.carryOversOutstanding(),
                term.pending(),
                carryOverBeforeGraduating,
                classes);
    }
}
