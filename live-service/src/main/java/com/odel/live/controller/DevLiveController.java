package com.odel.live.controller;

import com.odel.common.ApiException;
import com.odel.live.client.FakeMeetingProvider;
import com.odel.live.client.MeetingProvider;
import com.odel.live.config.LiveClock;
import com.odel.live.config.LiveProperties;
import com.odel.live.entity.LiveClass;
import com.odel.live.entity.Series;
import com.odel.live.repository.ClassRepository;
import com.odel.live.repository.SeriesRepository;
import com.odel.live.service.LiveJobs;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.HtmlUtils;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/** Dev profile only: Google's consent page stand-in, the fake's outcomes, live-service's clock and running the jobs now. */
@RestController
@RequestMapping("/api/v1/dev/live")
@ConditionalOnProperty(name = "odel.live.dev-endpoints", havingValue = "true")
public class DevLiveController {
    private final MeetingProvider provider;
    private final LiveProperties props;
    private final LiveClock clock;
    private final LiveJobs jobs;
    private final ClassRepository classes;
    private final SeriesRepository series;

    public DevLiveController(MeetingProvider provider, LiveProperties props, LiveClock clock, LiveJobs jobs, ClassRepository classes, SeriesRepository series) {
        this.provider = provider;
        this.props = props;
        this.clock = clock;
        this.jobs = jobs;
        this.classes = classes;
        this.series = series;
    }

    FakeMeetingProvider fake() {
        if (provider instanceof FakeMeetingProvider f) return f;
        throw new ApiException(HttpStatus.CONFLICT, "not_fake", "Live classes use real Google here (ODEL_LIVE_MODE=google): there is nothing to simulate.");
    }

    // ---- Google's consent page

    @GetMapping(value = "/google/consent", produces = MediaType.TEXT_HTML_VALUE)
    public String consentPage(@RequestParam String state, @RequestParam(required = false) String email) {
        fake();
        String s = HtmlUtils.htmlEscape(state), e = HtmlUtils.htmlEscape(email == null ? "" : email);
        return "<!doctype html><meta name=viewport content='width=device-width'><title>Google (dev stand-in)</title>"
                + "<form method=post style='font-family:sans-serif;padding:24px;max-width:420px'>"
                + "<h2>Sign in with Google (dev stand-in)</h2><p>ODeL wants to manage your calendar events, see your Meet conferences and download Meet recordings.</p>"
                + "<input type=hidden name=state value='" + s + "'><p><label>Google account <input name=email value='" + e + "' style='width:100%'></label></p>"
                + "<button name=decision value=allow>Allow</button> <button name=decision value=deny>Cancel</button></form>";
    }

    @PostMapping("/google/consent")
    public ResponseEntity<Void> consent(@RequestParam String state, @RequestParam(required = false) String email, @RequestParam(defaultValue = "allow") String decision) {
        fake();
        String base = props.google().redirectUri() + "?state=" + URLEncoder.encode(state, StandardCharsets.UTF_8);
        String to = "allow".equalsIgnoreCase(decision) && email != null && !email.isBlank()
                ? base + "&code=" + URLEncoder.encode("fake:" + email.trim(), StandardCharsets.UTF_8) : base + "&error=access_denied";
        return ResponseEntity.status(HttpStatus.FOUND).header(HttpHeaders.LOCATION, to).build();
    }

    public record Email(String email) {}

    @PostMapping("/google/expire")
    public Map<String, Object> expire(@RequestBody Email body) {
        fake().expire(body.email());
        return Map.of("expired", body.email());
    }

    // ---- the fake's outcomes

    public record BusyIn(String email, Instant start, Instant end, String title) {}

    public record FakeIn(Integer failLinks, Integer recordingAfterMinutes, List<BusyIn> busy, Boolean openAccess) {}

