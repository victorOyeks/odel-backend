package com.odel.reporting.service;

import com.odel.reporting.dto.PeerDtos.CompletionItem;
import com.odel.reporting.entity.StudentRow;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Assessment completion: "–" until assessment-service answers; then coursework set, the share completed and those not started. */
class AssessmentCompletionTest {
    static StudentRow student(UUID id, String centre) {
        return new StudentRow(id, UUID.randomUUID(), "WU/ODL/24/" + id.toString().substring(0, 4), "Student", null, "BSC", "B.Sc. Computer Science", 200,
                null, centre, "ACTIVE", true, 6, 18, true, null, false, false, 0, null);
    }

    @Test
    void beforeAssessmentsExistTheColumnsWait() {
        List<StudentRow> students = List.of(student(UUID.randomUUID(), "Akure"), student(UUID.randomUUID(), "Akure"));
        assertThat(ReportService.completionLine(students, Map.of(), false)).containsExactly(2, "–", "–", "–");
    }

    @Test
    void completionIsTheShareOfSetCourseworkDone() {
        UUID adeola = UUID.randomUUID(), chidi = UUID.randomUUID(), kemi = UUID.randomUUID();
        List<StudentRow> students = List.of(student(adeola, "Akure"), student(chidi, "Akure"), student(kemi, "Akure"));
        Map<UUID, CompletionItem> data = Map.of(adeola, new CompletionItem(adeola, 4, 3), chidi, new CompletionItem(chidi, 4, 0));
        assertThat(ReportService.completionLine(students, data, true)).containsExactly(3, 2, 38, 1);
    }

    @Test
    void studentsAreGroupedByCentreProgrammeOrLevel() {
        StudentRow row = student(UUID.randomUUID(), null);
        assertThat(ReportService.groupName("CENTRE", row)).isEqualTo("No centre");
        assertThat(ReportService.groupName("PROGRAMME", row)).isEqualTo("B.Sc. Computer Science");
        assertThat(ReportService.groupName("LEVEL", row)).isEqualTo("200 level");
    }

    @Test
    void theNucPackIsNamedForTheSession() {
        assertThat(NucPackService.fileName("2026/2027")).isEqualTo("nuc-pack-2026-2027.zip");
        assertThat(NucPackService.fileName(null)).isEqualTo("nuc-pack.zip");
        assertThat(NucPackService.contents("Wesley University", "2026/2027", "2026/2027 · 1st semester", List.of("01-enrolment.pdf")))
                .contains("Session: 2026/2027").contains("01-enrolment.pdf");
    }
}
