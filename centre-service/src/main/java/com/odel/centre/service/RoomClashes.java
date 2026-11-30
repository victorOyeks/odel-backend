package com.odel.centre.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Clash rules for the room timetable: two uses of a room clash when their times overlap (touching ends do not). */
public final class RoomClashes {
    private RoomClashes() {}

    /** One use of a room at a time. */
    public record Use(UUID roomId, Instant startsAt, Instant endsAt, String title) {}

    /** A room of the centre (for free-room suggestions). */
    public record Room(UUID id, String name) {}

    /** True when [aStart, aEnd) and [bStart, bEnd) overlap: 10–12 and 12–2 do not clash; 9–11 and 10–12 do. */
    public static boolean overlaps(Instant aStart, Instant aEnd, Instant bStart, Instant bEnd) {
        return aStart.isBefore(bEnd) && bStart.isBefore(aEnd);
    }

    /** The first use of the same room that overlaps the time, or null. */
    public static Use firstClash(UUID roomId, Instant startsAt, Instant endsAt, List<Use> uses) {
        for (Use use : uses) {
            if (use.roomId().equals(roomId) && overlaps(startsAt, endsAt, use.startsAt(), use.endsAt())) {
                return use;
            }
        }
        return null;
    }

    /** The centre's other rooms free for the whole time (not out of use, nothing overlapping), in the given order. */
    public static List<Room> freeRooms(List<Room> rooms, UUID wantedRoomId, Instant startsAt, Instant endsAt, List<Use> uses, Set<UUID> outOfUse) {
        List<Room> free = new ArrayList<>();
        for (Room room : rooms) {
            if (room.id().equals(wantedRoomId) || outOfUse.contains(room.id())) {
                continue;
            }
            if (firstClash(room.id(), startsAt, endsAt, uses) == null) {
                free.add(room);
            }
        }
        return free;
    }
}
