package com.odel.payment.service;

import com.odel.common.tenancy.TenantContext;
import com.odel.payment.dto.SemesterFeeDtos.SemesterFee;
import com.odel.payment.repository.FeeSettingsRepository.Settings;
import com.odel.payment.repository.SemesterFeeRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** B11: a semester's fee is always the provider's setting; the snapshot only records it. */
class SemesterFeeServiceTest {
    final UUID tenantId = UUID.randomUUID();
    final UUID semesterId = UUID.randomUUID();
    final FeeService feeService = mock(FeeService.class);
    final SemesterFeeRepository snapshots = mock(SemesterFeeRepository.class);
    final SemesterFeeService service = new SemesterFeeService(snapshots, feeService,
            Clock.fixed(Instant.parse("2027-03-12T10:00:00Z"), ZoneOffset.UTC));

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void theFeeIsTheProvidersSettingAndTheSnapshotRecordsIt() {
        TenantContext.set(tenantId);
        when(feeService.settings(tenantId)).thenReturn(new Settings(tenantId, 1_500_000, 300_000, null, null, null, null, null, null, null, null, null));
        SemesterFee fee = service.fee(semesterId);
        assertThat(fee.amountLabel()).isEqualTo("₦15,000");
        verify(snapshots, never()).save(any(), any(), anyLong(), any(), any());
        service.snapshot(semesterId, "Dr Ronke Afolabi");
        verify(snapshots).save(eq(tenantId), eq(semesterId), eq(1_500_000L), eq("Dr Ronke Afolabi"), any());
    }
}
