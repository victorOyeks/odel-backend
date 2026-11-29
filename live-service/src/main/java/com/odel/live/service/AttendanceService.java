package com.odel.live.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.files.LocalStorageService;
import com.odel.common.files.StorageService;
import com.odel.common.security.CurrentUser;
import com.odel.common.tenancy.TenantContext;
import com.odel.live.client.MeetingProvider;
import com.odel.live.client.MeetingProvider.Attendee;
import com.odel.live.client.MeetingProvider.ProviderException;
import com.odel.live.client.PeerClient;
import com.odel.live.config.LiveClock;
import com.odel.live.config.LiveProperties;
import com.odel.live.dto.LiveDtos.*;
import com.odel.live.dto.PeerDtos.CourseStudent;
import com.odel.live.dto.PeerDtos.SemesterItem;
import com.odel.live.dto.PeerDtos.TaughtCourse;
import com.odel.live.entity.Attendance;
import com.odel.live.entity.LiveClass;
import com.odel.live.entity.Participant;
import com.odel.live.entity.Series;
import com.odel.live.repository.AttendanceRepository;
import com.odel.live.repository.ClassRepository;
import com.odel.live.repository.ParticipantRepository;
import com.odel.live.service.Intervals.Span;
import com.odel.live.service.NameMatcher.Candidate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Attendance (FR-6.4, LC-05 … LC-07): the participant report from Meet or a meeting's participant CSV, names matched by the matric number
 * in them, a row per registered student (present at 30 minutes or more), names to check, corrections with a reason, the CSV export and
 * the by-student view.
 */
@Service
public class AttendanceService {
    private static final Logger log = LoggerFactory.getLogger(AttendanceService.class);
    static final long MAX_CSV = 5L * 1024 * 1024;
    private final ScheduleService schedule;
    private final AccessService access;
    private final Directory directory;
    private final GoogleAccountService google;
    private final MeetingProvider provider;
    private final ClassRepository classes;
    private final ParticipantRepository participants;
    private final AttendanceRepository attendance;
    private final StorageService storage;
    private final Views views;
    private final PeerClient peers;
    private final AuditService audit;
    private final LiveProperties props;
    private final LiveClock clock;
    private final TransactionTemplate tx;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public AttendanceService(ScheduleService schedule, AccessService access, Directory directory, GoogleAccountService google, MeetingProvider provider,
                             ClassRepository classes, ParticipantRepository participants, AttendanceRepository attendance, StorageService storage,
                             Views views, PeerClient peers, AuditService audit, LiveProperties props, LiveClock clock, TransactionTemplate tx) {
        this.schedule = schedule;
        this.access = access;
        this.directory = directory;
        this.google = google;
        this.provider = provider;
        this.classes = classes;
        this.participants = participants;
        this.attendance = attendance;
        this.storage = storage;
        this.views = views;
        this.peers = peers;
        this.audit = audit;
        this.props = props;
        this.clock = clock;
        this.tx = tx;
    }

    /** One person in the meeting as Meet or the CSV gave them. minutes is used only when there are no spans (a CSV with durations). */
    public record PersonIn(String name, String email, List<Span> spans, int minutes, boolean host) {}

    void log(CurrentUser cu, String action, UUID id, String summary) {
        audit.record(new AuditService.Entry(TenantContext.require(), cu == null ? AuditService.Actor.SYSTEM : access.actor(cu), action, "LIVE", id, summary, null, null));
    }

    // ------------------------------------------------------------------ from Meet (the job)

