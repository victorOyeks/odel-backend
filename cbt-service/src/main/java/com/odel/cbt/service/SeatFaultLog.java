package com.odel.cbt.service;

import com.odel.cbt.config.CbtClock;
import com.odel.cbt.entity.SeatFault;
import com.odel.cbt.repository.SeatFaultRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/** Keeps a fault per out-of-order seat beside room_setups.out_of_order (B7): who reported it, when, why, and when it was fixed. */
@Service
public class SeatFaultLog {
    private final SeatFaultRepository faults;
    private final CbtClock clock;

    public SeatFaultLog(SeatFaultRepository faults, CbtClock clock) {
        this.faults = faults;
        this.clock = clock;
    }

    /** Opens a fault for each newly out-of-order seat and closes the fault of each seat taken off the list. */
    @Transactional
    public void sync(UUID centreId, UUID roomId, Collection<String> before, Collection<String> after, String note, LocalDate backBy,
                     String by, LocalDate fixedOn, String fixNote) {
        SeatFaultRules.Diff d = SeatFaultRules.diff(before, after);
        Instant now = clock.now();
        Map<String, SeatFault> open = new HashMap<>();
        for (SeatFault f : faults.openForRoom(roomId)) open.put(f.getSeat(), f);
        for (String seat : d.added()) {
            if (open.containsKey(seat)) continue;
            SeatFault f = new SeatFault();
            f.setId(UUID.randomUUID());
            f.setRoomId(roomId);
            f.setCentreId(centreId);
            f.setSeat(seat);
            f.setNote(blank(note));
            f.setBackBy(backBy);
            f.setReportedAt(now);
            f.setReportedBy(by);
            faults.save(f);
        }
        for (String seat : d.removed()) {
            SeatFault f = open.get(seat);
            if (f == null) continue;
            f.setFixedAt(now);
            f.setFixedOn(fixedOn == null ? Labels.date(now) : fixedOn);
            f.setFixedBy(by);
            f.setFixNote(blank(fixNote));
        }
        faults.flush();
    }


    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
