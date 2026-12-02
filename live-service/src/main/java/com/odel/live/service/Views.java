package com.odel.live.service;

import com.odel.live.config.LiveClock;
import com.odel.live.config.LiveProperties;
import com.odel.live.dto.LiveDtos.*;
import com.odel.live.entity.Attendance;
import com.odel.live.entity.LiveClass;
import com.odel.live.entity.LiveClass.RecordingStatus;
import com.odel.live.entity.Participant;
import com.odel.live.entity.Series;
import com.odel.live.repository.AttendanceRepository;
import com.odel.live.repository.ParticipantRepository;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.*;

/** What staff and students see of a class: times and labels, its state now, reminders, move/cancel, attendance and recording. */
@Component
public class Views {
    public static final int RECORDING_CHECKS = 48;   // every 30 minutes for 24 hours
    static final String REMINDERS = "1 day before by push and email · 30 minutes before by push and email · if it moves or is cancelled: push and email at once";

    private final LiveClock clock;
    private final LiveProperties props;
    private final AttendanceRepository attendance;
    private final ParticipantRepository participants;

    public Views(LiveClock clock, LiveProperties props, AttendanceRepository attendance, ParticipantRepository participants) {
        this.clock = clock;
        this.props = props;
        this.attendance = attendance;
        this.participants = participants;
    }

    static String hhmm(Instant t) {
        LocalTime l = t.atZone(Labels.LAGOS).toLocalTime();
        return String.format("%02d:%02d", l.getHour(), l.getMinute());
    }

    public static String providerName(Series.Provider p) {
        if (p == null) return "Meeting";
        return switch (p) {
            case GOOGLE_MEET -> "Google Meet";
            case ZOOM -> "Zoom";
            case TEAMS -> "Microsoft Teams";
            case OTHER -> "Meeting";
        };
    }

    public static String modeLabel(Series s, boolean staff) {
        if (s.getMode() == Series.Mode.GOOGLE_MEET) return staff ? "Google Meet · created for you" : "Google Meet";
        String p = providerName(s.getLinkProvider());
        return staff ? (p.equals("Meeting") ? "Meeting" : p) + " link pasted by " + s.getHostName() : p;
    }

    /** UPCOMING, STARTING_SOON (10 minutes before), LIVE, ENDED or CANCELLED, and its label. */
    String[] staffState(LiveClass c, Instant now) {
        if (c.cancelled()) return new String[]{"CANCELLED", "Cancelled"};
        if (!now.isBefore(c.getEndsAt())) return new String[]{"ENDED", "Ended"};
        if (!now.isBefore(c.getStartsAt())) {
            long m = Duration.between(c.getStartsAt(), now).toMinutes();
            return new String[]{"LIVE", "Live now · started " + (m < 1 ? "just now" : m + " min ago")};
        }
        if (!now.isBefore(Reminders.joinOpensAt(c.getStartsAt()))) return new String[]{"STARTING_SOON", "Starts in " + Labels.in(Duration.between(now, c.getStartsAt()))};
        return new String[]{"UPCOMING", "Starts in " + Labels.in(Duration.between(now, c.getStartsAt()))};
    }

    ReminderView reminders(LiveClass c) {
        String day = c.cancelled() && c.getReminderDayAt() == null ? "STOPPED" : c.getReminderDayAt() != null ? "SENT" : c.isReminderDaySkipped() ? "SKIPPED" : "DUE";
        String soon = c.cancelled() && c.getReminderSoonAt() == null ? "STOPPED" : c.getReminderSoonAt() != null ? "SENT" : c.isReminderSoonSkipped() ? "SKIPPED" : "DUE";
        String how = c.getMovedAt() != null ? "moved" : "scheduled";
        String dayNote = day.equals("SKIPPED") ? "Skipped: the class was " + how + " less than 24 hours ahead" : day.equals("STOPPED") ? "Stopped: the class is cancelled" : null;
        String soonNote = soon.equals("SKIPPED") ? "Skipped: the class was " + how + " less than 30 minutes ahead" : soon.equals("STOPPED") ? "Stopped: the class is cancelled" : null;
        return new ReminderView(day, c.getReminderDayAt(), dayNote, soon, c.getReminderSoonAt(), soonNote,
                c.cancelled() ? "Reminders stopped: the class is cancelled" : REMINDERS);
    }

    /** OPEN: anyone with the link joins at once. Anything else (or unknown, for rooms made before 29 Nov): the host lets guests in. */
    public static String accessLabel(Series s) {
        if (s.getMode() != Series.Mode.GOOGLE_MEET) return null;
        if ("OPEN".equals(s.getAccessType())) return "Open access: students join straight away, no \"Ask to join\".";
        return "Students without a Google account wait for you to let them in (Google's setting for this account).";
    }

