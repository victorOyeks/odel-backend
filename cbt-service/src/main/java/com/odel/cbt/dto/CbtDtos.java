package com.odel.cbt.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Requests and responses of cbt-service (docs/api-b5-cbt.md). */
public final class CbtDtos {
    private CbtDtos() {}

    public record Ref(UUID id, String name, String code) {}

    public record CourseRef(UUID id, String code, String title) {}

    public record Person(UUID id, String fullName) {}

    // ---- centres and rooms
    public record RoomView(UUID id, String name, String letter, int seats, int computers, List<String> outOfOrder, int workingSeats) {}

    public record CentreView(UUID id, String name, String code, boolean runsCbt, List<RoomView> rooms, int workingSeats, int students) {}

    /** The room's whole out-of-order set (CD-04b); {@code backBy} (optional, B7) is when the computers should be working again. */
    public record OutOfOrderIn(List<String> seats, String note, LocalDate backBy) {
        public OutOfOrderIn(List<String> seats, String note) {
            this(seats, note, null);
        }
    }

    /** CD-04d: the computer at a seat works again. */
    public record BackInServiceIn(LocalDate fixedOn, String note) {}

    /** CD-04g: a routine check, all working or some seats faulty. */
    public record RoomCheckIn(LocalDate checkedOn, Boolean allWorking, List<String> faultySeats, String note) {}

    // ---- timetable
    public record ExamItem(UUID id, CourseRef course, UUID semesterId, String mode, Integer durationMinutes, String title, String status,
                           List<Map<String, Object>> slots, int candidates) {}

    public record TimeIn(LocalDate date, String startTime) {}

    public record CentreMove(UUID fromCentreId, UUID toCentreId) {}

    public record SlotIn(UUID examId, LocalDate date, String startTime, List<UUID> centreIds, List<CentreMove> centreMoves, String kind,
                         TimeIn overflow, TimeIn clashSlot, List<UUID> candidateIds) {}

    public record SlotPatch(LocalDate date, String startTime, String message) {}

    public record CancelIn(String message) {}

    public record ExamRef(UUID id, String title, String mode) {}

    public record SittingRef(UUID id, String room, String status) {}

    public record SlotCentre(Ref centre, int candidates, int seated, int notEligible, boolean seatsConfirmed, List<SittingRef> sittings) {}

    public record SlotView(UUID id, ExamRef exam, CourseRef course, UUID semesterId, String kind, UUID parentSlotId, String status, Instant startsAt,
                           Instant endsAt, int durationMinutes, LocalDate date, String startTime, String label, String lateUntilLabel,
                           int candidates, int seated, int notEligible, int absent, int submitted, List<SlotCentre> centres, Instant publishedAt,
                           String publishedByName, boolean clash) {}

    public record SlotCreated(SlotView slot, List<SlotView> created, String message) {}

    // ---- candidates and seats
    public record StudentInfo(UUID id, String matricNumber, String fullName) {}

    public record CandidateView(UUID id, StudentInfo student, Ref centre, UUID sittingId, String room, String seat, String eligibility,
                                String eligibilityLabel, String state, boolean slipIssued, int extraMinutes, String absenceReason, String absenceNote,
                                UUID makeupSlotId, UUID slotId) {}

    public record SeatIn(UUID sittingId, String seat) {}

    public record SeatAllocIn(List<UUID> roomIds) {}

    public record InvigilatorsIn(List<UUID> userIds) {}

    public record AttendanceIn(List<UUID> present, String scriptsTo) {}

    public record AbsenceIn(String reason, String note) {}

    public record RebookIn(UUID slotId, UUID centreId) {}

    // ---- hall
    public record SignInIn(String hallKey, String matricNumber, String slipCode, String seat, String deviceId) {}

    /** Setting up a hall computer: the room's hall key, the setup code on the console, and (optional) the seat on this computer. */
    public record EnrolIn(String hallKey, String setupCode, String label) {}

    public record ClockView(String status, Instant startedAt, Instant endsAt, String endsAtLabel, long remainingSeconds, int extraMinutes,
                            String pausedReason, String warning) {}

    /**
     * One sequenced change from the hall: an answer change, or (with {@code flag} set) "flag for review" on or off for a question.
     * A flag event carries no answer and never touches the answers.
     */
    public record SyncEvent(Integer seq, String questionId, JsonNode answer, Instant at, Boolean flag) {
        /** A flag or unflag, not an answer change. */
        public boolean flagEvent() {
            return flag != null;
        }
    }

    public record SyncIn(List<SyncEvent> events, Integer lastSeq, @com.fasterxml.jackson.annotation.JsonProperty("final") Boolean fin, Integer finalSeq,
                         Instant offlineSince) {}

    public record Rejected(int seq, String reason) {}

    /** One stored answer handed back at sign-in (another computer): her latest per question, as the sync posted it, and the seq it came from. */
    public record StoredAnswer(String questionId, JsonNode answer, int seq, Instant answeredAt) {}

    /** A question she has flagged for review, and the seq of the flag event (the highest seq wins, as for answers). */
    public record StoredFlag(String questionId, boolean flagged, int seq) {}

    /** A flagged question handed back at sign-in (answered or not). */
    public record FlagView(String questionId, int seq) {}

    /** Where the server's copy of her answers stands at sign-in: the browser seeds its store and numbers from {@code nextSeq}. */
    public record ResumeState(int lastSeq, int ackedThrough, int nextSeq, List<String> missing, List<StoredAnswer> answers, List<FlagView> flagged) {}

    public record SyncOut(List<Integer> acked, int ackedThrough, List<String> missing, List<Rejected> rejected, Instant serverTime, ClockView clock,
                          String state, boolean submitted, String receiptCode, String message) {}

    // ---- console
    public record IncidentIn(String kind, String seat, UUID candidateId, String note, Boolean pauseRoom) {}

    public record IncidentView(UUID id, String kind, String label, String seat, Person candidate, String note, Instant at, String atLabel, String byName) {}

    public record ConfirmIn(Boolean confirm, String reason) {}

    public record ReasonIn(String reason) {}

    public record MinutesIn(Integer minutes, String reason) {}

    public record MoveIn(String seat, String note) {}
}
