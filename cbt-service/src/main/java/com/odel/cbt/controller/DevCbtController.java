package com.odel.cbt.controller;

import com.odel.cbt.client.FakeExams;
import com.odel.cbt.client.FeeCheck;
import com.odel.cbt.config.CbtClock;
import com.odel.cbt.entity.*;
import com.odel.cbt.repository.*;
import com.odel.cbt.service.*;
import com.odel.common.ApiException;
import com.odel.common.Tokens;
import com.odel.common.tenancy.TenantContext;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Dev profile only: stand-in exams (until exam-service is merged; also the journey and the load test), a fee override, cbt-service's
 * clock, running the jobs now, and the load test's setup and check.
 */
@RestController
@RequestMapping("/api/v1/dev/cbt")
@ConditionalOnProperty(name = "odel.cbt.dev-endpoints", havingValue = "true")
public class DevCbtController {
    private final FakeExams fake;
    private final FeeCheck fees;
    private final CbtClock clock;
    private final CbtJobs jobs;
    private final SemesterDirectory calendar;
    private final Slips slips;
    private final SlotRepository slots;
    private final SittingRepository sittings;
    private final CandidateRepository candidates;
    private final RoomSetupRepository setups;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private HallComputers computers;

    @org.springframework.beans.factory.annotation.Autowired
    void setComputers(HallComputers computers) {
        this.computers = computers;
    }

    public DevCbtController(FakeExams fake, FeeCheck fees, CbtClock clock, CbtJobs jobs, SemesterDirectory calendar, Slips slips, SlotRepository slots,
                            SittingRepository sittings, CandidateRepository candidates, RoomSetupRepository setups, JdbcTemplate jdbc, TransactionTemplate tx) {
        this.fake = fake;
        this.fees = fees;
        this.clock = clock;
        this.jobs = jobs;
        this.calendar = calendar;
        this.slips = slips;
        this.slots = slots;
        this.sittings = sittings;
        this.candidates = candidates;
        this.setups = setups;
        this.jdbc = jdbc;
        this.tx = tx;
    }

    public record ExamIn(UUID courseId, String courseCode, String courseTitle, UUID semesterId, String title, String mode, Integer durationMinutes,
                         Integer objective, Integer theory) {}

    @PostMapping("/exams")
    public Map<String, Object> exam(@RequestBody ExamIn in) {
        if (in.courseId() == null || in.semesterId() == null) throw ApiException.badRequest("invalid", "Give courseId and semesterId.");
        FakeExams.Spec s = fake.add(new FakeExams.Spec(UUID.randomUUID(), TenantContext.require(), in.courseId(), in.courseCode() == null ? "CSC 201" : in.courseCode(),
                in.courseTitle() == null ? "Data Structures" : in.courseTitle(), in.semesterId(), in.mode() == null ? "CBT" : in.mode(),
                in.durationMinutes() == null ? 90 : in.durationMinutes(), in.objective() == null ? 40 : in.objective(), in.theory() == null ? 2 : in.theory(),
                in.title() == null ? "Semester examination" : in.title()));
        return Map.of("id", s.id(), "questions", s.objective() + s.theory());
    }

    @GetMapping("/exams/{id}/submissions")
    public Map<String, Object> submissions(@PathVariable UUID id) {
        return Map.of("items", fake.submissions(id));
    }

    public record FeeIn(UUID studentId, UUID semesterId, String status) {}

    @PutMapping("/fee-status")
    public Map<String, Object> fee(@RequestBody FeeIn in) {
        fees.override(in.studentId(), in.semesterId(), "PAID".equalsIgnoreCase(in.status()));
        return Map.of("studentId", in.studentId(), "status", in.status());
    }

    @DeleteMapping("/fee-status")
    public Map<String, Object> feeOff(@RequestBody FeeIn in) {
        fees.override(in.studentId(), in.semesterId(), null);
        return Map.of("removed", true);
    }

    public record ClockIn(Instant at, Long advanceMinutes, Long advanceSeconds) {}

    @GetMapping("/clock")
    public Map<String, Object> clock() {
        return Map.of("now", clock.now(), "offsetSeconds", clock.offset().getSeconds());
    }

