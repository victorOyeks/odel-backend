package com.odel.live.service;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Matches a meeting name to a registered student: students join as "Adeola Okafor 24/0153", the last two parts of the matric number
 * (WU/ODL/24/0153). The number decides; "24-0153", "24 0153" and "(24/0153)" are read the same. No number, a number nobody in the
 * class has, or two students with it → a name for the lecturer to check. The host's own name is set aside.
 */
public final class NameMatcher {
    private static final Pattern NUMBER = Pattern.compile("(?<!\\d)(\\d{2})\\s*[/\\-._ ]\\s*(\\d{3,6})(?!\\d)");
    private static final Set<String> TITLES = Set.of("dr", "prof", "mr", "mrs", "ms", "miss", "engr", "pastor", "rev", "barr", "sir", "madam");

    private NameMatcher() {}

    public record Candidate(UUID studentId, String matricNumber, String fullName) {}

    public enum Kind { AUTO, UNMATCHED, HOST }

    public record Result(Kind kind, UUID studentId) {}

    /** "WU/ODL/24/0153" → "24/0153"; a matric with fewer parts is used whole. */
    public static String key(String matric) {
        if (matric == null) return "";
        String[] p = matric.trim().split("/");
        if (p.length < 2) return matric.trim().toUpperCase(Locale.ROOT);
        return p[p.length - 2].trim() + "/" + p[p.length - 1].trim();
    }

    /** The "YY/NNNN" in a meeting name (the last one), or empty. */
    public static Optional<String> numberIn(String name) {
        if (name == null) return Optional.empty();
        Matcher m = NUMBER.matcher(name);
        String found = null;
        while (m.find()) found = m.group(1) + "/" + m.group(2);
        return Optional.ofNullable(found);
    }

    /** The name without the number, brackets or titles, lower case, accents removed: for comparing names. */
    public static String plain(String name) {
        if (name == null) return "";
        String s = NUMBER.matcher(name).replaceAll(" ");
        s = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        s = s.toLowerCase(Locale.ROOT).replaceAll("[^a-z ]", " ").trim().replaceAll("\\s+", " ");
        List<String> words = new ArrayList<>(Arrays.asList(s.split(" ")));
        words.removeIf(w -> w.isEmpty() || TITLES.contains(w));
        return String.join(" ", words);
    }

    public static Result match(String displayName, Collection<Candidate> classList, String hostName) {
        Optional<String> n = numberIn(displayName);
        if (n.isPresent()) {
            List<Candidate> hits = classList.stream().filter(c -> key(c.matricNumber()).equals(n.get())).toList();
            if (hits.size() == 1) return new Result(Kind.AUTO, hits.get(0).studentId());
            return new Result(Kind.UNMATCHED, null);
        }
        if (hostName != null && !plain(hostName).isEmpty() && sameName(plain(displayName), plain(hostName))) return new Result(Kind.HOST, null);
        return new Result(Kind.UNMATCHED, null);
    }

    /** The same words, in any order ("Funmi Bello" = "Bello Funmi"). */
    static boolean sameName(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) return false;
        List<String> x = new ArrayList<>(Arrays.asList(a.split(" "))), y = new ArrayList<>(Arrays.asList(b.split(" ")));
        Collections.sort(x);
        Collections.sort(y);
        return x.equals(y);
    }

    /** Up to 5 students sharing a name word of 3 letters or more with the meeting name, the most words first. */
    public static List<Candidate> suggestions(String displayName, Collection<Candidate> classList) {
        Set<String> words = new HashSet<>();
        for (String w : plain(displayName).split(" ")) if (w.length() >= 3) words.add(w);
        if (words.isEmpty()) return List.of();
        record Scored(Candidate c, int score) {}
        List<Scored> scored = new ArrayList<>();
        for (Candidate c : classList) {
            int s = 0;
            for (String w : plain(c.fullName()).split(" ")) if (words.contains(w)) s++;
            if (s > 0) scored.add(new Scored(c, s));
        }
        scored.sort(Comparator.comparingInt(Scored::score).reversed().thenComparing(x -> x.c().fullName()));
        return scored.stream().limit(5).map(Scored::c).toList();
    }
}
