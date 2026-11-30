package com.odel.cbt.service;

import com.odel.cbt.client.PeerClient;
import com.odel.cbt.config.CbtClock;
import com.odel.cbt.config.CbtProperties;
import com.odel.cbt.dto.CbtDtos.*;
import com.odel.cbt.dto.PeerDtos.*;
import com.odel.cbt.entity.*;
import com.odel.cbt.repository.*;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.tenancy.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Seats at a centre (CO-01, CO-02, CO-02b, CO-02c, CO-03, B9, B14): the coordinator's list of exams to seat, seating by matric order into
 * the rooms' working seats, moving one candidate, confirming (slips issued and sent), invigilators per room, the attendance sheet, and
 * paper attendance (CO-07).
 */
@Service
public class SeatingService {
    private final SlotRepository slots;
    private final SittingRepository sittings;
    private final CandidateRepository candidates;
    private final AttemptRepository attempts;
    private final TimetableService timetable;
    private final Rooms rooms;
    private final Slips slips;
    private final StudentExams studentExams;
    private final PeerClient peers;
    private final Notifier notifier;
    private final Access access;
    private final AuditService audit;
    private final CbtClock clock;
    private final CbtProperties props;

    public SeatingService(SlotRepository slots, SittingRepository sittings, CandidateRepository candidates, AttemptRepository attempts,
                          TimetableService timetable, Rooms rooms, Slips slips, StudentExams studentExams, PeerClient peers, Notifier notifier,
                          Access access, AuditService audit, CbtClock clock, CbtProperties props) {
        this.slots = slots;
        this.sittings = sittings;
        this.candidates = candidates;
        this.attempts = attempts;
        this.timetable = timetable;
        this.rooms = rooms;
        this.slips = slips;
        this.studentExams = studentExams;
        this.peers = peers;
        this.notifier = notifier;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
        this.props = props;
    }

    // ---- CO-01

    @Transactional(readOnly = true)
    public Map<String, Object> centreSlots(CurrentUser cu, UUID centreId, UUID semesterId, SemesterDirectory calendar) {
        Optional<Set<UUID>> mine = access.centres(cu);
        UUID centre = centreId;
        if (centre == null) {
            if (mine.isPresent() && !mine.get().isEmpty()) centre = mine.get().iterator().next();
            else throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose a centre.", Map.of("centreId", "Choose a study centre."));
        }
        CbtCentre c = rooms.centre(centre);
        access.centre(cu, c.id(), c.name(), Access.What.READ);
        UUID sem = calendar.require(semesterId).id();
        List<Map<String, Object>> items = new ArrayList<>();
        for (ExamSlot s : slots.forSemester(sem)) {
            if (s.getStatus() != ExamSlot.Status.PUBLISHED) continue;
            List<Candidate> cs = candidates.forSlotCentre(s.getId(), c.id()).stream().filter(Candidate::booked).toList();
            if (cs.isEmpty()) continue;
            List<Sitting> sts = sittings.forSlotCentre(s.getId(), c.id());
            int seated = (int) cs.stream().filter(x -> x.eligible() && x.seated()).count();
            String state, label;
            if (sts.stream().anyMatch(Sitting::ended) && sts.stream().allMatch(Sitting::ended)) { state = "ENDED"; label = "Ended"; }
            else if (sts.stream().anyMatch(Sitting::started)) { state = "RUNNING"; label = "Running"; }
            else if (!sts.isEmpty() && sts.stream().allMatch(x -> x.getSeatsConfirmedAt() != null)) { state = "SEATS_GIVEN"; label = "Seats given"; }
            else { state = "NEEDS_SEATS"; label = "Needs allocating"; }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("slot", timetable.view(s, cs, List.of(), Map.of(), false, false));
            m.put("centre", new Ref(c.id(), c.name(), c.code()));
            m.put("candidates", cs.size());
            m.put("seated", seated);
            m.put("notEligible", (int) cs.stream().filter(x -> !x.eligible()).count());
            m.put("state", state);
            m.put("label", label);
            m.put("sittings", sts.stream().map(x -> new SittingRef(x.getId(), x.getRoomName(), x.getStatus().name())).toList());
            items.add(m);
        }
        return Map.of("centre", new Ref(c.id(), c.name(), c.code()), "items", items,
                "centres", mine.map(ids -> ids.stream().map(id -> rooms.findCentre(id).map(x -> new Ref(x.id(), x.name(), x.code())).orElse(null))
                        .filter(Objects::nonNull).toList()).orElse(List.of()));
    }

