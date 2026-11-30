package com.odel.registration.controller.internal;

import com.odel.common.tenancy.TenantContext;
import com.odel.registration.entity.Registration;
import com.odel.registration.repository.RegistrationRepository;
import com.odel.registration.service.CalendarService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/** B7: registered or not for a whole centre's students in one call, in the order asked; unknown students are "not registered". */
class CentreSupportInternalControllerTest {
    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void registeredOrNotInTheOrderAsked() {
        TenantContext.set(UUID.randomUUID());
        RegistrationRepository repo = mock(RegistrationRepository.class);
        UUID sem = UUID.randomUUID(), adeola = UUID.randomUUID(), kola = UUID.randomUUID();
        Registration r = new Registration();
        r.setStudentId(adeola);
        r.setCourseCount(7);
        r.setTotalUnits(18);
        when(repo.forSemester(sem)).thenReturn(List.of(r));
        var c = new CentreSupportInternalController(repo, mock(CalendarService.class));
        var out = c.status(new CentreSupportInternalController.StatusIn(sem, List.of(kola, adeola)));
        assertThat(out.semesterId()).isEqualTo(sem);
        assertThat(out.items()).extracting("studentId").containsExactly(kola, adeola);
        assertThat(out.items().get(0).registered()).isFalse();
        assertThat(out.items().get(1).registered()).isTrue();
        assertThat(out.items().get(1).courseCount()).isEqualTo(7);
        assertThat(out.items().get(1).totalUnits()).isEqualTo(18);
    }
}
