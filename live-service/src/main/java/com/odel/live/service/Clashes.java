package com.odel.live.service;

import java.time.*;
import java.util.*;

/** Overlaps between the times a lecturer wants and what is already taken, and a time that is free on every date. */
public final class Clashes {
    private Clashes() {}

    public enum Kind { OWN_CLASS, COURSE_CLASS, CALENDAR }

    /** Something already in the diary: one of her classes, one of the course's classes, or a busy event in her Google Calendar. */
    public record Busy(Instant start, Instant end, String what, Kind kind) {}

    public record Clash(LocalDate date, Instant start, String label, String with, Kind kind) {}

    public record Wanted(Instant start, Instant end) {}

    public static boolean overlaps(Instant aStart, Instant aEnd, Instant bStart, Instant bEnd) {
        return aStart.isBefore(bEnd) && bStart.isBefore(aEnd);
    }

    /** One clash per wanted time (the first thing it meets). */
    public static List<Clash> find(List<Wanted> wanted, List<Busy> busy) {
        List<Clash> out = new ArrayList<>();
        for (Wanted w : wanted) {
            for (Busy b : busy) {
                if (overlaps(w.start(), w.end(), b.start(), b.end())) {
                    out.add(new Clash(Labels.date(w.start()), w.start(), Labels.at(w.start()), b.what(), b.kind()));
                    break;
                }
            }
        }
        return out;
    }

    /**
     * The nearest start time, in half hours from the wanted one (later first, then earlier), between 8:00 am and 9:00 pm, that is free on
     * every date. Empty when nothing is.
     */
    public static Optional<LocalTime> suggest(List<LocalDate> dates, LocalTime start, int minutes, List<Busy> busy) {
        LocalTime earliest = LocalTime.of(8, 0), latestEnd = LocalTime.of(21, 0);
        for (int step = 1; step <= 26; step++) {
            for (int sign : new int[]{1, -1}) {
                int offset = sign * step * 30;
                int startMin = start.getHour() * 60 + start.getMinute() + offset;
                if (startMin < earliest.getHour() * 60 || startMin + minutes > latestEnd.getHour() * 60) continue;
                LocalTime t = LocalTime.of(startMin / 60, startMin % 60);
                List<Wanted> w = dates.stream().map(d -> new Wanted(Schedule.start(d, t), Schedule.start(d, t).plusSeconds(minutes * 60L))).toList();
                if (find(w, busy).isEmpty()) return Optional.of(t);
            }
        }
        return Optional.empty();
    }
}
