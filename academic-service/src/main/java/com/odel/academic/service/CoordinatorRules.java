package com.odel.academic.service;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Centre coordinators (owner decision, 29 Nov 2026): each centre has exactly one coordinator per session; one person may
 * coordinate several centres, with a warning. The staffing (centre → coordinator) is the source of truth for every service's
 * access; the person's Centre coordinator role lists the same centres (one CENTRE scope per centre). Pure, unit tested.
 */
public final class CoordinatorRules {
    private CoordinatorRules() {}

    /** "him"/"her"/"them" from the title in a staff name (Mr, Mrs, Ms, Miss); "them" when the name does not say. */
    public static String object(String fullName) {
        return switch (gender(fullName)) {
            case 'm' -> "him";
            case 'f' -> "her";
            default -> "them";
        };
    }

    /** "He"/"She"/"They". */
    public static String subject(String fullName) {
        return switch (gender(fullName)) {
            case 'm' -> "He";
            case 'f' -> "She";
            default -> "They";
        };
    }

    private static char gender(String fullName) {
        if (fullName == null) return '?';
        String first = fullName.trim().split("\\s+")[0].toLowerCase(Locale.ROOT).replace(".", "");
        return switch (first) {
            case "mr", "sir", "master" -> 'm';
            case "mrs", "ms", "miss", "madam", "lady" -> 'f';
            default -> '?';
        };
    }

    /** "Lagos (Ikeja) Study Centre's coordinator is Mr Tayo Lawal. Replace him with Mrs Bisi Ade?" */
    public static String replaceQuestion(String centreName, String currentName, String newName) {
        return centreName + "'s coordinator is " + currentName + ". Replace " + object(currentName) + " with " + newName + "?";
    }

    /**
     * "Mrs Bisi Ade already coordinates Akure Study Centre. She will coordinate both." (or "all 3"); null when the person
     * coordinates no other centre.
     */
    public static String alsoWarning(String fullName, List<String> otherCentres, int total) {
        if (otherCentres == null || otherCentres.isEmpty()) return null;
        String they = subject(fullName);
        return fullName + " already coordinates " + and(otherCentres) + ". " + they + " will coordinate " + (total == 2 ? "both" : "all " + total) + ".";
    }

    /**
     * The warning when a person will coordinate more than one centre: {@code existing} are the centres they keep,
     * {@code added} the new ones. Null when they end with one centre or nothing is added.
     */
    public static String warning(String fullName, List<String> existing, List<String> added) {
        int total = existing.size() + added.size();
        if (added.isEmpty() || total < 2) return null;
        if (!existing.isEmpty()) return alsoWarning(fullName, existing, total);
        return fullName + " will coordinate " + (total == 2 ? "both " : "all " + total + ": ") + and(added) + ".";
    }

    static String and(List<String> names) {
        if (names.size() == 1) return names.get(0);
        return String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.get(names.size() - 1);
    }

    /** One coordinator row: who coordinates which centre in which session. */
    public record Seat(UUID sessionId, UUID centreId, UUID userId) {}

    /** Each person's centres across the live sessions (the active one and the one being set up). */
    public static Map<UUID, Set<UUID>> centresByUser(Collection<Seat> seats, Set<UUID> liveSessions) {
        Map<UUID, Set<UUID>> out = new LinkedHashMap<>();
        for (Seat s : seats) {
            if (s.centreId() == null || !liveSessions.contains(s.sessionId())) continue;
            out.computeIfAbsent(s.userId(), k -> new LinkedHashSet<>()).add(s.centreId());
        }
        return out;
    }

    /** What setting a person's centres to {@code wanted} does in one session: seats to add, seats to drop, people replaced. */
    public record Plan(Set<UUID> add, Set<UUID> drop, Map<UUID, UUID> replaced) {}

    /**
     * In one session: the person coordinates exactly {@code wanted}. A centre held by someone else changes hands (the other
     * person is replaced); a centre the person holds but is not wanted is left without a coordinator.
     */
    public static Plan plan(UUID userId, Set<UUID> wanted, Map<UUID, UUID> coordinatorByCentre) {
        Set<UUID> add = new LinkedHashSet<>();
        Map<UUID, UUID> replaced = new LinkedHashMap<>();
        for (UUID c : wanted) {
            UUID now = coordinatorByCentre.get(c);
            if (userId.equals(now)) continue;
            add.add(c);
            if (now != null) replaced.put(c, now);
        }
        Set<UUID> drop = coordinatorByCentre.entrySet().stream().filter(e -> userId.equals(e.getValue()) && !wanted.contains(e.getKey()))
                .map(Map.Entry::getKey).collect(Collectors.toCollection(LinkedHashSet::new));
        return new Plan(add, drop, replaced);
    }

    /** A Centre coordinator role on a centre with no matching staffing: what the one-off repair does with it. */
    public enum Repair { ADOPT, DROP }

    /**
     * Repair of a role that is not in the staffing: the person becomes the centre's coordinator in the session being set up
     * when the centre has none there (nobody loses anything); otherwise the centre keeps its coordinator and the role goes.
     */
    public static Map<UUID, Map<UUID, Repair>> repair(Map<UUID, Set<UUID>> roleCentresByUser, Map<UUID, Set<UUID>> staffedByUser, Map<UUID, UUID> currentCoordinators) {
        Map<UUID, Map<UUID, Repair>> out = new LinkedHashMap<>();
        Map<UUID, UUID> taken = new HashMap<>(currentCoordinators);
        for (Map.Entry<UUID, Set<UUID>> e : roleCentresByUser.entrySet()) {
            Set<UUID> staffed = staffedByUser.getOrDefault(e.getKey(), Set.of());
            for (UUID c : e.getValue()) {
                if (staffed.contains(c)) continue;
                Repair r = taken.containsKey(c) ? Repair.DROP : Repair.ADOPT;
                if (r == Repair.ADOPT) taken.put(c, e.getKey());
                out.computeIfAbsent(e.getKey(), k -> new LinkedHashMap<>()).put(c, r);
            }
        }
        return out;
    }
}