    /**
     * Asks Meet for a class's participants. True when attendance is now in. Runs in the class's university; called by the job every
     * 10 minutes after the end, for 24 hours.
     */
    public boolean collect(UUID classId) {
        LiveClass c = tx.execute(s -> classes.findInTenant(classId).orElse(null));
        if (c == null || c.cancelled()) return false;
        Series s = tx.execute(st -> schedule.seriesOf(c));
        Instant now = clock.now();
        boolean meet = s.getMode() == Series.Mode.GOOGLE_MEET && s.getMeetingCode() != null;
        List<Attendee> found = null;
        if (meet) {
            try {
                found = provider.participants(google.accessToken(s.getHostUserId()), s.meetingRef(), c.getStartsAt().minus(Duration.ofMinutes(30)), c.getEndsAt());
            } catch (ApiException | ProviderException e) {
                log.info("Attendance for {} not read from Meet: {}", classId, e.getMessage());
            }
        }
        if (found != null) {
            importPeople(null, c, found.stream().map(a -> new PersonIn(a.name(), a.email(), a.spans(), 0, a.host())).toList(), Participant.Source.MEET);
            return true;
        }
        tx.executeWithoutResult(st -> classes.findInTenant(classId).ifPresent(x -> {
            x.setAttendanceCheckedAt(now);
            boolean giveUp = !meet || now.isAfter(x.getEndsAt().plus(Duration.ofHours(24)));
            if (x.getAttendanceStatus() == LiveClass.AttendanceStatus.NONE || x.getAttendanceStatus() == LiveClass.AttendanceStatus.COLLECTING) {
                x.setAttendanceStatus(giveUp ? LiveClass.AttendanceStatus.NOT_AVAILABLE : LiveClass.AttendanceStatus.COLLECTING);
            }
        }));
        return false;
    }

    // ------------------------------------------------------------------ matching and the rows

    static List<Candidate> candidates(List<CourseStudent> list) {
        return list.stream().map(s -> new Candidate(s.studentId(), s.matricNumber(), s.fullName())).toList();
    }

    record Decision(Participant.MatchState state, UUID studentId, String by, Instant at) {}

    /** Replaces the class's participants (keeping the lecturer's earlier decisions by name) and rebuilds the rows. */
    public void importPeople(CurrentUser cu, LiveClass c, List<PersonIn> people, Participant.Source source) {
        List<CourseStudent> list = directory.classList(c.getCourseId(), c.getSemesterId());
        List<Candidate> cands = candidates(list);
        Set<UUID> inClass = list.stream().map(CourseStudent::studentId).collect(Collectors.toSet());
        String host = peers.name(c.getHostUserId());
        Instant now = clock.now();
        tx.executeWithoutResult(st -> {
            Map<String, Decision> earlier = new HashMap<>();
            for (Participant p : participants.forClass(c.getId())) {
                if (p.getMatchState() == Participant.MatchState.MANUAL || p.getMatchState() == Participant.MatchState.DISMISSED) {
                    earlier.put(p.getDisplayName().toLowerCase(Locale.ROOT), new Decision(p.getMatchState(), p.getStudentId(), p.getDecidedByName(), p.getDecidedAt()));
                }
            }
            participants.deleteForClass(c.getId());
            participants.flush();
            for (PersonIn in : people) {
                Participant p = new Participant();
                p.setId(UUID.randomUUID());
                p.setClassId(c.getId());
                p.setDisplayName(in.name() == null || in.name().isBlank() ? "Unknown" : in.name().trim().substring(0, Math.min(300, in.name().trim().length())));
                p.setEmail(in.email());
                List<Span> merged = Intervals.merge(in.spans() == null ? List.of() : in.spans());
                p.setIntervals(merged.isEmpty() ? null : Intervals.encode(merged));
                p.setMinutes(merged.isEmpty() ? in.minutes() : Intervals.minutes(merged));
                if (!merged.isEmpty()) {
                    p.setFirstJoinedAt(Instant.ofEpochSecond(merged.get(0).start()));
                    p.setLastLeftAt(Instant.ofEpochSecond(merged.get(merged.size() - 1).end()));
                }
                p.setSource(source);
                Decision d = earlier.get(p.getDisplayName().toLowerCase(Locale.ROOT));
                if (in.host()) {
                    p.setMatchState(Participant.MatchState.HOST);
                } else if (d != null && (d.state() == Participant.MatchState.DISMISSED || inClass.contains(d.studentId()))) {
                    p.setMatchState(d.state());
                    p.setStudentId(d.studentId());
                    p.setDecidedByName(d.by());
                    p.setDecidedAt(d.at());
                } else {
                    NameMatcher.Result r = NameMatcher.match(p.getDisplayName(), cands, host);
                    p.setMatchState(switch (r.kind()) {
                        case AUTO -> Participant.MatchState.AUTO;
                        case HOST -> Participant.MatchState.HOST;
                        case UNMATCHED -> Participant.MatchState.UNMATCHED;
                    });
                    p.setStudentId(r.studentId());
                }
                participants.save(p);
            }
            participants.flush();
            rebuild(c.getId(), list);
            LiveClass x = classes.findInTenant(c.getId()).orElseThrow();
            x.setAttendanceStatus(LiveClass.AttendanceStatus.READY);
            x.setAttendanceSource(source == Participant.Source.MEET ? LiveClass.AttendanceSource.MEET : LiveClass.AttendanceSource.CSV);
            x.setAttendanceAt(now);
            x.setAttendanceCheckedAt(now);
            log(cu, "LIVE_ATTENDANCE_IMPORTED", c.getId(), c.getCourseCode() + ": attendance for " + Labels.at(c.getStartsAt()) + " from "
                    + (source == Participant.Source.MEET ? "Meet" : "a participant CSV") + " (" + people.size() + " people)");
        });
    }

