package com.odel.centre.service;

import com.odel.centre.client.PeerClient;
import com.odel.centre.dto.OperationsDtos.BookingIn;
import com.odel.centre.dto.OperationsDtos.BookingView;
import com.odel.centre.dto.OperationsDtos.Booked;
import com.odel.centre.dto.OperationsDtos.CancelIn;
import com.odel.centre.dto.OperationsDtos.Cancelled;
import com.odel.centre.dto.OperationsDtos.Entry;
import com.odel.centre.dto.OperationsDtos.OutOfUse;
import com.odel.centre.dto.OperationsDtos.OutOfUseIn;
import com.odel.centre.dto.OperationsDtos.Ref;
import com.odel.centre.dto.OperationsDtos.RoomState;
import com.odel.centre.dto.OperationsDtos.RoomWeek;
import com.odel.centre.dto.OperationsDtos.Timetable;
import com.odel.centre.dto.PeerDtos.CbtRoom;
import com.odel.centre.dto.PeerDtos.CentreRef;
import com.odel.centre.dto.PeerDtos.CourseInfo;
import com.odel.centre.entity.CentreSession;
import com.odel.centre.entity.RoomBooking;
import com.odel.centre.repository.RoomBookingRepository;
import com.odel.centre.repository.SessionRepository;
import com.odel.centre.service.CentreAccess.What;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * CT-01 room timetable: each room of a centre for a week, with the centre's in-person sessions (tutorials, paper exams) and the room
 * bookings that are not course sessions (class viewing, mock CBT, meetings, revision, other), once or weekly. Every booking, and every
 * session added or moved, is checked for clashes against both; a clash is refused with the free rooms at that time. A room taken out of
 * use cannot be booked. Coordinators of the centre and the ODeL admin book; the director and management read.
 */
@Service
public class TimetableService {
    static final List<String> TYPES = List.of("CLASS_VIEWING", "MOCK_CBT", "MEETING", "REVISION", "OTHER");

    private final RoomBookingRepository bookings;
    private final SessionRepository sessions;
    private final CentreAccess access;
    private final Directory directory;
    private final PeerClient peers;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;

    public TimetableService(RoomBookingRepository bookings, SessionRepository sessions, CentreAccess access, Directory directory, PeerClient peers,
                            AuditService audit, JdbcTemplate jdbc, TransactionTemplate tx, Clock clock) {
        this.bookings = bookings;
        this.sessions = sessions;
        this.access = access;
        this.directory = directory;
        this.peers = peers;
        this.audit = audit;
        this.jdbc = jdbc;
        this.tx = tx;
        this.clock = clock;
    }

    /** CT-01: the week (Monday to Sunday) holding weekOf, or this week. */
    public Timetable week(CurrentUser cu, UUID centreId, LocalDate weekOf) {
        CentreRef centre = centreToRead(cu, centreId);
        LocalDate day = weekOf == null ? Labels.date(clock.instant()) : weekOf;
        LocalDate monday = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        Instant from = Labels.at(monday, LocalTime.MIDNIGHT);
        Instant to = Labels.at(monday.plusDays(7), LocalTime.MIDNIGHT);
        Map<UUID, List<Entry>> byRoom = new HashMap<>();
        for (CentreSession session : sessions.forCentreBetween(centreId, from, to)) {
            if (session.cancelled() || session.getRoomId() == null) {
                continue;
            }
            byRoom.computeIfAbsent(session.getRoomId(), key -> new ArrayList<>()).add(entry(session));
        }
        for (RoomBooking booking : bookings.centreBetween(centreId, from, to)) {
            byRoom.computeIfAbsent(booking.getRoomId(), key -> new ArrayList<>()).add(entry(booking));
        }
        Map<UUID, OutOfUse> outOfUse = outOfUse(centreId);
        List<RoomWeek> rooms = new ArrayList<>();
        for (CbtRoom room : directory.rooms(centreId)) {
            List<Entry> entries = byRoom.getOrDefault(room.id(), new ArrayList<>());
            entries.sort((a, b) -> a.startsAt().compareTo(b.startsAt()));
            rooms.add(new RoomWeek(room.id(), room.name(), room.seats(), outOfUse.get(room.id()), entries));
        }
        String label = Labels.day(monday) + " – " + Labels.day(monday.plusDays(6));
        boolean canBook = cu.activeRole() == Role.CENTRE_COORDINATOR || cu.activeRole() == Role.ODEL_ADMIN;
        return new Timetable(new Ref(centre.id(), centre.name()), monday, monday.plusDays(6), label, monday.minusDays(7), monday.plusDays(7), rooms, canBook);
    }