    @PutMapping("/clock")
    public Map<String, Object> setClock(@RequestBody ClockIn in) {
        if (in.at() != null) clock.setAt(in.at());
        if (in.advanceMinutes() != null) clock.advance(Duration.ofMinutes(in.advanceMinutes()));
        if (in.advanceSeconds() != null) clock.advance(Duration.ofSeconds(in.advanceSeconds()));
        return clock();
    }

    @DeleteMapping("/clock")
    public Map<String, Object> resetClock() {
        clock.reset();
        return clock();
    }

    @PostMapping("/jobs/run")
    public CbtJobs.RunResult run() {
        return jobs.runOnce();
    }

    // ---- hall computers

    /**
     * A setup code for a room by its hall key, without a staff session (dev only: scripts and walkthroughs). The computer still sets
     * itself up through POST /cbt/hall/computers like any other; the dev master code is never a setup code.
     */
    @PostMapping("/rooms/{hallKey}/setup-code")
    public Map<String, Object> setupCode(@PathVariable String hallKey) {
        return tx.execute(t -> {
            RoomSetup rs = setups.byHallKey(hallKey).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_set_up", "No room has that hall key."));
            HallComputers.Issued i = computers.issue(rs, null, "Dev setup", clock.now());
            return Map.of("code", i.code(), "display", SlipCodes.showSetup(i.code()), "expiresAt", i.expiresAt());
        });
    }

    // ---- load test

    public record LoadIn(Integer candidates, Integer objective, Integer theory, Integer rooms, Integer durationMinutes) {}

    /** A started CBT sitting (or several rooms) with stand-in candidates already seated and slipped. Load test only. */
    @PostMapping("/load/setup")
    public Map<String, Object> loadSetup(@RequestBody LoadIn in) {
        int n = in.candidates() == null ? 500 : Math.min(5000, in.candidates());
        int roomsN = in.rooms() == null ? Math.max(1, (n + 99) / 100) : Math.max(1, in.rooms());
        int duration = in.durationMinutes() == null ? 90 : in.durationMinutes();
        UUID semester;
        try {
            semester = calendar.require(null).id();
        } catch (RuntimeException e) {
            semester = UUID.randomUUID();
        }
        UUID sem = semester;
        String run = Long.toString(System.currentTimeMillis() % 1_000_000, 36);
        FakeExams.Spec exam = fake.add(new FakeExams.Spec(UUID.randomUUID(), TenantContext.require(), UUID.randomUUID(), "LT " + run, "Load test " + run, sem, "CBT",
                duration, in.objective() == null ? 40 : in.objective(), in.theory() == null ? 2 : in.theory(), "Load test"));
        Instant now = clock.now();
        return tx.execute(t -> {
            ExamSlot s = new ExamSlot();
            s.setId(UUID.randomUUID());
            s.setExamId(exam.id());
            s.setExamTitle(exam.title());
            s.setMode(ExamSlot.Mode.CBT);
            s.setCourseId(exam.courseId());
            s.setCourseCode(exam.courseCode());
            s.setCourseTitle(exam.courseTitle());
            s.setSemesterId(sem);
            s.setKind(ExamSlot.Kind.REGULAR);
            s.setStatus(ExamSlot.Status.PUBLISHED);
            s.setStartsAt(now.minusSeconds(60));
            s.setEndsAt(now.minusSeconds(60).plus(Duration.ofMinutes(duration)));
            s.setDurationMinutes(duration);
            s.setPublishedAt(now);
            s.setPublishedByName("Load test");
            s.setCreatedAt(now);
            s.setUpdatedAt(now);
            UUID centre = UUID.randomUUID();
            s.setCentreIdList(List.of(centre));
            slots.saveAndFlush(s);
            List<String> keys = new ArrayList<>();
            List<String> setupCodes = new ArrayList<>();
            List<Sitting> sts = new ArrayList<>();
            int per = (n + roomsN - 1) / roomsN;
            for (int r = 0; r < roomsN; r++) {
                Sitting st = new Sitting();
                st.setId(UUID.randomUUID());
                st.setSlotId(s.getId());
                st.setCentreId(centre);
                st.setCentreCode("LT");
                st.setCentreName("Load test centre " + run);
                st.setRoomId(UUID.randomUUID());
                st.setRoomName("Room " + (r + 1));
                st.setRoomLetter(SeatLabels.letter(r));
                st.setWorkingSeats(per);
                st.setStatus(Sitting.Status.RUNNING);
                st.setStartedAt(now);
                st.setStartedByName("Load test");
                st.setCreatedAt(now);
                st.setUpdatedAt(now);
                sittings.save(st);
                RoomSetup rs = new RoomSetup();
                rs.setRoomId(st.getRoomId());
                rs.setCentreId(centre);
                rs.setHallKey(Tokens.random(12));
                rs.setUpdatedAt(now);
                setups.saveAndFlush(rs);
                keys.add(rs.getHallKey());
                setupCodes.add(computers.issue(rs, null, "Load test", now).code());
                sts.add(st);
            }
            sittings.flush();
            List<Map<String, Object>> creds = new ArrayList<>();
            Set<String> taken = new HashSet<>();
            for (int i = 0; i < n; i++) {
                Sitting st = sts.get(i / per);
                Candidate c = new Candidate();
                c.setId(UUID.randomUUID());
                c.setSlotId(s.getId());
                c.setCentreId(centre);
                c.setCentreName(st.getCentreName());
                c.setStudentId(UUID.randomUUID());
                c.setMatricNumber("LT/" + run.toUpperCase(Locale.ROOT) + "/" + String.format("%04d", i + 1));
                c.setFullName("Load Candidate " + (i + 1));
                c.setSittingId(st.getId());
                c.setSeat(SeatLabels.label(st.getRoomLetter(), i % per + 1));
                c.setStatus(Candidate.Status.BOOKED);
                c.setEligibility(Candidate.Eligibility.ELIGIBLE);
                c.setAttendance(Candidate.Attendance.NONE);
                c.setCreatedAt(now);
                c.setUpdatedAt(now);
                String code = slips.issue(c, taken);
                candidates.save(c);
                creds.add(Map.of("matricNumber", c.getMatricNumber(), "slipCode", SlipCodes.show(code), "hallKey", keys.get(i / per),
                        "setupCode", setupCodes.get(i / per), "seat", c.getSeat()));
            }
            candidates.flush();
            // each simulated hall computer sets itself up through POST /cbt/hall/computers with its room's setup code (10 minutes)
            return Map.of("slotId", s.getId(), "examId", exam.id(), "hallKeys", keys, "setupCodes", setupCodes, "questions", exam.objective() + exam.theory(),
                    "candidates", creds);
        });
    }