    /** A row per registered student: time from every name matched to them (overlaps once), present at the rule's minutes; corrections kept. */
    void rebuild(UUID classId, List<CourseStudent> list) {
        LiveClass c = classes.findInTenant(classId).orElseThrow();
        Map<UUID, List<Participant>> mine = new HashMap<>();
        for (Participant p : participants.forClass(classId)) {
            if ((p.getMatchState() == Participant.MatchState.AUTO || p.getMatchState() == Participant.MatchState.MANUAL) && p.getStudentId() != null) {
                mine.computeIfAbsent(p.getStudentId(), k -> new ArrayList<>()).add(p);
            }
        }
        Map<UUID, Attendance> rows = attendance.forClass(classId).stream().collect(Collectors.toMap(Attendance::getStudentId, a -> a));
        for (CourseStudent s : list) {
            List<Participant> ps = mine.getOrDefault(s.studentId(), List.of());
            List<Span> spans = new ArrayList<>();
            int extra = 0;
            for (Participant p : ps) {
                List<Span> sp = Intervals.decode(p.getIntervals());
                if (sp.isEmpty()) extra += p.getMinutes(); else spans.addAll(sp);
            }
            List<Span> merged = Intervals.merge(spans);
            int minutes = Intervals.minutes(merged) + extra;
            Attendance a = rows.get(s.studentId());
            if (a == null) {
                a = new Attendance();
                a.setId(UUID.randomUUID());
                a.setClassId(classId);
                a.setStudentId(s.studentId());
            }
            a.setUserId(s.userId());
            a.setMatricNumber(s.matricNumber());
            a.setFullName(s.fullName());
            a.setCentreId(s.centreId());
            a.setCentreName(s.centreName());
            a.setMinutes(minutes);
            a.setFirstJoinedAt(merged.isEmpty() ? null : Instant.ofEpochSecond(merged.get(0).start()));
            a.setLastLeftAt(merged.isEmpty() ? null : Instant.ofEpochSecond(merged.get(merged.size() - 1).end()));
            a.setLate(late(a.getFirstJoinedAt(), c.getStartsAt()));
            a.setAutoStatus(rule(minutes, props.presentMinutes()));
            if (!a.changed()) a.setStatus(a.getAutoStatus());
            attendance.save(a);
        }
    }

