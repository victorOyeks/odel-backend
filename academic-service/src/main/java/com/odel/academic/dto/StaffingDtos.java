package com.odel.academic.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Requests and responses: Staffing (W-16 …). */
public final class StaffingDtos {
    private StaffingDtos() {}

    public record Person(UUID id, String fullName, String status) {
        public static Person of(UUID id, Map<UUID, PeerDtos.Staff> staff) {
            PeerDtos.Staff s = staff.get(id);
            return s == null ? new Person(id, "Former staff member", "REMOVED") : new Person(id, s.fullName(), s.status());
        }
    }

    public record CourseRef(UUID id, String code, String title, int level, int semester) {}

    public record FacilitatorView(UUID centreId, String centreName, Person user) {}

    public record CourseRow(CourseRef course, Person lecturer, List<FacilitatorView> facilitators, Person examOfficer, boolean needsLecturer) {}

    public record CentreRef(UUID id, String name, String code) {}

    /**
     * One centre's coordinator. On a save, {@code replaced} is the person who lost the centre (null if none) and
     * {@code warning} says the coordinator also runs other centres ("... She will coordinate both."); both null on reads.
     */
    public record CentreRow(CentreRef centre, Person coordinator, long students, boolean needsCoordinator, Person replaced, String warning) {
        public CentreRow(CentreRef centre, Person coordinator, long students, boolean needsCoordinator) {
            this(centre, coordinator, students, needsCoordinator, null, null);
        }
    }

    /** A centre that would change hands, with the question to ask first. */
    public record Replacement(CentreRef centre, Person current, String question) {}

    /**
     * Before saving a centre's coordinator (Centres page, Staffing) or a person's Centre coordinator roles (People & roles):
     * who is replaced, and the warning when the person would coordinate more than one centre.
     */
    public record CoordinatorCheck(List<Replacement> replacements, String warning, List<CentreRef> alsoCoordinates, int centres) {}

    public record CoordinatorsCheckIn(UUID userId, List<UUID> centreIds, UUID sessionId) {}

    /** The centres the signed-in coordinator runs (centre switcher on her lists). */
    public record MyCentres(List<CentreRef> items) {}

    // ---- between identity-service and academic-service

    public record ActorIn(UUID userId, String name, String role) {}

    public record CentreLabel(UUID id, String label) {}

    /** A person's Centre coordinator roles as they must be: one per centre they coordinate. */
    public record CoordinatorRoles(UUID userId, List<CentreLabel> centres) {}

    /** applied=false: there is no session to staff yet, so identity-service keeps the roles as asked. */
    public record CoordinatorMirror(boolean applied, List<CoordinatorRoles> items) {}

    public record CoordinatorSyncIn(List<CoordinatorRoles> items, ActorIn actor) {}

    public record SessionRef(UUID id, String name) {}

    public record View(SessionRef session, List<CourseRow> courses, List<CentreRow> centres, long needLecturer, long needCoordinator,
                       boolean studentsImported, String summary) {}

    /** Counts for the checklist and W-16's filter chips. */
    public record Gaps(boolean anyAssigned, long courses, long needLecturer, long centres, long needCoordinator) {}

    public record FacilitatorIn(UUID centreId, UUID userId) {}

    public record CourseStaffIn(UUID sessionId, UUID lecturerId, List<FacilitatorIn> facilitators, UUID examOfficerId, @JsonProperty("notify") Boolean sendEmail) {}

    public record CentreStaffIn(UUID sessionId, UUID coordinatorId, @JsonProperty("notify") Boolean sendEmail) {}

    public record CopyIn(UUID fromSessionId, UUID toSessionId) {}

    public record Skipped(String what, String reason) {}

    public record CopyResult(int copied, List<Skipped> skipped, String from, String to) {}

    public record Option(UUID id, String fullName, String email, String status, String scopeLabel) {}

    public record UserPlace(String kind, String what, String session, boolean current) {}
}
