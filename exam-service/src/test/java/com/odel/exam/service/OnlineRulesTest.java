package com.odel.exam.service;

import com.odel.common.ApiException;
import com.odel.exam.dto.ProctorDtos.RulesIn;
import com.odel.exam.entity.Exam;
import com.odel.exam.entity.OnlineSitting;
import com.odel.exam.service.AccessService.Level;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** PR-03 rules, the student's next step, the window and when a result is held from results. */
class OnlineRulesTest {
    final Instant opens = Instant.parse("2027-04-13T12:00:00Z");

    Exam exam() {
        Exam exam = new Exam();
        exam.setMode(Exam.Mode.CBT);
        exam.setCourseCode("MTH 202");
        exam.setDurationMinutes(60);
        return exam;
    }

    @Test
    void defaultsFillAnExamNeverSetUpOnline() {
        Exam rules = OnlineRulesService.apply(exam(), new RulesIn(true, opens, opens.plusSeconds(7200), null, null, null, null, null, null), true);
        assertThat(rules.getSnapshotIntervalSeconds()).isEqualTo(30);
        assertThat(rules.getSnapshotGapMinutes()).isEqualTo(2);
        assertThat(rules.getSnapshotMaxKb()).isEqualTo(300);
        assertThat(rules.getMaxWarnings()).isEqualTo(3);
        assertThat(rules.getAllowedTabSwitches()).isEqualTo(1);
        assertThat(rules.getKeepSnapshotsDays()).isEqualTo(90);
        assertThat(OnlineRulesService.problems(rules)).isEmpty();
    }

    @Test
    void zeroTabSwitchesMayBeAllowed() {
        Exam rules = OnlineRulesService.apply(exam(), new RulesIn(true, opens, opens.plusSeconds(7200), null, null, null, null, 0, null), true);
        assertThat(rules.getAllowedTabSwitches()).isZero();
    }

    @Test
    void theWindowMustHoldTheWholeExam() {
        Exam rules = OnlineRulesService.apply(exam(), new RulesIn(true, opens, opens.plusSeconds(1800), null, null, null, null, null, null), true);
        Map<String, String> problems = OnlineRulesService.problems(rules);
        assertThat(problems.get("closesAt")).isEqualTo("The window is shorter than the exam (1 hour).");
        Exam backwards = OnlineRulesService.apply(exam(), new RulesIn(true, opens, opens.minusSeconds(60), null, null, null, null, null, null), true);
        assertThat(OnlineRulesService.problems(backwards)).containsKey("closesAt");
        Exam noWindow = OnlineRulesService.apply(exam(), new RulesIn(true, null, null, null, null, null, null, null, null), true);
        assertThat(OnlineRulesService.problems(noWindow)).containsKeys("opensAt", "closesAt");
    }

    @Test
    void theFlagGapMustBeLongerThanThePhotoInterval() {
        Exam rules = OnlineRulesService.apply(exam(), new RulesIn(true, opens, opens.plusSeconds(7200), 120, 2, null, null, null, null), true);
        assertThat(OnlineRulesService.problems(rules)).containsKey("snapshotGapMinutes");
        Exam tooMany = OnlineRulesService.apply(exam(), new RulesIn(true, opens, opens.plusSeconds(7200), 5, 2, 20, 0, 30, 2), true);
        assertThat(OnlineRulesService.problems(tooMany)).containsKeys("snapshotIntervalSeconds", "snapshotMaxKb", "maxWarnings", "allowedTabSwitches",
                "keepSnapshotsDays");
    }

    @Test
    void theStudentsNextStepFollowsTheCheckConsentAndWindow() {
        Exam exam = exam();
        exam.setOpensAt(opens);
        exam.setClosesAt(opens.plusSeconds(7200));
        OnlineSitting sitting = new OnlineSitting();
        sitting.setStatus(OnlineSitting.Status.CHECKING);
        assertThat(OnlineExamService.step(exam, null, opens.minusSeconds(60))).isEqualTo("CHECK");
        sitting.setCameraOk(true);
        sitting.setBrowserOk(true);
        assertThat(OnlineExamService.step(exam, sitting, opens.minusSeconds(60))).isEqualTo("CONSENT");
        sitting.setConsentAt(opens.minusSeconds(30));
        assertThat(OnlineExamService.step(exam, sitting, opens.minusSeconds(60))).isEqualTo("WAIT");
        assertThat(OnlineExamService.step(exam, sitting, opens)).isEqualTo("START");
        assertThat(OnlineExamService.step(exam, sitting, opens.plusSeconds(7200))).isEqualTo("CLOSED");
        sitting.setStatus(OnlineSitting.Status.IN_PROGRESS);
        assertThat(OnlineExamService.step(exam, sitting, opens.plusSeconds(7200))).isEqualTo("CONTINUE");
    }

    @Test
    void aLateStartEndsWhenTheWindowCloses() {
        Exam exam = exam();
        exam.setClosesAt(opens.plusSeconds(3600));
        assertThat(OnlineExamService.endsAt(exam, opens)).isEqualTo(opens.plusSeconds(3600));
        assertThat(OnlineExamService.endsAt(exam, opens.plusSeconds(1800))).isEqualTo(opens.plusSeconds(3600));
        assertThatThrownBy(() -> OnlineExamService.requireOpen(exam, opens.plusSeconds(3600))).isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code()).isEqualTo("closed");
    }

    @Test
    void theResultIsHeldWhileFlaggedOrReferredAndReleasedOnceDecided() {
        OnlineSitting sitting = new OnlineSitting();
        sitting.setReview(OnlineSitting.Review.PENDING);
        assertThat(sitting.holdsResult()).isTrue();
        sitting.setReview(OnlineSitting.Review.CLEARED);
        assertThat(sitting.holdsResult()).isFalse();
        sitting.setReview(OnlineSitting.Review.REFERRED);
        assertThat(sitting.holdsResult()).isTrue();
        sitting.setOutcome(OnlineSitting.Outcome.MARK_ZERO);
        assertThat(sitting.holdsResult()).isFalse();
        sitting.setReview(OnlineSitting.Review.NONE);
        sitting.setOutcome(null);
        assertThat(sitting.holdsResult()).isFalse();
    }

    @Test
    void onlyTheExamOfficerOrTheAdminDecides() {
        Exam exam = exam();
        assertThatThrownBy(() -> ProctorReviewService.requireExamOfficer(new ExamSetupService.Ctx(exam, null, Level.LECTURE, false)))
                .extracting(e -> ((ApiException) e).code()).isEqualTo("not_exam_officer");
        assertThatThrownBy(() -> ProctorReviewService.requireExamOfficer(new ExamSetupService.Ctx(exam, null, Level.READ, false)))
                .extracting(e -> ((ApiException) e).code()).isEqualTo("read_only");
        ProctorReviewService.requireExamOfficer(new ExamSetupService.Ctx(exam, null, Level.MANAGE, false));
    }

    @Test
    void theReceiptUsesTheCoursePrefixAndTheLastFourDigits() {
        OnlineSitting sitting = new OnlineSitting();
        sitting.setMatricNumber("WU/ODL/24/0153");
        assertThat(OnlineExamService.receipt(exam(), sitting)).isEqualTo("MTH-ONL-0153");
    }
}
