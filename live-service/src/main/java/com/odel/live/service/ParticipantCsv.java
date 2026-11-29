package com.odel.live.service;

import com.odel.live.service.Intervals.Span;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a meeting's participant list as Teams, Zoom or Meet export it (also any sheet with a name and a duration or join/leave times).
 * UTF-8 or UTF-16 (Teams), comma, tab or semicolon. The header row may come after a summary block (Teams' "1. Summary", Zoom's meeting
 * line). Several rows for one name add up (Zoom writes one row per join).
 */
public final class ParticipantCsv {
    private ParticipantCsv() {}

    public enum Format { TEAMS, TEAMS_LOG, ZOOM, MEET, GENERIC }

    public record Person(String name, String email, List<Span> spans, Integer durationMinutes) {
        public int minutes() {
            if (!spans.isEmpty()) return Intervals.minutes(spans);
            return durationMinutes == null ? 0 : durationMinutes;
        }

        public Optional<Instant> firstJoin() {
            return Intervals.merge(spans).stream().findFirst().map(s -> Instant.ofEpochSecond(s.start()));
        }

        public Optional<Instant> lastLeave() {
            List<Span> m = Intervals.merge(spans);
            return m.isEmpty() ? Optional.empty() : Optional.of(Instant.ofEpochSecond(m.get(m.size() - 1).end()));
        }
    }

    public record Parsed(Format format, int rows, List<Person> people) {}

    public static class NotParticipantList extends RuntimeException {
        public NotParticipantList(String m) { super(m); }
    }

    // ------------------------------------------------------------------ reading the text

    static String decode(byte[] b) {
        if (b.length >= 2 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xFE) return new String(b, 2, b.length - 2, StandardCharsets.UTF_16LE);
        if (b.length >= 2 && (b[0] & 0xFF) == 0xFE && (b[1] & 0xFF) == 0xFF) return new String(b, 2, b.length - 2, StandardCharsets.UTF_16BE);
        if (b.length >= 3 && (b[0] & 0xFF) == 0xEF && (b[1] & 0xFF) == 0xBB && (b[2] & 0xFF) == 0xBF) return new String(b, 3, b.length - 3, StandardCharsets.UTF_8);
        int zeros = 0, n = Math.min(b.length, 400);
        for (int i = 1; i < n; i += 2) if (b[i] == 0) zeros++;
        if (n > 10 && zeros > n / 4) return new String(b, StandardCharsets.UTF_16LE);
        String s = new String(b, StandardCharsets.UTF_8);
        if (s.contains("�")) s = new String(b, Charset.forName("windows-1252"));
        return s;
    }

    static char delimiter(String line) {
        int tabs = count(line, '\t'), commas = count(line, ','), semis = count(line, ';');
        if (tabs > 0 && tabs >= commas) return '\t';
        if (semis > commas) return ';';
        return ',';
    }

    private static int count(String s, char c) {
        int n = 0;
        boolean q = false;
        for (int i = 0; i < s.length(); i++) {
            char x = s.charAt(i);
            if (x == '"') q = !q;
            else if (!q && x == c) n++;
        }
        return n;
    }

