package com.odel.support.service;

import com.odel.common.ApiException;
import com.odel.support.dto.GroupDtos.MessageIn;
import com.odel.support.dto.PeerDtos.*;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Who a facilitator's one-click message goes to. */
class GroupRecipientsTest {
    final UUID akure = UUID.randomUUID();
    final CourseStudent adeola = student("Adeola Okafor");
    final CourseStudent bola = student("Bola Ojo");
    final CourseStudent dayo = student("Dayo Ige");
    final GroupService.Group group = new GroupService.Group(new CourseRef(UUID.randomUUID(), "CSC 201", "Data Structures", 3, 200, 1),
            akure, "Akure Study Centre", null);

    CourseStudent student(String name) {
        return new CourseStudent(UUID.randomUUID(), UUID.randomUUID(), "WU/ODL/24/" + name.length(), name, akure, "Akure Study Centre");
    }

    GroupService.Roll roll(boolean available) {
        Map<UUID, ActivityItem> activity = Map.of(
                adeola.studentId(), new ActivityItem(adeola.studentId(), Instant.now(), false, 0),
                bola.studentId(), new ActivityItem(bola.studentId(), Instant.now().minusSeconds(16 * 86400), true, 16));
        return new GroupService.Roll(List.of(adeola, bola, dayo), activity, available, Instant.now());
    }

    @Test
    void inactiveMeansFourteenDaysWithoutActivityAsReportingSays() {
        List<UUID> to = GroupService.recipients(group, roll(true), new MessageIn("INACTIVE", null, "We miss you", "Week 5 is open."));
        assertThat(to).containsExactly(bola.studentId());
    }

    @Test
    void allMeansTheWholeGroup() {
        List<UUID> to = GroupService.recipients(group, roll(true), new MessageIn("ALL", null, "Hello", "Welcome."));
        assertThat(to).containsExactly(adeola.studentId(), bola.studentId(), dayo.studentId());
    }

    @Test
    void tickedStudentsMustBeInTheGroup() {
        List<UUID> to = GroupService.recipients(group, roll(true), new MessageIn("SELECTED", List.of(dayo.studentId(), dayo.studentId()), "Hi", "Hi."));
        assertThat(to).containsExactly(dayo.studentId());
        assertThatThrownBy(() -> GroupService.recipients(group, roll(true), new MessageIn("SELECTED", List.of(UUID.randomUUID()), "Hi", "Hi.")))
                .extracting(e -> ((ApiException) e).code()).isEqualTo("not_your_group");
    }

    @Test
    void withoutActivityTheInactiveMessageWaits() {
        assertThatThrownBy(() -> GroupService.recipients(group, roll(false), new MessageIn("INACTIVE", null, "Hi", "Hi.")))
                .extracting(e -> ((ApiException) e).code()).isEqualTo("activity_unavailable");
        assertThatThrownBy(() -> GroupService.recipients(group, roll(true), new MessageIn("EVERYONE", null, "Hi", "Hi.")))
                .extracting(e -> ((ApiException) e).code()).isEqualTo("invalid");
    }
}