    @GetMapping("/load/check")
    public Map<String, Object> loadCheck(@RequestParam UUID slotId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("attempts", jdbc.queryForObject("select count(*) from attempts where slot_id = ?", Integer.class, slotId));
        out.put("submitted", jdbc.queryForObject("select count(*) from attempts where slot_id = ? and status = 'SUBMITTED'", Integer.class, slotId));
        out.put("awaitingSync", jdbc.queryForObject("select count(*) from attempts where slot_id = ? and status = 'AWAITING_SYNC'", Integer.class, slotId));
        out.put("answers", jdbc.queryForObject("select count(*) from answers w join attempts a on a.id = w.attempt_id where a.slot_id = ?", Integer.class, slotId));
        out.put("events", jdbc.queryForObject("select count(*) from answer_events e join attempts a on a.id = e.attempt_id where a.slot_id = ?", Integer.class, slotId));
        out.put("duplicateAnswers", jdbc.queryForObject("""
                select count(*) from (select w.attempt_id, w.question_id from answers w join attempts a on a.id = w.attempt_id where a.slot_id = ?
                group by w.attempt_id, w.question_id having count(*) > 1) d""", Integer.class, slotId));
        List<Map<String, Object>> per = jdbc.query("""
                select c.matric_number, a.answered, a.events, a.acked_through, a.status, a.handover_status,
                  (select string_agg(w.question_id || '=' || w.seq, ',' order by w.question_id) from answers w where w.attempt_id = a.id) as latest
                from attempts a join candidates c on c.id = a.candidate_id where a.slot_id = ? order by c.matric_number""", (rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("matricNumber", rs.getString(1));
            m.put("answered", rs.getInt(2));
            m.put("events", rs.getInt(3));
            m.put("ackedThrough", rs.getInt(4));
            m.put("status", rs.getString(5));
            m.put("handover", rs.getString(6));
            m.put("latest", rs.getString(7));
            return m;
        }, slotId);
        out.put("items", per);
        return out;
    }

    static ApiException notFake() {
        return new ApiException(HttpStatus.CONFLICT, "not_fake", "Nothing to simulate here.");
    }
}