    // ---- CO-02

    @Transactional(readOnly = true)
    public Map<String, Object> plan(CurrentUser cu, UUID slotId, UUID centreId) {
        ExamSlot s = timetable.slot(slotId);
        CbtCentre c = rooms.centre(centreId);
        access.centre(cu, c.id(), c.name(), Access.What.READ);
        return planView(s, c);
    }

    Map<String, Object> planView(ExamSlot s, CbtCentre c) {
        List<Candidate> cs = candidates.forSlotCentre(s.getId(), c.id()).stream().filter(Candidate::booked).toList();
        List<Sitting> sts = sittings.forSlotCentre(s.getId(), c.id());
        Map<UUID, Sitting> byRoom = sts.stream().collect(Collectors.toMap(Sitting::getRoomId, x -> x));
        Set<UUID> busy = timetable.busyRooms(s);
        Instant now = clock.now();
        List<Map<String, Object>> rs = new ArrayList<>();
        int capacity = 0;
        for (Rooms.RoomInfo r : rooms.rooms(c)) {
            Sitting st = byRoom.get(r.id());
            int working = r.workingSeats(s.cbt()).size();
            if (st == null && (working == 0 || busy.contains(r.id()))) continue;
            capacity += working;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("room", new RoomView(r.id(), r.name(), r.letter(), r.seats(), r.computers(), List.copyOf(r.outOfOrder()), working));
            m.put("sitting", st == null ? null : Map.of("id", st.getId(), "status", st.getStatus().name()));
            m.put("workingSeats", working);
            m.put("seated", st == null ? 0 : cs.stream().filter(x -> st.getId().equals(x.getSittingId())).count());
            m.put("invigilators", st == null ? List.of() : st.invigilators().stream().map(u -> new Person(u, peers.name(u))).toList());
            rs.add(m);
        }
        List<Candidate> eligible = cs.stream().filter(Candidate::eligible).toList();
        List<CandidateView> unseated = eligible.stream().filter(x -> !x.seated()).map(x -> Views.candidate(x, null, null, now, props.offlineSeconds())).toList();
        int shortBy = Math.max(0, eligible.size() - capacity);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("slot", timetable.view(s, cs, sts, Map.of(), false, false));
        out.put("centre", new Ref(c.id(), c.name(), c.code()));
        out.put("candidates", cs.size());
        out.put("eligible", eligible.size());
        out.put("notEligible", cs.stream().filter(x -> !x.eligible()).map(x -> Views.candidate(x, null, null, now, props.offlineSeconds())).toList());
        out.put("rooms", rs);
        out.put("unseated", unseated);
        out.put("seatsConfirmed", !sts.isEmpty() && sts.stream().allMatch(x -> x.getSeatsConfirmedAt() != null));
        out.put("shortBy", shortBy);
        out.put("message", shortBy > 0 ? shortBy + " more " + (shortBy == 1 ? "candidate" : "candidates") + " than working "
                + (s.cbt() ? "computers" : "seats") + ". Ask the exams unit for a second slot." : null);
        return out;
    }

