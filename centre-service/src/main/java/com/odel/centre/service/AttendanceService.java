package com.odel.centre.service;

import com.odel.centre.client.PeerClient;
import com.odel.centre.config.CentreProperties;
import com.odel.centre.dto.CentreDtos.*;
import com.odel.centre.dto.PeerDtos.*;
import com.odel.centre.entity.*;
import com.odel.centre.entity.SessionStudent.Mark;
import com.odel.centre.entity.SessionStudent.Source;
import com.odel.centre.repository.*;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.tenancy.TenantContext;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Attendance at an in-person session: the register (CD-06) with the "some not marked" question (CD-06d), offline batches sent later
 * (CD-06b, idempotent), corrections with a reason once saved (CD-05d), the rotating check-in QR (CD-06c/f/g) and the student's
 * check-in by scan or typed code (CI-01 … CI-04). Also the feed of marks for reporting-service.
 */
@Service
public class AttendanceService {
    private final SessionRepository sessions;
    private final SessionStudentRepository students;
    private final AttendanceCorrectionRepository corrections;
    private final OfflineBatchRepository batches;
    private final CheckInRefusalRepository refusals;
    private final SessionService sessionService;
    private final Directory directory;
    private final PeerClient peers;
    private final AuditService audit;
    private final CentreProperties props;
    private final Clock clock;
    /** Wrong typed codes per student (tenant|user → times), five in ten minutes then 429. One instance per service. */
    private final ConcurrentHashMap<String, Deque<Instant>> wrongCodes = new ConcurrentHashMap<>();

    public AttendanceService(SessionRepository sessions, SessionStudentRepository students, AttendanceCorrectionRepository corrections,
                             OfflineBatchRepository batches, CheckInRefusalRepository refusals, SessionService sessionService, Directory directory,
                             PeerClient peers, AuditService audit, CentreProperties props, Clock clock) {
        this.sessions = sessions;
        this.students = students;
        this.corrections = corrections;
        this.batches = batches;
        this.refusals = refusals;
        this.sessionService = sessionService;
        this.directory = directory;
        this.peers = peers;
        this.audit = audit;
        this.props = props;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ the register (CD-06, CD-05d, CD-06e)

    @Transactional(readOnly = true)
    public Map<String, Object> attendance(CentreSession s) {
        Instant now = clock.instant();
        List<SessionStudent> list = students.forSession(s.getId());
        AttendanceRules.Counts c = AttendanceRules.counts(list);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("session", sessionService.view(s, list, now));
        out.put("counts", Map.of("present", c.present(), "late", c.late(), "absent", c.absent(), "notMarked", c.notMarked(), "expected", list.size()));
        out.put("items", list.stream().map(AttendanceService::row).toList());
        out.put("corrections", corrections.forSession(s.getId()).stream().map(k -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("studentId", k.getStudentId());
            m.put("fullName", k.getFullName());
            m.put("from", k.getFromMark());
            m.put("to", k.getToMark());
            m.put("reason", k.getReason());
            m.put("by", k.getByName());
            m.put("at", k.getAt());
            m.put("atLabel", Labels.at(k.getAt()));
            return m;
        }).toList());
        out.put("refused", refusals.forSession(s.getId()).stream().limit(50).map(AttendanceService::refusal).toList());
        return out;
    }