    @PutMapping("/fake")
    public Map<String, Object> settings(@RequestBody FakeIn in) {
        FakeMeetingProvider f = fake();
        if (in.failLinks() != null) f.failLinks(in.failLinks());
        if (in.openAccess() != null) f.openAccess(in.openAccess());
        if (in.recordingAfterMinutes() != null) f.recordingAfterMinutes(in.recordingAfterMinutes());
        if (in.busy() != null) {
            Map<String, List<MeetingProvider.Busy>> by = new LinkedHashMap<>();
            for (BusyIn b : in.busy()) by.computeIfAbsent(b.email().toLowerCase(Locale.ROOT), k -> new ArrayList<>())
                    .add(new MeetingProvider.Busy(b.start(), b.end(), b.title() == null ? "Busy" : b.title(), "dev-" + UUID.randomUUID()));
            by.forEach(f::busy);
        }
        return f.settings();
    }

    record ClassRef(LiveClass c, Series s) {}

    ClassRef ref(UUID classId) {
        LiveClass c = classes.findInTenant(classId).orElseThrow(ApiException::notFound);
        Series s = series.findInTenant(c.getSeriesId()).orElseThrow(ApiException::notFound);
        if (s.getMeetingCode() == null) throw new ApiException(HttpStatus.CONFLICT, "no_meet", "This class has no Meet meeting (a pasted link, or the link failed).");
        return new ClassRef(c, s);
    }

    public record ParticipantsIn(List<FakeMeetingProvider.FakeAttendee> participants) {}

    @PostMapping("/classes/{id}/participants")
    public Map<String, Object> participants(@PathVariable UUID id, @RequestBody ParticipantsIn in) {
        ClassRef r = ref(id);
        fake().report(r.s().getMeetingCode(), r.c().getStartsAt(), in.participants() == null ? List.of() : in.participants());
        return Map.of("meetingCode", r.s().getMeetingCode(), "participants", in.participants() == null ? 0 : in.participants().size());
    }

    public record RecordingIn(Integer afterMinutes, Boolean never) {}

    @PostMapping("/classes/{id}/recording")
    public Map<String, Object> recording(@PathVariable UUID id, @RequestBody RecordingIn in) {
        ClassRef r = ref(id);
        Integer after = Boolean.TRUE.equals(in.never()) ? null : in.afterMinutes() == null ? 0 : in.afterMinutes();
        fake().recording(r.s().getMeetingCode(), r.c().getStartsAt(), r.c().getEndsAt(), after);
        return Map.of("meetingCode", r.s().getMeetingCode(), "appears", after == null ? "never" : r.c().getEndsAt().plus(Duration.ofMinutes(after)).toString());
    }

    // ---- the clock and the jobs

    public record ClockIn(Instant at, Long advanceMinutes) {}

    Map<String, Object> clockView() {
        return Map.of("now", clock.now().toString(), "offsetMinutes", clock.offset().toMinutes());
    }

    @GetMapping("/clock")
    public Map<String, Object> clock() {
        return clockView();
    }

    @PutMapping("/clock")
    public Map<String, Object> setClock(@RequestBody ClockIn in) {
        if (in.at() != null) clock.setAt(in.at());
        if (in.advanceMinutes() != null) clock.advance(Duration.ofMinutes(in.advanceMinutes()));
        return clockView();
    }

    @DeleteMapping("/clock")
    public Map<String, Object> resetClock() {
        clock.reset();
        return clockView();
    }

    @PostMapping("/jobs/run")
    public LiveJobs.RunResult run() {
        return jobs.runOnce();
    }

    @GetMapping(value = "/meet/{code}", produces = MediaType.TEXT_HTML_VALUE)
    public String meet(@PathVariable String code) {
        return "<!doctype html><meta name=viewport content='width=device-width'><title>Fake Meet " + HtmlUtils.htmlEscape(code) + "</title>"
                + "<p style='font-family:sans-serif;padding:24px'>Fake Google Meet room <b>" + HtmlUtils.htmlEscape(code)
                + "</b>. Nothing happens here: post a participant report with /api/v1/dev/live/classes/{id}/participants.</p>";
    }
}
