package com.odel.cbt.service;

import java.time.*;
import java.util.*;

/** Timetable arithmetic (pure): room capacity, who overflows a full centre, who has two exams at once, and a second slot to suggest. */
public final class Planner {
    private Planner() {}

    /** A room as the timetable sees it: its working seats, and the other slot using it at that time (null when free). */
    public record RoomCap(UUID roomId, String name, String letter, int workingSeats, String busyWith) {
        public boolean free() {
            return busyWith == null;
        }
    }

    public static int capacity(List<RoomCap> rooms) {
        return rooms.stream().filter(RoomCap::free).mapToInt(RoomCap::workingSeats).sum();
    }

    /** The first {@code capacity} by matric order stay; the rest overflow. */
    public record Split<T>(List<T> stay, List<T> overflow) {}

    public static <T> Split<T> split(List<T> byMatric, int capacity) {
        int keep = Math.max(0, Math.min(capacity, byMatric.size()));
        return new Split<>(List.copyOf(byMatric.subList(0, keep)), List.copyOf(byMatric.subList(keep, byMatric.size())));
    }

    /** Two time ranges overlap (touching ends do not). */
    public static boolean overlaps(Instant aStart, Instant aEnd, Instant bStart, Instant bEnd) {
        return aStart.isBefore(bEnd) && bStart.isBefore(aEnd);
    }

    /** Students of this slot who are also booked in another slot that overlaps it: student → the other slot. */
    public static <S> Map<UUID, S> clashes(Collection<UUID> students, Map<S, Collection<UUID>> otherSlots) {
        Map<UUID, S> out = new LinkedHashMap<>();
        Set<UUID> mine = new HashSet<>(students);
        for (var e : otherSlots.entrySet()) {
            for (UUID s : e.getValue()) if (mine.contains(s)) out.putIfAbsent(s, e.getKey());
        }
        return out;
    }

    /**
     * A second slot to suggest: 30 minutes after this one ends the same day when it still finishes by 6:00 pm, otherwise 9:00 am on the
     * next working day (Monday to Saturday).
     */
    public static Instant suggestion(Instant start, int durationMinutes) {
        Instant end = start.plus(Duration.ofMinutes(durationMinutes));
        LocalDateTime next = LocalDateTime.ofInstant(end.plus(Duration.ofMinutes(30)), Labels.LAGOS);
        // round up to the next quarter hour
        int m = next.getMinute();
        if (m % 15 != 0) next = next.plusMinutes(15 - m % 15);
        next = next.withSecond(0).withNano(0);
        if (!next.plusMinutes(durationMinutes).toLocalTime().isAfter(LocalTime.of(18, 0)) && next.toLocalDate().equals(Labels.date(start))) {
            return next.atZone(Labels.LAGOS).toInstant();
        }
        LocalDate d = Labels.date(start).plusDays(1);
        if (d.getDayOfWeek() == DayOfWeek.SUNDAY) d = d.plusDays(1);
        return Labels.at(d, LocalTime.of(9, 0));
    }
}