    /** Present at the ODeL office's minutes (30) or more in the class; anything less, a short stay included, is absent. */
    static Attendance.Status rule(int minutes, int presentMinutes) {
        return minutes >= presentMinutes ? Attendance.Status.PRESENT : Attendance.Status.ABSENT;
    }

    /** Joined more than 10 minutes after the start. */
    static boolean late(Instant firstJoin, Instant start) {
        return firstJoin != null && firstJoin.isAfter(start.plus(Duration.ofMinutes(10)));
    }

    // ------------------------------------------------------------------ staff screens

    record Scope(LiveClass c, TaughtCourse t, AccessService.Level level, Optional<Set<UUID>> centres) {}

    Scope scope(CurrentUser cu, UUID classId) {
        LiveClass c = schedule.liveClass(classId);
        TaughtCourse t = schedule.courseOf(c);
        AccessService.Level l = access.level(cu, t);
        SemesterItem sem = directory.semester(c.getSemesterId());
        return new Scope(c, t, l, access.centreLimit(cu, sem.sessionId()));
    }

    Scope editScope(CurrentUser cu, UUID classId) {
        Scope s = scope(cu, classId);
        access.edit(cu, s.t());
        return s;
    }

    AttendanceCounts counts(List<Attendance> rows, List<Participant> names) {
        int present = (int) rows.stream().filter(a -> a.getStatus() == Attendance.Status.PRESENT).count();
        return new AttendanceCounts(rows.size(), present, rows.size() - present,
                (int) names.stream().filter(p -> p.getMatchState() == Participant.MatchState.UNMATCHED).count(),
                (int) rows.stream().filter(Attendance::isLate).count(), (int) rows.stream().filter(Attendance::changed).count());
    }

    static AttendanceRow row(Attendance a) {
        String label = a.getStatus() == Attendance.Status.PRESENT ? (a.isLate() ? "Present · late" : "Present")
                : a.getMinutes() > 0 ? "Absent · " + a.getMinutes() + " min in class" : "Absent";
        ChangeView ch = a.changed() ? new ChangeView(a.getChangedByName(), a.getChangeReason(), a.getChangedAt(), a.getAutoStatus().name()) : null;
        return new AttendanceRow(a.getStudentId(), a.getFullName(), a.getMatricNumber(), a.getCentreName(), a.getFirstJoinedAt(), a.getLastLeftAt(),
                Labels.time(a.getFirstJoinedAt()), Labels.time(a.getLastLeftAt()), a.getMinutes(), a.getStatus().name(), label, a.isLate(), ch);
    }

    public AttendanceList list(CurrentUser cu, UUID classId, String status, UUID centreId, String q) {
        Scope s = scope(cu, classId);
        List<Attendance> rows = attendance.forClass(classId);
        if (s.centres().isPresent()) rows = rows.stream().filter(a -> a.getCentreId() != null && s.centres().get().contains(a.getCentreId())).toList();
        List<Participant> names = participants.forClass(classId);
        AttendanceCounts counts = counts(rows, s.centres().isPresent() ? List.of() : names);
        String st = status == null ? "ALL" : status.trim().toUpperCase(Locale.ROOT);
        String query = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        List<AttendanceRow> items = rows.stream()
                .filter(a -> switch (st) {
                    case "PRESENT" -> a.getStatus() == Attendance.Status.PRESENT;
                    case "ABSENT" -> a.getStatus() == Attendance.Status.ABSENT;
                    case "CHANGED" -> a.changed();
                    case "LATE" -> a.isLate();
                    default -> true;
                })
                .filter(a -> centreId == null || centreId.equals(a.getCentreId()))
                .filter(a -> query.isEmpty() || a.getFullName().toLowerCase(Locale.ROOT).contains(query) || a.getMatricNumber().toLowerCase(Locale.ROOT).contains(query))
                .sorted(Comparator.comparing(Attendance::getFullName)).map(AttendanceService::row).toList();
        LiveClass c = s.c();
        return new AttendanceList(c.getAttendanceStatus().name(), c.getAttendanceSource() == null ? null : c.getAttendanceSource().name(),
                "Present = " + props.presentMinutes() + " minutes or more, a rule set by the ODeL office.", counts, items);
    }

