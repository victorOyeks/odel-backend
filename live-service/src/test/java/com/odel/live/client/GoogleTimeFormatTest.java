package com.odel.live.client;

import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/** Google Calendar refuses RFC 3339 times without seconds (400 Bad Request); a class on the hour or minute must still send them. */
class GoogleTimeFormatTest {
    @Test
    void sendsSecondsEvenWhenTheyAreZero() {
        ZonedDateTime t = ZonedDateTime.of(2026, 11, 29, 10, 45, 0, 0, ZoneId.of("Africa/Lagos"));
        assertThat(GoogleMeetingProvider.RFC3339.format(t)).isEqualTo("2026-11-29T10:45:00+01:00");
    }

    @Test
    void meetRecordsAreFoundByTheRoomNameOrItsCode() {
        assertThat(GoogleMeetingProvider.recordFilter("spaces/jQCFfuBOdN5z")).isEqualTo("space.name = \"spaces/jQCFfuBOdN5z\"");
        assertThat(GoogleMeetingProvider.recordFilter("wce-dkhw-ihe")).isEqualTo("space.meeting_code = \"wce-dkhw-ihe\"");
    }
}
