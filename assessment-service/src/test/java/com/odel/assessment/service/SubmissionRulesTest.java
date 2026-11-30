package com.odel.assessment.service;

import com.odel.assessment.entity.Assessment;
import com.odel.assessment.entity.Extension;
import com.odel.assessment.entity.Submission;
import com.odel.common.ApiException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Uploads: size and type limits, resubmitting before the due date, late work, closed assignments, extensions. */
class SubmissionRulesTest {
    final Instant due = Instant.parse("2027-02-22T22:59:00Z");

    @Test
    void aFileTooLargeOrOfTheWrongTypeIsRefusedInPlainWords() {
        Assessment assignment = assignment("ACCEPT");

        assertThat(StudentWorkService.checkFile(assignment, "work.PDF", 1024L)).isEqualTo("pdf");
        assertThatThrownBy(() -> StudentWorkService.checkFile(assignment, "work.pdf", 14L * 1024 * 1024))
                .isInstanceOf(ApiException.class)
                .hasMessage("Your file is 14 MB; the limit is 10 MB. Save it smaller (for example as PDF) and try again.");
        assertThatThrownBy(() -> StudentWorkService.checkFile(assignment, "work.exe", 10L))
                .hasMessage("Upload a PDF, DOCX or TXT file.")
                .extracting("code").isEqualTo("wrong_type");
    }

    @Test
    void beforeTheDueDateSheMayUploadAndUploadAgain() {
        Assessment assignment = assignment("CLOSED");

        assertThat(StudentWorkService.cannotSubmitReason(assignment, null, due, due.minusSeconds(60))).isNull();
        assertThat(StudentWorkService.cannotSubmitReason(assignment, new Submission(), due, due.minusSeconds(60))).isNull();
    }

    @Test
    void afterTheDueDateLateWorkIsTakenOnceWhenTheRuleAllows() {
        Assessment assignment = assignment("ACCEPT");
        Instant dayLate = due.plus(Duration.ofDays(1));

        assertThat(StudentWorkService.cannotSubmitReason(assignment, null, due, dayLate)).isNull();
        assertThat(StudentWorkService.cannotSubmitReason(assignment, new Submission(), due, dayLate)).contains("can no longer change");
        assertThat(StudentWorkService.cannotSubmitReason(assignment, null, due, assignment.getLateClosesAt())).contains("closed on");
    }

    @Test
    void aClosedAssignmentSendsHerToAskForMoreTimeWithinSevenDays() {
        Assessment assignment = assignment("CLOSED");

        String reason = StudentWorkService.cannotSubmitReason(assignment, null, due, due.plus(Duration.ofDays(1)));

        assertThat(reason).startsWith("Assignment 1 closed on Mon 22 Feb · 11:59 pm.").contains("Ask your lecturer for more time");
        assertThat(StudentWorkService.cannotSubmitReason(assignment, null, due, due.plus(Duration.ofDays(8)))).doesNotContain("Ask");
    }

    @Test
    void anApprovedExtensionMovesHerDueDate() {
        Assessment assignment = assignment("CLOSED");
        Extension extension = new Extension();
        extension.setStatus(Extension.Status.APPROVED);
        extension.setNewDueAt(due.plus(Duration.ofDays(4)));
        Extension declined = new Extension();
        declined.setStatus(Extension.Status.DECLINED);

        Instant hers = StudentWorkService.dueFor(assignment, extension);

        assertThat(hers).isEqualTo(due.plus(Duration.ofDays(4)));
        assertThat(StudentWorkService.dueFor(assignment, declined)).isEqualTo(due);
        assertThat(StudentWorkService.cannotSubmitReason(assignment, null, hers, due.plus(Duration.ofDays(2)))).isNull();
    }

    @Test
    void typesAreListedInWords() {
        assertThat(StudentWorkService.typesInWords(List.of("pdf"))).isEqualTo("PDF");
        assertThat(StudentWorkService.typesInWords(List.of("pdf", "docx"))).isEqualTo("PDF or DOCX");
    }

    @Test
    void receiptCodesAreShortAndUnambiguous() {
        String code = StudentWorkService.receiptCode();

        assertThat(code).matches("RC-[A-HJ-NP-Z2-9]{6}");
    }

    private Assessment assignment(String lateRule) {
        Assessment assignment = new Assessment();
        assignment.setKind(Assessment.Kind.ASSIGNMENT);
        assignment.setTitle("Assignment 1");
        assignment.setStatus(Assessment.Status.PUBLISHED);
        assignment.setOpensAt(due.minus(Duration.ofDays(14)));
        assignment.setClosesAt(due);
        assignment.setLateRule(lateRule);
        if (lateRule.equals("ACCEPT")) {
            assignment.setLateClosesAt(due.plus(Duration.ofDays(7)));
        }
        assignment.setLatePenaltyPercent(10);
        assignment.setMaxFileMb(10);
        assignment.setAllowedTypes("pdf,docx,txt");
        return assignment;
    }
}
