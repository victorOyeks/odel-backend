package com.odel.centre.service;

import com.odel.common.ApiException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Room clashes (overlap, touching ends, free rooms) and how a centre issue moves between open, assigned and resolved. */
class TimetableAndIssuesTest {
    final UUID room1 = UUID.randomUUID(), room2 = UUID.randomUUID(), hall = UUID.randomUUID();
    final Instant nine = Instant.parse("2027-02-13T08:00:00Z");

    Instant at(int hour) {
        return nine.plusSeconds((hour - 9) * 3600L);
    }

    @Test
    void overlappingTimesClashButTouchingOnesDoNot() {
        assertThat(RoomClashes.overlaps(at(9), at(11), at(10), at(12))).isTrue();
        assertThat(RoomClashes.overlaps(at(10), at(12), at(12), at(14))).isFalse();
        assertThat(RoomClashes.overlaps(at(10), at(11), at(9), at(12))).isTrue();
    }

    @Test
    void theClashNamesWhatHoldsTheRoomAndOnlyFreeRoomsAreOffered() {
        List<RoomClashes.Use> uses = List.of(
                new RoomClashes.Use(room1, at(9), at(11), "Mock CBT"),
                new RoomClashes.Use(room2, at(9), at(11), "Mock CBT (second group)"),
                new RoomClashes.Use(hall, at(12), at(14), "Staff meeting"));
        RoomClashes.Use clash = RoomClashes.firstClash(room1, at(10), at(12), uses);
        assertThat(clash.title()).isEqualTo("Mock CBT");
        assertThat(RoomClashes.firstClash(room1, at(11), at(12), uses)).isNull();
        List<RoomClashes.Room> rooms = List.of(new RoomClashes.Room(room1, "CBT Room 1"), new RoomClashes.Room(room2, "Room 2"),
                new RoomClashes.Room(hall, "Hall"));
        List<RoomClashes.Room> free = RoomClashes.freeRooms(rooms, room1, at(10), at(12), uses, Set.of());
        assertThat(free).extracting(RoomClashes.Room::name).containsExactly("Hall");
        assertThat(RoomClashes.freeRooms(rooms, room1, at(10), at(12), uses, Set.of(hall))).isEmpty();
    }

    @Test
    void anIssueMovesThroughAssignedAndResolvedAndCanBeReopened() {
        assertThat(IssueRules.next("OPEN", null, null)).isEqualTo("OPEN");
        assertThat(IssueRules.next("OPEN", "assigned", "Mr Tunde (electrician)")).isEqualTo("ASSIGNED");
        assertThat(IssueRules.next("ASSIGNED", "RESOLVED", null)).isEqualTo("RESOLVED");
        assertThat(IssueRules.next("RESOLVED", "OPEN", null)).isEqualTo("OPEN");
        assertThatThrownBy(() -> IssueRules.next("OPEN", "ASSIGNED", " ")).extracting(e -> ((ApiException) e).fields().keySet())
                .asString().contains("assignedTo");
        assertThatThrownBy(() -> IssueRules.next("RESOLVED", "ASSIGNED", "Someone")).extracting(e -> ((ApiException) e).code()).isEqualTo("resolved");
        assertThatThrownBy(() -> IssueRules.next("OPEN", "CLOSED", null)).isInstanceOf(ApiException.class);
    }

    @Test
    void issueStatusesDefaultToTheActiveOnes() {
        assertThat(IssueService.statuses(null)).containsExactly("OPEN", "ASSIGNED");
        assertThat(IssueService.statuses("all")).containsExactly("OPEN", "ASSIGNED", "RESOLVED");
        assertThat(IssueService.statuses("resolved")).containsExactly("RESOLVED");
        assertThatThrownBy(() -> IssueService.statuses("FIXED")).isInstanceOf(ApiException.class);
    }
}
