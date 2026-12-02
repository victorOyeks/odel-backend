package com.odel.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B4 live classes end-to-end (Build plan B4), through the api-gateway of a running stack with the dev profile, the fake Google
 * (ODEL_LIVE_MODE=fake) and the fake video host. A fresh university: CSC 201 (Dr Funmi Bello) and CSC 203 (Dr Musa Lawal), weeks 1-6 of
 * CSC 201 in content-service, Mrs Bisi Ade coordinating Akure; Adeola (Akure) and Emeka (Lagos) register, Chidi does not.
 *
 * Journey: Dr Bello connects Google (consent stand-in, central callback, handoff), schedules CSC 201 on Thursday 6:00 pm for 60 minutes,
 * weekly; the Meet link is created; Adeola is told, reminded 24 hours and 30 minutes before (live-service's dev clock), Join turns on 10
 * minutes before and gives "Adeola Okafor 24/0153"; Meet's participant report has her for 45 minutes, two names to check (Emeka's nickname
 * is matched, a guest dismissed), Emeka's 20 minutes are absent and corrected with a reason; the recording is copied (Drive → content →
 * the fake Bunny) and appears on week 5 and in Recordings; the next class moves to Friday and the students are told at once.
 * Edge cases: Google not connected (LC-02b), the Meet link failed (LC-03b), a clash with her calendar and with her own class (LC-02c, LC-04d),
 * cancelled after the reminders (E-17), joining after the end (E-19), no recording after 24 hours (LC-05b, E-20), attendance by a Zoom CSV,
 * Google needing a reconnect (Testing-mode expiry), a pasted Zoom link for CSC 203, and every refusal.
 *
 * Run: ODEL_E2E_GATEWAY=http://localhost:9300 mvn -pl e2e-tests test -Dtest=LiveJourneyTest
 */