    static Map<String, Object> row(SessionStudent x) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("studentId", x.getStudentId());
        m.put("fullName", x.getFullName());
        m.put("matricNumber", x.getMatricNumber());
        m.put("mark", x.getMark() == null ? null : x.getMark().name());
        m.put("source", x.getSource() == null ? null : x.getSource().name());
        m.put("markedAt", x.getMarkedAt());
        m.put("markedBy", x.getMarkedBy());
        m.put("scriptCollected", x.isScriptCollected());
        return m;
    }

    static Map<String, Object> refusal(CheckInRefusal r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", r.getFullName());
        m.put("matricNumber", r.getMatricNumber());
        m.put("reason", r.getReason());
        m.put("label", "Not on this session's list");
        m.put("at", r.getAt());
        return m;
    }

    @Transactional
    public Map<String, Object> save(CentreSession s, SaveIn in, AuditService.Actor actor) {
        Instant now = clock.instant();
        if (s.cancelled()) throw SessionService.closed(s);
        if (s.saved()) throw new ApiException(HttpStatus.CONFLICT, "already_saved", "This register was saved at " + Labels.time(s.getSavedAt())
                + ". Use Correct attendance to change a mark, with a reason.");
        if (AttendanceRules.tooEarly(now, s.getStartsAt())) throw new ApiException(HttpStatus.CONFLICT, "not_started",
                "You can mark the register from an hour before " + s.displayTitle() + " starts (" + Labels.at(s.getStartsAt()) + ").");
        String notMarked = in == null || in.notMarked() == null ? "ASK" : in.notMarked().trim().toUpperCase(Locale.ROOT);
        if (!Set.of("ASK", "ABSENT", "LEAVE").contains(notMarked)) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Check the request.",
                Map.of("notMarked", "Use ASK, ABSENT or LEAVE."));
        List<SessionStudent> list = students.forSession(s.getId());
        Map<UUID, SessionStudent> byId = new HashMap<>();
        for (SessionStudent x : list) byId.put(x.getStudentId(), x);
        for (MarkIn m : in == null || in.marks() == null ? List.<MarkIn>of() : in.marks()) {
            SessionStudent x = onList(s, byId, m.studentId());
            Mark mark = AttendanceRules.parse(m.mark());
            if (mark != x.getMark()) {
                x.setMark(mark);
                x.setSource(mark == null ? null : Source.TICK);
                x.setMarkedAt(mark == null ? null : now);
                x.setMarkedBy(mark == null ? null : actor.name());
            }
            if (m.scriptCollected() != null) x.setScriptCollected(m.scriptCollected());
        }
        List<SessionStudent> missing = list.stream().filter(x -> x.getMark() == null).toList();
        if (!missing.isEmpty() && notMarked.equals("ASK")) {
            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("notMarked", missing.size());
            extra.put("names", missing.stream().limit(50).map(SessionStudent::getFullName).toList());
            throw new ApiException(HttpStatus.CONFLICT, "some_not_marked", missing.size() + (missing.size() == 1 ? " student is" : " students are")
                    + " not marked. Mark them absent, or go back and mark them.", null, extra);
        }
        if (notMarked.equals("ABSENT")) for (SessionStudent x : missing) {
            x.setMark(Mark.ABSENT);
            x.setSource(Source.TICK);
            x.setMarkedAt(now);
            x.setMarkedBy(actor.name());
        }
        students.saveAll(list);
        s.setSavedAt(now);
        s.setSavedBy(actor.name());
        s.setCheckInOpen(false);
        if (s.getCheckInOpenedAt() != null && s.getCheckInClosedAt() == null) s.setCheckInClosedAt(now);
        s.setUpdatedAt(now);
        sessions.saveAndFlush(s);
        AttendanceRules.Counts c = AttendanceRules.counts(list);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "CENTRE_ATTENDANCE_SAVED", "CENTRE_SESSION", s.getId(),
                s.displayTitle() + " · " + Labels.at(s.getStartsAt()) + ": present " + c.present() + ", late " + c.late() + ", absent " + c.absent()
                        + ", not marked " + c.notMarked() + " of " + list.size(), null, null));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("session", sessionService.view(s, list, now));
        out.put("message", "Attendance saved · " + c.attended() + " of " + list.size() + " present");
        return out;
    }

    private SessionStudent onList(CentreSession s, Map<UUID, SessionStudent> byId, UUID studentId) {
        if (studentId == null) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Check the marks.", Map.of("studentId", "Each mark needs a student."));
        SessionStudent x = byId.get(studentId);
        if (x != null) return x;
        StudentRef r = peers.roster().stream().filter(p -> p.id().equals(studentId)).findFirst().orElse(null);
        if (r != null && !s.getCentreId().equals(r.centreId())) throw CentreStudents.notHere(r, s.getCentreName());
        throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", (r == null ? "That student" : r.fullName()) + " is not on this session's list.",
                Map.of("studentId", "Only students registered for " + s.getCourseCode() + " at " + s.getCentreName() + " are on the list."));
    }

    /** CD-06b: ticks made with no internet, sent when back. The same batch id sent again returns the first answer. */
    @Transactional
    public Map<String, Object> offline(CentreSession s, OfflineIn in, AuditService.Actor actor) {
        Instant now = clock.instant();
        if (in == null || in.batchId() == null) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Check the request.",
                Map.of("batchId", "Send the batch id the browser made when the marks were kept."));
        Optional<OfflineBatch> seen = batches.byBatchId(in.batchId());
        if (seen.isPresent()) {
            if (!seen.get().getSessionId().equals(s.getId())) throw new ApiException(HttpStatus.CONFLICT, "batch_reused",
                    "That batch was sent for another session. Make a new batch id.");
            return batchAnswer(seen.get());
        }
        if (s.cancelled()) throw SessionService.closed(s);
        List<SessionStudent> list = students.forSession(s.getId());
        Map<UUID, SessionStudent> byId = new HashMap<>();
        for (SessionStudent x : list) byId.put(x.getStudentId(), x);
        int applied = 0, ignored = 0;
        Instant floor = s.getStartsAt().minus(AttendanceRules.EARLY);
        for (OfflineMark m : in.marks() == null ? List.<OfflineMark>of() : in.marks()) {
            SessionStudent x = m.studentId() == null ? null : byId.get(m.studentId());
            Mark mark;
            try {
                mark = AttendanceRules.parse(m.mark());
            } catch (ApiException e) {
                mark = null;
            }
            if (x == null || mark == null) {
                ignored++;
                continue;
            }
            Instant at = AttendanceRules.clamp(m.markedAt(), floor, now);
            if (!AttendanceRules.offlineWins(x.getMark(), x.getMarkedAt(), s.saved(), at)) {
                ignored++;
                continue;
            }
            x.setMark(mark);
            x.setSource(Source.OFFLINE);
            x.setMarkedAt(at);
            x.setMarkedBy(actor.name());
            if (m.scriptCollected() != null) x.setScriptCollected(m.scriptCollected());
            applied++;
        }
        students.saveAll(list);
        if (Boolean.TRUE.equals(in.save()) && !s.saved()) {
            s.setSavedAt(now);
            s.setSavedBy(actor.name());
            s.setCheckInOpen(false);
        }
        s.setUpdatedAt(now);
        sessions.saveAndFlush(s);
        OfflineBatch b = new OfflineBatch();
        b.setId(UUID.randomUUID());
        b.setBatchId(in.batchId());
        b.setSessionId(s.getId());
        b.setApplied(applied);
        b.setIgnored(ignored);
        b.setReceivedAt(now);
        batches.saveAndFlush(b);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "CENTRE_ATTENDANCE_OFFLINE", "CENTRE_SESSION", s.getId(),
                s.displayTitle() + ": " + applied + " offline marks applied, " + ignored + " ignored", null, null));
        return batchAnswer(b);
    }

    static Map<String, Object> batchAnswer(OfflineBatch b) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("batchId", b.getBatchId());
        out.put("applied", b.getApplied());
        out.put("ignored", b.getIgnored());
        out.put("message", "Back online · attendance sent");
        return out;
    }

    /** CD-05d: a saved (or ended) register changes only with a reason, kept with who and when. */
    @Transactional
    public Map<String, Object> correct(CentreSession s, CorrectionIn in, AuditService.Actor actor) {
        Instant now = clock.instant();
        if (s.cancelled()) throw SessionService.closed(s);
        if (!s.saved() && !s.ended(now)) throw new ApiException(HttpStatus.CONFLICT, "not_saved",
                "The register is still open. Mark the student on the register and save it.");
        String reason = in == null || in.reason() == null ? "" : in.reason().trim();
        if (reason.isEmpty() || reason.length() > 500) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Say why the mark changes.",
                Map.of("reason", "Give a reason of up to 500 characters."));
        Mark mark = AttendanceRules.parse(in.mark());
        if (mark == null) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Check the mark.", Map.of("mark", "Use PRESENT, LATE or ABSENT."));
        Map<UUID, SessionStudent> byId = new HashMap<>();
        for (SessionStudent x : students.forSession(s.getId())) byId.put(x.getStudentId(), x);
        SessionStudent x = onList(s, byId, in.studentId());
        if (mark == x.getMark()) throw new ApiException(HttpStatus.CONFLICT, "no_change", x.getFullName() + " is already marked " + mark.name().toLowerCase(Locale.ROOT) + ".");
        String from = x.getMark() == null ? null : x.getMark().name();
        AttendanceCorrection k = new AttendanceCorrection();
        k.setId(UUID.randomUUID());
        k.setSessionId(s.getId());
        k.setStudentId(x.getStudentId());
        k.setFullName(x.getFullName());
        k.setFromMark(from);
        k.setToMark(mark.name());
        k.setReason(reason);
        k.setByName(actor.name());
        k.setAt(now);
        corrections.save(k);
        x.setMark(mark);
        x.setSource(Source.CORRECTION);
        x.setMarkedAt(now);
        x.setMarkedBy(actor.name());
        students.saveAndFlush(x);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "CENTRE_ATTENDANCE_CORRECTED", "CENTRE_SESSION", s.getId(),
                x.getFullName() + " · " + s.displayTitle() + ": " + (from == null ? "not marked" : from) + " → " + mark.name() + " (" + reason + ")",
                from == null ? null : Map.of("mark", from), Map.of("mark", mark.name(), "reason", reason)));
        return attendance(s);
    }

    // ------------------------------------------------------------------ check-in QR, staff (CD-06c, CD-06f, CD-06g)

    @Transactional
    public Map<String, Object> openCheckIn(CentreSession s, CheckInOpenIn in, AuditService.Actor actor) {
        Instant now = clock.instant();
        if (s.cancelled() || s.ended(now)) throw SessionService.closed(s);
        if (s.saved()) throw SessionService.closed(s);
        if (AttendanceRules.tooEarly(now, s.getStartsAt())) throw new ApiException(HttpStatus.CONFLICT, "too_early",
                "Check-in opens from an hour before " + s.displayTitle() + " starts (" + Labels.at(s.getStartsAt()) + ").");
        if (in != null && in.lateAfterMinutes() != null) {
            if (in.lateAfterMinutes() < 0 || in.lateAfterMinutes() > 180) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid",
                    "Check the late minute.", Map.of("lateAfterMinutes", "Give 0 to 180 minutes."));
            s.setLateAfterMinutes(in.lateAfterMinutes());
        }
        sessionService.refreshList(s);
        if (!s.isCheckInOpen()) {
            s.setCheckInOpen(true);
            s.setCheckInOpenedAt(now);
            s.setCheckInClosedAt(null);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "CENTRE_CHECK_IN_OPENED", "CENTRE_SESSION", s.getId(),
                    "Check-in opened for " + s.displayTitle() + " · " + Labels.at(s.getStartsAt()), null, null));
        }
        s.setUpdatedAt(now);
        sessions.saveAndFlush(s);
        return checkIn(s);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> checkIn(CentreSession s) {
        Instant now = clock.instant();
        List<SessionStudent> list = students.forSession(s.getId());
        AttendanceRules.Counts c = AttendanceRules.counts(list);
        Map<String, Object> out = new LinkedHashMap<>();
        boolean open = s.checkInOpenAt(now);
        out.put("open", open);
        if (open) {
            int secs = props.qrSeconds();
            long w = CheckInCodes.window(now, secs);
            String token = CheckInCodes.token(s.getQrKey(), s.getId(), w);
            String code = CheckInCodes.code(s.getQrKey(), s.getId(), w);
            Instant expires = CheckInCodes.windowEnds(w, secs);
            out.put("token", token);
            out.put("code", code);
            out.put("codeLabel", CheckInCodes.label(code));
            out.put("url", peers.portal() + "/check-in?t=" + token);
            out.put("expiresAt", expires);
            out.put("refreshInSeconds", Math.max(1, Duration.between(now, expires).toSeconds()));
            out.put("rotateSeconds", secs);
            out.put("closesAt", s.getEndsAt());
        } else if (s.getCheckInClosedAt() != null) {
            out.put("closedAt", s.getCheckInClosedAt());
        }
        out.put("lateAfterMinutes", s.getLateAfterMinutes());
        out.put("lateFrom", Labels.time(s.getStartsAt().plus(Duration.ofMinutes(s.getLateAfterMinutes()))));
        out.put("checkedIn", c.attended());
        out.put("expected", list.size());
        out.put("label", c.attended() + " of " + list.size() + " checked in");
        out.put("recent", list.stream().filter(x -> x.getSource() == Source.QR || x.getSource() == Source.CODE)
                .sorted(Comparator.comparing(SessionStudent::getMarkedAt).reversed()).limit(20).map(x -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("fullName", x.getFullName());
                    m.put("matricNumber", x.getMatricNumber());
                    m.put("mark", x.getMark().name());
                    m.put("at", x.getMarkedAt());
                    m.put("atLabel", Labels.time(x.getMarkedAt()));
                    return m;
                }).toList());
        out.put("refused", refusals.forSession(s.getId()).stream().limit(20).map(AttendanceService::refusal).toList());
        return out;
    }

    @Transactional
    public Map<String, Object> closeCheckIn(CentreSession s, AuditService.Actor actor) {
        Instant now = clock.instant();
        if (s.isCheckInOpen()) {
            s.setCheckInOpen(false);
            s.setCheckInClosedAt(now);
            s.setUpdatedAt(now);
            sessions.saveAndFlush(s);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "CENTRE_CHECK_IN_CLOSED", "CENTRE_SESSION", s.getId(),
                    "Check-in closed for " + s.displayTitle(), null, null));
        }
        return attendance(s);
    }

    // ------------------------------------------------------------------ the student (CI-01 … CI-04)

    @Transactional(readOnly = true)
    public Map<String, Object> mySessions(StudentRef me) {
        Instant now = clock.instant();
        LocalDate today = Labels.date(now);
        List<SessionStudent> mine = students.forStudent(me.id());
        Map<UUID, SessionStudent> bySession = new HashMap<>();
        for (SessionStudent x : mine) bySession.put(x.getSessionId(), x);
        List<CentreSession> ss = bySession.isEmpty() ? List.of() : sessions.byIds(bySession.keySet()).stream()
                .filter(s -> !s.cancelled())
                .filter(s -> !Labels.date(s.getStartsAt()).isBefore(today) && !Labels.date(s.getStartsAt()).isAfter(today.plusDays(7)))
                .sorted(Comparator.comparing(CentreSession::getStartsAt)).toList();
        List<Map<String, Object>> items = new ArrayList<>();
        for (CentreSession s : ss) {
            SessionStudent x = bySession.get(s.getId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", s.getId());
            m.put("title", s.displayTitle());
            m.put("label", Labels.when(s.getStartsAt(), s.getEndsAt()));
            m.put("course", Map.of("id", s.getCourseId(), "code", s.getCourseCode(), "title", s.getCourseTitle()));
            if (s.getRoomName() != null) m.put("room", s.getRoomName());
            m.put("centre", s.getCentreName());
            m.put("when", SessionService.when(s, now));
            m.put("checkIn", Map.of("open", s.checkInOpenAt(now)));
            m.put("mark", x.getMark() == null ? null : x.getMark().name());
            if (x.getMark() == Mark.PRESENT || x.getMark() == Mark.LATE) {
                m.put("checkedInAt", x.getMarkedAt());
                m.put("checkedInLabel", "Checked in · " + Labels.time(x.getMarkedAt()));
            }
            items.add(m);
        }
        return Map.of("items", items);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public Map<String, Object> checkInAsStudent(StudentRef me, UUID userId, CheckInIn in) {
        Instant now = clock.instant();
        int secs = props.qrSeconds();
        long nowWindow = CheckInCodes.window(now, secs);
        CentreSession s;
        boolean byCode = in == null || in.token() == null || in.token().isBlank();
        if (!byCode) {
            CheckInCodes.Decoded d = CheckInCodes.decode(in.token()).orElseThrow(AttendanceService::notOurCode);
            s = sessions.findInTenant(d.sessionId()).orElseThrow(AttendanceService::notOurCode);
            if (!CheckInCodes.signed(s.getQrKey(), d)) throw notOurCode();
            closedCheck(s, now);
            if (!CheckInCodes.fresh(d.window(), nowWindow)) throw expired();
        } else {
            s = sessionOfTypedCode(userId, in == null ? null : in.code(), now);
            closedCheck(s, now);
        }
        SessionStudent x = students.one(s.getId(), me.id()).orElse(null);
        if (x == null) {
            CheckInRefusal r = new CheckInRefusal();
            r.setId(UUID.randomUUID());
            r.setSessionId(s.getId());
            r.setStudentId(me.id());
            r.setFullName(me.fullName());
            r.setMatricNumber(me.matricNumber());
            r.setReason("NOT_ON_LIST");
            r.setAt(now);
            refusals.saveAndFlush(r);
            throw new ApiException(HttpStatus.FORBIDDEN, "not_on_list", "You are not on the list for " + s.displayTitle() + ". It is for students registered for "
                    + s.getCourseCode() + " at " + s.getCentreName() + ".");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> sv = new LinkedHashMap<>();
        sv.put("id", s.getId());
        sv.put("title", s.displayTitle());
        sv.put("label", Labels.when(s.getStartsAt(), s.getEndsAt()));
        if (s.getRoomName() != null) sv.put("room", s.getRoomName());
        sv.put("centre", s.getCentreName());
        if (x.getMark() == Mark.PRESENT || x.getMark() == Mark.LATE) {
            out.put("result", "ALREADY");
            out.put("session", sv);
            out.put("at", x.getMarkedAt());
            out.put("atLabel", Labels.time(x.getMarkedAt()));
            out.put("message", "You checked in at " + Labels.time(x.getMarkedAt()) + ".");
            return out;
        }
        Mark mark = AttendanceRules.checkInMark(now, s.getStartsAt(), s.getLateAfterMinutes());
        x.setMark(mark);
        x.setSource(byCode ? Source.CODE : Source.QR);
        x.setMarkedAt(now);
        x.setMarkedBy(me.fullName());
        students.saveAndFlush(x);
        out.put("result", mark.name());
        out.put("session", sv);
        out.put("at", now);
        out.put("atLabel", Labels.time(now));
        out.put("message", mark == Mark.LATE ? "You're marked late for " + s.displayTitle() + " · " + Labels.day(Labels.date(s.getStartsAt())) + "."
                : "You're marked present for " + s.displayTitle() + " · " + Labels.day(Labels.date(s.getStartsAt())) + ".");
        return out;
    }

    private void closedCheck(CentreSession s, Instant now) {
        if (s.checkInOpenAt(now)) return;
        Instant closedAt = s.getCheckInClosedAt() != null ? s.getCheckInClosedAt() : s.ended(now) ? s.getEndsAt() : null;
        String who = directory.coordinatorOf(s.getCentreId()).map(peers::name).orElse(null);
        throw new ApiException(HttpStatus.CONFLICT, "check_in_closed", "Check-in for " + s.displayTitle()
                + (closedAt == null ? " is not open." : " closed at " + Labels.time(closedAt) + ".")
                + " Ask " + (who == null ? "the centre coordinator" : who) + " to mark you.");
    }

    /**
     * The open check-in whose code (this window or the one before) the student typed (CI-02e). A code from an older window has
     * expired; a code from a check-in that just closed says so; anything else is a wrong code (five in ten minutes wait).
     */
    private CentreSession sessionOfTypedCode(UUID userId, String typed, Instant now) {
        limitTries(userId, now);
        String code = CheckInCodes.normalise(typed);
        if (code == null) {
            throw wrongCode(userId, now);
        }
        long nowWindow = CheckInCodes.window(now, props.qrSeconds());
        boolean seenOldCode = false;
        for (CentreSession open : sessions.checkInOpen()) {
            for (long window = nowWindow; window >= nowWindow - 6; window--) {
                if (!CheckInCodes.code(open.getQrKey(), open.getId(), window).equals(code)) {
                    continue;
                }
                if (CheckInCodes.fresh(window, nowWindow)) {
                    return open;
                }
                seenOldCode = true;
            }
        }
        if (seenOldCode) {
            throw expired();
        }
        closedIfRecentCode(code, now);
        throw wrongCode(userId, now);
    }

    /**
     * A code copied from the screen just before the coordinator closed check-in: say it has closed (CI-02d) rather than "not right".
     * Only check-ins closed in the last hour, and only the codes shown in their last two minutes.
     */
    private void closedIfRecentCode(String code, Instant now) {
        int secs = props.qrSeconds();
        for (CentreSession closed : sessions.checkInClosedSince(now.minus(Duration.ofHours(1)))) {
            long lastWindow = CheckInCodes.window(closed.getCheckInClosedAt(), secs);
            for (long window = lastWindow; window >= lastWindow - 6; window--) {
                if (CheckInCodes.code(closed.getQrKey(), closed.getId(), window).equals(code)) {
                    closedCheck(closed, now);
                }
            }
        }
    }

    private void limitTries(UUID userId, Instant now) {
        Deque<Instant> d = wrongCodes.get(TenantContext.current() + "|" + userId);
        if (d == null) return;
        synchronized (d) {
            while (!d.isEmpty() && d.peekFirst().isBefore(now.minus(Duration.ofMinutes(10)))) d.pollFirst();
            if (d.size() >= 5) throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "too_many_tries",
                    "Too many wrong codes. Wait ten minutes, or scan the QR instead.");
        }
    }

    private ApiException wrongCode(UUID userId, Instant now) {
        Deque<Instant> d = wrongCodes.computeIfAbsent(TenantContext.current() + "|" + userId, k -> new ArrayDeque<>());
        synchronized (d) {
            d.addLast(now);
        }
        if (wrongCodes.size() > 10_000) wrongCodes.clear();
        return new ApiException(HttpStatus.BAD_REQUEST, "wrong_code", "That code is not right. Check the code under the QR and try again.");
    }

    static ApiException notOurCode() {
        return new ApiException(HttpStatus.BAD_REQUEST, "wrong_code", "This is not an ODeL check-in code. Scan the code on the coordinator's screen.");
    }

    static ApiException expired() {
        return new ApiException(HttpStatus.GONE, "qr_expired", "This code has changed. Scan the code on the screen again.");
    }

    // ------------------------------------------------------------------ for reporting-service

    @Transactional(readOnly = true)
    public Map<String, Object> marksSince(Instant since) {
        List<SessionStudent> marks = students.markedSince(since == null ? Instant.EPOCH : since, PageRequest.of(0, 50_000));
        Map<UUID, CentreSession> ss = new HashMap<>();
        if (!marks.isEmpty()) for (CentreSession s : sessions.byIds(marks.stream().map(SessionStudent::getSessionId).distinct().toList())) ss.put(s.getId(), s);
        List<Map<String, Object>> items = new ArrayList<>(marks.size());
        for (SessionStudent x : marks) {
            CentreSession s = ss.get(x.getSessionId());
            if (s == null || s.cancelled()) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("studentId", x.getStudentId());
            m.put("centreId", s.getCentreId());
            m.put("sessionId", s.getId());
            m.put("kind", s.getKind().name());
            m.put("status", x.getMark().name());
            m.put("at", x.getMarkedAt());
            items.add(m);
        }
        return Map.of("items", items);
    }
}
