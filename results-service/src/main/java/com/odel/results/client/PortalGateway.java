package com.odel.results.client;

/**
 * The university portal that receives approved results. Implementations: {@link FakePortal} (local and dev), {@link FilePortal} (no push:
 * a CSV per batch handed to the ICT unit). A real API joins later behind this interface.
 */
public interface PortalGateway {
    /** One result as the portal takes it. */
    record PortalRecord(String matricNumber, String fullName, String session, int semester, String courseCode, String courseTitle, int units,
                        String ca, String exam, Integer total, String grade, Integer point, String gpa, String cgpa) {}

    /** ACCEPTED, REJECTED (with the portal's reason and what to do) or SENT_BY_FILE (no push in this mode). */
    record Outcome(String status, String reason, String fix) {
        public static Outcome accepted() { return new Outcome("ACCEPTED", null, null); }
    }

    /** "fake" or "csv". */
    String mode();

    Outcome send(PortalRecord r);
}