    Moved moved(LiveClass c) {
        return c.getMovedFrom() == null ? null : new Moved(c.getMovedFrom(), Labels.at(c.getMovedFrom()), c.getMovedAt(), c.getMoveMessage());
    }

    Cancelled cancelled(LiveClass c) {
        return c.cancelled() ? new Cancelled(c.getCancelledAt(), c.getCancelledByName(), c.getCancelMessage(), c.getToldCount()) : null;
    }

    public AttendanceSummary attendanceSummary(LiveClass c, Series s, List<Attendance> rows, List<Participant> names) {
        int present = (int) rows.stream().filter(a -> a.getStatus() == Attendance.Status.PRESENT).count();
        int total = rows.size();
        int toCheck = (int) names.stream().filter(p -> p.getMatchState() == Participant.MatchState.UNMATCHED).count();
        String label = switch (c.getAttendanceStatus()) {
            case READY -> "Present (" + props.presentMinutes() + " minutes or more) " + present + " of " + total + (total == 0 ? "" : ", " + Math.round(100.0 * present / total) + "%");
            case COLLECTING -> "Collecting from Meet";
            case NOT_AVAILABLE -> notAvailableLabel(s);
            case NONE -> c.cancelled() ? "No attendance: the class was cancelled" : "After the class";
        };
        return new AttendanceSummary(c.getAttendanceStatus().name(), c.getAttendanceSource() == null ? null : c.getAttendanceSource().name(),
                present, total - present, toCheck, total, label);
    }

    /** A pasted Zoom or Teams link never gives attendance by itself, so it does not speak of Meet. */
    static String notAvailableLabel(Series s) {
        if (s.getMode() == Series.Mode.GOOGLE_MEET) {
            return "Meet gave no attendance for this class. Upload the participant list from Meet, Teams or Zoom.";
        }
        return "This class used a pasted link. Upload the participant list (CSV) from the meeting; then change any student by hand if you need to.";
    }

    public static String recordingLabel(LiveClass c) {
        return switch (c.getRecordingStatus()) {
            case NONE -> "After the class";
            case WAITING -> "Waiting for Meet's recording";
            case COPYING -> "Copying from Google Drive";
            case PREPARING -> "Being prepared";
            case PUBLISHED -> "On the course page" + (c.getRecordingWeekNumber() == null ? "" : " · Week " + c.getRecordingWeekNumber());
            case HIDDEN -> "Hidden from students";
            case NOT_FOUND -> "No recording found";
            case NOT_RECORDED -> "Not recorded";
            case FAILED -> "Could not be copied";
            case MANUAL -> "Upload the recording";
        };
    }

    RecordingState recording(LiveClass c) {
        String message = switch (c.getRecordingStatus()) {
            case WAITING -> "We check Meet every 30 minutes for 24 hours after the class. Remember to press Record in Meet.";
            case COPYING -> "Copying the recording from Google Drive to the course page.";
            case PREPARING -> "Preparing it for low data, usually about 25 minutes.";
            case PUBLISHED -> "Students can watch it in Week " + c.getRecordingWeekNumber() + ".";
            case HIDDEN -> "Hidden" + (c.getRecordingChangedByName() == null ? "" : " by " + c.getRecordingChangedByName())
                    + (c.getRecordingChangedAt() == null ? "" : ", " + Labels.at(c.getRecordingChangedAt())) + " · students no longer see it.";
            case NOT_FOUND -> "Meet had no recording 24 hours after the class. Upload the recording file to the course week, or mark it as not recorded.";
            case NOT_RECORDED -> "Students see that this class was not recorded.";
            case FAILED -> c.getRecordingError() == null ? "The copy failed. Try again." : c.getRecordingError();
            case MANUAL -> "Upload the recording to the course week, then attach it here.";
            case NONE -> null;
        };
        Integer left = c.getRecordingStatus() == RecordingStatus.WAITING ? Math.max(0, RECORDING_CHECKS - c.getRecordingChecks()) : null;
        return new RecordingState(c.getRecordingStatus().name(), recordingLabel(c), c.getRecordingItemId(), c.getRecordingOfferingId(),
                c.getRecordingWeekNumber(), c.getRecordingDurationSeconds(), c.getRecordingSizeBytes(), left, message);
    }

    public ClassView staff(LiveClass c, Series s, int ofCount, int students, boolean canEdit, String message) {
        return staff(c, s, ofCount, students, canEdit, attendance.forClass(c.getId()), participants.forClass(c.getId()), message);
    }

