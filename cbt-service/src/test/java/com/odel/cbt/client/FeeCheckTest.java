package com.odel.cbt.client;

import com.odel.cbt.config.CbtProperties;
import com.odel.cbt.dto.PeerDtos.FeeStatus;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** E-22: only a PAID fee makes a student eligible; CONFIRMING and no record are not paid; the dev override wins. */
class FeeCheckTest {
    static CbtProperties props(String fee) {
        return new CbtProperties("http", null, null, fee, null, 30, 60, 60, 30, 48, true, true, 30, 10);
    }

    @Test
    void onlyPaidCounts() {
        PeerClient peers = mock(PeerClient.class);
        UUID sem = UUID.randomUUID(), paid = UUID.randomUUID(), confirming = UUID.randomUUID(), none = UUID.randomUUID();
        when(peers.fees(eq(sem), any())).thenReturn(Map.of(
                paid, new FeeStatus(paid, sem, "PAID", true),
                confirming, new FeeStatus(confirming, sem, "CONFIRMING", false)));
        FeeCheck f = new FeeCheck(peers, props("http"));
        Map<UUID, Boolean> r = f.paid(sem, List.of(paid, confirming, none));
        assertThat(r).containsEntry(paid, true).containsEntry(confirming, false).containsEntry(none, false);
    }

    @Test
    void stubPaysEveryoneAndOverridesWin() {
        PeerClient peers = mock(PeerClient.class);
        UUID sem = UUID.randomUUID(), a = UUID.randomUUID(), b = UUID.randomUUID();
        FeeCheck f = new FeeCheck(peers, props("stub"));
        f.override(b, sem, false);
        assertThat(f.paid(sem, List.of(a, b))).containsEntry(a, true).containsEntry(b, false);
        verifyNoInteractions(peers);
        f.override(b, sem, null);
        assertThat(f.paid(sem, List.of(b))).containsEntry(b, true);
    }
}
