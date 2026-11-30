package com.odel.cbt.service;

import com.odel.cbt.config.CbtClock;
import com.odel.cbt.dto.CbtDtos.*;
import com.odel.cbt.dto.PeerDtos.CbtCentre;
import com.odel.cbt.entity.RoomCheck;
import com.odel.cbt.entity.SeatFault;
import com.odel.cbt.repository.RoomCheckRepository;
import com.odel.cbt.repository.SeatFaultRepository;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.tenancy.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * A room's computers over time (B7): a fault per out-of-order seat, "back in service" (CD-04d) and the routine check (CD-04g). The set
 * the exam capacity is worked out from stays room_setups.out_of_order (B5); this keeps who, when and why beside it.
 */
@Service
public class RoomComputers {
    private final SeatFaultRepository faults;
    private final RoomCheckRepository checks;
    private final Rooms rooms;
    private final TimetableService timetable;
    private final AuditService audit;
    private final CbtClock clock;

    public RoomComputers(SeatFaultRepository faults, RoomCheckRepository checks, Rooms rooms, TimetableService timetable, AuditService audit,
                         CbtClock clock) {
        this.faults = faults;
        this.checks = checks;
        this.rooms = rooms;
        this.timetable = timetable;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public Map<String, Object> backInService(UUID roomId, String seatIn, BackInServiceIn in, AuditService.Actor actor) {
        CbtCentre c = rooms.centreOfRoom(roomId);
        Rooms.RoomInfo r = rooms.room(c, roomId);
        String seat = SeatLabels.normalise(seatIn);
        LocalDate today = Labels.date(clock.now());
        LocalDate fixedOn = in == null || in.fixedOn() == null ? today : in.fixedOn();
        if (fixedOn.isAfter(today)) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Check the date.",
                Map.of("fixedOn", "The date it was fixed cannot be in the future."));
        SortedSet<String> after = SeatFaultRules.backInService(r.outOfOrder(), seat).orElseThrow(() -> new ApiException(HttpStatus.CONFLICT,
                "not_out_of_service", (seat == null ? seatIn : seat) + " is not out of service in " + r.name() + "."));
        RoomView v = timetable.applySeats(c, r, after, actor, null, null, fixedOn, in == null ? null : in.note());
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "CBT_SEAT_BACK_IN_SERVICE", "CBT", roomId,
                seat + " back in service in " + r.name() + " at " + c.name() + " (fixed " + Labels.day(fixedOn) + ")", null, null));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("room", v);
        out.put("message", seat + " back in service · " + r.name() + " has " + v.workingSeats() + " working");
        return out;
    }

    @Transactional
    public Map<String, Object> check(UUID roomId, RoomCheckIn in, AuditService.Actor actor) {
        CbtCentre c = rooms.centreOfRoom(roomId);
        Rooms.RoomInfo r = rooms.room(c, roomId);
        LocalDate today = Labels.date(clock.now());
        LocalDate on = in == null || in.checkedOn() == null ? today : in.checkedOn();
        if (on.isAfter(today)) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Check the date.",
                Map.of("checkedOn", "The check date cannot be in the future."));
        boolean allWorking = in == null || in.allWorking() == null || in.allWorking();
        SortedSet<String> faulty = new TreeSet<>();
        if (!allWorking) {
            if (in.faultySeats() == null || in.faultySeats().isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid",
                    "Pick the computers that are faulty.", Map.of("faultySeats", "Pick at least one computer, or choose All computers working."));
            faulty.addAll(timetable.normaliseSeats(r, in.faultySeats()));
        }
        RoomView v = r.outOfOrder().containsAll(faulty) ? toView(r)
                : timetable.applySeats(c, r, SeatFaultRules.afterCheck(r.outOfOrder(), allWorking, faulty), actor,
                in.note() == null ? "Found faulty in a check" : in.note(), null, null, null);
        RoomCheck k = new RoomCheck();
        k.setId(UUID.randomUUID());
        k.setRoomId(roomId);
        k.setCentreId(c.id());
        k.setCheckedOn(on);
        k.setAllWorking(allWorking);
        k.setFaultySeats(faulty.isEmpty() ? null : String.join(",", faulty));
        k.setNote(in == null ? null : blank(in.note()));
        k.setByUserId(actor.userId());
        k.setByName(actor.name());
        k.setCreatedAt(clock.now());
        checks.save(k);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "CBT_ROOM_CHECKED", "CBT", roomId,
                r.name() + " at " + c.name() + " checked " + Labels.day(on) + ": " + (allWorking ? "all computers working" : String.join(", ", faulty) + " faulty"),
                null, null));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("room", v);
        out.put("check", view(k));
        out.put("message", "Check recorded · " + shortDay(on));
        return out;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> checks(UUID roomId) {
        List<RoomCheck> all = checks.forRoom(roomId);
        Map<String, Object> out = new LinkedHashMap<>();
        RoomCheck last = all.isEmpty() ? null : all.get(0);
        out.put("last", last == null ? null : view(last));
        out.put("label", last == null ? "Not checked yet" : "Last checked " + shortDay(last.getCheckedOn()) + " by " + last.getByName());
        out.put("items", all.stream().limit(50).map(RoomComputers::view).toList());
        return out;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> faults(UUID roomId, Boolean openOnly) {
        CbtCentre c = rooms.centreOfRoom(roomId);
        Rooms.RoomInfo r = rooms.room(c, roomId);
        List<Map<String, Object>> items = new ArrayList<>();
        Set<String> withFault = new HashSet<>();
        for (SeatFault f : faults.forRoom(roomId)) {
            if (f.open()) withFault.add(f.getSeat());
            if (Boolean.TRUE.equals(openOnly) && !f.open()) continue;
            if (Boolean.FALSE.equals(openOnly) && f.open()) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("seat", f.getSeat());
            m.put("note", f.getNote());
            m.put("reportedAt", f.getReportedAt());
            m.put("reportedLabel", Labels.day(Labels.date(f.getReportedAt())));
            m.put("reportedBy", f.getReportedBy());
            m.put("backBy", f.getBackBy());
            m.put("fixedOn", f.getFixedOn());
            m.put("fixedBy", f.getFixedBy());
            m.put("fixNote", f.getFixNote());
            items.add(m);
        }
        // Seats marked out of order before faults were kept (B5) still show, without a history.
        if (!Boolean.FALSE.equals(openOnly)) for (String seat : r.outOfOrder()) {
            if (withFault.contains(seat)) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("seat", seat);
            items.add(m);
        }
        return Map.of("items", items);
    }

    /** The centre's rooms with their out-of-order seats and the last check (centre-service's CD-01 and CD-07). */
    @Transactional(readOnly = true)
    public Map<String, Object> centreRooms(UUID centreId) {
        Optional<CbtCentre> c = rooms.findCentre(centreId);
        if (c.isEmpty()) return Map.of("items", List.of());
        List<Rooms.RoomInfo> rs = rooms.rooms(c.get());
        List<RoomView> items = rs.stream().map(RoomComputers::toView).toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        List<RoomCheck> cs = rs.isEmpty() ? List.of() : checks.forRooms(rs.stream().map(Rooms.RoomInfo::id).toList());
        out.put("lastCheck", cs.isEmpty() ? null : view(cs.get(0)));
        return out;
    }

    /** A centre's computers in one line (reporting-service's DR-06): every room's computers, the working ones, the out-of-service ones. */
    @Transactional(readOnly = true)
    public Map<String, Object> centreComputers(UUID centreId) {
        int total = 0, working = 0;
        Optional<CbtCentre> c = rooms.findCentre(centreId);
        if (c.isPresent()) for (Rooms.RoomInfo r : rooms.rooms(c.get())) {
            total += r.computers();
            working += r.workingSeats(true).size();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", total);
        out.put("working", working);
        out.put("outOfService", total - working);
        return out;
    }

    static RoomView toView(Rooms.RoomInfo r) {
        return new RoomView(r.id(), r.name(), r.letter(), r.seats(), r.computers(), List.copyOf(r.outOfOrder()), r.workingSeats(true).size());
    }

    static Map<String, Object> view(RoomCheck k) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", k.getId());
        m.put("roomId", k.getRoomId());
        m.put("checkedOn", k.getCheckedOn());
        m.put("allWorking", k.isAllWorking());
        m.put("faultySeats", k.faultySeatList());
        m.put("note", k.getNote());
        m.put("by", k.getByName());
        m.put("at", k.getCreatedAt());
        return m;
    }

    static String shortDay(LocalDate d) {
        return d.getDayOfMonth() + " " + d.getMonth().getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