    public ClassView staff(LiveClass c, Series s, int ofCount, int students, boolean canEdit, List<Attendance> rows, List<Participant> names, String message) {
        Instant now = clock.now();
        String[] st = staffState(c, now);
        boolean canStart = canEdit && !c.cancelled() && s.ready() && !now.isBefore(c.getStartsAt().minus(Duration.ofMinutes(30))) && now.isBefore(c.getEndsAt());
        Told told = c.getToldAt() == null ? null : new Told(c.getToldCount() == null ? 0 : c.getToldCount(), c.getToldAt(), "Told " + Labels.at(c.getToldAt()) + " · push and email");
        return new ClassView(c.getId(), c.getSeriesId(), c.getNumber(), ofCount, new CourseRef(c.getCourseId(), c.getCourseCode(), c.getCourseTitle()),
                c.getTitle(), c.getNote(), Labels.date(c.getStartsAt()), hhmm(c.getStartsAt()), hhmm(c.getEndsAt()), c.getStartsAt(), c.getEndsAt(),
                c.getDurationMinutes(), Labels.when(c.getStartsAt(), c.getEndsAt()), s.getMode().name(), modeLabel(s, true),
                s.getLinkProvider() == null ? null : s.getLinkProvider().name(), s.getJoinUrl(), s.getLinkStatus().name(), s.getLinkError(),
                s.getMode() == Series.Mode.GOOGLE_MEET ? s.getAccessType() : null, accessLabel(s),
                c.getStatus().name(), st[0], st[1], canStart, canEdit, students, told, reminders(c), moved(c), cancelled(c),
                attendanceSummary(c, s, rows, names), recording(c), message);
    }

    // ---- students

    public StudentClass student(LiveClass c, Series s, String lecturer, String joinAs, Attendance mine) {
        Instant now = clock.now();
        String state;
        if (c.cancelled()) state = "CANCELLED";
        else if (!now.isBefore(c.getEndsAt())) state = "ENDED";
        else if (!now.isBefore(c.getStartsAt())) state = "LIVE";
        else if (Reminders.joinOpen(now, c.getStartsAt(), c.getEndsAt())) state = "JOIN_OPEN";
        else state = "UPCOMING";
        boolean open = !c.cancelled() && Reminders.joinOpen(now, c.getStartsAt(), c.getEndsAt());
        Instant opens = Reminders.joinOpensAt(c.getStartsAt());
        String joinLabel = switch (state) {
            case "CANCELLED" -> "Cancelled";
            case "ENDED" -> "Ended at " + Labels.time(c.getEndsAt());
            case "LIVE", "JOIN_OPEN" -> s.ready() ? "Join class" : "The meeting link is not ready yet";
            default -> "Join opens at " + Labels.time(opens);
        };
        MyAttendance att = mine == null || c.getAttendanceStatus() != LiveClass.AttendanceStatus.READY ? null
                : new MyAttendance(mine.getStatus().name(), mine.getMinutes(), mine.getMinutes() > 0 ? "You attended for " + mine.getMinutes() + " minutes"
                : "You did not join this class");
        MyRecording rec = studentRecording(c);
        String advice = "Join as \"" + joinAs + "\" so your attendance is counted. Stay " + props.presentMinutes() + " minutes or more to be marked present.";
        return new StudentClass(c.getId(), new CourseRef(c.getCourseId(), c.getCourseCode(), c.getCourseTitle()), c.getTitle(), c.getNote(), lecturer,
                Labels.date(c.getStartsAt()), hhmm(c.getStartsAt()), hhmm(c.getEndsAt()), c.getStartsAt(), c.getEndsAt(),
                Labels.when(c.getStartsAt(), c.getEndsAt()), c.getStatus().name(), state, modeLabel(s, false), opens, open, joinLabel, joinAs,
                advice, moved(c), cancelled(c), att, rec, REMINDERS);
    }

    /** What a student sees of the recording: hidden, copying and failed read as "being prepared"; nothing before the class ends. */
    static MyRecording studentRecording(LiveClass c) {
        String st = switch (c.getRecordingStatus()) {
            case PUBLISHED -> "PUBLISHED";
            case NOT_RECORDED -> "NOT_RECORDED";
            case NOT_FOUND -> "NOT_FOUND";
            case WAITING, COPYING, PREPARING, FAILED, MANUAL, HIDDEN -> "PREPARING";
            case NONE -> null;
        };
        if (st == null || c.cancelled()) return null;
        String label = switch (st) {
            case "PUBLISHED" -> "Recording on Week " + c.getRecordingWeekNumber();
            case "NOT_RECORDED", "NOT_FOUND" -> "This class was not recorded";
            default -> "The recording will be on the course page within a day";
        };
        boolean pub = st.equals("PUBLISHED");
        return new MyRecording(st, pub ? c.getRecordingItemId() : null, pub ? c.getRecordingOfferingId() : null, pub ? c.getRecordingWeekNumber() : null, label);
    }
}
