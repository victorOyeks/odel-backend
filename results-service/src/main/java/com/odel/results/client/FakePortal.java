package com.odel.results.client;

import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Stand-in for the university portal on this machine and on dev: it accepts a record unless the matric number is not in the portal's
 * format (AA/AAA/00/0000) or the course is on its "not on the portal" list (set by the dev endpoint), so a rejection and its retry can be shown.
 */
public class FakePortal implements PortalGateway {
    static final Pattern MATRIC = Pattern.compile("^[A-Z]{2,4}/[A-Z]{2,4}/\\d{2}/\\d{4}$");
    private final Set<String> unknownCourses = ConcurrentHashMap.newKeySet();

    @Override
    public String mode() {
        return "fake";
    }

    public void unknownCourses(Set<String> codes) {
        unknownCourses.clear();
        codes.forEach(c -> unknownCourses.add(norm(c)));
    }

    public Set<String> unknownCourses() {
        return Set.copyOf(unknownCourses);
    }

    @Override
    public Outcome send(PortalRecord r) {
        String matric = r.matricNumber() == null ? "" : r.matricNumber().trim().toUpperCase(Locale.ROOT);
        if (!MATRIC.matcher(matric).matches()) {
            return new Outcome("REJECTED", "Matric number " + matric + " is not on the university portal.",
                    "Correct the matric number in Students, then retry.");
        }
        if (unknownCourses.contains(norm(r.courseCode()))) {
            return new Outcome("REJECTED", "Course " + r.courseCode() + " is not on the portal for " + r.session() + ".",
                    "Ask the ICT unit to add " + r.courseCode() + " to " + r.session() + " on the portal, then retry.");
        }
        return Outcome.accepted();
    }

    static String norm(String code) {
        return code == null ? "" : code.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }
}
