package com.odel.cbt.client;

import com.odel.cbt.config.CbtProperties;
import com.odel.cbt.dto.PeerDtos.FeeStatus;
import com.odel.common.tenancy.TenantContext;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Has each student paid the semester fee? payment-service's answer (ODEL_CBT_FEE_CHECK=http, bulk) or every student paid (stub); the
 * dev profile can override one student (/dev/cbt/fee-status), in both modes. Only PAID counts: CONFIRMING is not paid yet.
 */
@Component
public class FeeCheck {
    private final PeerClient peers;
    private final CbtProperties props;
    private final Map<String, Boolean> overrides = new ConcurrentHashMap<>();

    public FeeCheck(PeerClient peers, CbtProperties props) {
        this.peers = peers;
        this.props = props;
    }

    public Map<UUID, Boolean> paid(UUID semesterId, Collection<UUID> studentIds) {
        Map<UUID, Boolean> out = new HashMap<>();
        List<UUID> ask = new ArrayList<>();
        for (UUID s : studentIds) {
            Boolean o = overrides.get(key(s, semesterId));
            if (o != null) out.put(s, o);
            else if (props.feeStub()) out.put(s, true);
            else ask.add(s);
        }
        if (!ask.isEmpty()) {
            Map<UUID, FeeStatus> fees = peers.fees(semesterId, ask);
            for (UUID s : ask) {
                FeeStatus f = fees.get(s);
                out.put(s, f != null && (f.paid() || "PAID".equals(f.status())));
            }
        }
        return out;
    }

    public void override(UUID studentId, UUID semesterId, Boolean paid) {
        if (paid == null) overrides.remove(key(studentId, semesterId));
        else overrides.put(key(studentId, semesterId), paid);
    }

    private static String key(UUID student, UUID semester) {
        return TenantContext.current() + "|" + student + "|" + semester;
    }
}
