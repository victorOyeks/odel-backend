package com.odel.academic.service;

import com.odel.academic.dto.CloseDtos.StudentRef;
import com.odel.academic.dto.NextSessionDtos.*;
import com.odel.academic.entity.AcademicSession;
import com.odel.academic.entity.Semester;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class NextSessionRulesTest {
    final UUID bsc = UUID.randomUUID();
    final UUID dip = UUID.randomUUID();

    NextSessionService.Planned planned(String name, UUID programme, String programmeName, int level, PromotionRules.Kind kind, String reason) {
        StudentRef student = new StudentRef(UUID.randomUUID(), UUID.randomUUID(), "WU/" + name, name, name, name + "@x", programme, "P",
                programmeName, level, null, "AKR", "Akure", "ACTIVE");
        int toLevel = level;
        String toStatus = "ACTIVE";
        if (kind == PromotionRules.Kind.PROMOTE) {
            toLevel = level + 100;
        }
        if (kind == PromotionRules.Kind.GRADUATE) {
            toStatus = "GRADUATED";
        }
        return new NextSessionService.Planned(student, programmeName, new PromotionRules.Decision(kind, level, toLevel, "ACTIVE", toStatus, reason));
    }

    NextSessionService.Plan plan() {
        return new NextSessionService.Plan(List.of(
                planned("adeola", bsc, "B.Sc. Computer Science", 200, PromotionRules.Kind.PROMOTE, null),
                planned("emeka", bsc, "B.Sc. Computer Science", 200, PromotionRules.Kind.PROMOTE, null),
                planned("tola", bsc, "B.Sc. Computer Science", 200, PromotionRules.Kind.STAY, "On probation: stays at 200L"),
                planned("tunde", dip, "Diploma in Computer Science", 200, PromotionRules.Kind.GRADUATE, "Eligible to graduate · Second class upper")));
    }

    @Test
    void countsPerProgrammeAndLevel() {
        PromotionCounts counts = NextSessionService.counts(plan());
        assertThat(counts).isEqualTo(new PromotionCounts(4, 2, 1, 1));
        List<LevelRow> rows = NextSessionService.byProgramme(plan());
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).isEqualTo(new LevelRow(bsc, "B.Sc. Computer Science", 200, 3, 2, 1, 0, 300));
        assertThat(rows.get(1).graduating()).isEqualTo(1);
    }

    @Test
    void theExceptionsAreEveryoneNotPromoted() {
        List<ExceptionRow> exceptions = NextSessionService.exceptions(plan());
        assertThat(exceptions).extracting(ExceptionRow::fullName).containsExactly("tunde", "tola");
        assertThat(exceptions).extracting(ExceptionRow::outcome).containsExactly("GRADUATE", "STAY");
    }

    @Test
    void onlyChangedStudentsAreKeptForTheUndo() {
        List<Change> changes = NextSessionService.changes(plan());
        assertThat(changes).hasSize(3);
        assertThat(changes).extracting(Change::toStatus).containsExactly("ACTIVE", "ACTIVE", "GRADUATED");
        assertThat(changes.get(0).fromLevel()).isEqualTo(200);
        assertThat(changes.get(0).toLevel()).isEqualTo(300);
    }

    @Test
    void theNextSessionsNameAndTheOpenSecondSemester() {
        assertThat(NextSessionService.nextName("2026/2027")).isEqualTo("2027/2028");
        assertThat(NextSessionService.nextName("bad")).isNull();
        AcademicSession session = new AcademicSession();
        session.setName("2026/2027");
        Semester first = new Semester();
        first.setNumber(1);
        first.setStatus(Semester.Status.CLOSED);
        Semester second = new Semester();
        second.setNumber(2);
        assertThat(NextSessionService.secondSemesterOpen(session, List.of(first, second)))
                .isEqualTo("Close the 2nd semester of 2026/2027 before starting the next session.");
        second.setStatus(Semester.Status.CLOSED);
        assertThat(NextSessionService.secondSemesterOpen(session, List.of(first, second))).isNull();
    }

    @Test
    void theGraduatesMessageCarriesTheClassOfDegree() {
        CloseNotifier.SessionNews news = NextSessionService.newsFor(plan().items().get(3), "2027/2028", "Registration opens soon.");
        assertThat(news.templateKey()).isEqualTo("session.graduated");
        assertThat(news.vars().get("degreeClass")).isEqualTo(" (Second class upper)");
        CloseNotifier.SessionNews stay = NextSessionService.newsFor(plan().items().get(2), "2027/2028", "Registration opens soon.");
        assertThat(stay.vars().get("outcome")).isEqualTo("On probation: stays at 200L. Your study centre can tell you what comes next.");
    }
}