    @Transactional
    public Map<String, Object> allocate(CurrentUser cu, UUID slotId, UUID centreId, SeatAllocIn in) {
        ExamSlot s = timetable.slot(slotId);
        CbtCentre c = rooms.centre(centreId);
        access.centre(cu, c.id(), c.name(), Access.What.SEATS);
        if (!s.live()) throw new ApiException(HttpStatus.CONFLICT, "cancelled", "This slot was cancelled.");
        Instant now = clock.now();
        List<Candidate> cs = candidates.forSlotCentre(s.getId(), c.id()).stream().filter(Candidate::booked).toList();
        // fees again for those not yet eligible: a student who paid since is seated now
        timetable.recheckFees(s, cs.stream().filter(x -> x.getEligibility() == Candidate.Eligibility.NOT_PAID).toList(), now);
        List<Sitting> sts = new ArrayList<>(sittings.forSlotCentre(s.getId(), c.id()));
        if (sts.stream().anyMatch(Sitting::started)) throw new ApiException(HttpStatus.CONFLICT, "started", "The exam has started here. Use the console to move candidates.");
        Set<UUID> busy = timetable.busyRooms(s);
        List<Rooms.RoomInfo> roomList = rooms.rooms(c);
        if (in != null && in.roomIds() != null && !in.roomIds().isEmpty()) {
            Map<UUID, Rooms.RoomInfo> byId = roomList.stream().collect(Collectors.toMap(Rooms.RoomInfo::id, r -> r));
            List<Rooms.RoomInfo> chosen = new ArrayList<>();
            for (UUID id : in.roomIds()) {
                Rooms.RoomInfo r = byId.get(id);
                if (r == null) throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that room at " + c.name() + ".");
                if (busy.contains(id) && sts.stream().noneMatch(x -> x.getRoomId().equals(id))) throw new ApiException(HttpStatus.CONFLICT, "room_busy",
                        r.name() + " is used by another exam at that time.");
                chosen.add(r);
            }
            roomList = chosen;
            // rooms dropped from the choice give their candidates back (only when nobody there is seated yet in a confirmed sitting)
            Set<UUID> keep = chosen.stream().map(Rooms.RoomInfo::id).collect(Collectors.toSet());
            for (Sitting st : new ArrayList<>(sts)) {
                if (keep.contains(st.getRoomId())) continue;
                for (Candidate x : cs) if (st.getId().equals(x.getSittingId())) { x.setSittingId(null); x.setSeat(null); x.setUpdatedAt(now); }
                candidates.flush();
                sittings.delete(st);
                sts.remove(st);
            }
        }
        Map<UUID, Sitting> byRoom = new HashMap<>();
        for (Sitting st : sts) byRoom.put(st.getRoomId(), st);
        List<Candidate> todo = new ArrayList<>(cs.stream().filter(x -> x.eligible() && !x.seated()).sorted(Comparator.comparing(Candidate::getMatricNumber, String.CASE_INSENSITIVE_ORDER)).toList());
        int placed = 0;
        Map<String, Integer> perRoom = new LinkedHashMap<>();
        for (Rooms.RoomInfo r : roomList) {
            if (todo.isEmpty()) break;
            Sitting st = byRoom.get(r.id());
            if (st == null) {
                if (busy.contains(r.id())) continue;
                int working = r.workingSeats(s.cbt()).size();
                if (working == 0) continue;
                st = timetable.sitting(s, c, r, working, now);
                byRoom.put(r.id(), st);
            }
            Sitting target = st;
            Set<String> taken = cs.stream().filter(x -> target.getId().equals(x.getSittingId()) && x.getSeat() != null).map(Candidate::getSeat).collect(Collectors.toSet());
            for (String seat : r.workingSeats(s.cbt())) {
                if (todo.isEmpty()) break;
                if (taken.contains(seat)) continue;
                Candidate x = todo.remove(0);
                x.setSittingId(st.getId());
                x.setSeat(seat);
                x.setUpdatedAt(now);
                placed++;
                perRoom.merge(r.name(), 1, Integer::sum);
            }
        }
        candidates.flush();
        long notEligible = cs.stream().filter(x -> !x.eligible()).count();
        audit.record(new AuditService.Entry(TenantContext.require(), access.actor(cu), "CBT_SEATS_ALLOCATED", "CBT", s.getId(),
                "Seated " + placed + " for " + s.getCourseCode() + " at " + c.name(), null, null));
        Map<String, Object> out = planView(s, c);
        String where = perRoom.entrySet().stream().map(e -> e.getValue() + " seated in " + e.getKey()).collect(Collectors.joining(" · "));
        out.put("message", (placed == 0 ? (todo.isEmpty() ? "Everyone eligible already has a seat" : "Nobody could be seated: no working computer is free") : where) + (notEligible > 0 ? " · " + notEligible + " not eligible" : "")
                + (todo.isEmpty() ? "" : " · " + todo.size() + " without a seat: ask the exams unit for a second slot"));
        return out;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> seats(CurrentUser cu, UUID sittingId) {
        Sitting st = sitting(sittingId);
        access.centre(cu, st.getCentreId(), st.getCentreName(), Access.What.READ);
        ExamSlot s = timetable.slot(st.getSlotId());
        CbtCentre c = rooms.centre(st.getCentreId());
        Rooms.RoomInfo r = rooms.room(c, st.getRoomId());
        Map<String, Candidate> bySeat = new HashMap<>();
        for (Candidate x : candidates.forSitting(st.getId())) if (x.booked() && x.getSeat() != null) bySeat.put(x.getSeat(), x);
        Map<UUID, Attempt> att = attempts.forCandidates(bySeat.values().stream().map(Candidate::getId).toList()).stream().collect(Collectors.toMap(Attempt::getCandidateId, a -> a));
        Instant now = clock.now();
        List<Map<String, Object>> items = new ArrayList<>();
        for (String seat : r.allSeats(s.cbt())) {
            Candidate x = bySeat.get(seat);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("seat", seat);
            m.put("candidate", x == null ? null : Views.candidate(x, att.get(x.getId()), st, now, props.offlineSeconds()));
            m.put("outOfOrder", r.outOfOrder().contains(seat));
            items.add(m);
        }
        return Map.of("sitting", Map.of("id", st.getId(), "room", st.getRoomName(), "centre", st.getCentreName(), "course", s.getCourseCode(),
                "label", Labels.when(s.getStartsAt(), s.getEndsAt()), "status", st.getStatus().name()), "items", items);
    }

    @Transactional
    public CandidateView moveSeat(CurrentUser cu, UUID candidateId, SeatIn in) {
        Candidate x = candidates.lock(candidateId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that candidate."));
        access.centre(cu, x.getCentreId(), x.getCentreName(), Access.What.SEATS);
        if (!x.booked()) throw new ApiException(HttpStatus.CONFLICT, "not_booked", "This booking was moved.");
        if (!x.eligible()) throw new ApiException(HttpStatus.CONFLICT, "not_eligible", x.getFullName() + " is not eligible (" + Views.eligibilityLabel(x.getEligibility()).toLowerCase(Locale.UK) + "), so cannot be seated.");
        Sitting st = sitting(in.sittingId() == null ? x.getSittingId() : in.sittingId());
        if (!st.getSlotId().equals(x.getSlotId()) || !st.getCentreId().equals(x.getCentreId())) throw new ApiException(HttpStatus.BAD_REQUEST, "invalid", "Pick a room of this exam at this centre.");
        if (st.started()) throw new ApiException(HttpStatus.CONFLICT, "started", "The exam has started in " + st.getRoomName() + ". Use the console to move the candidate.");
        ExamSlot s = timetable.slot(st.getSlotId());
        String seat = freeSeat(s, st, in.seat(), x.getId());
        String was = x.getSeat();
        x.setSittingId(st.getId());
        x.setSeat(seat);
        x.setUpdatedAt(clock.now());
        candidates.flush();
        audit.record(new AuditService.Entry(TenantContext.require(), access.actor(cu), "CBT_SEAT_CHANGED", "CBT", x.getId(),
                x.getFullName() + " " + (was == null ? "seated at " : "moved from " + was + " to ") + seat + " (" + st.getRoomName() + ") for " + s.getCourseCode(), null, null));
        if (x.getSlipIssuedAt() != null) sendSlips(s, List.of(x), true);
        return Views.candidate(x, null, st, clock.now(), props.offlineSeconds());
    }

    /** A free, working seat of the sitting (409 when taken or out of order, 400 when it is not a seat). */
    String freeSeat(ExamSlot s, Sitting st, String wanted, UUID forCandidate) {
        String seat = SeatLabels.normalise(wanted);
        CbtCentre c = rooms.centre(st.getCentreId());
        Rooms.RoomInfo r = rooms.room(c, st.getRoomId());
        if (seat == null || !r.allSeats(s.cbt()).contains(seat)) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Check the seat.",
                Map.of("seat", (wanted == null ? "That" : wanted) + " is not a seat in " + r.name() + "."));
        if (s.cbt() && r.outOfOrder().contains(seat)) throw new ApiException(HttpStatus.CONFLICT, "seat_out_of_order", seat + " is out of order. Pick a working seat.");
        for (Candidate o : candidates.forSitting(st.getId())) if (o.booked() && seat.equals(o.getSeat()) && !o.getId().equals(forCandidate))
            throw new ApiException(HttpStatus.CONFLICT, "seat_taken", seat + " is " + o.getFullName() + "'s seat. Pick a free seat.");
        return seat;
    }

    @Transactional
    public Map<String, Object> confirm(CurrentUser cu, UUID slotId, UUID centreId) {
        ExamSlot s = timetable.slot(slotId);
        CbtCentre c = rooms.centre(centreId);
        access.centre(cu, c.id(), c.name(), Access.What.SEATS);
        if (!s.live()) throw new ApiException(HttpStatus.CONFLICT, "cancelled", "This slot was cancelled.");
        Instant now = clock.now();
        List<Sitting> sts = sittings.forSlotCentre(s.getId(), c.id());
        List<Candidate> cs = candidates.forSlotCentre(s.getId(), c.id()).stream().filter(Candidate::booked).toList();
        List<Candidate> seated = cs.stream().filter(x -> x.eligible() && x.seated()).toList();
        if (seated.isEmpty()) throw new ApiException(HttpStatus.CONFLICT, "no_seats", "Nobody is seated yet. Allocate seats first.");
        int issued = sendSlips(s, seated, false);
        for (Sitting st : sts) if (st.getSeatsConfirmedAt() == null) st.setSeatsConfirmedAt(now);
        audit.record(new AuditService.Entry(TenantContext.require(), access.actor(cu), "CBT_SEATS_CONFIRMED", "CBT", s.getId(),
                "Confirmed seats for " + s.getCourseCode() + " at " + c.name() + " · " + issued + " slips", null, null));
        return Map.of("slipsIssued", issued, "message", "Seats confirmed · " + issued + (issued == 1 ? " slip" : " slips") + " sent");
    }

    /**
     * Issues the slip code where there is none and sends the slip (cbt.seats_ready, or cbt.makeup_booked for a make-up) to every candidate
     * whose slip is new or whose seat changed since it was sent. Returns how many were sent.
     */
    int sendSlips(ExamSlot s, List<Candidate> who, boolean seatChanged) {
        Instant now = clock.now();
        Set<String> taken = candidates.forSlot(s.getId()).stream().map(Candidate::getSlipHash).filter(Objects::nonNull).collect(Collectors.toCollection(HashSet::new));
        List<Candidate> send = new ArrayList<>();
        Map<UUID, String> codes = new HashMap<>();
        for (Candidate x : who) {
            if (s.cbt() && x.getSlipHash() == null) codes.put(x.getId(), SlipCodes.show(slips.issue(x, taken)));
            else if (!s.cbt() && x.getSlipIssuedAt() == null) x.setSlipIssuedAt(now);
            else codes.put(x.getId(), slips.code(x));
            String seatNow = x.getSittingId() + "|" + x.getSeat();
            if (!seatNow.equals(x.getSlipSeatSent())) send.add(x);
        }
        candidates.flush();
        if (send.isEmpty()) return 0;
        Map<UUID, Sitting> sts = sittings.forSlot(s.getId()).stream().collect(Collectors.toMap(Sitting::getId, x -> x));
        Map<String, Object> base = notifier.slotVars(s);
        String template = s.getKind() == ExamSlot.Kind.MAKEUP ? "cbt.makeup_booked" : "cbt.seats_ready";
        int n = notifier.toCandidates(send, template, base, x -> {
            Map<String, Object> v = new LinkedHashMap<>();
            Sitting st = sts.get(x.getSittingId());
            v.put("room", st == null ? "" : st.getRoomName());
            v.put("seat", x.getSeat());
            v.put("slipCode", s.cbt() ? codes.getOrDefault(x.getId(), "") : "Not needed for a paper exam");
            v.put("changed", seatChanged ? "Your seat has changed. " : "");
            return v;
        }, x -> {
            try {
                byte[] pdf = studentExams.slipPdfFor(x.getStudentId(), s.getSemesterId(), x.getFullName(), x.getMatricNumber(), x.getCentreName());
                return List.of(new Attachment("exam-slip.pdf", "application/pdf", Base64.getEncoder().encodeToString(pdf)));
            } catch (RuntimeException e) {
                return null;
            }
        });
        for (Candidate x : send) {
            x.setSlipSentAt(now);
            x.setSlipSeatSent(x.getSittingId() + "|" + x.getSeat());
        }
        return send.size();
    }

    // ---- invigilators (B9)

    @Transactional(readOnly = true)
    public List<Map<String, Object>> invigilators(CurrentUser cu, UUID centreId) {
        CbtCentre c = rooms.centre(centreId);
        access.centre(cu, c.id(), c.name(), Access.What.READ);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Staff s : peers.staff("INVIGILATOR")) {
            if (s.roles() == null || s.roles().stream().noneMatch(r -> "INVIGILATOR".equals(r.role()) && c.id().equals(r.scopeId()))) continue;
            if ("SUSPENDED".equals(s.status())) continue;
            out.add(Map.of("id", s.id(), "fullName", s.fullName(), "email", s.email() == null ? "" : s.email()));
        }
        out.sort(Comparator.comparing(m -> (String) m.get("fullName")));
        return out;
    }

