package com.odel.live.service;

import java.time.Instant;
import java.util.*;

/** Time in a class: sessions merged so overlaps count once (two devices, a rejoin), stored as "start/end,start/end" in epoch seconds. */
public final class Intervals {
    private Intervals() {}

    public record Span(long start, long end) {}

    public static List<Span> merge(Collection<Span> spans) {
        List<Span> sorted = spans.stream().filter(s -> s.end() > s.start()).sorted(Comparator.comparingLong(Span::start)).toList();
        List<Span> out = new ArrayList<>();
        for (Span s : sorted) {
            if (!out.isEmpty() && s.start() <= out.get(out.size() - 1).end()) {
                Span last = out.remove(out.size() - 1);
                out.add(new Span(last.start(), Math.max(last.end(), s.end())));
            } else {
                out.add(s);
            }
        }
        return out;
    }

    /** Whole minutes, rounded to the nearest (29 min 40 s is 30). */
    public static int minutes(Collection<Span> spans) {
        long secs = merge(spans).stream().mapToLong(s -> s.end() - s.start()).sum();
        return (int) Math.round(secs / 60.0);
    }

    public static String encode(Collection<Span> spans) {
        StringBuilder b = new StringBuilder();
        for (Span s : merge(spans)) b.append(b.isEmpty() ? "" : ",").append(s.start()).append('/').append(s.end());
        return b.toString();
    }

    public static List<Span> decode(String text) {
        List<Span> out = new ArrayList<>();
        if (text == null || text.isBlank()) return out;
        for (String p : text.split(",")) {
            String[] x = p.split("/");
            if (x.length == 2) out.add(new Span(Long.parseLong(x[0].trim()), Long.parseLong(x[1].trim())));
        }
        return out;
    }

    public static Span of(Instant a, Instant b) {
        return new Span(a.getEpochSecond(), b.getEpochSecond());
    }
}