    public NameList names(CurrentUser cu, UUID classId) {
        Scope s = scope(cu, classId);
        List<Candidate> cands = candidates(directory.classList(s.c().getCourseId(), s.c().getSemesterId()));
        Map<UUID, Candidate> byId = cands.stream().collect(Collectors.toMap(Candidate::studentId, x -> x, (a, b) -> a));
        List<NameView> out = new ArrayList<>();
        for (Participant p : participants.forClass(classId)) {
            if (p.getMatchState() == Participant.MatchState.AUTO || p.getMatchState() == Participant.MatchState.HOST) continue;
            Candidate m = p.getStudentId() == null ? null : byId.get(p.getStudentId());
            List<StudentPick> sug = p.getMatchState() == Participant.MatchState.UNMATCHED
                    ? NameMatcher.suggestions(p.getDisplayName(), cands).stream().map(x -> new StudentPick(x.studentId(), x.fullName(), x.matricNumber())).toList()
                    : List.of();
            out.add(new NameView(p.getId(), p.getDisplayName(), p.getMinutes(), Labels.time(p.getFirstJoinedAt()),
                    p.getMatchState() == Participant.MatchState.MANUAL ? "MATCHED" : p.getMatchState().name(),
                    m == null ? null : new StudentPick(m.studentId(), m.fullName(), m.matricNumber()), sug));
        }
        out.sort(Comparator.comparing((NameView n) -> !n.state().equals("UNMATCHED")).thenComparing(NameView::name));
        return new NameList(out);
    }

