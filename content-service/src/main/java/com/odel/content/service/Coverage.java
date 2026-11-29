package com.odel.content.service;

/**
 * Which parts of a video a student has watched, in 10-second stretches ("0110…"), and the rules built on it: a beat counts at
 * most 60 seconds, seeking counts nothing, done at 90 %.
 */
public final class Coverage {
    public static final int BUCKET = 10;
    public static final int MAX_BEAT = 60;
    /** The fastest speed the player offers: a beat may cover its wall time at that speed (2x for 20 s = 40 s of video). */
    public static final double MAX_SPEED = 2.0;
    /** The most one beat may ever count, however long since the last (a tab left hidden for an hour counts at most this). */
    public static final int MAX_BEAT_CEILING = 600;
    public static final int DONE_PERCENT = 90;

    private Coverage() {}

    public static int buckets(int durationSeconds) {
        return Math.max(1, (durationSeconds + BUCKET - 1) / BUCKET);
    }

    /** The stretches watched after playing from..to (seconds), clamped to the video and to one beat. */
    public static String mark(String current, int durationSeconds, int from, int to) {
        return mark(current, durationSeconds, from, to, MAX_BEAT);
    }

    /**
     * What one beat may count: the seconds since the last beat at the fastest speed, plus 15 s for timers that fire late, never
     * less than a minute (MAX_BEAT) nor more than MAX_BEAT_CEILING. 20 s at 2x is 40 s of video; 90 s of a throttled tab at 2x is
     * 195 s, which a fixed 60 s cap under-counted.
     */
    public static int cap(long secondsSinceLastBeat) {
        long c = (long) Math.ceil(Math.max(0, secondsSinceLastBeat) * MAX_SPEED) + 15;
        return (int) Math.max(MAX_BEAT, Math.min(MAX_BEAT_CEILING, c));
    }

    public static String mark(String current, int durationSeconds, int from, int to, int cap) {
        int n = buckets(durationSeconds);
        StringBuilder sb = new StringBuilder(current == null ? "" : current);
        if (sb.length() > n) sb.setLength(n);
        while (sb.length() < n) sb.append('0');
        int a = Math.max(0, Math.min(from, durationSeconds)), b = Math.max(0, Math.min(to, durationSeconds));
        if (b <= a) return sb.toString();
        if (b - a > cap) b = a + cap;
        for (int i = a / BUCKET; i < n && i * BUCKET < b; i++) {
            // a stretch counts once playing covered at least half of it (the last, shorter stretch: half of its own length).
            // Reaching the end alone does not count it: jumping to 0:18 of a 0:20 clip and letting it finish is not watching.
            int start = i * BUCKET, end = Math.min(durationSeconds, start + BUCKET);
            int covered = Math.min(b, end) - Math.max(a, start);
            if (covered * 2 >= (end - start)) sb.setCharAt(i, '1');
        }
        return sb.toString();
    }

    public static int percent(String buckets) {
        if (buckets == null || buckets.isEmpty()) return 0;
        long ones = buckets.chars().filter(c -> c == '1').count();
        return (int) Math.min(100, Math.round(ones * 100.0 / buckets.length()));
    }

    /** Watch time added by one beat: the media seconds played, at most one beat's worth. */
    public static int watched(int from, int to) {
        return watched(from, to, MAX_BEAT);
    }

    public static int watched(int from, int to, int cap) {
        return Math.max(0, Math.min(cap, to - from));
    }

    /** The seconds of the video covered, on the same measure as Done (90 %) and the bar: the percent of the length. */
    public static int coveredSeconds(int percent, Integer durationSeconds) {
        return durationSeconds == null ? 0 : (int) Math.round(durationSeconds * Math.min(100, percent) / 100.0);
    }

    /** "1 min 20 s of 2 min watched": the covered seconds of the length, the words the week row and T-07b use. */
    public static String watchedLabel(int coveredSeconds, Integer durationSeconds) {
        return span(coveredSeconds) + (durationSeconds == null ? "" : " of " + span(durationSeconds)) + " watched";
    }

    static String span(int s) {
        if (s < 60) return s + " s";
        int m = s / 60, r = s % 60;
        return r == 0 ? m + " min" : m + " min " + r + " s";
    }

    /** Her place is at the end (the last 10 s, or 95 %): the player starts again from 0:00 instead of resuming there. */
    public static boolean finished(int positionSeconds, Integer durationSeconds) {
        if (durationSeconds == null || durationSeconds <= 0) return false;
        return positionSeconds >= durationSeconds - 10 || positionSeconds * 100L >= durationSeconds * 95L;
    }

    public static boolean done(String buckets) {
        return percent(buckets) >= DONE_PERCENT;
    }
}