    @Transactional
    public Map<String, Object> setInvigilators(CurrentUser cu, UUID sittingId, InvigilatorsIn in) {
        Sitting st = sitting(sittingId);
        access.centre(cu, st.getCentreId(), st.getCentreName(), Access.What.SEATS);
        List<UUID> ids = in.userIds() == null ? List.of() : in.userIds().stream().distinct().toList();
        Set<UUID> allowed = new HashSet<>();
        for (String role : List.of("INVIGILATOR", "CENTRE_COORDINATOR")) for (Staff s : peers.staff(role)) {
            if (s.roles() != null && s.roles().stream().anyMatch(r -> role.equals(r.role()) && st.getCentreId().equals(r.scopeId()))) allowed.add(s.id());
        }
        for (UUID id : ids) if (!allowed.contains(id)) {
            String name = Optional.ofNullable(peers.name(id)).orElse("This person");
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", name + " is not an invigilator at " + st.getCentreName() + ".",
                    Map.of("userIds", name + " is not an invigilator at " + st.getCentreName() + ". Give the role on People & roles first."));
        }
        st.setInvigilators(ids);
        st.setUpdatedAt(clock.now());
        List<String> names = ids.stream().map(peers::name).filter(Objects::nonNull).toList();
        audit.record(new AuditService.Entry(TenantContext.require(), access.actor(cu), "CBT_INVIGILATORS_SET", "CBT", st.getId(),
                "Invigilators for " + st.getRoomName() + " at " + st.getCentreName() + ": " + (names.isEmpty() ? "none" : String.join(", ", names)), null, null));
        return Map.of("id", st.getId(), "invigilators", ids.stream().map(u -> new Person(u, peers.name(u))).toList());
    }

    // ---- CO-03 attendance sheet

    @Transactional(readOnly = true)
    public byte[] attendanceSheet(CurrentUser cu, UUID sittingId) {
        Sitting st = sitting(sittingId);
        access.centre(cu, st.getCentreId(), st.getCentreName(), Access.What.READ);
        ExamSlot s = timetable.slot(st.getSlotId());
        List<Candidate> seated = candidates.forSitting(st.getId()).stream().filter(Candidate::booked).filter(Candidate::seated)
                .sorted(Comparator.comparing(Candidate::getSeat)).toList();
        return slips.attendanceSheet(s, st, seated, st.invigilators().stream().map(peers::name).filter(Objects::nonNull).toList());
    }

    // ---- CO-07 paper attendance

    @Transactional
    public Map<String, Object> paperAttendance(CurrentUser cu, UUID sittingId, AttendanceIn in) {
        Sitting st = sitting(sittingId);
        access.centre(cu, st.getCentreId(), st.getCentreName(), Access.What.CONSOLE);
        ExamSlot s = timetable.slot(st.getSlotId());
        if (s.cbt()) throw new ApiException(HttpStatus.CONFLICT, "cbt_sitting", "This is a CBT sitting: candidates are marked from the console.");
        Instant now = clock.now();
        if (now.isBefore(s.getStartsAt())) throw new ApiException(HttpStatus.CONFLICT, "not_yet", "Mark attendance once the exam has started.");
        Set<UUID> present = new HashSet<>(in.present() == null ? List.of() : in.present());
        int p = 0, a = 0;
        for (Candidate x : candidates.forSitting(st.getId())) {
            if (!x.booked()) continue;
            boolean here = present.contains(x.getId());
            x.setAttendance(here ? Candidate.Attendance.PRESENT : Candidate.Attendance.ABSENT);
            if (!here && x.getAbsenceReason() == null) x.setAbsenceReason("NO_SHOW");
            if (here) x.setAbsenceReason(null);
            x.setUpdatedAt(now);
            if (here) p++; else a++;
        }
        st.setScriptsTo(in.scriptsTo() == null || in.scriptsTo().isBlank() ? null : in.scriptsTo().trim());
        if (st.getStartedAt() == null) st.setStartedAt(s.getStartsAt());
        st.setStatus(Sitting.Status.ENDED);
        st.setEndedAt(now);
        st.setEndedByName(access.actor(cu).name());
        audit.record(new AuditService.Entry(TenantContext.require(), access.actor(cu), "CBT_ATTENDANCE_SET", "CBT", st.getId(),
                s.getCourseCode() + " at " + st.getCentreName() + " · " + st.getRoomName() + ": " + p + " present, " + a + " absent", null, null));
        return Map.of("present", p, "absent", a, "message", "Saved · " + p + " present · " + a + " absent");
    }

    Sitting sitting(UUID id) {
        return sittings.findInTenant(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that sitting."));
    }
}
