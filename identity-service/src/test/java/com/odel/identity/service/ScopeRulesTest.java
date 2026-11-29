package com.odel.identity.service;

import com.odel.common.security.Role;
import com.odel.common.security.ScopeType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ScopeRulesTest {
    @Test
    void rolesByNameOrLabel() {
        assertThat(ScopeRules.role("Lecturer")).contains(Role.LECTURER);
        assertThat(ScopeRules.role("centre coordinator")).contains(Role.CENTRE_COORDINATOR);
        assertThat(ScopeRules.role("EXAM_OFFICER")).contains(Role.EXAM_OFFICER);
        assertThat(ScopeRules.role("SUPER_ADMIN")).isEmpty();
        assertThat(ScopeRules.role("Student")).isEmpty();
    }

    @Test
    void scopesPerRole() {
        assertThat(ScopeRules.allowed(Role.LECTURER)).contains(ScopeType.COURSE, ScopeType.DEPARTMENT);
        assertThat(ScopeRules.allowed(Role.CENTRE_COORDINATOR)).containsExactly(ScopeType.CENTRE);
        assertThat(ScopeRules.allowed(Role.HOD)).containsExactly(ScopeType.DEPARTMENT);
        assertThat(ScopeRules.allowed(Role.INVIGILATOR)).containsExactly(ScopeType.CENTRE);
        assertThat(ScopeRules.role("Invigilator")).contains(Role.INVIGILATOR);
        assertThat(ScopeRules.invitationLabel(Role.INVIGILATOR, ScopeType.CENTRE, "Akure Study Centre")).isEqualTo("Invigilator for Akure Study Centre");
        assertThat(ScopeRules.allowed(Role.ODEL_ADMIN)).containsExactly(ScopeType.UNIVERSITY);
    }

    @Test
    void invitationLabels() {
        assertThat(ScopeRules.invitationLabel(Role.LECTURER, ScopeType.COURSE, "CSC 201 · Computer Science")).isEqualTo("Lecturer for CSC 201 · Computer Science");
        assertThat(ScopeRules.invitationLabel(Role.ODEL_ADMIN, ScopeType.UNIVERSITY, "Wesley University")).isEqualTo("ODeL admin");
    }

    @Test
    void scopeLabelsSayWhatKindOfPlace() {
        assertThat(ScopeRules.label(Role.LECTURER, ScopeType.DEPARTMENT, "Computer Science")).isEqualTo("Department of Computer Science");
        assertThat(ScopeRules.label(Role.HOD, ScopeType.DEPARTMENT, "Department of Computer Science")).isEqualTo("Department of Computer Science");
        assertThat(ScopeRules.label(Role.DEAN, ScopeType.FACULTY, "Science")).isEqualTo("Faculty of Science");
        assertThat(ScopeRules.label(Role.DEAN, ScopeType.FACULTY, "Faculty of Science")).isEqualTo("Faculty of Science");
        assertThat(ScopeRules.label(Role.DEAN, ScopeType.FACULTY, "College of Medicine")).isEqualTo("College of Medicine");
        assertThat(ScopeRules.label(Role.LECTURER, ScopeType.COURSE, "CSC 201 · Computer Science")).isEqualTo("CSC 201 · Computer Science");
        assertThat(ScopeRules.label(Role.CENTRE_COORDINATOR, ScopeType.CENTRE, "Akure Study Centre")).isEqualTo("Akure Study Centre");
        assertThat(ScopeRules.label(Role.LECTURER, ScopeType.UNIVERSITY, "Wesley University")).isEqualTo("Whole university");
        assertThat(ScopeRules.label(Role.STUDENT, ScopeType.UNIVERSITY, "BSc Computer Science · 200L")).isEqualTo("BSc Computer Science · 200L");
        assertThat(ScopeRules.label(Role.SUPER_ADMIN, ScopeType.PLATFORM, "ODeL Platform")).isEqualTo("ODeL Platform");
        assertThat(ScopeRules.invitationLabel(Role.HOD, ScopeType.DEPARTMENT, "Computer Science")).isEqualTo("Head of Department for Department of Computer Science");
    }

    @Test
    void severalCentresInTheScopeColumn() {
        assertThat(ScopeRules.summary(java.util.List.of("CENTRE", "CENTRE"), java.util.List.of("Akure Study Centre", "Lagos (Ikeja) Study Centre")))
                .isEqualTo("Akure Study Centre + 1 more");
        assertThat(ScopeRules.summary(java.util.List.of("CENTRE", "CENTRE"), java.util.List.of("Akure", "Ondo"))).isEqualTo("Akure · Ondo");
        assertThat(ScopeRules.summary(java.util.List.of("CENTRE", "CENTRE", "CENTRE"), java.util.List.of("Akure", "Ondo", "Ilesa"))).isEqualTo("Akure + 2 more");
        assertThat(ScopeRules.summary(java.util.List.of("DEPARTMENT", "CENTRE", "DEPARTMENT"),
                java.util.List.of("Department of Computer Science", "Akure Study Centre", "Department of Computer Science")))
                .isEqualTo("Department of Computer Science · Akure Study Centre");
        assertThat(ScopeRules.summary(java.util.List.of("UNIVERSITY"), java.util.List.of("Whole university"))).isEqualTo("Whole university");
        assertThat(ScopeRules.summary(java.util.List.of(), java.util.List.of())).isNull();
    }
}