    static List<String> cells(String line, char d) {
        List<String> out = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean q = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (q) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') { cell.append('"'); i++; } else q = false;
                } else cell.append(c);
            } else if (c == '"') q = true;
            else if (c == d) { out.add(cell.toString().trim()); cell.setLength(0); }
            else cell.append(c);
        }
        out.add(cell.toString().trim());
        return out;
    }

    // ------------------------------------------------------------------ the header

    record Columns(int name, int first, int last, int email, int join, int leave, int duration, int action, int timestamp, Format format) {}

    static Columns columns(List<String> header) {
        int name = -1, first = -1, last = -1, email = -1, join = -1, leave = -1, duration = -1, action = -1, timestamp = -1;
        boolean zoomish = false, teamsish = false;
        for (int i = 0; i < header.size(); i++) {
            String h = header.get(i).toLowerCase(Locale.ROOT).replace(' ', ' ').trim();
            if (h.isEmpty()) continue;
            if (name < 0 && (h.equals("name") || h.equals("full name") || h.equals("display name") || h.equals("participant")
                    || h.equals("participant name") || h.equals("attendee") || h.equals("user name"))) name = i;
            else if (name < 0 && h.startsWith("name (")) { name = i; zoomish = true; }
            else if (h.equals("first name")) first = i;
            else if (h.equals("last name") || h.equals("surname")) last = i;
            else if (email < 0 && h.contains("email")) email = i;
            else if (h.contains("duration")) { if (duration < 0) duration = i; if (h.contains("(minutes)")) zoomish = true; if (h.contains("in-meeting")) teamsish = true; }
            else if (join < 0 && h.contains("join")) { join = i; if (h.contains("first join")) teamsish = true; }
            else if (leave < 0 && (h.contains("leave") || h.contains("left") || h.contains("exit"))) leave = i;
            else if (h.equals("user action") || h.equals("action") || h.equals("activity")) action = i;
            else if (h.equals("timestamp") || h.equals("time") || h.equals("date and time")) timestamp = i;
            else if (h.equals("guest")) zoomish = true;
        }
        boolean hasName = name >= 0 || first >= 0;
        boolean hasTime = duration >= 0 || join >= 0 || (action >= 0 && timestamp >= 0);
        if (!hasName || !hasTime) return null;
        Format f = action >= 0 && timestamp >= 0 ? Format.TEAMS_LOG : zoomish ? Format.ZOOM : name < 0 ? Format.MEET : teamsish ? Format.TEAMS : Format.GENERIC;
        return new Columns(name, first, last, email, join, leave, duration, action, timestamp, f);
    }

    // ------------------------------------------------------------------ values

    private static final Pattern PART = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(hours?|hrs?|h|minutes?|mins?|m|seconds?|secs?|s)\\b", Pattern.CASE_INSENSITIVE);

    /** "1h 2m 3s", "1 hr 2 min", "62", "62.5", "01:02:03", "1:02" (h:mm) → whole minutes, rounded; null when unreadable. */
    static Integer duration(String text) {
        if (text == null) return null;
        String t = text.trim();
        if (t.isEmpty()) return null;
        if (t.matches("\\d+(?:[.,]\\d+)?")) return (int) Math.round(Double.parseDouble(t.replace(',', '.')));
        if (t.matches("\\d{1,2}:\\d{2}:\\d{2}")) {
            String[] p = t.split(":");
            return (int) Math.round(Integer.parseInt(p[0]) * 60 + Integer.parseInt(p[1]) + Integer.parseInt(p[2]) / 60.0);
        }
        if (t.matches("\\d{1,2}:\\d{2}")) {
            String[] p = t.split(":");
            return Integer.parseInt(p[0]) * 60 + Integer.parseInt(p[1]);
        }
        Matcher m = PART.matcher(t);
        double minutes = 0;
        boolean any = false;
        while (m.find()) {
            any = true;
            double v = Double.parseDouble(m.group(1).replace(',', '.'));
            char u = Character.toLowerCase(m.group(2).charAt(0));
            minutes += u == 'h' ? v * 60 : u == 'm' ? v : v / 60.0;
        }
        return any ? (int) Math.round(minutes) : null;
    }

    private static final List<String> DATE_TIMES = List.of(
            "M/d/yy, h:mm:ss a", "M/d/yyyy, h:mm:ss a", "M/d/yy, h:mm a", "M/d/yyyy, h:mm a",
            "M/d/yyyy h:mm:ss a", "M/d/yyyy h:mm a", "M/d/yy h:mm:ss a", "M/d/yy h:mm a",
            "M/d/yyyy H:mm:ss", "M/d/yyyy H:mm", "M/d/yy H:mm:ss", "M/d/yy H:mm", "M/d/yy, H:mm:ss", "M/d/yyyy, H:mm:ss",
            "d/M/yy, h:mm:ss a", "d/M/yyyy, h:mm:ss a", "d/M/yyyy h:mm:ss a", "d/M/yyyy h:mm a",
            "d/M/yyyy H:mm:ss", "d/M/yyyy H:mm", "d/M/yy H:mm:ss", "d/M/yy H:mm", "d/M/yy, H:mm:ss", "d/M/yyyy, H:mm:ss",
            "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd'T'HH:mm",
            "MMM d, yyyy h:mm:ss a", "MMM d, yyyy h:mm a", "d MMM yyyy HH:mm:ss", "d MMM yyyy HH:mm", "d MMM yyyy h:mm a",
            "dd.MM.yyyy HH:mm:ss", "dd.MM.yyyy HH:mm");
    private static final List<String> TIMES = List.of("h:mm:ss a", "h:mm a", "H:mm:ss", "H:mm");

    private static DateTimeFormatter fmt(String p) {
        return new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(p).toFormatter(Locale.US);
    }

    /**
     * A join or leave time in Lagos time. A day and month written either way round (2/11 or 11/2) is read the way that lands nearest the
     * class; a time with no date takes the class's date.
     */
    static Instant time(String text, LocalDate classDate) {
        if (text == null) return null;
        String t = text.replace(' ', ' ').replace(' ', ' ').replaceAll("\\s+", " ").trim();
        if (t.isEmpty()) return null;
        t = t.replaceAll("(?i)\\b(a\\.m\\.|am)$", "AM").replaceAll("(?i)\\b(p\\.m\\.|pm)$", "PM");
        // ISO with an offset or Z
        try { return OffsetDateTime.parse(t).toInstant(); } catch (DateTimeParseException ignored) { }
        try { return Instant.parse(t); } catch (DateTimeParseException ignored) { }
        LocalDateTime best = null;
        long bestGap = Long.MAX_VALUE;
        for (String p : DATE_TIMES) {
            try {
                LocalDateTime d = LocalDateTime.parse(t, fmt(p));
                long gap = classDate == null ? 0 : Math.abs(Duration.between(classDate.atStartOfDay(), d).toHours());
                if (best == null || gap < bestGap) { best = d; bestGap = gap; }
            } catch (DateTimeParseException ignored) { }
        }
        if (best != null) return best.atZone(Labels.LAGOS).toInstant();
        for (String p : TIMES) {
            try {
                LocalTime lt = LocalTime.parse(t, fmt(p));
                return LocalDateTime.of(classDate == null ? LocalDate.now(Labels.LAGOS) : classDate, lt).atZone(Labels.LAGOS).toInstant();
            } catch (DateTimeParseException ignored) { }
        }
        return null;
    }

    // ------------------------------------------------------------------ parse

    public static Parsed parse(byte[] bytes, Instant classStart, Instant classEnd) {
        if (bytes.length >= 2 && bytes[0] == 'P' && bytes[1] == 'K') {
            throw new NotParticipantList("This looks like an Excel file. Save it as CSV and upload it again.");
        }
        LocalDate day = classStart == null ? null : Labels.date(classStart);
        String[] lines = decode(bytes).split("\\r?\\n|\\r");
        int headerAt = -1;
        Columns cols = null;
        char d = ',';
        for (int i = 0; i < lines.length && cols == null; i++) {
            if (lines[i].isBlank()) continue;
            char dd = delimiter(lines[i]);
            Columns c = columns(cells(lines[i], dd));
            if (c != null) { cols = c; headerAt = i; d = dd; }
        }
        if (cols == null) {
            throw new NotParticipantList("We could not find the names in this file. Upload the participant list exported from Meet, Teams or Zoom as CSV.");
        }
        Map<String, Acc> people = new LinkedHashMap<>();
        Map<String, List<Instant[]>> log = new LinkedHashMap<>();   // TEAMS_LOG: name → [time, joined?]
        int rows = 0;
        for (int i = headerAt + 1; i < lines.length; i++) {
            String line = lines[i];
            if (line.isBlank()) {
                if (rows > 0) break;
                continue;
            }
            List<String> c = cells(line, d);
            String name = name(c, cols);
            if (name.isEmpty() || name.matches("\\d+\\.\\s.*")) {
                if (rows > 0 && name.matches("\\d+\\.\\s.*")) break;   // the next section ("3. In-Meeting Activities")
                continue;
            }
            rows++;
            String email = cols.email() >= 0 ? get(c, cols.email()) : "";
            String key = name.toLowerCase(Locale.ROOT);
            Acc a = people.computeIfAbsent(key, k -> new Acc(name, email));
            if (cols.format() == Format.TEAMS_LOG) {
                Instant at = time(get(c, cols.timestamp()), day);
                String act = get(c, cols.action()).toLowerCase(Locale.ROOT);
                if (at != null) log.computeIfAbsent(key, k -> new ArrayList<>()).add(new Instant[]{at, act.startsWith("join") ? at : null});
                continue;
            }
            Instant join = cols.join() >= 0 ? time(get(c, cols.join()), day) : null;
            Instant leave = cols.leave() >= 0 ? time(get(c, cols.leave()), day) : null;
            Integer dur = cols.duration() >= 0 ? duration(get(c, cols.duration())) : null;
            if (join != null && leave != null && leave.isAfter(join)) a.spans.add(Intervals.of(join, leave));
            else if (join != null && dur != null) a.spans.add(Intervals.of(join, join.plusSeconds(dur * 60L)));
            else if (dur != null) a.duration += dur;
        }
        if (cols.format() == Format.TEAMS_LOG) {
            for (Map.Entry<String, List<Instant[]>> e : log.entrySet()) {
                List<Instant[]> ev = e.getValue();
                ev.sort(Comparator.comparing(x -> x[0]));
                Instant open = null;
                for (Instant[] x : ev) {
                    if (x[1] != null) { if (open == null) open = x[0]; }
                    else if (open != null) { people.get(e.getKey()).spans.add(Intervals.of(open, x[0])); open = null; }
                }
                if (open != null && classEnd != null && classEnd.isAfter(open)) people.get(e.getKey()).spans.add(Intervals.of(open, classEnd));
            }
        }
        if (rows == 0) throw new NotParticipantList("The participant list is empty. Export it again after the meeting ends.");
        List<Person> out = new ArrayList<>();
        for (Acc a : people.values()) out.add(new Person(a.name, a.email.isEmpty() ? null : a.email, List.copyOf(a.spans), a.spans.isEmpty() ? a.duration : null));
        return new Parsed(cols.format(), rows, out);
    }

    private static final class Acc {
        final String name, email;
        final List<Span> spans = new ArrayList<>();
        int duration;

        Acc(String name, String email) {
            this.name = name;
            this.email = email;
        }
    }

    private static String get(List<String> c, int i) {
        return i >= 0 && i < c.size() ? c.get(i).trim() : "";
    }

    private static String name(List<String> c, Columns cols) {
        if (cols.name() >= 0) {
            String n = get(c, cols.name());
            // Zoom: "Adeola Okafor 24/0153 (Adeola's iPhone)" keeps the name as she set it, without the original-name part.
            return n.replaceAll("\\s*\\([^)]*\\)\\s*$", "").trim().isEmpty() ? n : n.replaceAll("\\s+\\((?!\\d)[^)]*\\)\\s*$", "").trim();
        }
        return (get(c, cols.first()) + " " + get(c, cols.last())).trim();
    }
}