    /** The exam officer reads every centre's timetable (rooms for exams); everyone else as on any centre page. */
    private CentreRef centreToRead(CurrentUser cu, UUID centreId) {
        if (cu.activeRole() != Role.EXAM_OFFICER) {
            return access.centre(cu, centreId, What.READ);
        }
        return access.find(centreId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that study centre."));
    }

    /** CT-02: book a room once, or weekly for up to 12 weeks (all or nothing: one clash refuses the whole series). */
    public Booked book(CurrentUser cu, UUID centreId, BookingIn in) {
        CentreRef centre = access.centre(cu, centreId, What.WRITE);
        Checked checked = check(centre, in, true);
        int weeks = checked.weeks();
        List<Instant[]> times = new ArrayList<>();
        for (int week = 0; week < weeks; week++) {
            LocalDate date = in.date().plusWeeks(week);
            times.add(new Instant[]{Labels.at(date, checked.start()), Labels.at(date, checked.end())});
        }
        requireFree(centre, checked.room(), times, null, null);
        AuditService.Actor actor = access.actor(cu);
        Instant now = clock.instant();
        UUID seriesId = weeks > 1 ? UUID.randomUUID() : null;
        List<RoomBooking> saved = tx.execute(status -> {
            List<RoomBooking> rows = new ArrayList<>();
            for (Instant[] time : times) {
                RoomBooking booking = new RoomBooking();
                booking.setId(UUID.randomUUID());
                booking.setCentreId(centre.id());
                booking.setRoomId(checked.room().id());
                booking.setRoomName(checked.room().name());
                booking.setType(checked.type());
                booking.setCourseId(checked.course() == null ? null : checked.course().id());
                booking.setCourseCode(checked.course() == null ? null : checked.course().code());
                booking.setTitle(checked.title());
                booking.setStartsAt(time[0]);
                booking.setEndsAt(time[1]);
                booking.setSeriesId(seriesId);
                booking.setStatus("SCHEDULED");
                booking.setCreatedByName(actor.name());
                booking.setCreatedAt(now);
                booking.setUpdatedAt(now);
                rows.add(booking);
            }
            bookings.saveAll(rows);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "CENTRE_ROOM_BOOKED", "room_booking", rows.get(0).getId(),
                    "Booked " + checked.room().name() + " at " + centre.name() + " for " + checked.title() + " (" + weeks + (weeks == 1 ? " time)" : " weeks)"),
                    null, Map.of("roomId", checked.room().id().toString(), "weeks", weeks, "startsAt", times.get(0)[0].toString())));
            return rows;
        });
        List<BookingView> views = new ArrayList<>();
        for (RoomBooking booking : saved) {
            views.add(view(booking, centre));
        }
        String message = checked.room().name() + " booked" + (weeks > 1 ? " for " + weeks + " weeks" : "");
        return new Booked(views, message);
    }

    /** CT-01b "Move": one booking to another room, day or time (checked for clashes like a new one). */
    public BookingView move(CurrentUser cu, UUID bookingId, BookingIn in) {
        RoomBooking booking = find(bookingId);
        CentreRef centre = access.centre(cu, booking.getCentreId(), What.WRITE);
        if (booking.getStatus().equals("CANCELLED")) {
            throw new ApiException(HttpStatus.CONFLICT, "cancelled", "This booking is cancelled.");
        }
        Checked checked = check(centre, in, false);
        Instant startsAt = Labels.at(in.date(), checked.start());
        Instant endsAt = Labels.at(in.date(), checked.end());
        requireFree(centre, checked.room(), List.<Instant[]>of(new Instant[]{startsAt, endsAt}), null, booking.getId());
        AuditService.Actor actor = access.actor(cu);
        RoomBooking moved = tx.execute(status -> {
            RoomBooking row = find(bookingId);
            Map<String, Object> before = Map.of("roomId", row.getRoomId().toString(), "startsAt", row.getStartsAt().toString());
            row.setRoomId(checked.room().id());
            row.setRoomName(checked.room().name());
            row.setType(checked.type());
            row.setCourseId(checked.course() == null ? null : checked.course().id());
            row.setCourseCode(checked.course() == null ? null : checked.course().code());
            row.setTitle(checked.title());
            row.setStartsAt(startsAt);
            row.setEndsAt(endsAt);
            row.setUpdatedAt(clock.instant());
            bookings.save(row);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "CENTRE_ROOM_BOOKING_MOVED", "room_booking", row.getId(),
                    "Moved " + row.getTitle() + " to " + row.getRoomName() + ", " + Labels.when(startsAt, endsAt), before,
                    Map.of("roomId", row.getRoomId().toString(), "startsAt", startsAt.toString())));
            return row;
        });
        return view(moved, centre);
    }

    /** CT-01b "Cancel this one" or "Cancel the series" (this one and every later one), with a reason. */
    public Cancelled cancel(CurrentUser cu, UUID bookingId, CancelIn in) {
        RoomBooking booking = find(bookingId);
        CentreRef centre = access.centre(cu, booking.getCentreId(), What.WRITE);
        String reason = in == null || in.reason() == null ? "" : in.reason().trim();
        if (reason.length() < 3) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Say why it is cancelled.", Map.of("reason", "Write the reason."));
        }
        boolean series = in.series() != null && in.series() && booking.getSeriesId() != null;
        AuditService.Actor actor = access.actor(cu);
        Integer count = tx.execute(status -> {
            List<RoomBooking> rows = new ArrayList<>();
            if (series) {
                rows.addAll(bookings.seriesFrom(booking.getSeriesId(), booking.getStartsAt()));
            } else if (booking.getStatus().equals("SCHEDULED")) {
                rows.add(booking);
            }
            for (RoomBooking row : rows) {
                row.setStatus("CANCELLED");
                row.setCancelReason(reason.length() > 300 ? reason.substring(0, 300) : reason);
                row.setUpdatedAt(clock.instant());
            }
            bookings.saveAll(rows);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "CENTRE_ROOM_BOOKING_CANCELLED", "room_booking", booking.getId(),
                    "Cancelled " + booking.getTitle() + " in " + booking.getRoomName() + " at " + centre.name() + (series ? " (the series)" : ""), null,
                    Map.of("cancelled", rows.size(), "reason", reason)));
            return rows.size();
        });
        int cancelled = count == null ? 0 : count;
        return new Cancelled(cancelled, cancelled == 1 ? "Booking cancelled" : cancelled + " bookings cancelled");
    }

    /** CT-01 "Mark room out of use": nothing can be booked in it until it is back in use. */
    public RoomState outOfUse(CurrentUser cu, UUID centreId, UUID roomId, OutOfUseIn in) {
        CentreRef centre = access.centre(cu, centreId, What.WRITE);
        CbtRoom room = room(centre, roomId);
        String reason = in == null || in.reason() == null ? "" : in.reason().trim();
        if (reason.length() < 3) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Say why the room is out of use.", Map.of("reason", "For example: the roof is leaking."));
        }
        String saved = reason.length() > 300 ? reason.substring(0, 300) : reason;
        AuditService.Actor actor = access.actor(cu);
        Instant now = clock.instant();
        tx.executeWithoutResult(status -> {
            jdbc.update("""
                    insert into room_status (tenant_id, room_id, centre_id, reason, since, by_name) values (?, ?, ?, ?, ?, ?)
                    on conflict (tenant_id, room_id) do update set reason = excluded.reason, since = excluded.since, by_name = excluded.by_name""",
                    TenantContext.require(), room.id(), centre.id(), saved, Timestamp.from(now), actor.name());
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "CENTRE_ROOM_OUT_OF_USE", "room", room.id(),
                    room.name() + " at " + centre.name() + " out of use: " + saved, null, Map.of("reason", saved)));
        });
        return new RoomState(new Ref(room.id(), room.name()), new OutOfUse(saved, now, actor.name()), room.name() + " is out of use");
    }

    /** "Back in use": the room can be booked again. */
    public RoomState backInUse(CurrentUser cu, UUID centreId, UUID roomId) {
        CentreRef centre = access.centre(cu, centreId, What.WRITE);
        CbtRoom room = room(centre, roomId);
        AuditService.Actor actor = access.actor(cu);
        tx.executeWithoutResult(status -> {
            jdbc.update("delete from room_status where tenant_id = ? and room_id = ?", TenantContext.require(), room.id());
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "CENTRE_ROOM_BACK_IN_USE", "room", room.id(),
                    room.name() + " at " + centre.name() + " back in use", null, null));
        });
        return new RoomState(new Ref(room.id(), room.name()), null, room.name() + " is back in use");
    }

    /**
     * Refuses a room that is out of use, or busy at any of the times (sessions and bookings, leaving out the session or booking being
     * moved), naming the clash and offering the rooms free at that time. Also used by in-person sessions (SessionService).
     */
    public void requireFree(CentreRef centre, CbtRoom room, List<Instant[]> times, UUID ignoreSessionId, UUID ignoreBookingId) {
        Map<UUID, OutOfUse> outOfUse = outOfUse(centre.id());
        OutOfUse out = outOfUse.get(room.id());
        if (out != null) {
            throw new ApiException(HttpStatus.CONFLICT, "room_out_of_use", room.name() + " is out of use (" + out.reason() + "). Choose another room.");
        }
        Instant first = times.get(0)[0];
        Instant last = times.get(times.size() - 1)[1];
        List<RoomClashes.Use> uses = uses(centre.id(), first, last, ignoreSessionId, ignoreBookingId);
        for (Instant[] time : times) {
            RoomClashes.Use clash = RoomClashes.firstClash(room.id(), time[0], time[1], uses);
            if (clash == null) {
                continue;
            }
            List<RoomClashes.Room> rooms = new ArrayList<>();
            for (CbtRoom other : directory.rooms(centre.id())) {
                rooms.add(new RoomClashes.Room(other.id(), other.name()));
            }
            List<RoomClashes.Room> free = RoomClashes.freeRooms(rooms, room.id(), time[0], time[1], uses, outOfUse.keySet());
            throw roomBusy(room, clash, time, free);
        }
    }

    static ApiException roomBusy(CbtRoom room, RoomClashes.Use clash, Instant[] time, List<RoomClashes.Room> free) {
        StringBuilder message = new StringBuilder(room.name() + " has " + clash.title() + " at that time ("
                + Labels.when(clash.startsAt(), clash.endsAt()) + ").");
        List<Map<String, Object>> freeRooms = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (RoomClashes.Room other : free) {
            names.add(other.name());
            Map<String, Object> option = new LinkedHashMap<>();
            option.put("id", other.id());
            option.put("name", other.name());
            freeRooms.add(option);
        }
        if (names.isEmpty()) {
            message.append(" No other room is free then: choose another time.");
        } else {
            message.append(" Free instead: ").append(String.join(", ", names)).append(".");
        }
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("freeRooms", freeRooms);
        extra.put("clashStartsAt", time[0]);
        return new ApiException(HttpStatus.CONFLICT, "room_busy", message.toString(), Map.of("roomId", "This room is busy then."), extra);
    }

    /** The centre's sessions and bookings overlapping the span, as uses of rooms (two queries). */
    private List<RoomClashes.Use> uses(UUID centreId, Instant from, Instant to, UUID ignoreSessionId, UUID ignoreBookingId) {
        List<RoomClashes.Use> uses = new ArrayList<>();
        for (CentreSession session : sessions.forCentreBetween(centreId, from, to)) {
            if (session.cancelled() || session.getRoomId() == null || session.getId().equals(ignoreSessionId)) {
                continue;
            }
            uses.add(new RoomClashes.Use(session.getRoomId(), session.getStartsAt(), session.getEndsAt(), session.displayTitle()));
        }
        for (RoomBooking booking : bookings.centreBetween(centreId, from, to)) {
            if (booking.getId().equals(ignoreBookingId)) {
                continue;
            }
            uses.add(new RoomClashes.Use(booking.getRoomId(), booking.getStartsAt(), booking.getEndsAt(), booking.getTitle()));
        }
        return uses;
    }

    record Checked(CbtRoom room, String type, CourseInfo course, String title, LocalTime start, LocalTime end, int weeks) {}

    /** The booking's fields checked (400 with each field's problem). */
    private Checked check(CentreRef centre, BookingIn in, boolean creating) {
        if (in == null) {
            throw ApiException.badRequest("invalid", "Send the booking.");
        }
        Map<String, String> problems = new LinkedHashMap<>();
        CbtRoom room = null;
        if (in.roomId() == null) {
            problems.put("roomId", "Choose the room.");
        } else {
            room = roomOrNull(centre, in.roomId());
            if (room == null) {
                problems.put("roomId", "Choose a room of " + centre.name() + ".");
            }
        }
        String type = in.type() == null ? "" : in.type().trim().toUpperCase();
        if (!TYPES.contains(type)) {
            problems.put("type", "Choose class viewing, mock CBT, meeting, revision or other.");
        }
        CourseInfo course = null;
        if (in.courseId() != null) {
            course = peers.course(in.courseId()).orElse(null);
            if (course == null) {
                problems.put("courseId", "We could not find that course. Choose one from the list.");
            }
        }
        String title = in.title() == null ? "" : in.title().trim();
        if (title.isEmpty() && course != null) {
            title = course.code() + " " + typeLabel(type).toLowerCase();
        }
        if (title.isEmpty()) {
            problems.put("title", "Give it a title, for example Staff meeting.");
        }
        if (title.length() > 200) {
            problems.put("title", "Keep the title under 200 characters.");
        }
        LocalTime start = SessionService.parse(in.startTime());
        LocalTime end = SessionService.parse(in.endTime());
        if (in.date() == null) {
            problems.put("date", "Choose the day.");
        } else if (in.date().isBefore(Labels.date(clock.instant()))) {
            problems.put("date", "Choose today or a later day.");
        }
        if (start == null) {
            problems.put("startTime", "Give the start time, like 10:00.");
        }
        if (end == null) {
            problems.put("endTime", "Give the end time, like 12:00.");
        }
        if (start != null && end != null && !end.isAfter(start)) {
            problems.put("endTime", "The end must be after the start.");
        }
        int weeks = in.repeatWeeks() == null ? 1 : in.repeatWeeks();
        if (!creating) {
            weeks = 1;
        }
        if (weeks < 1 || weeks > 12) {
            problems.put("repeatWeeks", "Repeat for 1 to 12 weeks.");
        }
        if (!problems.isEmpty()) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Check the highlighted fields.", problems);
        }
        return new Checked(room, type, course, title, start, end, weeks);
    }

    static String typeLabel(String type) {
        switch (type) {
            case "CLASS_VIEWING":
                return "Class viewing";
            case "MOCK_CBT":
                return "Mock CBT";
            case "MEETING":
                return "Meeting";
            case "REVISION":
                return "Revision";
            default:
                return "Other";
        }
    }

    private Map<UUID, OutOfUse> outOfUse(UUID centreId) {
        Map<UUID, OutOfUse> out = new HashMap<>();
        jdbc.query("select room_id, reason, since, by_name from room_status where tenant_id = ? and centre_id = ?",
                row -> {
                    out.put(row.getObject(1, UUID.class), new OutOfUse(row.getString(2), row.getTimestamp(3).toInstant(), row.getString(4)));
                },
                TenantContext.require(), centreId);
        return out;
    }

    private CbtRoom room(CentreRef centre, UUID roomId) {
        CbtRoom room = roomOrNull(centre, roomId);
        if (room == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that room at " + centre.name() + ".");
        }
        return room;
    }

    private CbtRoom roomOrNull(CentreRef centre, UUID roomId) {
        for (CbtRoom room : directory.rooms(centre.id())) {
            if (room.id().equals(roomId)) {
                return room;
            }
        }
        return null;
    }

    private RoomBooking find(UUID id) {
        return bookings.findInTenant(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that booking."));
    }

    static Entry entry(CentreSession session) {
        String type = session.getKind() == CentreSession.Kind.PAPER_EXAM ? "PAPER_EXAM" : "TUTORIAL";
        return new Entry(session.getId(), "SESSION", type, session.displayTitle(), session.getCourseCode(), session.getStartsAt(), session.getEndsAt(),
                Labels.when(session.getStartsAt(), session.getEndsAt()), null);
    }

    static Entry entry(RoomBooking booking) {
        return new Entry(booking.getId(), "BOOKING", booking.getType(), booking.getTitle(), booking.getCourseCode(), booking.getStartsAt(), booking.getEndsAt(),
                Labels.when(booking.getStartsAt(), booking.getEndsAt()), booking.getSeriesId());
    }

    static BookingView view(RoomBooking booking, CentreRef centre) {
        return new BookingView(
                booking.getId(),
                new Ref(centre.id(), centre.name()),
                new Ref(booking.getRoomId(), booking.getRoomName()),
                booking.getType(),
                typeLabel(booking.getType()),
                booking.getCourseId(),
                booking.getCourseCode(),
                booking.getTitle(),
                booking.getStartsAt(),
                booking.getEndsAt(),
                Labels.when(booking.getStartsAt(), booking.getEndsAt()),
                booking.getSeriesId(),
                booking.getStatus(),
                booking.getCancelReason());
    }
}
