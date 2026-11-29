package com.odel.identity.service;

import com.odel.common.security.Role;
import com.odel.common.security.ScopeType;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Which roles an ODeL admin may give, and the scopes each role can have (W-15b). Pure, unit-tested. */
public final class ScopeRules {
    private ScopeRules() {}

    public static final Set<Role> GIVABLE = Set.of(Role.LECTURER, Role.FACILITATOR, Role.EXAM_OFFICER, Role.CENTRE_COORDINATOR, Role.HOD,
            Role.DEAN, Role.ODEL_DIRECTOR, Role.ODEL_ADMIN, Role.MANAGEMENT, Role.REGISTRY, Role.COUNSELLOR,
            Role.INVIGILATOR);

    private static final List<ScopeType> TEACHING = List.of(ScopeType.UNIVERSITY, ScopeType.FACULTY, ScopeType.DEPARTMENT, ScopeType.COURSE);

    public static List<ScopeType> allowed(Role role) {
        return switch (role) {
            case LECTURER, FACILITATOR, EXAM_OFFICER -> TEACHING;
            case CENTRE_COORDINATOR, INVIGILATOR -> List.of(ScopeType.CENTRE);
            case HOD -> List.of(ScopeType.DEPARTMENT);
            case DEAN -> List.of(ScopeType.FACULTY);
            default -> List.of(ScopeType.UNIVERSITY);
        };
    }

    /** A role by its name (LECTURER) or its label (Lecturer, "Centre coordinator"); empty if it cannot be given here. */
    public static Optional<Role> role(String s) {
        if (s == null) return Optional.empty();
        String v = s.trim();
        for (Role r : GIVABLE) {
            if (r.name().equalsIgnoreCase(v.replace(' ', '_')) || r.label().equalsIgnoreCase(v)) return Optional.of(r);
        }
        return Optional.empty();
    }

    public static Optional<ScopeType> scope(String s) {
        if (s == null || s.isBlank()) return Optional.empty();
        try {
            return Optional.of(ScopeType.valueOf(s.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    static final Map<ScopeType, String> SCOPE_NAME = Map.of(ScopeType.FACULTY, "a faculty", ScopeType.DEPARTMENT, "a department",
            ScopeType.COURSE, "a course", ScopeType.CENTRE, "a study centre", ScopeType.UNIVERSITY, "the whole university");

    /** "Lecturer for CSC 201 · Computer Science", "Lecturer for Department of Computer Science", or just "ODeL admin". */
    public static String invitationLabel(Role role, ScopeType scope, String scopeLabel) {
        return scope == ScopeType.UNIVERSITY || scopeLabel == null ? role.label() : role.label() + " for " + label(role, scope, scopeLabel);
    }

    /**
     * A staff role's scope as people read it, saying what kind of place it is: "Department of Computer Science",
     * "Faculty of Science", "CSC 201 · Computer Science", "Akure Study Centre", "Whole university". Works on the stored
     * label (older rows hold the bare name "Computer Science"; a name that already says "Department of..." is kept).
     * A student's role and the platform scope keep their label.
     */
    public static String label(Role role, ScopeType scope, String stored) {
        if (role == Role.STUDENT || scope == null) return stored;
        return switch (scope) {
            case UNIVERSITY -> "Whole university";
            case DEPARTMENT -> kind("Department of ", stored, "department", "dept", "school", "institute", "centre", "center", "unit");
            case FACULTY -> kind("Faculty of ", stored, "faculty", "school", "college", "institute");
            default -> stored;
        };
    }

    /**
     * The people list's Scope column: each place once, in order. Several study centres (one person coordinating more than
     * one) read "Akure Study Centre + 1 more", or both names when they are short ("Akure · Ondo").
     */
    public static String summary(List<String> scopeTypes, List<String> labels) {
        List<String> others = new java.util.ArrayList<>(), centres = new java.util.ArrayList<>();
        for (int i = 0; i < labels.size(); i++) {
            String l = labels.get(i);
            if (l == null || l.isBlank()) continue;
            List<String> into = "CENTRE".equals(scopeTypes.get(i)) ? centres : others;
            if (!into.contains(l)) into.add(l);
        }
        List<String> parts = new java.util.ArrayList<>(others);
        if (centres.size() == 1) parts.add(centres.get(0));
        else if (centres.size() == 2 && (centres.get(0) + " · " + centres.get(1)).length() <= SHORT) parts.add(centres.get(0) + " · " + centres.get(1));
        else if (centres.size() > 1) parts.add(centres.get(0) + " + " + (centres.size() - 1) + " more");
        return parts.isEmpty() ? null : String.join(" · ", parts);
    }

    static final int SHORT = 32;

    private static String kind(String prefix, String name, String... already) {
        if (name == null || name.isBlank()) return name;
        String n = name.trim();
        String low = n.toLowerCase(Locale.ROOT);
        for (String a : already) if (low.equals(a) || low.startsWith(a + " ") || low.startsWith(a + ".")) return n;
        return prefix + n;
    }
}
