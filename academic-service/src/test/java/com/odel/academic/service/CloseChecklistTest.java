package com.odel.academic.service;

import com.odel.academic.dto.CloseDtos.*;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CloseChecklistTest {
    final UUID semesterId = UUID.randomUUID();
    final UUID csc201 = UUID.randomUUID();
    final UUID sta201 = UUID.randomUUID();
    final UUID exam201 = UUID.randomUUID();
    final LocalDate today = LocalDate.of(2027, 3, 12);

    RegistrationClose registration(int late, int changes, Integer notPaid) {
        List<RegisteredCourse> courses = List.of(
                new RegisteredCourse(csc201, "CSC 201", "Data Structures", 3),
                new RegisteredCourse(sta201, "STA 201", "Statistics for Computing", 3));
        return new RegistrationClose(semesterId, 3, courses, late, changes, notPaid);
    }

    ResultsClose results(String sta201Status, int changeRequests, List<OpenIncomplete> incompletes, List<Outcome> outcomes) {
        List<ResultSheet> sheets = List.of(new ResultSheet(csc201, "CSC 201", "PUBLISHED"), new ResultSheet(sta201, "STA 201", sta201Status));
        return new ResultsClose(semesterId, sheets, changeRequests, incompletes, outcomes);
    }

    CloseChecklist.Facts ready() {
        return new CloseChecklist.Facts(
                semesterId,
                null,
                registration(0, 0, 0),
                results("PUBLISHED", 0, List.of(), List.of()),
                new Exams(List.of(new Exam(exam201, csc201, "CSC 201", "MARKED"))),
                new Unsynced(List.of()),
                new LiveUpcoming(0, List.of()),
                new TutorialsUpcoming(0, List.of()),
                today);
    }

    CheckItem item(List<CheckItem> items, String key) {
        for (CheckItem item : items) {
            if (item.key().equals(key)) {
                return item;
            }
        }
        return null;
    }

    @Test
    void everythingDoneMeansNothingBlocks() {
        List<CheckItem> items = CloseChecklist.items(ready());
        assertThat(items).extracting(CheckItem::key).containsExactly("results", "exams", "approvals", "incomplete", "unpaid", "upcoming");
        assertThat(items).extracting(CheckItem::state).containsOnly(CloseChecklist.DONE);
        assertThat(CloseChecklist.blocking(items)).isEmpty();
        assertThat(item(items, "results").message()).isEqualTo("Results are published for all 2 courses.");
    }

    @Test
    void anUnpublishedSheetBlocksWithTheCourseListed() {
        CloseChecklist.Facts facts = new CloseChecklist.Facts(semesterId, null, registration(0, 0, 0), results("APPROVED", 0, List.of(), List.of()),
                ready().exams(), ready().unsynced(), ready().live(), ready().tutorials(), today);
        CheckItem results = item(CloseChecklist.items(facts), "results");
        assertThat(results.state()).isEqualTo(CloseChecklist.BLOCKING);
        assertThat(results.count()).isEqualTo(1);
        assertThat(results.message()).isEqualTo("1 of 2 courses have results not yet published. Publish them before closing.");
        assertThat(results.list()).hasSize(1);
        assertThat(results.list().get(0).id()).isEqualTo(sta201);
        assertThat(results.list().get(0).label()).isEqualTo("STA 201 Statistics for Computing");
        assertThat(results.list().get(0).detail()).isEqualTo("Approved, not published");
    }

    @Test
    void aCourseWithNoSheetAtAllIsNotPublished() {
        ResultsClose onlyCsc = new ResultsClose(semesterId, List.of(new ResultSheet(csc201, "CSC 201", "PUBLISHED")), 0, List.of(), List.of());
        CloseChecklist.Facts facts = new CloseChecklist.Facts(semesterId, null, registration(0, 0, 0), onlyCsc,
                ready().exams(), ready().unsynced(), ready().live(), ready().tutorials(), today);
        CheckItem results = item(CloseChecklist.items(facts), "results");
        assertThat(results.list().get(0).detail()).isEqualTo("No result sheet yet");
    }

    @Test
    void unfinishedExamsAndUnsyncedHallsBlock() {
        Exams exams = new Exams(List.of(new Exam(exam201, csc201, "CSC 201", "MARKING")));
        Unsynced unsynced = new Unsynced(List.of(new UnsyncedExam(exam201, 3), new UnsyncedExam(UUID.randomUUID(), 9)));
        CloseChecklist.Facts facts = new CloseChecklist.Facts(semesterId, null, registration(0, 0, 0), ready().results(),
                exams, unsynced, ready().live(), ready().tutorials(), today);
        CheckItem item = item(CloseChecklist.items(facts), "exams");
        assertThat(item.state()).isEqualTo(CloseChecklist.BLOCKING);
        assertThat(item.count()).as("another semester's exam is not counted").isEqualTo(2);
        assertThat(item.list()).extracting(CheckEntry::detail)
                .containsExactly("Marking not complete", "3 answer sheets not yet synced from a CBT hall");
    }

    @Test
    void pendingApprovalsOfEveryKindBlock() {
        CloseChecklist.Facts facts = new CloseChecklist.Facts(semesterId, null, registration(2, 1, 0), results("PUBLISHED", 1, List.of(), List.of()),
                ready().exams(), ready().unsynced(), ready().live(), ready().tutorials(), today);
        CheckItem item = item(CloseChecklist.items(facts), "approvals");
        assertThat(item.state()).isEqualTo(CloseChecklist.BLOCKING);
        assertThat(item.count()).isEqualTo(4);
        assertThat(item.list()).extracting(CheckEntry::label)
                .containsExactly("Late registration requests", "Course change requests", "Result change requests");
        assertThat(item.link()).as("the first kind waiting").isEqualTo("/staff/registration/approvals");
    }

    @Test
    void onlyAResultChangeWaitingLinksToResultChangeRequests() {
        CloseChecklist.Facts facts = new CloseChecklist.Facts(semesterId, null, registration(0, 0, 0), results("PUBLISHED", 1, List.of(), List.of()),
                ready().exams(), ready().unsynced(), ready().live(), ready().tutorials(), today);
        CheckItem item = item(CloseChecklist.items(facts), "approvals");
        assertThat(item.state()).isEqualTo(CloseChecklist.BLOCKING);
        assertThat(item.link()).isEqualTo("/staff/results/changes");
    }

    @Test
    void incompleteUnpaidAndClassesAfterTheCloseAreOnlyWarnings() {
        List<OpenIncomplete> incompletes = List.of(new OpenIncomplete(UUID.randomUUID(), "WU/ODL/24/0154", "Chidi Nwosu", csc201, "CSC 201"));
        CloseChecklist.Facts facts = new CloseChecklist.Facts(semesterId, null, registration(0, 0, 5), results("PUBLISHED", 0, incompletes, List.of()),
                ready().exams(), ready().unsynced(), new LiveUpcoming(4, List.of("CSC 201")), new TutorialsUpcoming(2, List.of("Akure Study Centre")), today);
        List<CheckItem> items = CloseChecklist.items(facts);
        assertThat(CloseChecklist.blocking(items)).isEmpty();
        assertThat(item(items, "incomplete").state()).isEqualTo(CloseChecklist.WARNING);
        assertThat(item(items, "incomplete").list().get(0).label()).isEqualTo("Chidi Nwosu · WU/ODL/24/0154");
        CheckItem unpaid = item(items, "unpaid");
        assertThat(unpaid.count()).isEqualTo(5);
        assertThat(unpaid.list()).as("a count only, never names or the fee split").isEmpty();
        assertThat(unpaid.message()).isEqualTo("5 students registered but have not paid. They cannot register next semester until they pay.");
        CheckItem upcoming = item(items, "upcoming");
        assertThat(upcoming.count()).isEqualTo(6);
        assertThat(upcoming.message()).isEqualTo("4 live classes and 2 tutorials are planned after 12 Mar 2027. They will be cancelled and students told.");
    }

    @Test
    void aServiceThatDoesNotAnswerBlocksItsItemsButNotTheWarnings() {
        CloseChecklist.Facts facts = new CloseChecklist.Facts(semesterId, null, null, null, null, null, null, null, today);
        List<CheckItem> items = CloseChecklist.items(facts);
        assertThat(CloseChecklist.blocking(items)).extracting(CheckItem::key).containsExactly("results", "exams", "approvals");
        assertThat(item(items, "results").message()).isEqualTo("Results could not be checked just now. Try again in a minute.");
        assertThat(item(items, "unpaid").state()).isEqualTo(CloseChecklist.WARNING);
    }

    @Test
    void theOrderProblemComesFirst() {
        CloseChecklist.Facts ready = ready();
        CloseChecklist.Facts facts = new CloseChecklist.Facts(semesterId, "Close the 1st semester of 2026/2027 first.", ready.registration(),
                ready.results(), ready.exams(), ready.unsynced(), ready.live(), ready.tutorials(), today);
        List<CheckItem> items = CloseChecklist.items(facts);
        assertThat(items.get(0).key()).isEqualTo("order");
        assertThat(CloseChecklist.blocking(items)).hasSize(1);
    }

    @Test
    void theEffectsCountCarryOversStandingAndGraduation() {
        CarryCourse sta = new CarryCourse(sta201, "STA 201", "Statistics for Computing", 3, 1, "FAILED");
        List<Outcome> outcomes = List.of(
                outcome("GOOD", List.of(sta), null),
                outcome("PROBATION", List.of(sta, sta), null),
                outcome("WITHDRAW", List.of(), null),
                outcome("GOOD", List.of(), "ELIGIBLE"));
        Effects effects = CloseChecklist.effects(4, 2, 3, 1, outcomes, 10, 6);
        assertThat(effects.carryOverStudents()).isEqualTo(2);
        assertThat(effects.carryOverCourses()).isEqualTo(3);
        assertThat(effects.probation()).isEqualTo(1);
        assertThat(effects.advisedToWithdraw()).isEqualTo(1);
        assertThat(effects.eligibleToGraduate()).isEqualTo(1);
        assertThat(effects.studentsTold()).isEqualTo(10);
    }

    Outcome outcome(String standing, List<CarryCourse> carry, String graduation) {
        return new Outcome(UUID.randomUUID(), "WU/1", "A B", 200, new BigDecimal("2.00"), new BigDecimal("2.00"), standing, carry, graduation, null, List.of());
    }
}
