package com.odel.live.service;

import com.odel.live.service.ParticipantCsv.Format;
import com.odel.live.service.ParticipantCsv.Parsed;
import com.odel.live.service.ParticipantCsv.Person;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The participant lists Teams, Zoom and Meet export (as files people really download), for CSC 201 on Thu 11 Feb 2027, 6–7 pm Lagos. */
class ParticipantCsvTest {
    final Instant start = Instant.parse("2027-02-11T17:00:00Z"), end = Instant.parse("2027-02-11T18:00:00Z");

    static Map<String, Person> byName(Parsed p) {
        return p.people().stream().collect(Collectors.toMap(Person::name, Function.identity()));
    }

    static byte[] utf16(String s) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(0xFF);
        b.write(0xFE);
        b.writeBytes(s.getBytes(StandardCharsets.UTF_16LE));
        return b.toByteArray();
    }

    @Test
    void teamsAttendanceReport() {
        String csv = """
                1. Summary
                Meeting title\tCSC 201 · Linked lists Q&A
                Attended participants\t3
                Start time\t2/11/27, 5:55:02 PM
                End time\t2/11/27, 7:03:10 PM

                2. Participants
                Name\tFirst Join\tLast Leave\tIn-Meeting Duration\tEmail\tParticipant ID (UPN)\tRole
                Funmi Bello\t2/11/27, 5:55:02 PM\t2/11/27, 7:03:10 PM\t1h 8m 8s\tfunmi.bello@wesley.edu.ng\tfunmi.bello@wesley.edu.ng\tOrganizer
                Adeola Okafor 24/0153\t2/11/27, 5:58:00 PM\t2/11/27, 6:43:00 PM\t45m\t\t\tAttendee
                Chidi 24/0154\t2/11/27, 6:05:00 PM\t2/11/27, 6:25:00 PM\t20m\t\t\tAttendee

                3. In-Meeting Activities
                Name\tJoin Time\tLeave Time\tDuration\tEmail\tRole
                Adeola Okafor 24/0153\t2/11/27, 5:58:00 PM\t2/11/27, 6:43:00 PM\t45m\t\tAttendee
                """;
        Parsed p = ParticipantCsv.parse(utf16(csv), start, end);
        assertThat(p.format()).isEqualTo(Format.TEAMS);
        assertThat(p.rows()).isEqualTo(3);
        Map<String, Person> m = byName(p);
        assertThat(m.get("Adeola Okafor 24/0153").minutes()).isEqualTo(45);
        assertThat(m.get("Adeola Okafor 24/0153").firstJoin()).contains(Instant.parse("2027-02-11T16:58:00Z"));
        assertThat(m.get("Chidi 24/0154").minutes()).isEqualTo(20);
        assertThat(m.get("Funmi Bello").email()).isEqualTo("funmi.bello@wesley.edu.ng");
    }

    @Test
    void teamsOlderJoinLeaveLog() {
        String csv = """
                Meeting Summary
                Total Number of Participants\t2

                Full Name\tUser Action\tTimestamp
                Adeola Okafor 24/0153\tJoined\t2/11/2027, 5:58:00 PM
                Adeola Okafor 24/0153\tLeft\t2/11/2027, 6:20:00 PM
                Adeola Okafor 24/0153\tJoined\t2/11/2027, 6:25:00 PM
                Emeka Obi 24/0219\tJoined before\t2/11/2027, 6:00:00 PM
                """;
        Parsed p = ParticipantCsv.parse(csv.getBytes(StandardCharsets.UTF_8), start, end);
        assertThat(p.format()).isEqualTo(Format.TEAMS_LOG);
        Map<String, Person> m = byName(p);
        assertThat(m.get("Adeola Okafor 24/0153").minutes()).as("22 minutes, then from 6:25 to the end").isEqualTo(57);
        assertThat(m.get("Emeka Obi 24/0219").minutes()).isEqualTo(60);
    }

    @Test
    void zoomParticipantsAddUpRejoins() {
        String csv = """
                Meeting ID,Topic,Start Time,End Time,User Email,Duration (Minutes),Participants
                812 3456 7890,CSC 201 Linked lists Q&A,02/11/2027 05:55:00 PM,02/11/2027 07:02:00 PM,funmi@wesley.edu.ng,67,3

                Name (Original Name),User Email,Join Time,Leave Time,Duration (Minutes),Guest
                Adeola Okafor 24/0153 (Adeola Okafor),,02/11/2027 05:58:12 PM,02/11/2027 06:20:12 PM,22,Yes
                Adeola Okafor 24/0153 (Adeola Okafor),,02/11/2027 06:21:00 PM,02/11/2027 06:44:00 PM,23,Yes
                "Ade O.",,02/11/2027 06:00:00 PM,02/11/2027 06:41:00 PM,41,Yes
                """;
        Parsed p = ParticipantCsv.parse(csv.getBytes(StandardCharsets.UTF_8), start, end);
        assertThat(p.format()).isEqualTo(Format.ZOOM);
        assertThat(p.rows()).isEqualTo(3);
        Map<String, Person> m = byName(p);
        assertThat(m).containsOnlyKeys("Adeola Okafor 24/0153", "Ade O.");
        assertThat(m.get("Adeola Okafor 24/0153").minutes()).isEqualTo(45);
        assertThat(m.get("Ade O.").minutes()).isEqualTo(41);
    }

    @Test
    void meetAttendanceReport() {
        String csv = """
                First name,Last name,Email,Duration,Time joined,Time exited
                Adeola,Okafor 24/0153,,45 min,5:58 PM,6:43 PM
                Emeka,Obi 24/0219,emeka@students.test,1 hr 2 min,5:57 PM,6:59 PM
                """;
        Parsed p = ParticipantCsv.parse(csv.getBytes(StandardCharsets.UTF_8), start, end);
        assertThat(p.format()).isEqualTo(Format.MEET);
        Map<String, Person> m = byName(p);
        assertThat(m.get("Adeola Okafor 24/0153").minutes()).isEqualTo(45);
        assertThat(m.get("Emeka Obi 24/0219").minutes()).isEqualTo(62);
        assertThat(m.get("Emeka Obi 24/0219").firstJoin()).contains(Instant.parse("2027-02-11T16:57:00Z"));
    }

    @Test
    void anySheetWithANameAndADuration() {
        String csv = "Name;Duration\nAdeola Okafor 24/0153;45\nChidi 24/0154;00:20:10\n";
        Parsed p = ParticipantCsv.parse(csv.getBytes(StandardCharsets.UTF_8), start, end);
        assertThat(p.format()).isEqualTo(Format.GENERIC);
        assertThat(byName(p).get("Adeola Okafor 24/0153").minutes()).isEqualTo(45);
        assertThat(byName(p).get("Chidi 24/0154").minutes()).isEqualTo(20);
    }

    @Test
    void durations() {
        assertThat(ParticipantCsv.duration("1h 2m 3s")).isEqualTo(62);
        assertThat(ParticipantCsv.duration("1 hr 2 min")).isEqualTo(62);
        assertThat(ParticipantCsv.duration("62")).isEqualTo(62);
        assertThat(ParticipantCsv.duration("44.6")).isEqualTo(45);
        assertThat(ParticipantCsv.duration("01:02:03")).isEqualTo(62);
        assertThat(ParticipantCsv.duration("38 min 40 sec")).isEqualTo(39);
        assertThat(ParticipantCsv.duration("2 hours")).isEqualTo(120);
        assertThat(ParticipantCsv.duration("soon")).isNull();
    }

    @Test
    void dayAndMonthEitherWayRoundLandNearTheClass() {
        assertThat(ParticipantCsv.time("11/02/2027 18:05", java.time.LocalDate.of(2027, 2, 11))).isEqualTo(Instant.parse("2027-02-11T17:05:00Z"));
        assertThat(ParticipantCsv.time("02/11/2027 06:05 PM", java.time.LocalDate.of(2027, 2, 11))).isEqualTo(Instant.parse("2027-02-11T17:05:00Z"));
        assertThat(ParticipantCsv.time("2027-02-11 18:05:00", null)).isEqualTo(Instant.parse("2027-02-11T17:05:00Z"));
        assertThat(ParticipantCsv.time("2027-02-11T17:05:00Z", null)).isEqualTo(Instant.parse("2027-02-11T17:05:00Z"));
    }

    @Test
    void notAParticipantList() {
        assertThatThrownBy(() -> ParticipantCsv.parse("Course,Score\nCSC 201,70\n".getBytes(StandardCharsets.UTF_8), start, end))
                .isInstanceOf(ParticipantCsv.NotParticipantList.class).hasMessageContaining("Meet, Teams or Zoom");
        assertThatThrownBy(() -> ParticipantCsv.parse(new byte[]{'P', 'K', 3, 4}, start, end)).hasMessageContaining("Excel");
        assertThatThrownBy(() -> ParticipantCsv.parse("Name,Duration\n".getBytes(StandardCharsets.UTF_8), start, end)).hasMessageContaining("empty");
    }
}