    public MatchOut match(CurrentUser cu, UUID classId, MatchIn in) {
        Scope s = editScope(cu, classId);
        if (in == null || in.matches() == null || in.matches().isEmpty()) throw ApiException.badRequest("invalid", "Choose a student for at least one name.");
        List<CourseStudent> list = directory.classList(s.c().getCourseId(), s.c().getSemesterId());
        Map<UUID, CourseStudent> inClass = list.stream().collect(Collectors.toMap(CourseStudent::studentId, x -> x, (a, b) -> a));
        String by = access.actor(cu).name();
        Instant now = clock.now();
        List<String> lines = new ArrayList<>();
        tx.executeWithoutResult(st -> {
            for (Match m : in.matches()) {
                Participant p = participants.findInTenant(m.nameId()).filter(x -> x.getClassId().equals(classId))
                        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "That name is no longer in the list. Reload the page."));
                CourseStudent cs = inClass.get(m.studentId());
                if (cs == null) throw ApiException.badRequest("not_in_class", "That student is not registered for " + s.c().getCourseCode() + ". Choose another.");
                p.setMatchState(Participant.MatchState.MANUAL);
                p.setStudentId(cs.studentId());
                p.setDecidedByName(by);
                p.setDecidedAt(now);
                lines.add("\"" + p.getDisplayName() + "\" → " + cs.fullName() + " (" + cs.matricNumber() + ")");
            }
            participants.flush();
            rebuild(classId, list);
            log(cu, "LIVE_ATTENDANCE_MATCHED", classId, s.c().getCourseCode() + " " + Labels.at(s.c().getStartsAt()) + ": " + String.join("; ", lines));
        });
        int n = in.matches().size();
        return new MatchOut(n, n + (n == 1 ? " student matched" : " students matched"), counts(attendance.forClass(classId), participants.forClass(classId)));
    }

    public void dismiss(CurrentUser cu, UUID classId, UUID nameId) {
        Scope s = editScope(cu, classId);
        String by = access.actor(cu).name();
        List<CourseStudent> list = directory.classList(s.c().getCourseId(), s.c().getSemesterId());
        tx.executeWithoutResult(st -> {
            Participant p = participants.findInTenant(nameId).filter(x -> x.getClassId().equals(classId)).orElseThrow(ApiException::notFound);
            p.setMatchState(Participant.MatchState.DISMISSED);
            p.setStudentId(null);
            p.setDecidedByName(by);
            p.setDecidedAt(clock.now());
            participants.flush();
            rebuild(classId, list);
            log(cu, "LIVE_ATTENDANCE_DISMISSED", classId, s.c().getCourseCode() + " " + Labels.at(s.c().getStartsAt()) + ": \"" + p.getDisplayName() + "\" is not a student");
        });
    }

    public AttendanceRow change(CurrentUser cu, UUID classId, UUID studentId, ChangeIn in) {
        Scope s = editScope(cu, classId);
        if (s.c().getAttendanceStatus() != LiveClass.AttendanceStatus.READY) {
            throw new ApiException(HttpStatus.CONFLICT, "not_ready", "Attendance for this class is not in yet. Wait for Meet, or upload the participant list.");
        }
        Attendance.Status to;
        try {
            to = Attendance.Status.valueOf(in == null || in.status() == null ? "" : in.status().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose Present or Absent.", Map.of("status", "Choose Present or Absent."));
        }
        String reason = in.reason() == null ? "" : in.reason().trim();
        if (reason.length() < 3 || reason.length() > 300) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid",
                "Say why you are changing it (3 to 300 characters).", Map.of("reason", "Say why you are changing it (3 to 300 characters)."));
        String by = access.actor(cu).name();
        return tx.execute(st -> {
            Attendance a = attendance.one(classId, studentId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found",
                    "That student is not on this class's list."));
            Attendance.Status from = a.getStatus();
            a.setStatus(to);
            a.setChangedBy(cu.userId());
            a.setChangedByName(by);
            a.setChangeReason(reason);
            a.setChangedAt(clock.now());
            audit.record(new AuditService.Entry(TenantContext.require(), access.actor(cu), "LIVE_ATTENDANCE_CHANGED", "LIVE", classId,
                    s.c().getCourseCode() + " " + Labels.at(s.c().getStartsAt()) + ": " + a.getFullName() + " (" + a.getMatricNumber() + ") "
                            + from.name().toLowerCase(Locale.ROOT) + " → " + to.name().toLowerCase(Locale.ROOT) + " · \"" + reason + "\"",
                    null, Map.of("studentId", studentId.toString(), "from", from.name(), "to", to.name(), "reason", reason)));
            return row(a);
        });
    }

    public AttendanceList refresh(CurrentUser cu, UUID classId) {
        Scope s = editScope(cu, classId);
        Series series = schedule.seriesOf(s.c());
        if (series.getMode() != Series.Mode.GOOGLE_MEET) throw new ApiException(HttpStatus.CONFLICT, "not_meet",
                "This class used a pasted meeting link. Upload the participant list exported from the meeting instead.");
        if (!s.c().getStartsAt().isBefore(clock.now())) throw new ApiException(HttpStatus.CONFLICT, "not_started", "The class has not started yet.");
        collect(classId);
        return list(cu, classId, null, null, null);
    }

    // ------------------------------------------------------------------ participant CSV

    public UploadLink uploadLink(CurrentUser cu, UUID classId, UploadIn in) {
        editScope(cu, classId);
        String name = in == null || in.fileName() == null ? "" : in.fileName().toLowerCase(Locale.ROOT);
        if (!(name.endsWith(".csv") || name.endsWith(".txt"))) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid",
                "Upload the participant list as a .csv file.", Map.of("fileName", "Upload the participant list as a .csv file."));
        if (in.size() != null && in.size() > MAX_CSV) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "The file is over 5 MB.",
                Map.of("size", "The file is over 5 MB. Export only the participants."));
        String key = "live/" + TenantContext.require() + "/" + classId + "/" + UUID.randomUUID() + ".csv";
        Duration ttl = Duration.ofMinutes(15);
        return new UploadLink(key, storage.presignPut(key, ttl), "PUT", Map.of("Content-Type", "text/csv"), Instant.now().plus(ttl));
    }

    public CsvResult importCsv(CurrentUser cu, UUID classId, CsvIn in) {
        Scope s = editScope(cu, classId);
        LiveClass c = s.c();
        if (c.cancelled()) throw new ApiException(HttpStatus.CONFLICT, "cancelled", "This class was cancelled: there is no attendance to take.");
        if (clock.now().isBefore(c.getStartsAt())) throw new ApiException(HttpStatus.CONFLICT, "not_started", "Upload the participant list after the class.");
        String prefix = "live/" + TenantContext.require() + "/" + classId + "/";
        if (in == null || in.key() == null || !in.key().startsWith(prefix) || in.key().contains("..")) {
            throw ApiException.badRequest("file_missing", "We could not find the uploaded file. Upload it again.");
        }
        ParticipantCsv.Parsed parsed;
        try {
            parsed = ParticipantCsv.parse(read(in.key()), c.getStartsAt(), c.getEndsAt());
        } catch (ParticipantCsv.NotParticipantList e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "not_csv", e.getMessage());
        }
        List<PersonIn> people = parsed.people().stream().map(p -> new PersonIn(p.name(), p.email(), p.spans(), p.minutes(), false)).toList();
        importPeople(cu, c, people, Participant.Source.CSV);
        List<Participant> names = participants.forClass(classId);
        int matched = (int) names.stream().filter(p -> p.getMatchState() == Participant.MatchState.AUTO || p.getMatchState() == Participant.MatchState.MANUAL).count();
        int toCheck = (int) names.stream().filter(p -> p.getMatchState() == Participant.MatchState.UNMATCHED).count();
        String from = switch (parsed.format()) {
            case TEAMS, TEAMS_LOG -> "the Teams report";
            case ZOOM -> "the Zoom report";
            case MEET -> "the Meet report";
            case GENERIC -> "the file";
        };
        return new CsvResult(parsed.format().name(), parsed.rows(), people.size(), matched, toCheck, counts(attendance.forClass(classId), names),
                people.size() + (people.size() == 1 ? " person" : " people") + " read from " + from + " · " + matched + " matched · " + toCheck
                        + (toCheck == 1 ? " name" : " names") + " to check");
    }

    byte[] read(String key) {
        try {
            if (storage instanceof LocalStorageService local) {
                Path p = local.path(key);
                if (!Files.exists(p)) throw missing();
                if (Files.size(p) > MAX_CSV) throw tooBig();
                return Files.readAllBytes(p);
            }
            HttpResponse<InputStream> res = http.send(HttpRequest.newBuilder(URI.create(storage.presignGet(key, Duration.ofMinutes(5))))
                    .timeout(Duration.ofSeconds(60)).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
            if (res.statusCode() == 404 || res.statusCode() == 403) throw missing();
            if (res.statusCode() != 200) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "service_unavailable", "We could not read the file just now. Try again in a minute.");
            try (InputStream in = res.body()) {
                byte[] b = in.readNBytes((int) MAX_CSV + 1);
                if (b.length > MAX_CSV) throw tooBig();
                return b;
            }
        } catch (IOException e) {
            throw missing();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw missing();
        }
    }

    static ApiException missing() {
        return new ApiException(HttpStatus.BAD_REQUEST, "file_missing", "We could not find the uploaded file. Upload it again.");
    }

    static ApiException tooBig() {
        return new ApiException(HttpStatus.BAD_REQUEST, "file_too_large", "The file is over 5 MB. Export only the participants.");
    }

    // ------------------------------------------------------------------ exports and the by-student view

    static String cell(String s) {
        if (s == null) return "";
        return s.contains(",") || s.contains("\"") || s.contains("\n") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    public byte[] exportCsv(CurrentUser cu, UUID classId) {
        AttendanceList l = list(cu, classId, null, null, null);
        StringBuilder b = new StringBuilder("student,matric_number,centre,joined,left,minutes,status,late,changed_by,reason\n");
        for (AttendanceRow r : l.items()) {
            b.append(cell(r.fullName())).append(',').append(cell(r.matricNumber())).append(',').append(cell(r.centre())).append(',')
                    .append(cell(r.joinedLabel())).append(',').append(cell(r.leftLabel())).append(',').append(r.minutes()).append(',')
                    .append(r.status().toLowerCase(Locale.ROOT)).append(',').append(r.late() ? "yes" : "no").append(',')
                    .append(cell(r.changed() == null ? null : r.changed().by())).append(',').append(cell(r.changed() == null ? null : r.changed().reason())).append('\n');
        }
        return b.toString().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * LC-07: each student's classes attended of those held. With a course, that course; without one ("All my courses"), every course the
     * caller may see this semester, a row per student with the classes of all those courses added up.
     */
    public ByStudent byStudent(CurrentUser cu, UUID courseId, UUID semesterId, UUID centreId, String q) {
        SemesterItem sem = directory.require(semesterId);
        List<TaughtCourse> courses = new ArrayList<>();
        if (courseId != null) {
            TaughtCourse t = directory.course(sem, courseId);
            access.level(cu, t);
            courses.add(t);
        } else {
            for (TaughtCourse t : directory.courses(sem)) {
                try { access.level(cu, t); courses.add(t); } catch (ApiException e) { /* not one of hers */ }
            }
        }
        Optional<Set<UUID>> centres = access.centreLimit(cu, sem.sessionId());
        String query = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        Map<UUID, int[]> counts = new LinkedHashMap<>();       // student → {attended, held}
        Map<UUID, CourseStudent> who = new LinkedHashMap<>();
        int heldAll = 0;
        for (TaughtCourse t : courses) {
            UUID cid = t.course().id();
            List<LiveClass> held = classes.forCourses(sem.id(), List.of(cid)).stream()
                    .filter(c -> !c.cancelled() && c.getAttendanceStatus() == LiveClass.AttendanceStatus.READY).toList();
            heldAll += held.size();
            Map<UUID, List<Attendance>> byStudent = held.isEmpty() ? Map.of() : attendance.forClasses(held.stream().map(LiveClass::getId).toList()).stream()
                    .collect(Collectors.groupingBy(Attendance::getStudentId));
            for (CourseStudent s : directory.classList(cid, sem.id())) {
                if (centres.isPresent() && (s.centreId() == null || !centres.get().contains(s.centreId()))) continue;
                if (centreId != null && !centreId.equals(s.centreId())) continue;
                if (!query.isEmpty() && !s.fullName().toLowerCase(Locale.ROOT).contains(query) && !s.matricNumber().toLowerCase(Locale.ROOT).contains(query)) continue;
                int attended = (int) byStudent.getOrDefault(s.studentId(), List.of()).stream().filter(a -> a.getStatus() == Attendance.Status.PRESENT).count();
                int[] c = counts.computeIfAbsent(s.studentId(), k -> new int[2]);
                c[0] += attended;
                c[1] += held.size();
                who.putIfAbsent(s.studentId(), s);
            }
        }
        List<ByStudentRow> rows = new ArrayList<>();
        for (Map.Entry<UUID, int[]> e : counts.entrySet()) {
            CourseStudent s = who.get(e.getKey());
            int attended = e.getValue()[0], n = e.getValue()[1];
            int pct = n == 0 ? 0 : (int) Math.round(100.0 * attended / n);
            rows.add(new ByStudentRow(s.studentId(), s.fullName(), s.matricNumber(), s.centreName(), attended, n, pct, attended + " of " + n + " · " + pct + "%",
                    n > 0 && pct < 50));
        }
        rows.sort(Comparator.comparing(ByStudentRow::fullName));
        return new ByStudent(heldAll, rows);
    }
}