@EnabledIfEnvironmentVariable(named = "ODEL_E2E_GATEWAY", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class LiveJourneyTest {
    final String gw = System.getenv("ODEL_E2E_GATEWAY");
    final String base = Optional.ofNullable(System.getenv("ODEL_E2E_BASE_DOMAIN")).orElse("localhost:3000");
    final String console = Optional.ofNullable(System.getenv("ODEL_E2E_CONSOLE_HOST")).orElse("console." + base);
    final String run = Long.toString(System.currentTimeMillis() % 1_000_000, 36) + Integer.toString(new Random().nextInt(1296), 36);
    final String wesleySlug = "wes-live-" + run, wesleyHost = wesleySlug + "." + base, wesleyDomain = "wes-live-" + run + ".edu.ng";
    final String ngozi = "ngozi.adebayo@" + wesleyDomain, bello = "funmi.bello@" + wesleyDomain, lawal = "musa.lawal@" + wesleyDomain,
            ade = "bisi.ade@" + wesleyDomain;
    final String belloGoogle = "funmi.bello." + run + "@gmail.com";
    final String studentMail = "students-live-" + run + ".test";
    final String adeolaEmail = "adeola.okafor@" + studentMail, chidiEmail = "chidi.nwosu@" + studentMail, emekaEmail = "emeka.obi@" + studentMail;
    final Set<String> usedCodes = new HashSet<>();
    final ZoneId lagos = ZoneId.of("Africa/Lagos");
    final LocalDate today = LocalDate.now(lagos);
    final int firstYear = today.getMonthValue() >= 8 ? today.getYear() : today.getYear() - 1;
    final String sessionName = firstYear + "/" + (firstYear + 1);
    /** The class day: the first Thursday at least two days away. */
    final LocalDate thursday = today.plusDays(2).with(TemporalAdjusters.nextOrSame(DayOfWeek.THURSDAY));
    final Instant start1 = ZonedDateTime.of(thursday, LocalTime.of(18, 0), lagos).toInstant(), end1 = start1.plus(Duration.ofHours(1));

    Browser chuka, ngoziB, belloB, lawalB, adeB, adeola, chidi, emeka, anon;
    String semesterId, programmeId, akureId, lagosId, belloId, lawalId, adeId, adeolaId, chidiId, emekaId, csc201Offering;
    final Map<String, String> course = new HashMap<>();
    String class1, class2, class3, class4, mondayClass, csc203Class;

    // ------------------------------------------------------------------ helpers

    String code(String secret) {
        long now = Instant.now().getEpochSecond() / 30;
        for (long s = now - 1; s <= now + 1; s++) {
            String c = PlatformBaseJourneyTest.totp(secret, s);
            if (usedCodes.add(secret + c)) return c;
        }
        throw new IllegalStateException("No unused code in the window");
    }

    void firstSignIn(Browser b, String email) {
        assertThat(b.googleSignIn(email)).startsWith("/auth/continue?next=");
        String secret = b.post("/api/v1/auth/mfa/setup", Map.of()).json().get("secret").asText();
        Browser.Res ok = b.post("/api/v1/auth/mfa/setup/confirm", Map.of("code", code(secret)));
        assertThat(ok.status()).as(ok.body()).isEqualTo(200);
    }

    static String created(Browser.Res r) {
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return r.json().get("id").asText();
    }

    static JsonNode ok(Browser.Res r, int status) {
        assertThat(r.status()).as(r.body()).isEqualTo(status);
        return r.body() == null || r.body().isBlank() ? null : r.json();
    }

    static String error(Browser.Res r, int status) {
        assertThat(r.status()).as(r.body()).isEqualTo(status);
        return r.json().get("error").asText();
    }

    static Browser.Res put(Browser b, String path, Object body) {
        return b.send("PUT", path, body, "application/json");
    }

    JsonNode email(String to, String subjectPart, int seconds) throws InterruptedException {
        long until = System.currentTimeMillis() + seconds * 1000L;
        while (System.currentTimeMillis() < until) {
            JsonNode list = chuka.get("/api/v1/dev/emails?to=" + URLEncoder.encode(to, StandardCharsets.UTF_8)).json();
            for (JsonNode e : list) {
                if (e.get("subject").asText().contains(subjectPart) && !e.get("status").asText().equals("QUEUED")) return e;
            }
            Thread.sleep(300);
        }
        return null;
    }

    int emails(String to, String subjectPart) {
        int n = 0;
        for (JsonNode e : chuka.get("/api/v1/dev/emails?to=" + URLEncoder.encode(to, StandardCharsets.UTF_8)).json()) {
            if (e.get("subject").asText().contains(subjectPart)) n++;
        }
        return n;
    }

    String addStudent(String surname, String first, String matric, String centre, String email) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("surname", surname);
        s.put("firstName", first);
        s.put("matricNumber", matric);
        s.put("programmeCode", "BSC-CSC-ODL");
        s.put("level", 200);
        s.put("centreCode", centre);
        s.put("email", email);
        s.put("sendWelcome", false);
        return created(ngoziB.post("/api/v1/students", s));
    }

    final Set<String> seenCodeMails = new HashSet<>();

    Browser activate(String matric, String email) throws InterruptedException {
        Browser b = new Browser(gw, wesleyHost);
        b.get("/api/v1/public/context");
        Browser.Res start = b.post("/api/v1/auth/student/activation/start", Map.of("login", matric));
        assertThat(start.status()).as(start.body()).isEqualTo(200);
        String activationId = start.json().get("activationId").asText();
        String code = null;
        long until = System.currentTimeMillis() + 60_000;
        while (code == null && System.currentTimeMillis() < until) {
            for (JsonNode e : chuka.get("/api/v1/dev/emails?to=" + URLEncoder.encode(email, StandardCharsets.UTF_8)).json()) {
                if (e.get("subject").asText().contains("activation code") && !e.get("status").asText().equals("QUEUED") && seenCodeMails.add(e.get("body").asText())) {
                    Matcher m = Pattern.compile("\\b(\\d{6})\\b").matcher(e.get("body").asText());
                    if (m.find()) code = m.group(1);
                    break;
                }
            }
            if (code == null) Thread.sleep(300);
        }
        assertThat(code).as("activation code for " + email).isNotNull();
        String token = ok(b.post("/api/v1/auth/student/activation/verify", Map.of("activationId", activationId, "code", code)), 200).get("activationToken").asText();
        ok(b.post("/api/v1/auth/student/activation/password", Map.of("activationToken", token, "password", "Student2026", "confirmPassword", "Student2026")), 204);
        ok(b.post("/api/v1/auth/student/activation/complete", Map.of("activationToken", token, "acceptPrivacyNotice", true, "privacyNoticeVersion", "2026-11")), 200);
        return b;
    }

    void register(Browser b, String studentId) {
        ok(put(ngoziB, "/api/v1/dev/registration/fee-status", Map.of("studentId", studentId, "semesterId", semesterId, "status", "PAID")), 204);
        ok(b.post("/api/v1/registration/me/submit", Map.of("electiveIds", List.of(course.get("CSC 209"), course.get("MTH 211")), "confirm", true)), 201);
    }

    void clock(Instant at) {
        ok(put(anon, "/api/v1/dev/live/clock", Map.of("at", at.toString())), 200);
    }

    JsonNode jobs() {
        return ok(anon.post("/api/v1/dev/live/jobs/run", Map.of()), 200);
    }

    /** Runs the jobs until the class's recording reaches the status (Bunny's fake prepares a video in about 20 seconds). */
    JsonNode recordingUntil(String classId, String status, int seconds) throws InterruptedException {
        long until = System.currentTimeMillis() + seconds * 1000L;
        JsonNode c = null;
        while (System.currentTimeMillis() < until) {
            jobs();
            c = ok(belloB.get("/api/v1/live/classes/" + classId), 200);
            if (c.at("/recording/status").asText().equals(status)) return c;
            Thread.sleep(1000);
        }
        return c;
    }

    Map<String, Object> scheduleBody(String title, LocalDate date, String time, int minutes, LocalDate until, String mode, String url) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("courseId", course.get(mode.equals("LINK") && url != null && url.contains("zoom") ? "CSC 203" : "CSC 201"));
        m.put("title", title);
        m.put("date", date.toString());
        m.put("startTime", time);
        m.put("durationMinutes", minutes);
        m.put("repeatWeekly", until != null);
        if (until != null) m.put("until", until.toString());
        m.put("note", "Watch Lecture 5 first. Bring your questions on insertion and deletion; we will do practice questions together.");
        m.put("mode", mode);
        if (url != null) m.put("meetingUrl", url);
        m.put("notifyStudents", true);
        return m;
    }

    /** Connects a Google account through the consent stand-in, the central callback and the handoff. Returns the final redirect. */
    String connectGoogle(Browser b, String googleEmail, String decision) {
        Browser.Res start = b.get("/api/v1/live/google/connect?returnTo=/staff/live-classes");
        assertThat(start.status()).as(start.body()).isEqualTo(302);
        assertThat(start.location()).startsWith("/api/v1/dev/live/google/consent?state=");
        String state = start.location().replaceAll("^.*state=([^&]+).*$", "$1");
        assertThat(b.get(start.location()).body()).contains("Sign in with Google (dev stand-in)");
        Browser.Res consent = b.form("/api/v1/dev/live/google/consent", Map.of("state", state, "email", googleEmail, "decision", decision));
        assertThat(consent.status()).isEqualTo(302);
        assertThat(consent.location()).contains("/api/v1/live/google/callback?state=");
        String portal = b.host;
        Browser.Res cb = b.follow(consent.location());               // Google's redirect: the API host, no university
        assertThat(cb.status()).as(cb.body()).isEqualTo(302);
        if (!cb.location().contains("/api/v1/live/google/handoff")) {
            b.host = portal;
            return cb.location();
        }
        Browser.Res done = b.follow(cb.location());                  // back on the university's host
        assertThat(done.status()).as(done.body()).isEqualTo(302);
        return done.location();
    }

    // ------------------------------------------------------------------ setup

    @BeforeAll
    void setUp() throws Exception {
        anon = new Browser(gw, base);
        ConsoleSignIn.Result provider = ConsoleSignIn.signIn(gw, console, this::code);
        chuka = provider.browser();
        Map<String, Object> u = new LinkedHashMap<>();
        u.put("name", "Wesley University (" + wesleySlug + ")");
        u.put("shortName", "Wesley ODeL");
        u.put("slug", wesleySlug);
        u.put("googleDomain", wesleyDomain);
        u.put("firstAdmin", Map.of("fullName", "Ngozi Adebayo", "email", ngozi));
        u.put("branding", Map.of("primaryColor", "#1A2368", "accentColor", "#C27808"));
        assertThat(chuka.post("/api/v1/platform/tenants", u).status()).isEqualTo(201);
        ngoziB = new Browser(gw, wesleyHost);
        firstSignIn(ngoziB, ngozi);
        assertThat(ngoziB.get("/api/v1/live/me/classes").status()).as("live-service must be running (staff get 403 here)").isEqualTo(403);

        String faculty = created(ngoziB.post("/api/v1/academic/faculties", Map.of("name", "Faculty of Science", "code", "SCI")));
        String dept = created(ngoziB.post("/api/v1/academic/departments", Map.of("facultyId", faculty, "name", "Computer Science", "code", "CSC")));
        programmeId = created(ngoziB.post("/api/v1/academic/programmes", Map.of("departmentId", dept, "name", "B.Sc. Computer Science", "code", "BSC-CSC-ODL",
                "degree", "B.Sc.", "durationYears", 4, "entryLevels", List.of(100, 200))));
        akureId = created(ngoziB.post("/api/v1/academic/centres", Map.of("name", "Akure Study Centre", "code", "AKR", "address", "1 Oba Adesida Road", "state", "Ondo", "phone", "0803 555 0117")));
        lagosId = created(ngoziB.post("/api/v1/academic/centres", Map.of("name", "Lagos (Ikeja)", "code", "LAG", "address", "2 Allen Avenue", "state", "Lagos", "phone", "0803 555 0142")));
        Object[][] catalogue = {
                {"CSC 201", "Data Structures", 3, "COMPULSORY"}, {"CSC 203", "Computer Architecture", 3, "COMPULSORY"},
                {"CSC 205", "Discrete Mathematics", 2, "COMPULSORY"}, {"GST 201", "Entrepreneurship Studies", 2, "COMPULSORY"},
                {"CSC 209", "Web Technologies", 2, "ELECTIVE"}, {"MTH 211", "Linear Algebra I", 3, "ELECTIVE"}};
        for (Object[] c : catalogue) {
            course.put((String) c[0], created(ngoziB.post("/api/v1/academic/courses", Map.of("code", c[0], "title", c[1], "units", c[2], "level", 200, "semester", 1,
                    "offeredTo", List.of(Map.of("programmeId", programmeId, "kind", c[3]))))));
        }
        LocalDate s1 = today.minusDays(60), e1 = today.plusDays(60), s2 = e1.plusDays(10), e2 = s2.plusDays(120);
        JsonNode s = ok(ngoziB.post("/api/v1/academic/sessions", Map.of("name", sessionName, "makeActive", true, "semesters", List.of(
                Map.of("number", 1, "startsOn", s1.toString(), "endsOn", e1.toString(), "registration",
                        Map.of("opensOn", today.minusDays(1).toString(), "closesOn", today.plusDays(5).toString(), "lateClosesOn", today.plusDays(10).toString())),
                Map.of("number", 2, "startsOn", s2.toString(), "endsOn", e2.toString())))), 201);
        semesterId = s.at("/semesters/0/id").asText();

        belloId = created(ngoziB.post("/api/v1/people", Map.of("fullName", "Dr Funmi Bello", "email", bello,
                "roles", List.of(Map.of("role", "LECTURER", "scopeType", "COURSE", "scopeId", course.get("CSC 201"))))));
        lawalId = created(ngoziB.post("/api/v1/people", Map.of("fullName", "Dr Musa Lawal", "email", lawal,
                "roles", List.of(Map.of("role", "LECTURER", "scopeType", "COURSE", "scopeId", course.get("CSC 203"))))));
        adeId = created(ngoziB.post("/api/v1/people", Map.of("fullName", "Mrs Bisi Ade", "email", ade,
                "roles", List.of(Map.of("role", "CENTRE_COORDINATOR", "scopeType", "CENTRE", "scopeId", akureId)))));
        ok(put(ngoziB, "/api/v1/academic/staffing/courses/" + course.get("CSC 201"), Map.of("lecturerId", belloId, "notify", false)), 200);
        ok(put(ngoziB, "/api/v1/academic/staffing/courses/" + course.get("CSC 203"), Map.of("lecturerId", lawalId, "notify", false)), 200);
        ok(put(ngoziB, "/api/v1/academic/staffing/centres/" + akureId, Map.of("coordinatorId", adeId, "notify", false)), 200);
        belloB = new Browser(gw, wesleyHost);
        firstSignIn(belloB, bello);
        lawalB = new Browser(gw, wesleyHost);
        firstSignIn(lawalB, lawal);
        adeB = new Browser(gw, wesleyHost);
        firstSignIn(adeB, ade);

        adeolaId = addStudent("Okafor", "Adeola", "WU/ODL/24/0153", "AKR", adeolaEmail);
        chidiId = addStudent("Nwosu", "Chidi", "WU/ODL/24/0154", "AKR", chidiEmail);
        emekaId = addStudent("Obi", "Emeka", "WU/ODL/24/0219", "LAG", emekaEmail);
        adeola = activate("WU/ODL/24/0153", adeolaEmail);
        chidi = activate("WU/ODL/24/0154", chidiEmail);
        emeka = activate("WU/ODL/24/0219", emekaEmail);
        register(adeola, adeolaId);
        register(emeka, emekaId);

        // CSC 201's weeks in content-service: week 5 is the one open on the class day (it opened today); week 6 opens after it.
        for (JsonNode c : ok(belloB.get("/api/v1/content/courses"), 200).get("items")) {
            if (c.at("/course/code").asText().equals("CSC 201")) csc201Offering = c.get("offeringId").asText();
        }
        String[] titles = {"Arrays", "Recursion", "Sorting", "Linked lists I", "Linked lists II", "Stacks and queues"};
        for (int n = 1; n <= 6; n++) {
            LocalDate opens = n <= 5 ? today.minusWeeks(5 - n) : thursday.plusDays(4);
            ok(belloB.post("/api/v1/content/offerings/" + csc201Offering + "/weeks", Map.of("title", titles[n - 1], "opensOn", opens.toString())), 201);
        }
        ok(put(anon, "/api/v1/dev/live/fake", Map.of("failLinks", 0, "recordingAfterMinutes", 5)), 200);
        ok(anon.send("DELETE", "/api/v1/dev/live/clock", null, null), 200);
    }

    @AfterAll
    void resetClock() {
        if (anon != null) anon.send("DELETE", "/api/v1/dev/live/clock", null, null);
    }

    // ------------------------------------------------------------------ LC-02b: Google not connected, then connected

    @Test
    @Order(1)
    void googleMustBeConnectedFirst() {
        JsonNode g = ok(belloB.get("/api/v1/live/google"), 200);
        assertThat(g.get("status").asText()).isEqualTo("NOT_CONNECTED");
        assertThat(g.get("mode").asText()).isEqualTo("fake");
        assertThat(g.get("defaultMode").asText()).isEqualTo("GOOGLE_MEET");
        JsonNode courses = ok(belloB.get("/api/v1/live/courses"), 200);
        assertThat(courses.get("items")).hasSize(1);
        assertThat(courses.at("/items/0/label").asText()).isEqualTo("CSC 201 · 2 students");
        Browser.Res refused = belloB.post("/api/v1/live/classes", scheduleBody("Linked lists Q&A", thursday, "18:00", 60, thursday.plusWeeks(3), "GOOGLE_MEET", null));
        assertThat(error(refused, 409)).isEqualTo("google_not_connected");
        assertThat(refused.json().get("message").asText()).isEqualTo("Connect your Google account to create Meet links, or paste a meeting link instead.");
    }

    @Test
    @Order(2)
    void drBelloConnectsGoogle() {
        assertThat(connectGoogle(belloB, belloGoogle, "deny")).endsWith("/staff/live-classes?google=error&reason=cancelled");
        // Someone else cannot finish her connection: Dr Lawal's handoff opened in Dr Bello's browser is refused.
        Browser.Res start = lawalB.get("/api/v1/live/google/connect?returnTo=/staff/live-classes");
        String state = start.location().replaceAll("^.*state=([^&]+).*$", "$1");
        Browser.Res consent = lawalB.form("/api/v1/dev/live/google/consent", Map.of("state", state, "email", "musa.lawal@gmail.com", "decision", "allow"));
        Browser.Res cb = lawalB.follow(consent.location());
        lawalB.host = wesleyHost;
        assertThat(cb.location()).contains("/api/v1/live/google/handoff?code=");
        Browser.Res stolen = belloB.follow(cb.location());
        assertThat(stolen.location()).endsWith("google=error&reason=expired");
        assertThat(ok(lawalB.get("/api/v1/live/google"), 200).get("status").asText()).isEqualTo("NOT_CONNECTED");

        assertThat(connectGoogle(belloB, belloGoogle, "allow")).isEqualTo("/staff/live-classes?google=connected");
        JsonNode g = ok(belloB.get("/api/v1/live/google"), 200);
        assertThat(g.get("status").asText()).isEqualTo("CONNECTED");
        assertThat(g.get("email").asText()).isEqualTo(belloGoogle);
        assertThat(g.get("canRecord").asBoolean()).as("personal Gmail").isFalse();
        // An expired or unknown state is a plain page.
        assertThat(anon.get("/api/v1/live/google/callback?state=nope&code=x").status()).isEqualTo(400);
    }

    // ------------------------------------------------------------------ LC-02, LC-02c, LC-03, LC-03b

    @Test
    @Order(3)
    void clashWithHerCalendarIsShown() {
        Instant busyStart = ZonedDateTime.of(thursday.plusWeeks(1), LocalTime.of(18, 30), lagos).toInstant();
        ok(put(anon, "/api/v1/dev/live/fake", Map.of("busy", List.of(Map.of("email", belloGoogle, "start", busyStart.toString(),
                "end", busyStart.plus(Duration.ofMinutes(45)).toString(), "title", "Faculty board")))), 200);
        JsonNode p = ok(belloB.post("/api/v1/live/classes/preview", scheduleBody("Linked lists Q&A", thursday, "18:00", 60, thursday.plusWeeks(3), "GOOGLE_MEET", null)), 200);
        assertThat(p.get("count").asInt()).isEqualTo(4);
        assertThat(p.get("buttonLabel").asText()).isEqualTo("Schedule 4 classes");
        assertThat(p.get("untilLabel").asText()).endsWith(" · 4 classes");
        assertThat(p.get("clashes")).hasSize(1);
        assertThat(p.at("/clashes/0/kind").asText()).isEqualTo("CALENDAR");
        assertThat(p.at("/clashes/0/with").asText()).contains("Faculty board");
        assertThat(p.at("/suggestion/startTime").asText()).isNotBlank();
        Browser.Res clash = belloB.post("/api/v1/live/classes", scheduleBody("Linked lists Q&A", thursday, "18:00", 60, thursday.plusWeeks(3), "GOOGLE_MEET", null));
        assertThat(error(clash, 409)).isEqualTo("clash");
        assertThat(clash.json().get("message").asText()).contains("clashes with \"Faculty board\" in your Google Calendar").endsWith("Pick another time, or schedule anyway.");
        assertThat(clash.json().get("clashes")).hasSize(1);
        // The board meeting moves out of the way.
        ok(put(anon, "/api/v1/dev/live/fake", Map.of("busy", List.of(Map.of("email", belloGoogle, "start", busyStart.plus(Duration.ofDays(300)).toString(),
                "end", busyStart.plus(Duration.ofDays(300)).plus(Duration.ofMinutes(45)).toString(), "title", "Faculty board")))), 200);
        // Bad input: the drawer's preview answers 200 with the problems (nothing red while she types); Schedule refuses with 400.
        JsonNode half = ok(belloB.post("/api/v1/live/classes/preview", scheduleBody("Linked lists Q&A", today.minusDays(1), "18:00", 60, null, "LINK", "teams.microsoft.com/l/meetup-join/1")), 200);
        assertThat(half.get("count").asInt()).isZero();
        assertThat(half.get("clashes")).isEmpty();
        assertThat(half.at("/problems/date").asText()).contains("passed");
        assertThat(half.at("/problems/meetingUrl").asText()).startsWith("Paste the full meeting link");
        Browser.Res bad = belloB.post("/api/v1/live/classes", scheduleBody(" ", today.minusDays(1), "18:00", 5, null, "GOOGLE_MEET", null));
        assertThat(error(bad, 400)).isEqualTo("invalid");
        assertThat(bad.json().at("/fields/title").asText()).isNotBlank();
        assertThat(bad.json().at("/fields/date").asText()).contains("passed");
        assertThat(bad.json().at("/fields/durationMinutes").asText()).contains("15 minutes");
    }

    @Test
    @Order(4)
    void drBelloSchedulesTheWeeklyClass() throws Exception {
        JsonNode s = ok(belloB.post("/api/v1/live/classes", scheduleBody("Linked lists Q&A", thursday, "18:00", 60, thursday.plusWeeks(3), "GOOGLE_MEET", null)), 201);
        assertThat(s.get("message").asText()).isEqualTo("4 classes scheduled · 2 students told");
        assertThat(s.at("/series/linkStatus").asText()).isEqualTo("READY");
        assertThat(s.at("/series/modeLabel").asText()).isEqualTo("Google Meet · created for you");
        assertThat(s.at("/classes/0/access").asText()).isEqualTo("OPEN");
        assertThat(s.at("/classes/0/accessLabel").asText()).startsWith("Open access");
        assertThat(s.at("/series/joinUrl").asText()).startsWith("/api/v1/dev/live/meet/");
        JsonNode first = s.at("/classes/0");
        class1 = first.get("id").asText();
        class2 = s.at("/classes/1/id").asText();
        class3 = s.at("/classes/2/id").asText();
        class4 = s.at("/classes/3/id").asText();
        assertThat(first.get("whenLabel").asText()).endsWith(" · 6:00–7:00 pm");
        assertThat(first.get("ofCount").asInt()).isEqualTo(4);
        assertThat(first.get("students").asInt()).isEqualTo(2);
        assertThat(first.at("/told/count").asInt()).isEqualTo(2);
        assertThat(first.at("/reminders/dayBefore").asText()).isEqualTo("DUE");
        assertThat(first.get("state").asText()).isEqualTo("UPCOMING");
        JsonNode mail = email(adeolaEmail, "New live class: CSC 201 · Linked lists Q&A", 20);
        assertThat(mail).as("Adeola is told").isNotNull();
        assertThat(mail.get("body").asText()).contains("Join as \"Adeola Okafor 24/0153\"").contains("Weekly until");
        assertThat(email(chidiEmail, "New live class", 2)).as("not registered: not told").isNull();

        JsonNode list = ok(belloB.get("/api/v1/live/classes?tab=upcoming"), 200);
        assertThat(list.at("/counts/upcoming").asInt()).isEqualTo(4);
        assertThat(list.get("subtitle").asText()).contains("classes run on Google Meet");

        // The course's other class at the same time is a clash (her own class: she lectures it).
        Map<String, Object> again = scheduleBody("Extra Q&A", thursday, "18:30", 30, null, "GOOGLE_MEET", null);
        Browser.Res clash = ngoziB.post("/api/v1/live/classes", again);
        assertThat(error(clash, 409)).isEqualTo("clash");
        assertThat(clash.json().at("/clashes/0/kind").asText()).isEqualTo("OWN_CLASS");
    }

    @Test
    @Order(5)
    void meetLinkFailedThenRetried() throws Exception {
        ok(put(anon, "/api/v1/dev/live/fake", Map.of("failLinks", 1, "openAccess", false)), 200);
        LocalDate monday = thursday.plusDays(4);
        JsonNode s = ok(belloB.post("/api/v1/live/classes", scheduleBody("Week 6 intro", monday, "18:00", 60, null, "GOOGLE_MEET", null)), 201);
        mondayClass = s.at("/classes/0/id").asText();
        assertThat(s.at("/series/linkStatus").asText()).isEqualTo("FAILED");
        assertThat(s.get("message").asText()).contains("Google did not create the Meet link. Try again, or paste a meeting link.");
        assertThat(s.at("/classes/0/told").isMissingNode()).as("students are told only once a link exists").isTrue();
        assertThat(email(adeolaEmail, "Week 6 intro", 2)).isNull();
        JsonNode retried = ok(belloB.post("/api/v1/live/classes/" + mondayClass + "/link/retry", Map.of()), 200);
        assertThat(retried.get("linkStatus").asText()).isEqualTo("READY");
        assertThat(retried.get("message").asText()).isEqualTo("Meet link created · 2 students told");
        // Like personal Gmail: Google keeps its default access, so guests wait to be let in.
        assertThat(retried.get("access").asText()).isEqualTo("TRUSTED");
        assertThat(retried.get("accessLabel").asText()).isEqualTo("Students without a Google account wait for you to let them in (Google's setting for this account).");
        ok(put(anon, "/api/v1/dev/live/fake", Map.of("openAccess", true)), 200);
        assertThat(email(adeolaEmail, "Week 6 intro", 20)).isNotNull();
    }

    // ------------------------------------------------------------------ C-01, C-02: Adeola's week; refusals

    @Test
    @Order(6)
    void adeolaSeesTheClassButNoLinkYet() {
        Browser.Res week = adeola.get("/api/v1/live/me/classes?from=" + thursday + "&to=" + thursday);
        JsonNode w = ok(week, 200);
        assertThat(week.body()).as("no meeting link before Join").doesNotContain("/dev/live/meet/");
        assertThat(w.get("items")).hasSize(1);
        JsonNode c = w.at("/items/0");
        assertThat(c.get("joinAs").asText()).isEqualTo("Adeola Okafor 24/0153");
        assertThat(c.get("joinAdvice").asText()).contains("Stay 30 minutes or more to be marked present");
        assertThat(c.get("joinOpen").asBoolean()).isFalse();
        assertThat(c.get("joinLabel").asText()).isEqualTo("Join opens at 5:50 pm");
        assertThat(c.get("lecturer").asText()).isEqualTo("Dr Funmi Bello");
        assertThat(c.get("modeLabel").asText()).isEqualTo("Google Meet");
        Browser.Res early = adeola.post("/api/v1/live/me/classes/" + class1 + "/join", Map.of());
        assertThat(error(early, 409)).isEqualTo("not_open_yet");
        assertThat(early.json().get("message").asText()).startsWith("Join opens at 5:50 pm");

        assertThat(error(chidi.get("/api/v1/live/me/classes/" + class1), 403)).isEqualTo("not_registered");
        assertThat(ok(chidi.get("/api/v1/live/me/classes"), 200).get("items")).isEmpty();
        assertThat(error(lawalB.get("/api/v1/live/classes/" + class1), 403)).isEqualTo("not_your_course");
        JsonNode coord = ok(adeB.get("/api/v1/live/classes/" + class1), 200);
        assertThat(coord.get("canEdit").asBoolean()).isFalse();
        assertThat(error(adeB.post("/api/v1/live/classes/" + class1 + "/cancel", Map.of("message", "No")), 403)).isEqualTo("read_only");
        assertThat(error(adeola.get("/api/v1/live/classes/" + class1), 403)).isEqualTo("forbidden");
    }

    // ------------------------------------------------------------------ reminders and Join (C-02, C-03)

    @Test
    @Order(7)
    void remindedTheDayBeforeAndHalfAnHourBefore() throws Exception {
        clock(start1.minus(Duration.ofHours(24)).plusSeconds(60));
        jobs();
        assertThat(email(adeolaEmail, "Tomorrow: CSC 201 live class at 6:00 pm", 20)).isNotNull();
        jobs();
        assertThat(emails(adeolaEmail, "Tomorrow: CSC 201 live class")).as("once").isEqualTo(1);
        JsonNode c = ok(belloB.get("/api/v1/live/classes/" + class1), 200);
        assertThat(c.at("/reminders/dayBefore").asText()).isEqualTo("SENT");

        clock(start1.minus(Duration.ofMinutes(30)).plusSeconds(30));
        jobs();
        JsonNode soon = email(adeolaEmail, "CSC 201 class starts in 30 min (6:00 pm)", 20);
        assertThat(soon).isNotNull();
        assertThat(soon.get("body").asText()).contains("join as \"Adeola Okafor 24/0153\"");
        assertThat(email(emekaEmail, "CSC 201 class starts in 30 min", 20)).isNotNull();
    }

    @Test
    @Order(8)
    void joinTurnsOnTenMinutesBefore() {
        clock(start1.minus(Duration.ofMinutes(11)));
        assertThat(error(adeola.post("/api/v1/live/me/classes/" + class1 + "/join", Map.of()), 409)).isEqualTo("not_open_yet");
        clock(start1.minus(Duration.ofMinutes(10)));
        JsonNode j = ok(adeola.post("/api/v1/live/me/classes/" + class1 + "/join", Map.of()), 200);
        assertThat(j.get("url").asText()).startsWith("/api/v1/dev/live/meet/");
        assertThat(j.get("joinAs").asText()).isEqualTo("Adeola Okafor 24/0153");
        assertThat(j.get("fallback").asText()).contains("You do not need a Google account");
        JsonNode me = ok(adeola.get("/api/v1/live/me/classes/" + class1), 200);
        assertThat(me.get("state").asText()).isEqualTo("JOIN_OPEN");
        assertThat(me.get("joinOpen").asBoolean()).isTrue();
        JsonNode staff = ok(belloB.get("/api/v1/live/classes/" + class1), 200);
        assertThat(staff.get("state").asText()).isEqualTo("STARTING_SOON");
        assertThat(staff.get("canStart").asBoolean()).isTrue();
        assertThat(ok(belloB.post("/api/v1/live/classes/" + class1 + "/start", Map.of()), 200).get("url").asText()).startsWith("/api/v1/dev/live/meet/");
        clock(start1.plus(Duration.ofMinutes(4)));
        assertThat(ok(belloB.get("/api/v1/live/classes/" + class1), 200).get("stateLabel").asText()).isEqualTo("Live now · started 4 min ago");
        assertThat(ok(adeola.get("/api/v1/live/me/summary"), 200).at("/liveNow/id").asText()).isEqualTo(class1);
    }

    // ------------------------------------------------------------------ attendance (LC-05, LC-06, LC-06b, LC-06c)

    @Test
    @Order(9)
    void attendanceFromMeetIsMatched() throws Exception {
        ok(belloB.post("/api/v1/dev/live/classes/" + class1 + "/participants", Map.of("participants", List.of(
                Map.of("name", "Funmi Bello", "minutes", 62, "joinOffsetMinutes", -2),
                Map.of("name", "Adeola Okafor 24/0153", "minutes", 45, "joinOffsetMinutes", 2),
                Map.of("name", "Emeka", "minutes", 20, "joinOffsetMinutes", 5),
                Map.of("name", "Chidi Nwosu 24/0154", "minutes", 50, "joinOffsetMinutes", 1)))), 200);
        clock(end1.plus(Duration.ofMinutes(11)));
        jobs();
        JsonNode a = ok(belloB.get("/api/v1/live/classes/" + class1 + "/attendance"), 200);
        assertThat(a.get("status").asText()).isEqualTo("READY");
        assertThat(a.get("source").asText()).isEqualTo("MEET");
        assertThat(a.get("rule").asText()).isEqualTo("Present = 30 minutes or more, a rule set by the ODeL office.");
        assertThat(a.at("/counts/all").asInt()).isEqualTo(2);
        assertThat(a.at("/counts/present").asInt()).isEqualTo(1);
        assertThat(a.at("/counts/namesToCheck").asInt()).as("the nickname and someone not registered").isEqualTo(2);
        JsonNode adeolaRow = row(a, adeolaId);
        assertThat(adeolaRow.get("minutes").asInt()).isEqualTo(45);
        assertThat(adeolaRow.get("statusLabel").asText()).isEqualTo("Present");
        assertThat(adeolaRow.get("joinedLabel").asText()).isEqualTo("6:02 pm");
        assertThat(row(a, emekaId).get("statusLabel").asText()).isEqualTo("Absent");

        JsonNode names = ok(belloB.get("/api/v1/live/classes/" + class1 + "/attendance/names"), 200).get("items");
        assertThat(names).hasSize(2);
        String emekaName = null, chidiName = null;
        for (JsonNode n : names) {
            if (n.get("name").asText().equals("Emeka")) {
                emekaName = n.get("id").asText();
                assertThat(n.at("/suggestions/0/studentId").asText()).isEqualTo(emekaId);
            }
            if (n.get("name").asText().startsWith("Chidi")) chidiName = n.get("id").asText();
        }
        assertThat(error(adeB.post("/api/v1/live/classes/" + class1 + "/attendance/names/match", Map.of("matches", List.of(Map.of("nameId", emekaName, "studentId", emekaId)))), 403))
                .isEqualTo("read_only");
        assertThat(error(belloB.post("/api/v1/live/classes/" + class1 + "/attendance/names/match", Map.of("matches", List.of(Map.of("nameId", chidiName, "studentId", chidiId)))), 400))
                .isEqualTo("not_in_class");
        JsonNode matched = ok(belloB.post("/api/v1/live/classes/" + class1 + "/attendance/names/match", Map.of("matches", List.of(Map.of("nameId", emekaName, "studentId", emekaId)))), 200);
        assertThat(matched.get("message").asText()).isEqualTo("1 student matched");
        assertThat(matched.at("/counts/namesToCheck").asInt()).isEqualTo(1);
        ok(belloB.post("/api/v1/live/classes/" + class1 + "/attendance/names/" + chidiName + "/dismiss", Map.of()), 204);
        a = ok(belloB.get("/api/v1/live/classes/" + class1 + "/attendance"), 200);
        assertThat(a.at("/counts/namesToCheck").asInt()).isEqualTo(0);
        JsonNode emekaRow = row(a, emekaId);
        assertThat(emekaRow.get("minutes").asInt()).isEqualTo(20);
        assertThat(emekaRow.get("status").asText()).as("stayed 20 minutes").isEqualTo("ABSENT");
        assertThat(emekaRow.get("statusLabel").asText()).isEqualTo("Absent · 20 min in class");

        // Emeka missed it (Home's missed-class prompt), before his status is corrected.
        JsonNode missed = ok(emeka.get("/api/v1/live/me/summary"), 200).get("missed");
        assertThat(missed.get("id").asText()).isEqualTo(class1);
        assertThat(missed.at("/attendance/label").asText()).isEqualTo("You attended for 20 minutes");
        assertThat(missed.at("/recording/label").asText()).isEqualTo("The recording will be on the course page within a day");

        assertThat(error(put(belloB, "/api/v1/live/classes/" + class1 + "/attendance/" + emekaId, Map.of("status", "PRESENT", "reason", "x")), 400)).isEqualTo("invalid");
        JsonNode changed = ok(put(belloB, "/api/v1/live/classes/" + class1 + "/attendance/" + emekaId,
                Map.of("status", "PRESENT", "reason", "Power went off; he followed the rest on his phone.")), 200);
        assertThat(changed.get("status").asText()).isEqualTo("PRESENT");
        assertThat(changed.at("/changed/by").asText()).isEqualTo("Dr Funmi Bello");
        assertThat(changed.at("/changed/fromStatus").asText()).isEqualTo("ABSENT");
        JsonNode audit = ok(ngoziB.get("/api/v1/audit?action=LIVE_ATTENDANCE_CHANGED"), 200);
        assertThat(audit.toString()).contains("Emeka Obi (WU/ODL/24/0219) absent → present");

        // Adeola's own view; the coordinator sees only Akure; the export and the by-student view.
        assertThat(ok(adeola.get("/api/v1/live/me/classes/" + class1), 200).at("/attendance/label").asText()).isEqualTo("You attended for 45 minutes");
        JsonNode coord = ok(adeB.get("/api/v1/live/classes/" + class1 + "/attendance"), 200);
        assertThat(coord.get("items")).hasSize(1);
        assertThat(coord.at("/items/0/studentId").asText()).isEqualTo(adeolaId);
        String csv = belloB.get("/api/v1/live/classes/" + class1 + "/attendance.csv").body();
        assertThat(csv).startsWith("student,matric_number,centre,").contains("Adeola Okafor,WU/ODL/24/0153").contains("Power went off");
        JsonNode by = ok(belloB.get("/api/v1/live/attendance/by-student?courseId=" + course.get("CSC 201")), 200);
        assertThat(by.get("classesHeld").asInt()).isEqualTo(1);
        assertThat(by.at("/items/0/label").asText()).isEqualTo("1 of 1 · 100%");
    }

    JsonNode row(JsonNode list, String studentId) {
        for (JsonNode r : list.get("items")) if (r.get("studentId").asText().equals(studentId)) return r;
        throw new AssertionError("no row for " + studentId);
    }

    // ------------------------------------------------------------------ the recording on week 5 (LC-05c → LC-05, C-05, C-06)

    @Test
    @Order(10)
    void theRecordingAppearsOnWeek5() throws Exception {
        JsonNode c = recordingUntil(class1, "PUBLISHED", 90);
        assertThat(c.at("/recording/status").asText()).as(c.toString()).isEqualTo("PUBLISHED");
        assertThat(c.at("/recording/weekNumber").asInt()).isEqualTo(5);
        assertThat(c.at("/recording/statusLabel").asText()).isEqualTo("On the course page · Week 5");
        String itemId = c.at("/recording/itemId").asText();

        JsonNode week = ok(belloB.get("/api/v1/content/offerings/" + csc201Offering + "/weeks"), 200);
        String week5 = null;
        for (JsonNode w : week.get("items")) if (w.get("number").asInt() == 5) week5 = w.get("id").asText();
        JsonNode w5 = ok(belloB.get("/api/v1/content/weeks/" + week5), 200);
        assertThat(w5.get("items").toString()).contains(itemId).contains("Linked lists Q&A · class recording");

        JsonNode recs = ok(adeola.get("/api/v1/live/me/recordings"), 200);
        assertThat(recs.at("/items/0/classId").asText()).isEqualTo(class1);
        assertThat(recs.at("/items/0/status").asText()).isEqualTo("PUBLISHED");
        assertThat(recs.at("/items/0/itemId").asText()).isEqualTo(itemId);
        assertThat(ok(adeola.get("/api/v1/content/me/items/" + itemId), 200).toString()).contains("class recording");
        assertThat(email(adeolaEmail, "Recording ready: CSC 201 · Linked lists Q&A", 20)).isNotNull();

        // Hidden and shown again (LC-05d).
        assertThat(ok(belloB.post("/api/v1/live/classes/" + class1 + "/recording/hide", Map.of()), 200).at("/recording/status").asText()).isEqualTo("HIDDEN");
        assertThat(ok(adeola.get("/api/v1/live/me/recordings"), 200).get("items").toString()).doesNotContain(class1);
        assertThat(ok(belloB.post("/api/v1/live/classes/" + class1 + "/recording/show", Map.of()), 200).at("/recording/status").asText()).isEqualTo("PUBLISHED");
    }

    // ------------------------------------------------------------------ E-19, LC-04, LC-04d, E-18

    @Test
    @Order(11)
    void joiningAfterTheEnd() {
        Browser.Res late = adeola.post("/api/v1/live/me/classes/" + class1 + "/join", Map.of());
        assertThat(error(late, 409)).isEqualTo("class_ended");
        assertThat(late.json().get("message").asText()).isEqualTo("This class ended at 7:00 pm. The recording will be on the course page within a day.");
    }

    @Test
    @Order(12)
    void theNextClassMovesToFridayAndStudentsAreToldAtOnce() throws Exception {
        LocalDate friday = thursday.plusWeeks(1).plusDays(1);
        JsonNode moved = ok(belloB.post("/api/v1/live/classes/" + class2 + "/move", Map.of("scope", "THIS", "date", friday.toString(), "startTime", "18:00",
                "durationMinutes", 60, "message", "The faculty board meets on Thursday, so this week's class moves to Friday. Same Meet link.")), 200);
        assertThat(moved.get("message").asText()).isEqualTo("Class moved · 2 students told");
        assertThat(moved.at("/classes/0/date").asText()).isEqualTo(friday.toString());
        assertThat(moved.at("/classes/0/moved/fromLabel").asText()).endsWith("· 6:00 pm");
        JsonNode mail = email(adeolaEmail, "CSC 201 class moved to Fri", 20);
        assertThat(mail).isNotNull();
        assertThat(mail.get("body").asText()).contains("The faculty board meets on Thursday");
        JsonNode mine = ok(adeola.get("/api/v1/live/me/classes/" + class2), 200);
        assertThat(mine.at("/moved/message").asText()).contains("Same Meet link");

        // Moving the third class onto the Monday "Week 6 intro" clashes with her own class (LC-04d).
        Browser.Res clash = belloB.post("/api/v1/live/classes/" + class3 + "/move", Map.of("scope", "THIS", "date", thursday.plusDays(4).toString(), "startTime", "18:15"));
        assertThat(error(clash, 409)).isEqualTo("clash");
        assertThat(clash.json().at("/clashes/0/with").asText()).contains("your CSC 201 · Week 6 intro class");
    }

    // ------------------------------------------------------------------ E-17: cancelled after the reminders

    @Test
    @Order(13)
    void cancelledAfterTheReminders() throws Exception {
        Instant start3 = ZonedDateTime.of(thursday.plusWeeks(2), LocalTime.of(18, 0), lagos).toInstant();
        clock(start3.minus(Duration.ofHours(23)));
        jobs();
        assertThat(ok(belloB.get("/api/v1/live/classes/" + class3), 200).at("/reminders/dayBefore").asText()).isEqualTo("SENT");
        assertThat(error(belloB.post("/api/v1/live/classes/" + class3 + "/cancel", Map.of("message", " ")), 400)).isEqualTo("invalid");
        JsonNode c = ok(belloB.post("/api/v1/live/classes/" + class3 + "/cancel", Map.of("scope", "THIS",
                "message", "Thursday is a public holiday. We meet again the week after.")), 200);
        assertThat(c.get("message").asText()).isEqualTo("Class cancelled · 2 students told");
        JsonNode mail = email(adeolaEmail, "Cancelled: CSC 201 class", 20);
        assertThat(mail).isNotNull();
        assertThat(mail.get("body").asText()).contains("Thursday is a public holiday");
        JsonNode mine = ok(adeola.get("/api/v1/live/me/classes/" + class3), 200);
        assertThat(mine.get("state").asText()).isEqualTo("CANCELLED");
        assertThat(mine.at("/cancelled/by").asText()).isEqualTo("Dr Funmi Bello");
        assertThat(error(adeola.post("/api/v1/live/me/classes/" + class3 + "/join", Map.of()), 409)).isEqualTo("cancelled");
        clock(start3.minus(Duration.ofMinutes(20)));
        jobs();
        assertThat(ok(belloB.get("/api/v1/live/classes/" + class3), 200).at("/reminders/soon").asText()).as("reminders stop").isEqualTo("STOPPED");
        // Put back on, then cancelled for good.
        clock(start3.minus(Duration.ofHours(23)));
        assertThat(ok(belloB.post("/api/v1/live/classes/" + class3 + "/restore", Map.of()), 200).get("status").asText()).isEqualTo("SCHEDULED");
        assertThat(email(adeolaEmail, "CSC 201 class is back on", 20)).isNotNull();
        ok(belloB.post("/api/v1/live/classes/" + class3 + "/cancel", Map.of("message", "Thursday is a public holiday after all.")), 200);
    }

    // ------------------------------------------------------------------ LC-05b, E-20, attendance by CSV

    @Test
    @Order(14)
    void noRecordingAfter24HoursAndAttendanceFromAZoomFile() throws Exception {
        LocalDate friday = thursday.plusWeeks(1).plusDays(1);
        Instant start2 = ZonedDateTime.of(friday, LocalTime.of(18, 0), lagos).toInstant(), end2 = start2.plus(Duration.ofHours(1));
        ok(belloB.post("/api/v1/dev/live/classes/" + class2 + "/recording", Map.of("never", true)), 200);
        clock(end2.plus(Duration.ofMinutes(15)));
        jobs();
        JsonNode c = ok(belloB.get("/api/v1/live/classes/" + class2), 200);
        assertThat(c.at("/recording/status").asText()).isEqualTo("WAITING");
        assertThat(c.at("/attendance/status").asText()).isEqualTo("COLLECTING");
        clock(end2.plus(Duration.ofHours(25)));
        jobs();
        c = ok(belloB.get("/api/v1/live/classes/" + class2), 200);
        assertThat(c.at("/recording/status").asText()).isEqualTo("NOT_FOUND");
        assertThat(c.at("/attendance/status").asText()).isEqualTo("NOT_AVAILABLE");
        assertThat(c.at("/attendance/label").asText()).startsWith("Meet gave no attendance");
        assertThat(email(bello, "No recording for CSC 201", 20)).isNotNull();
        assertThat(ok(belloB.post("/api/v1/live/classes/" + class2 + "/recording/not-recorded", Map.of()), 200).at("/recording/status").asText()).isEqualTo("NOT_RECORDED");
        JsonNode recs = ok(adeola.get("/api/v1/live/me/recordings"), 200);
        boolean greyed = false;
        for (JsonNode r : recs.get("items")) if (r.get("classId").asText().equals(class2)) greyed = r.get("status").asText().equals("NOT_RECORDED");
        assertThat(greyed).as("E-20 row").isTrue();

        // The Zoom participant list, uploaded by the browser to storage, then read.
        String zoom = "Meeting ID,Topic,Start Time,End Time,User Email,Duration (Minutes),Participants\n"
                + "812 3456 7890,CSC 201,x,y,funmi@x,60,2\n\n"
                + "Name (Original Name),User Email,Join Time,Leave Time,Duration (Minutes),Guest\n"
                + "Adeola Okafor 24/0153 (Adeola Okafor),," + zoomTime(start2.plus(Duration.ofMinutes(3))) + "," + zoomTime(start2.plus(Duration.ofMinutes(48))) + ",45,Yes\n"
                + "Emeka Obi 24/0219,," + zoomTime(start2.plus(Duration.ofMinutes(5))) + "," + zoomTime(start2.plus(Duration.ofMinutes(25))) + ",20,Yes\n";
        JsonNode link = ok(belloB.post("/api/v1/live/classes/" + class2 + "/attendance/uploads", Map.of("fileName", "participants.csv", "contentType", "text/csv", "size", zoom.length())), 200);
        assertThat(belloB.send("PUT", link.get("uploadUrl").asText(), zoom, "text/csv").status()).isEqualTo(200);
        JsonNode r = ok(belloB.post("/api/v1/live/classes/" + class2 + "/attendance/csv", Map.of("key", link.get("key").asText(), "fileName", "participants.csv")), 200);
        assertThat(r.get("format").asText()).isEqualTo("ZOOM");
        assertThat(r.get("message").asText()).isEqualTo("2 people read from the Zoom report · 2 matched · 0 names to check");
        JsonNode a = ok(belloB.get("/api/v1/live/classes/" + class2 + "/attendance"), 200);
        assertThat(a.get("source").asText()).isEqualTo("CSV");
        assertThat(row(a, adeolaId).get("status").asText()).isEqualTo("PRESENT");
        assertThat(row(a, emekaId).get("status").asText()).isEqualTo("ABSENT");
        Browser.Res notCsv = belloB.post("/api/v1/live/classes/" + class2 + "/attendance/csv", Map.of("key", "live/other/x.csv", "fileName", "x.csv"));
        assertThat(error(notCsv, 400)).isEqualTo("file_missing");
    }

    static String zoomTime(Instant t) {
        return java.time.format.DateTimeFormatter.ofPattern("MM/dd/yyyy hh:mm:ss a", Locale.US).format(t.atZone(ZoneId.of("Africa/Lagos")));
    }

    // ------------------------------------------------------------------ Google expired (Testing mode), a pasted Zoom link

    @Test
    @Order(15)
    void googleNeedsReconnecting() throws Exception {
        clock(Instant.now());
        ok(anon.post("/api/v1/dev/live/google/expire", Map.of("email", belloGoogle)), 200);
        Browser.Res r = belloB.post("/api/v1/live/classes", scheduleBody("Revision", thursday.plusWeeks(4), "10:00", 60, null, "GOOGLE_MEET", null));
        assertThat(error(r, 409)).isEqualTo("google_reconnect");
        assertThat(r.json().get("message").asText()).isEqualTo("Your Google connection has expired. Reconnect your Google account to keep creating Meet links.");
        assertThat(ok(belloB.get("/api/v1/live/google"), 200).get("status").asText()).isEqualTo("NEEDS_RECONNECT");
        assertThat(email(bello, "Reconnect your Google account", 20)).isNotNull();
        assertThat(connectGoogle(belloB, belloGoogle, "allow")).isEqualTo("/staff/live-classes?google=connected");
        assertThat(ok(belloB.post("/api/v1/live/classes", scheduleBody("Revision", thursday.plusWeeks(4), "10:00", 60, null, "GOOGLE_MEET", null)), 201)
                .at("/series/linkStatus").asText()).isEqualTo("READY");
    }

    @Test
    @Order(16)
    void drLawalPastesAZoomLink() {
        Browser.Res bad = lawalB.post("/api/v1/live/classes", scheduleBody("Pipelining", thursday.minusDays(1), "16:00", 60, null, "LINK", "zoom.us/j/1"));
        assertThat(error(bad, 400)).isEqualTo("invalid");
        assertThat(bad.json().at("/fields/meetingUrl").asText()).startsWith("Paste the full meeting link");
        JsonNode s = ok(lawalB.post("/api/v1/live/classes", scheduleBody("Pipelining", thursday.minusDays(1), "16:00", 60, null, "LINK", "https://zoom.us/j/81234567890")), 201);
        assertThat(s.at("/series/modeLabel").asText()).isEqualTo("Zoom link pasted by Dr Musa Lawal");
        csc203Class = s.at("/classes/0/id").asText();
        JsonNode mine = ok(adeola.get("/api/v1/live/me/classes/" + csc203Class), 200);
        assertThat(mine.get("modeLabel").asText()).isEqualTo("Zoom");
        assertThat(mine.has("accessLabel")).isFalse();

        // Scheduled 20 minutes ahead: both reminders' times have passed, so they are skipped, never sent late.
        ZonedDateTime soon = ZonedDateTime.now(lagos).plusMinutes(21).withSecond(0).withNano(0);
        if (soon.toLocalDate().equals(today)) {
            JsonNode quick = ok(lawalB.post("/api/v1/live/classes", scheduleBody("Quick catch-up", today,
                    String.format("%02d:%02d", soon.getHour(), soon.getMinute()), 30, null, "LINK", "https://zoom.us/j/81234567891")), 201);
            assertThat(quick.at("/classes/0/reminders/soon").asText()).isEqualTo("SKIPPED");
            assertThat(quick.at("/classes/0/reminders/soonNote").asText()).isEqualTo("Skipped: the class was scheduled less than 30 minutes ahead");
            assertThat(quick.at("/classes/0/reminders/dayBefore").asText()).isEqualTo("SKIPPED");
            jobs();
            assertThat(ok(lawalB.get("/api/v1/live/classes/" + quick.at("/classes/0/id").asText()), 200).at("/reminders/soon").asText()).isEqualTo("SKIPPED");
        }
        assertThat(error(lawalB.post("/api/v1/live/classes", scheduleBody("Mine", thursday, "08:00", 60, null, "GOOGLE_MEET", null)), 403)).isEqualTo("not_your_course");
    }
}
