package com.odel.academic.dto;

import com.odel.academic.dto.GradingDtos.Band;
import com.odel.academic.dto.GradingDtos.Standing;

import java.util.List;
import java.util.UUID;

/** GET /internal/academic/grading: the grading rules in force for a session, per programme, and where each course belongs (B6 results). */
public final class GradingInternalDtos {
    private GradingInternalDtos() {}

    public record SessionRef(UUID id, String name) {}

    public record RulesInForce(int version, int caWeight, int examWeight, int passMark, int scale, boolean roundTotals, List<Band> bands, Standing standing) {}

    public record ProgrammeRules(UUID id, String code, String name, UUID departmentId, UUID facultyId, List<Integer> levels, int finalLevel,
                                 Integer minUnitsToGraduate, boolean ownRules, RulesInForce rules) {}

    public record DepartmentRef(UUID id, String name, String code, UUID facultyId) {}

    public record FacultyRef(UUID id, String name, String code) {}

    public record CourseHome(UUID id, String code, UUID departmentId, List<UUID> programmeIds) {}

    public record GradingInForce(SessionRef session, RulesInForce defaultRules, List<ProgrammeRules> programmes, List<DepartmentRef> departments,
                                 List<FacultyRef> faculties, List<CourseHome> courses) {}
}
