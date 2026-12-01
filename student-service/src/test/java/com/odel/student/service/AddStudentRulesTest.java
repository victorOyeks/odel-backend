package com.odel.student.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AddStudentRulesTest {
    @Test
    void aStudentAddedByHandNeedsAnEmail() {
        assertThat(StudentService.missingEmail(null)).isTrue();
        assertThat(StudentService.missingEmail("  ")).isTrue();
        assertThat(StudentService.missingEmail("grace.eze@student.wesleyuni.edu.ng")).isFalse();
        assertThat(StudentService.NO_EMAIL).contains("welcome email");
    }
}
