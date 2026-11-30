package com.odel.results.service;

import com.odel.results.entity.Sheet;
import com.odel.results.entity.SheetRow;
import com.odel.results.repository.SheetRepository;
import com.odel.results.repository.SheetRowRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** GET /internal/results/overview (reporting-service, B7): the results semester, the step each sheet waits at, pass counts of published sheets only. */
class OverviewServiceTest {
    final SheetRepository sheets = mock(SheetRepository.class);
    final SheetRowRepository rows = mock(SheetRowRepository.class);
    final SettingsService settings = mock(SettingsService.class);
    final OverviewService service = new OverviewService(sheets, rows, settings);
    final UUID oldSem = UUID.randomUUID(), newSem = UUID.randomUUID(), akure = UUID.randomUUID(), bsc = UUID.randomUUID();

    Sheet sheet(UUID sem, String session, int number, Sheet.Status status, int step) {
        Sheet s = new Sheet();
        s.setId(UUID.randomUUID());
        s.setCourseId(UUID.randomUUID());
        s.setCourseCode("CSC " + (200 + number));
        s.setSemesterId(sem);
        s.setSessionName(session);
        s.setSemesterNumber(number);
        s.setStatus(status);
        s.setStep(step);
        return s;
    }

    SheetRow row(Sheet s, Integer point) {
        SheetRow r = new SheetRow();
        r.setSheetId(s.getId());
        r.setStudentId(UUID.randomUUID());
        r.setCentreId(akure);
        r.setProgrammeId(bsc);
        r.setPoint(point);
        return r;
    }

    @Test
    void picksTheLatestSemesterWithPublishedResults() {
        Sheet pub = sheet(oldSem, "2025/2026", 2, Sheet.Status.PUBLISHED, 0);
        Sheet waiting = sheet(oldSem, "2025/2026", 2, Sheet.Status.SUBMITTED, 1);
        Sheet draftNew = sheet(newSem, "2026/2027", 1, Sheet.Status.DRAFT, 0);
        when(sheets.allInTenant()).thenReturn(List.of(pub, waiting, draftNew));
        when(settings.steps()).thenReturn(Chain.DEFAULT);
        when(rows.forSheets(any())).thenReturn(List.of(row(pub, 4), row(pub, 0), row(pub, 3), row(pub, null)));
        var o = service.overview(null);
        assertThat(o.semesterId()).isEqualTo(oldSem);
        assertThat(o.sheets()).hasSize(2);
        assertThat(o.sheets()).filteredOn(s -> s.status().equals("SUBMITTED")).extracting(s -> s.stepKind()).containsExactly("FACULTY_BOARD");
        assertThat(o.outcomes()).hasSize(1);
        assertThat(o.outcomes().get(0).graded()).isEqualTo(3);
        assertThat(o.outcomes().get(0).passed()).isEqualTo(2);
        assertThat(o.outcomes().get(0).centreId()).isEqualTo(akure);
    }

    @Test
    void noPublishedFallsBackToLatestAndNoOutcomes() {
        Sheet a = sheet(oldSem, "2025/2026", 2, Sheet.Status.APPROVED, 0), b = sheet(newSem, "2026/2027", 1, Sheet.Status.DRAFT, 0);
        when(sheets.allInTenant()).thenReturn(List.of(a, b));
        when(settings.steps()).thenReturn(Chain.DEFAULT);
        var o = service.overview(null);
        assertThat(o.semesterId()).isEqualTo(newSem);
        assertThat(o.outcomes()).isEmpty();
        verifyNoInteractions(rows);
    }

    @Test
    void nothingYet() {
        when(sheets.allInTenant()).thenReturn(List.of());
        assertThat(service.overview(null).semesterId()).isNull();
    }
}
