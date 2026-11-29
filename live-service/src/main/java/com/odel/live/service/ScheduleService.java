package com.odel.live.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import com.odel.live.client.MeetingProvider;
import com.odel.live.client.MeetingProvider.Occurrence;
import com.odel.live.client.MeetingProvider.ProviderException;
import com.odel.live.client.PeerClient;
import com.odel.live.config.LiveClock;
import com.odel.live.dto.LiveDtos.*;
import com.odel.live.dto.PeerDtos.SemesterItem;
import com.odel.live.dto.PeerDtos.TaughtCourse;
import com.odel.live.entity.LiveClass;
import com.odel.live.entity.Series;
import com.odel.live.repository.ClassRepository;
import com.odel.live.repository.SeriesRepository;
import com.odel.live.service.Clashes.Busy;
import com.odel.live.service.Clashes.Clash;
import com.odel.live.service.Clashes.Wanted;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Scheduling (LC-02 …), the class list and page (LC-01, LC-03), edit, move, cancel and put back (LC-02d, LC-04 …), the meeting link
 * (Meet created in the host lecturer's Google Calendar, or a pasted link) and telling students at once.
 */
@Service
public class ScheduleService {
    private static final Logger log = LoggerFactory.getLogger(ScheduleService.class);
    private final Directory directory;
    private final AccessService access;
    private final GoogleAccountService google;
    private final MeetingProvider provider;
    private final SeriesRepository series;
    private final ClassRepository classes;
    private final Views views;
    private final Notifier notifier;
    private final PeerClient peers;
    private final AuditService audit;
    private final LiveClock clock;
    private final TransactionTemplate tx;

    public ScheduleService(Directory directory, AccessService access, GoogleAccountService google, MeetingProvider provider, SeriesRepository series,
                           ClassRepository classes, Views views, Notifier notifier, PeerClient peers, AuditService audit, LiveClock clock,
                           TransactionTemplate tx) {
        this.directory = directory;
        this.access = access;
        this.google = google;
        this.provider = provider;
        this.series = series;
        this.classes = classes;
        this.views = views;
        this.notifier = notifier;
        this.peers = peers;
        this.audit = audit;
        this.clock = clock;
        this.tx = tx;
    }

    // ------------------------------------------------------------------ lookups

    public LiveClass liveClass(UUID id) {
        return classes.findInTenant(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found",
                "We could not find that class. Go back to Live classes and open it again."));
    }

    public Series seriesOf(LiveClass c) {
        return series.findInTenant(c.getSeriesId()).orElseThrow(ApiException::notFound);
    }

    public TaughtCourse courseOf(LiveClass c) {
        return directory.course(directory.semester(c.getSemesterId()), c.getCourseId());
    }

    void log(CurrentUser cu, String action, UUID id, String summary) {
        audit.record(new AuditService.Entry(TenantContext.require(), cu == null ? AuditService.Actor.SYSTEM : access.actor(cu), action, "LIVE", id, summary, null, null));
    }

    int students(UUID courseId, UUID semesterId) {
        try {
            return directory.classList(courseId, semesterId).size();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    public ClassView view(CurrentUser cu, LiveClass c, String message) {
        Series s = seriesOf(c);
        TaughtCourse t = courseOf(c);
        int of = classes.inSeries(s.getId()).size();
        return views.staff(c, s, of, students(c.getCourseId(), c.getSemesterId()), access.canEdit(cu, t), message);
    }

    // ------------------------------------------------------------------ courses

    public CourseList courses(CurrentUser cu, UUID semesterId) {
        access.requireStaff(cu);
        SemesterItem sem = directory.require(semesterId);
        List<CourseOption> out = new ArrayList<>();
        for (TaughtCourse t : directory.courses(sem)) {
            if (!access.sees(cu, t)) continue;
            int n = students(t.course().id(), sem.id());
            out.add(new CourseOption(t.course().id(), t.course().code(), t.course().title(), n,
                    t.course().code() + " · " + n + (n == 1 ? " student" : " students"), access.canEdit(cu, t),
                    t.lecturerId() == null ? null : new Person(t.lecturerId(), peers.name(t.lecturerId()))));
        }
        return new CourseList(new SemesterRef(sem.id(), Directory.semesterLabel(sem), sem.startsOn(), sem.endsOn()), out);
    }

    // ------------------------------------------------------------------ the plan of a new series

    record Plan(TaughtCourse course, SemesterItem sem, String title, String note, LocalTime start, int minutes, List<LocalDate> dates,
                Series.Mode mode, String url, Series.Provider linkProvider, UUID hostId, String hostName) {
        List<Wanted> wanted() {
            return dates.stream().map(d -> new Wanted(Schedule.start(d, start), Schedule.start(d, start).plusSeconds(minutes * 60L))).toList();
        }
    }

    static LocalTime parseTime(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return LocalTime.parse(s.trim().length() == 4 ? "0" + s.trim() : s.trim());
        } catch (DateTimeException e) {
            return null;
        }
    }

    static Series.Provider providerOf(String url) {
        String h;
        try {
            h = URI.create(url.trim()).getHost();
        } catch (IllegalArgumentException e) {
            return Series.Provider.OTHER;
        }
        if (h == null) return Series.Provider.OTHER;
        h = h.toLowerCase(Locale.ROOT);
        if (h.equals("meet.google.com")) return Series.Provider.GOOGLE_MEET;
        if (h.equals("zoom.us") || h.endsWith(".zoom.us") || h.equals("zoom.com") || h.endsWith(".zoom.com")) return Series.Provider.ZOOM;
        if (h.equals("teams.microsoft.com") || h.equals("teams.live.com") || h.endsWith(".teams.microsoft.com")) return Series.Provider.TEAMS;
        return Series.Provider.OTHER;
    }

    static boolean validUrl(String u) {
        return u != null && u.trim().matches("(?i)https://[^\\s/$.?#][^\\s]*") && u.trim().length() <= 2000;
    }

    Plan plan(CurrentUser cu, ScheduleIn in, boolean forSave) {
        if (in == null || in.courseId() == null) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose the course.", Map.of("courseId", "Choose the course."));
        SemesterItem sem = directory.require(in.semesterId());
        TaughtCourse t = directory.course(sem, in.courseId());
        if (forSave) access.edit(cu, t); else access.level(cu, t);
        Map<String, String> f = new LinkedHashMap<>();
        String title = in.title() == null ? "" : in.title().trim();
        if (title.isEmpty()) f.put("title", "Give the class a title students will recognise, e.g. \"Linked lists Q&A\".");
        else if (title.length() > 120) f.put("title", "Keep the title to 120 characters.");
        String note = in.note() == null || in.note().isBlank() ? null : in.note().trim();
        if (note != null && note.length() > 500) f.put("note", "Keep the note to 500 characters.");
        LocalTime start = parseTime(in.startTime());
        if (start == null) f.put("startTime", "Choose a start time.");
        int minutes = in.durationMinutes() == null ? 60 : in.durationMinutes();
        if (minutes < Schedule.MIN_MINUTES || minutes > Schedule.MAX_MINUTES) f.put("durationMinutes", "A class lasts between 15 minutes and 4 hours.");
        LocalDate today = directory.today();
        List<LocalDate> dates = List.of();
        if (in.date() == null) f.put("date", "Choose the date.");
        else {
            if (in.date().isBefore(today)) f.put("date", "That date has passed. Choose today or a later date.");
            else if (start != null && Schedule.start(in.date(), start).isBefore(clock.now())) f.put("startTime", "That time has passed. Choose a later time.");
            if (sem.startsOn() != null && sem.endsOn() != null && (in.date().isBefore(sem.startsOn()) || in.date().isAfter(sem.endsOn()))) {
                f.put("date", "Choose a date in the semester (" + Labels.day(sem.startsOn()) + " to " + Labels.day(sem.endsOn()) + ").");
            }
            boolean weekly = Boolean.TRUE.equals(in.repeatWeekly());
            if (weekly) {
                if (in.until() == null) f.put("until", "Choose the date of the last class.");
                else if (in.until().isBefore(in.date())) f.put("until", "The last class must be on or after the first.");
                else if (sem.endsOn() != null && in.until().isAfter(sem.endsOn())) f.put("until", "The semester ends " + Labels.day(sem.endsOn()) + ". Choose that date or earlier.");
            }
            dates = Schedule.dates(in.date(), weekly && in.until() != null && !in.until().isBefore(in.date()), in.until());
            if (dates.size() > Schedule.MAX_CLASSES) f.put("until", "Schedule at most 30 classes at a time.");
        }
        Series.Mode mode;
        try {
            mode = Series.Mode.valueOf(in.mode() == null ? "GOOGLE_MEET" : in.mode().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            mode = null;
            f.put("mode", "Choose Google Meet or paste a meeting link.");
        }
        String url = null;
        if (mode == Series.Mode.LINK) {
            url = in.meetingUrl() == null ? null : in.meetingUrl().trim();
            if (!validUrl(url)) f.put("meetingUrl", "Paste the full meeting link, starting with https:// (Teams, Zoom, Meet or other).");
        }
        if (!f.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", f.values().iterator().next(), f);
        UUID host = t.lecturerId() != null ? t.lecturerId() : cu.userId();
        String hostName = Optional.ofNullable(peers.name(host)).orElse("The lecturer");
        return new Plan(t, sem, title, note, start, minutes, dates, mode, url, url == null ? null : providerOf(url), host, hostName);
    }

    /** Her classes and the course's classes (all scheduled) between from and to, less the excluded ones, plus her busy Google events. */
    List<Busy> busy(UUID hostId, UUID courseId, Instant from, Instant to, Set<UUID> exclude, boolean calendar) {
        List<Busy> out = new ArrayList<>();
        for (LiveClass c : classes.overlapping(from, to, hostId, courseId)) {
            if (exclude.contains(c.getId())) continue;
            Clashes.Kind k = hostId.equals(c.getHostUserId()) ? Clashes.Kind.OWN_CLASS : Clashes.Kind.COURSE_CLASS;
            out.add(new Busy(c.getStartsAt(), c.getEndsAt(), (k == Clashes.Kind.OWN_CLASS ? "your " : "") + c.getCourseCode() + " · " + c.getTitle() + " class", k));
        }
        if (calendar && google.connected(hostId)) {
            try {
                Set<String> ours = new HashSet<>(series.eventIdsOf(hostId));
                for (MeetingProvider.Busy b : provider.busy(google.accessToken(hostId), from, to)) {
                    if (b.baseId() != null && ours.contains(b.baseId())) continue;
                    out.add(new Busy(b.start(), b.end(), "\"" + b.title() + "\" in your Google Calendar", Clashes.Kind.CALENDAR));
                }
            } catch (RuntimeException e) {
                log.info("Calendar not checked for clashes: {}", e.getMessage());
            }
        }
        return out;
    }

    record ClashCheck(List<Clash> clashes, Suggestion suggestion) {}

    ClashCheck check(UUID hostId, UUID courseId, List<Wanted> wanted, List<LocalDate> dates, LocalTime start, int minutes, Set<UUID> exclude, boolean calendar) {
        if (wanted.isEmpty()) return new ClashCheck(List.of(), null);
        Instant from = wanted.get(0).start().minus(Duration.ofHours(14)), to = wanted.get(wanted.size() - 1).end().plus(Duration.ofHours(14));
        List<Busy> busy = busy(hostId, courseId, from, to, exclude, calendar);
        List<Clash> clashes = Clashes.find(wanted, busy);
        Suggestion sug = null;
        if (!clashes.isEmpty() && start != null) {
            sug = Clashes.suggest(dates, start, minutes, busy).map(t -> new Suggestion(Views.hhmm(Schedule.start(dates.get(0), t)),
                    Labels.time(t) + " is free on " + (dates.size() == 1 ? "that day" : "every date"))).orElse(null);
        }
        return new ClashCheck(clashes, sug);
    }

    static List<ClashView> clashViews(List<Clash> cs) {
        return cs.stream().map(c -> new ClashView(c.date(), c.label(), c.with(), c.kind().name())).toList();
    }

    static ApiException clash(ClashCheck c) {
        Clash first = c.clashes().get(0);
        String msg = first.label() + " clashes with " + first.with() + "."
                + (c.clashes().size() > 1 ? " " + (c.clashes().size() - 1) + " more " + (c.clashes().size() == 2 ? "date clashes" : "dates clash") + "." : "")
                + " Pick another time, or schedule anyway.";
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("clashes", clashViews(c.clashes()));
        extra.put("suggestion", c.suggestion());
        return new ApiException(HttpStatus.CONFLICT, "clash", msg, null, extra);
    }

    /** The drawer asks as she types, so a half-filled form is an answer (200 with {@code problems}), not an error; only Schedule shows them. */
    public Preview preview(CurrentUser cu, ScheduleIn in) {
        Plan p;
        try {
            p = plan(cu, in, false);
        } catch (ApiException e) {
            if (e.status() != HttpStatus.BAD_REQUEST || !"invalid".equals(e.code())) throw e;
            Map<String, String> problems = e.fields() == null || e.fields().isEmpty() ? Map.of("form", e.getMessage()) : e.fields();
            return new Preview(List.of(), 0, null, "Schedule class", List.of(), null, problems);
        }
        ClashCheck c = check(p.hostId(), p.course().course().id(), p.wanted(), p.dates(), p.start(), p.minutes(), Set.of(), p.mode() == Series.Mode.GOOGLE_MEET);
        int n = p.dates().size();
        return new Preview(p.dates(), n, Labels.until(p.dates().get(n - 1), n), n == 1 ? "Schedule class" : "Schedule " + n + " classes",
                clashViews(c.clashes()), c.suggestion(), Map.of());
    }

    // ------------------------------------------------------------------ schedule

    String description(String note) {
        String portal = "";
        try {
            portal = peers.portal();
        } catch (RuntimeException ignored) { }
        return (note == null ? "" : note + "\n\n") + "Students join from the ODeL portal: " + portal + "/live-classes";
    }

    public Scheduled schedule(CurrentUser cu, ScheduleIn in) {
        Plan p = plan(cu, in, true);
        if (!Boolean.TRUE.equals(in.allowClash())) {
            ClashCheck c = check(p.hostId(), p.course().course().id(), p.wanted(), p.dates(), p.start(), p.minutes(), Set.of(), p.mode() == Series.Mode.GOOGLE_MEET);
            if (!c.clashes().isEmpty()) throw clash(c);
        }
        MeetingProvider.Created created = null;
        String linkError = null;
        if (p.mode() == Series.Mode.GOOGLE_MEET) {
            String token = google.accessToken(p.hostId());   // 409 google_not_connected / google_reconnect before anything is saved
            Wanted first = p.wanted().get(0);
            try {
                created = provider.create(token, new MeetingProvider.Meeting(p.course().course().code() + " · " + p.title(), description(p.note()),
                        first.start(), first.end(), p.dates().size()));
            } catch (ProviderException e) {
                log.warn("Meet link not created for {}: {}", p.course().course().code(), e.getMessage());
                linkError = "Google did not create the Meet link. Try again, or paste a meeting link.";
            }
        }
        final MeetingProvider.Created made = created;
        final String err = linkError;
        Instant now = clock.now();
        String by = access.actor(cu).name();
        Series s = new Series();
        s.setId(UUID.randomUUID());
        s.setCourseId(p.course().course().id());
        s.setCourseCode(p.course().course().code());
        s.setCourseTitle(p.course().course().title());
        s.setSemesterId(p.sem().id());
        s.setSessionId(p.sem().sessionId());
        s.setHostUserId(p.hostId());
        s.setHostName(p.hostName());
        s.setMode(p.mode());
        s.setRecurring(p.dates().size() > 1);
        s.setNotifyStudents(in.notifyStudents() == null || in.notifyStudents());
        if (p.mode() == Series.Mode.LINK) {
            s.setJoinUrl(p.url());
            s.setLinkProvider(p.linkProvider());
            s.setLinkStatus(Series.LinkStatus.READY);
        } else if (made != null) {
            s.setJoinUrl(made.joinUrl());
            s.setEventId(made.eventId());
            s.setMeetingCode(made.meetingCode());
            s.setSpaceName(made.spaceName());
            s.setAccessType(made.access());
            s.setLinkProvider(Series.Provider.GOOGLE_MEET);
            s.setLinkStatus(Series.LinkStatus.READY);
        } else {
            s.setLinkStatus(Series.LinkStatus.FAILED);
            s.setLinkError(err);
        }
        s.setCreatedBy(cu.userId());
        s.setCreatedByName(by);
        s.setCreatedAt(now);
        s.setUpdatedAt(now);
        List<LiveClass> list = new ArrayList<>();
        int n = 1;
        for (Wanted w : p.wanted()) {
            LiveClass c = new LiveClass();
            c.setId(UUID.randomUUID());
            c.setSeriesId(s.getId());
            c.setNumber(n++);
            c.setCourseId(s.getCourseId());
            c.setCourseCode(s.getCourseCode());
            c.setCourseTitle(s.getCourseTitle());
            c.setSemesterId(s.getSemesterId());
            c.setHostUserId(p.hostId());
            c.setTitle(p.title());
            c.setNote(p.note());
            c.setStartsAt(w.start());
            c.setEndsAt(w.end());
            c.setDurationMinutes(p.minutes());
            c.setOriginalStartsAt(w.start());
            c.setStatus(LiveClass.Status.SCHEDULED);
            c.setAttendanceStatus(LiveClass.AttendanceStatus.NONE);
            c.setRecordingStatus(LiveClass.RecordingStatus.NONE);
            Reminders.skipPassed(c, now);
            c.setCreatedAt(now);
            c.setUpdatedAt(now);
            list.add(c);
        }
        tx.executeWithoutResult(st -> {
            series.save(s);
            classes.saveAll(list);
            log(cu, "LIVE_CLASS_SCHEDULED", s.getId(), s.getCourseCode() + ": \"" + p.title() + "\" " + Labels.when(list.get(0).getStartsAt(), list.get(0).getEndsAt())
                    + (list.size() > 1 ? ", weekly to " + Labels.day(p.dates().get(p.dates().size() - 1)) + " (" + list.size() + " classes)" : "")
                    + " · " + (p.mode() == Series.Mode.LINK ? Views.providerName(p.linkProvider()) + " link" : made != null ? "Meet link created" : "Meet link failed"));
        });
        int told = s.ready() && s.isNotifyStudents() ? tellNew(list) : 0;
        String msg = (list.size() == 1 ? "Class scheduled" : list.size() + " classes scheduled")
                + (s.ready() ? (s.isNotifyStudents() ? " · " + told + (told == 1 ? " student told" : " students told") : "")
                : " · The classes are saved but Google did not create the Meet link. Try again, or paste a meeting link.");
        List<ClassView> views = list.stream().map(c -> view(cu, classes.findInTenant(c.getId()).orElse(c), null)).toList();
        return new Scheduled(new SeriesView(s.getId(), s.getMode().name(), Views.modeLabel(s, true), s.getLinkStatus().name(), s.getJoinUrl(),
                list.size(), p.dates().get(p.dates().size() - 1)), views, msg);
    }

    /** "New class" to the students for classes never told about; marks them told. */
    int tellNew(List<LiveClass> list) {
        List<LiveClass> untold = list.stream().filter(c -> c.getToldAt() == null && !c.cancelled() && !c.ended(clock.now())).toList();
        if (untold.isEmpty()) return 0;
        LiveClass first = untold.get(0);
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("count", untold.size());
        extra.put("repeat", untold.size() == 1 ? "" : "Weekly until " + Labels.day(Labels.date(untold.get(untold.size() - 1).getStartsAt())) + " · " + untold.size() + " classes. ");
        int told = notifier.toStudents(first, "live.class_new", extra);
        markTold(untold, told);
        return told;
    }

    void markTold(List<LiveClass> list, int told) {
        Instant now = clock.now();
        tx.executeWithoutResult(st -> {
            for (LiveClass c : list) {
                LiveClass x = classes.findInTenant(c.getId()).orElse(null);
                if (x == null) continue;
                x.setToldAt(now);
                x.setToldCount(told);
                Reminders.skipPassed(x, now);
                x.setUpdatedAt(now);
            }
        });
    }

    // ------------------------------------------------------------------ list and page

    public ClassList list(CurrentUser cu, String tab, UUID courseId, UUID semesterId) {
        access.requireStaff(cu);
        SemesterItem sem = directory.require(semesterId);
        Map<UUID, TaughtCourse> visible = new LinkedHashMap<>();
        for (TaughtCourse t : directory.courses(sem)) if (access.sees(cu, t) && (courseId == null || t.course().id().equals(courseId))) visible.put(t.course().id(), t);
        if (visible.isEmpty()) return new ClassList(List.of(), new Counts(0, 0), subtitle(sem));
        Instant now = clock.now();
        List<LiveClass> all = classes.forCourses(sem.id(), visible.keySet());
        Map<UUID, Series> ss = series.inTenant(all.stream().map(LiveClass::getSeriesId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Series::getId, x -> x));
        Map<UUID, Long> perSeries = all.stream().collect(Collectors.groupingBy(LiveClass::getSeriesId, Collectors.counting()));
        List<LiveClass> upcoming = all.stream().filter(c -> c.getEndsAt().isAfter(now)).sorted(Comparator.comparing(LiveClass::getStartsAt)).toList();
        List<LiveClass> past = all.stream().filter(c -> !c.getEndsAt().isAfter(now) && !c.cancelled())
                .sorted(Comparator.comparing(LiveClass::getStartsAt).reversed()).toList();
        List<LiveClass> shown = "past".equalsIgnoreCase(tab) ? past : upcoming;
        Map<UUID, Integer> counts = new HashMap<>();
        List<ClassView> items = shown.stream().map(c -> {
            TaughtCourse t = visible.get(c.getCourseId());
            int n = counts.computeIfAbsent(c.getCourseId(), k -> students(k, sem.id()));
            return views.staff(c, ss.get(c.getSeriesId()), perSeries.get(c.getSeriesId()).intValue(), n, access.canEdit(cu, t), null);
        }).toList();
        return new ClassList(items, new Counts(upcoming.size(), past.size()), subtitle(sem));
    }

    String subtitle(SemesterItem sem) {
        String signIn = "GOOGLE";
        try {
            signIn = peers.tenant().staffSignIn();
        } catch (RuntimeException ignored) { }
        return Directory.semesterLabel(sem) + " · " + ("GOOGLE".equals(signIn) || signIn == null
                ? "classes run on Google Meet; links are created for you" : "classes run on the meeting links you paste (Teams, Zoom or other)");
    }

    public ClassView get(CurrentUser cu, UUID id) {
        LiveClass c = liveClass(id);
        access.level(cu, courseOf(c));
        return view(cu, c, null);
    }

    public StartOut start(CurrentUser cu, UUID id) {
        LiveClass c = liveClass(id);
        access.edit(cu, courseOf(c));
        Series s = seriesOf(c);
        if (c.cancelled()) throw new ApiException(HttpStatus.CONFLICT, "cancelled", "This class is cancelled. Put it back on first.");
        if (c.ended(clock.now())) throw new ApiException(HttpStatus.CONFLICT, "class_ended", "This class has ended.");
        if (!s.ready()) throw new ApiException(HttpStatus.CONFLICT, "no_link", "This class has no meeting link yet. Try again, or paste a meeting link.");
        return new StartOut(s.getJoinUrl());
    }

    // ------------------------------------------------------------------ edit, move, cancel, put back

    enum Scope { THIS, THIS_AND_LATER }

    static Scope scope(String s) {
        try {
            return s == null ? Scope.THIS : Scope.valueOf(s.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("invalid", "Choose this class, or this and the later classes.");
        }
    }

    /** The class and, for THIS_AND_LATER, the later classes of its series that have not ended and are not cancelled. */
    List<LiveClass> affected(LiveClass c, Scope scope, boolean includeCancelled) {
        Instant now = clock.now();
        if (scope == Scope.THIS) return List.of(c);
        return classes.inSeries(c.getSeriesId()).stream().filter(x -> x.getNumber() >= c.getNumber() && x.getEndsAt().isAfter(now)
                && (includeCancelled || !x.cancelled())).toList();
    }

    Occurrence occurrence(Series s, LiveClass c) {
        return new Occurrence(s.getEventId(), s.isRecurring(), c.getOriginalStartsAt());
    }

    boolean onGoogle(Series s) {
        return s.getMode() == Series.Mode.GOOGLE_MEET && s.getEventId() != null;
    }

    static ApiException googleDown(ProviderException e) {
        return new ApiException(HttpStatus.BAD_GATEWAY, "google_unavailable", "Google Calendar did not take the change, so nothing was changed. Try again in a few minutes.");
    }

    public ClassView edit(CurrentUser cu, UUID id, EditIn in) {
        LiveClass c = liveClass(id);
        access.edit(cu, courseOf(c));
        Series s = seriesOf(c);
        Scope scope = scope(in == null ? null : in.scope());
        Map<String, String> f = new LinkedHashMap<>();
        String title = in == null || in.title() == null ? c.getTitle() : in.title().trim();
        if (title.isEmpty()) f.put("title", "Give the class a title students will recognise.");
        else if (title.length() > 120) f.put("title", "Keep the title to 120 characters.");
        String note = in == null || in.note() == null ? c.getNote() : in.note().isBlank() ? null : in.note().trim();
        if (note != null && note.length() > 500) f.put("note", "Keep the note to 500 characters.");
        if (!f.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", f.values().iterator().next(), f);
        List<LiveClass> list = affected(c, scope, true);
        if (onGoogle(s)) {
            String token = google.accessToken(s.getHostUserId());
            try {
                for (LiveClass x : list) provider.update(token, occurrence(s, x), x.getStartsAt(), x.getEndsAt(), x.getCourseCode() + " · " + title, description(note));
            } catch (ProviderException e) {
                throw googleDown(e);
            }
        }
        Instant now = clock.now();
        tx.executeWithoutResult(st -> {
            for (LiveClass x : list) {
                LiveClass y = liveClass(x.getId());
                y.setTitle(title);
                y.setNote(note);
                y.setUpdatedAt(now);
            }
            log(cu, "LIVE_CLASS_EDITED", c.getId(), c.getCourseCode() + ": " + (list.size() == 1 ? "class of " + Labels.at(c.getStartsAt()) : list.size() + " classes")
                    + " now \"" + title + "\"");
        });
        if (in != null && Boolean.TRUE.equals(in.notifyStudents()) && !c.cancelled()) {
            LiveClass fresh = liveClass(c.getId());
            notifier.toStudents(fresh, "live.class_updated", Map.of("count", list.size()));
        }
        return view(cu, liveClass(c.getId()), "Saved");
    }

    public Changed move(CurrentUser cu, UUID id, MoveIn in) {
        LiveClass c = liveClass(id);
        TaughtCourse t = courseOf(c);
        access.edit(cu, t);
        Series s = seriesOf(c);
        Instant now = clock.now();
        if (c.cancelled()) throw new ApiException(HttpStatus.CONFLICT, "cancelled", "This class is cancelled. Put it back on before moving it.");
        if (!c.getEndsAt().isAfter(now)) throw new ApiException(HttpStatus.CONFLICT, "class_ended", "This class has ended and cannot be moved.");
        if (in == null) throw ApiException.badRequest("invalid", "Choose the new date and time.");
        Scope scope = scope(in.scope());
        Map<String, String> f = new LinkedHashMap<>();
        LocalTime start = in.startTime() == null ? c.getStartsAt().atZone(Labels.LAGOS).toLocalTime() : parseTime(in.startTime());
        if (start == null) f.put("startTime", "Choose a start time.");
        int minutes = in.durationMinutes() == null ? c.getDurationMinutes() : in.durationMinutes();
        if (minutes < Schedule.MIN_MINUTES || minutes > Schedule.MAX_MINUTES) f.put("durationMinutes", "A class lasts between 15 minutes and 4 hours.");
        DayOfWeek day = null;
        if (scope == Scope.THIS && in.date() == null) f.put("date", "Choose the new date.");
        if (scope == Scope.THIS_AND_LATER) {
            try {
                day = DayOfWeek.valueOf(in.weekday() == null ? "" : in.weekday().trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                f.put("weekday", "Choose the day of the week the classes move to.");
            }
        }
        String message = in.message() == null || in.message().isBlank() ? null : in.message().trim();
        if (message != null && message.length() > 500) f.put("message", "Keep the message to 500 characters.");
        if (!f.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", f.values().iterator().next(), f);
        List<LiveClass> list = affected(c, scope, false);
        final DayOfWeek toDay = day;
        SemesterItem sem = directory.semester(c.getSemesterId());
        List<Wanted> wanted = new ArrayList<>();
        List<LocalDate> dates = new ArrayList<>();
        for (LiveClass x : list) {
            LocalDate d = scope == Scope.THIS ? in.date() : Schedule.sameWeek(Labels.date(x.getStartsAt()), toDay);
            Instant a = Schedule.start(d, start);
            if (a.isBefore(now)) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "That time has passed. Choose a later date or time.",
                    Map.of(scope == Scope.THIS ? "date" : "weekday", "That time has passed. Choose a later date or time."));
            if (sem.endsOn() != null && d.isAfter(sem.endsOn())) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid",
                    "The semester ends " + Labels.day(sem.endsOn()) + ". Choose an earlier date.", Map.of("date", "The semester ends " + Labels.day(sem.endsOn()) + "."));
            wanted.add(new Wanted(a, a.plusSeconds(minutes * 60L)));
            dates.add(d);
        }
        if (!Boolean.TRUE.equals(in.allowClash())) {
            ClashCheck cc = check(s.getHostUserId(), c.getCourseId(), wanted, dates, start, minutes, list.stream().map(LiveClass::getId).collect(Collectors.toSet()), true);
            if (!cc.clashes().isEmpty()) throw clash(cc);
        }
        if (onGoogle(s)) {
            String token = google.accessToken(s.getHostUserId());
            try {
                for (int i = 0; i < list.size(); i++) {
                    LiveClass x = list.get(i);
                    provider.update(token, occurrence(s, x), wanted.get(i).start(), wanted.get(i).end(), null, null);
                }
            } catch (ProviderException e) {
                throw googleDown(e);
            }
        }
        LiveClass before = c;
        tx.executeWithoutResult(st -> {
            for (int i = 0; i < list.size(); i++) {
                LiveClass y = liveClass(list.get(i).getId());
                y.setMovedFrom(y.getStartsAt());
                y.setMovedAt(now);
                y.setMoveMessage(message);
                y.setStartsAt(wanted.get(i).start());
                y.setEndsAt(wanted.get(i).end());
                y.setDurationMinutes(minutes);
                y.setReminderDayAt(null);
                y.setReminderSoonAt(null);
                y.setReminderDaySkipped(false);
                y.setReminderSoonSkipped(false);
                Reminders.skipPassed(y, now);
                y.setUpdatedAt(now);
            }
            log(cu, "LIVE_CLASS_MOVED", c.getId(), c.getCourseCode() + ": " + (list.size() == 1 ? "class of " + Labels.at(before.getStartsAt()) + " moved to "
                    + Labels.at(wanted.get(0).start()) : list.size() + " classes moved to " + toDay.getDisplayName(java.time.format.TextStyle.FULL, Locale.UK)
                    + "s " + Labels.time(start)) + (message == null ? "" : " · \"" + message + "\""));
        });
        int told = 0;
        if (s.ready()) {
            LiveClass first = liveClass(list.get(0).getId());
            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("from", Labels.at(before.getStartsAt()));
            extra.put("message", message == null ? "" : message);
            extra.put("later", list.size() > 1 ? " The " + (list.size() - 1) + " later " + (list.size() == 2 ? "class moves" : "classes move") + " to "
                    + toDay.getDisplayName(java.time.format.TextStyle.FULL, Locale.UK) + "s too." : "");
            told = notifier.toStudents(first, "live.class_moved", extra);
            markTold(list, told);
        }
        List<ClassView> out = list.stream().map(x -> view(cu, liveClass(x.getId()), null)).toList();
        return new Changed(out, (list.size() == 1 ? "Class moved" : list.size() + " classes moved") + " · " + told + (told == 1 ? " student told" : " students told"));
    }

    public Changed cancel(CurrentUser cu, UUID id, CancelIn in) {
        LiveClass c = liveClass(id);
        access.edit(cu, courseOf(c));
        Series s = seriesOf(c);
        Instant now = clock.now();
        if (c.cancelled()) throw new ApiException(HttpStatus.CONFLICT, "cancelled", "This class is already cancelled.");
        if (!c.getEndsAt().isAfter(now)) throw new ApiException(HttpStatus.CONFLICT, "class_ended", "This class has ended and cannot be cancelled.");
        String message = in == null || in.message() == null ? "" : in.message().trim();
        if (message.isEmpty() || message.length() > 500) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid",
                "Tell students why the class is cancelled (up to 500 characters).", Map.of("message", "Tell students why the class is cancelled (up to 500 characters)."));
        Scope scope = scope(in.scope());
        List<LiveClass> list = affected(c, scope, false);
        if (onGoogle(s)) {
            String token = google.accessToken(s.getHostUserId());
            try {
                for (LiveClass x : list) provider.setCancelled(token, occurrence(s, x), true);
            } catch (ProviderException e) {
                throw googleDown(e);
            }
        }
        String by = access.actor(cu).name();
        tx.executeWithoutResult(st -> {
            for (LiveClass x : list) {
                LiveClass y = liveClass(x.getId());
                y.setStatus(LiveClass.Status.CANCELLED);
                y.setCancelledAt(now);
                y.setCancelledByName(by);
                y.setCancelMessage(message);
                y.setUpdatedAt(now);
            }
            log(cu, "LIVE_CLASS_CANCELLED", c.getId(), c.getCourseCode() + ": " + (list.size() == 1 ? "class of " + Labels.at(c.getStartsAt()) : list.size() + " classes from "
                    + Labels.at(c.getStartsAt())) + " cancelled · \"" + message + "\"");
        });
        int told = 0;
        boolean everTold = list.stream().anyMatch(x -> x.getToldAt() != null);
        if (s.ready() && everTold) {
            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("message", message);
            extra.put("by", by);
            extra.put("later", list.size() > 1 ? " The " + (list.size() - 1) + " later " + (list.size() == 2 ? "class is" : "classes are") + " cancelled too." : "");
            told = notifier.toStudents(liveClass(c.getId()), "live.class_cancelled", extra);
            markTold(list, told);
        }
        List<ClassView> out = list.stream().map(x -> view(cu, liveClass(x.getId()), null)).toList();
        return new Changed(out, (list.size() == 1 ? "Class cancelled" : list.size() + " classes cancelled") + " · " + told + (told == 1 ? " student told" : " students told"));
    }

    public ClassView restore(CurrentUser cu, UUID id) {
        LiveClass c = liveClass(id);
        access.edit(cu, courseOf(c));
        Series s = seriesOf(c);
        Instant now = clock.now();
        if (!c.cancelled()) throw new ApiException(HttpStatus.CONFLICT, "not_cancelled", "This class is not cancelled.");
        if (!c.getEndsAt().isAfter(now)) throw new ApiException(HttpStatus.CONFLICT, "class_ended", "This class would have ended already. Schedule a new one.");
        if (onGoogle(s)) {
            try {
                provider.setCancelled(google.accessToken(s.getHostUserId()), occurrence(s, c), false);
            } catch (ProviderException e) {
                throw googleDown(e);
            }
        }
        tx.executeWithoutResult(st -> {
            LiveClass y = liveClass(c.getId());
            y.setStatus(LiveClass.Status.SCHEDULED);
            y.setCancelledAt(null);
            y.setCancelledByName(null);
            y.setCancelMessage(null);
            y.setReminderDayAt(null);
            y.setReminderSoonAt(null);
            y.setReminderDaySkipped(false);
            y.setReminderSoonSkipped(false);
            Reminders.skipPassed(y, now);
            y.setUpdatedAt(now);
            log(cu, "LIVE_CLASS_RESTORED", c.getId(), c.getCourseCode() + ": class of " + Labels.at(c.getStartsAt()) + " put back on");
        });
        int told = s.ready() ? notifier.toStudents(liveClass(c.getId()), "live.class_restored", Map.of()) : 0;
        if (s.ready()) markTold(List.of(c), told);
        return view(cu, liveClass(c.getId()), "Class back on · " + told + (told == 1 ? " student told" : " students told"));
    }

    // ------------------------------------------------------------------ the meeting link

    public ClassView retryLink(CurrentUser cu, UUID id) {
        LiveClass c = liveClass(id);
        access.edit(cu, courseOf(c));
        Series s = seriesOf(c);
        if (s.ready()) return view(cu, c, "The meeting link is ready");
        Instant now = clock.now();
        List<LiveClass> rest = classes.inSeries(s.getId()).stream().filter(x -> x.getEndsAt().isAfter(now)).toList();
        if (rest.isEmpty()) throw new ApiException(HttpStatus.CONFLICT, "class_ended", "The classes of this series have ended.");
        String token = google.accessToken(s.getHostUserId());
        LiveClass first = rest.get(0);
        MeetingProvider.Created made;
        List<Instant> originals = new ArrayList<>();
        for (int i = 0; i < rest.size(); i++) originals.add(first.getStartsAt().plus(Duration.ofDays(7L * i)));
        try {
            made = provider.create(token, new MeetingProvider.Meeting(s.getCourseCode() + " · " + first.getTitle(), description(first.getNote()),
                    first.getStartsAt(), first.getEndsAt(), rest.size()));
            boolean recurring = rest.size() > 1;
            for (int i = 0; i < rest.size(); i++) {
                LiveClass x = rest.get(i);
                Occurrence o = new Occurrence(made.eventId(), recurring, originals.get(i));
                if (!x.getStartsAt().equals(originals.get(i)) || x.getDurationMinutes() != first.getDurationMinutes()) {
                    provider.update(token, o, x.getStartsAt(), x.getEndsAt(), null, null);
                }
                if (x.cancelled()) provider.setCancelled(token, o, true);
            }
        } catch (ProviderException e) {
            tx.executeWithoutResult(st -> {
                Series y = series.findInTenant(s.getId()).orElseThrow();
                y.setLinkError("Google did not create the Meet link again. Try later, or paste a meeting link.");
                y.setUpdatedAt(now);
            });
            throw new ApiException(HttpStatus.BAD_GATEWAY, "link_failed", "Google did not create the Meet link again. Try later, or paste a meeting link.");
        }
        tx.executeWithoutResult(st -> {
            Series y = series.findInTenant(s.getId()).orElseThrow();
            y.setEventId(made.eventId());
            y.setJoinUrl(made.joinUrl());
            y.setMeetingCode(made.meetingCode());
            y.setSpaceName(made.spaceName());
            y.setAccessType(made.access());
            y.setLinkProvider(Series.Provider.GOOGLE_MEET);
            y.setLinkStatus(Series.LinkStatus.READY);
            y.setLinkError(null);
            y.setRecurring(rest.size() > 1);
            y.setUpdatedAt(now);
            for (int i = 0; i < rest.size(); i++) liveClass(rest.get(i).getId()).setOriginalStartsAt(originals.get(i));
            log(cu, "LIVE_LINK_CHANGED", s.getId(), s.getCourseCode() + ": Meet link created on a second try");
        });
        int told = s.isNotifyStudents() ? tellNew(rest.stream().map(x -> liveClass(x.getId())).toList()) : 0;
        return view(cu, liveClass(c.getId()), "Meet link created" + (told > 0 ? " · " + told + " students told" : ""));
    }

    public ClassView pasteLink(CurrentUser cu, UUID id, LinkIn in) {
        LiveClass c = liveClass(id);
        access.edit(cu, courseOf(c));
        Series s = seriesOf(c);
        String url = in == null || in.meetingUrl() == null ? null : in.meetingUrl().trim();
        if (!validUrl(url)) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Paste the full meeting link, starting with https://",
                Map.of("meetingUrl", "Paste the full meeting link, starting with https:// (Teams, Zoom, Meet or other)."));
        Instant now = clock.now();
        tx.executeWithoutResult(st -> {
            Series y = series.findInTenant(s.getId()).orElseThrow();
            y.setMode(Series.Mode.LINK);
            y.setJoinUrl(url);
            y.setLinkProvider(providerOf(url));
            y.setLinkStatus(Series.LinkStatus.READY);
            y.setLinkError(null);
            y.setUpdatedAt(now);
            log(cu, "LIVE_LINK_CHANGED", s.getId(), s.getCourseCode() + ": " + Views.providerName(y.getLinkProvider()) + " link pasted for the series");
        });
        int told = s.isNotifyStudents() ? tellNew(classes.inSeries(s.getId())) : 0;
        return view(cu, liveClass(c.getId()), "Meeting link saved" + (told > 0 ? " · " + told + " students told" : ""));
    }

    public boolean isLecturerOrAdmin(CurrentUser cu) {
        return cu.activeRole() == Role.LECTURER || cu.activeRole() == Role.ODEL_ADMIN;
    }
}
