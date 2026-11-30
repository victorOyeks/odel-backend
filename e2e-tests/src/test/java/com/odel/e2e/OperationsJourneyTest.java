package com.odel.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B10 full operations end-to-end, through the api-gateway of a running stack with the dev profile. A fresh university: Science → Mathematics
 * with B.Sc. Mathematics; MTH 202 Linear Algebra II (Prof. Kunle Ade, exam officer Mr Kayode Ojo) and four other 200L courses; the Akure
 * centre (Room 1 and the Hall) with Mrs Bisi Ade, Lagos with Mr Femi Ojo; Mr Femi Adewale (Registry), Dr Ronke Afolabi (ODeL director).
 * Adeola and Chidi (Akure) register.
 *
 * Journey:
 * 1. MTH 202 is an online proctored exam. Adeola's blocked camera stops her; she checks again, agrees, starts on her laptop; her phone is
 *    refused; photos are taken (one too large, refused); she switches tab twice and submits. The sitting is flagged and her score is held
 *    from results; a lecturer and the director cannot decide; Kayode clears it with a note; the score is released and Adeola is told.
 * 2. Adeola asks for an official transcript by email; Chidi, whose results are held, is refused. The Registry holds it, releases it and
 *    signs it; anyone verifies the code; the receiver opens the PDF; Adeola downloads her copy.
 * 3. A broadsheet for the programme at 200 level as Excel and PDF; the NUC pack (a zip) built, listed under past packs and downloaded again.
 * 4. A room clash is refused with the free rooms offered; a weekly booking in the Hall; a room out of use cannot be booked; a power issue is
 *    logged at Akure (affecting exams), seen by the exam officer, assigned by the ODeL office and resolved, with its history.
 * 5. The provider finds Wesley by search, sets up a second university from the console alone (its first admin signs in to its colours),
 *    switches online exams off for it (its admin gets 403 feature_off), checks platform health, and looks at Adeola's account in a support
 *    view (reason and ticket required, time limit, every read audited). Another university's ids are not found.
 *
 * Run: ODEL_E2E_GATEWAY=http://localhost:9300 mvn -pl e2e-tests test -Dtest=OperationsJourneyTest
 */
@EnabledIfEnvironmentVariable(named = "ODEL_E2E_GATEWAY", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OperationsJourneyTest {
    static final ObjectMapper JSON = new ObjectMapper();
    final String gw = System.getenv("ODEL_E2E_GATEWAY");
    final String base = Optional.ofNullable(System.getenv("ODEL_E2E_BASE_DOMAIN")).orElse("localhost:3000");
    final String console = Optional.ofNullable(System.getenv("ODEL_E2E_CONSOLE_HOST")).orElse("console." + base);
    final String internalKey = Optional.ofNullable(System.getenv("ODEL_INTERNAL_API_KEY")).orElse("dev-internal-key");
    final String run = Long.toString(System.currentTimeMillis() % 1_000_000, 36) + Integer.toString(new Random().nextInt(1296), 36);
    final String slug = "wes-ops-" + run, host = slug + "." + base, domain = "wes-ops-" + run + ".edu.ng";
    final String crestSlug = "crest-" + run, crestHost = crestSlug + "." + base, crestDomain = "crest-" + run + ".edu.ng";
    final String ngozi = "ngozi.adebayo@" + domain, kayode = "kayode.ojo@" + domain, kunle = "kunle.ade@" + domain, bisi = "bisi.ade@" + domain,
            femiOjo = "femi.ojo@" + domain, adewale = "femi.adewale@" + domain, afolabi = "ronke.afolabi@" + domain, yemi = "yemi.adeoye@" + crestDomain;
    final String studentMail = "students-ops-" + run + ".test";
    final String adeolaEmail = "adeola.okafor@" + studentMail;
    final Set<String> usedCodes = new HashSet<>();
    final ZoneId lagos = ZoneId.of("Africa/Lagos");
    final LocalDate today = LocalDate.now(lagos);
    final int firstYear = today.getMonthValue() >= 8 ? today.getYear() : today.getYear() - 1;
    final String sessionName = firstYear + "/" + (firstYear + 1);
    final HttpClient http = HttpClient.newHttpClient();

    Browser chuka, ngoziB, kayodeB, kunleB, bisiB, femiOjoB, adewaleB, afolabiB, adeola, chidi, anon;
    String tenantId, crestId, semesterId, programmeId, akureId, lagosId, room1, hall;
    String adeolaId, chidiId, examId, sittingId, transcriptId, transcriptCode, issueId;
    final Map<String, String> course = new HashMap<>();

    // ------------------------------------------------------------------ helpers

    String code(String secret) {
        long now = Instant.now().getEpochSecond() / 30;
        for (long step = now - 1; step <= now + 1; step++) {
            String candidate = PlatformBaseJourneyTest.totp(secret, step);
            if (usedCodes.add(secret + candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("No unused code in the window");
    }

    void firstSignIn(Browser b, String email) {
        assertThat(b.googleSignIn(email)).startsWith("/auth/continue?next=");
        String secret = b.post("/api/v1/auth/mfa/setup", Map.of()).json().get("secret").asText();
        Browser.Res ok = b.post("/api/v1/auth/mfa/setup/confirm", Map.of("code", code(secret)));
        assertThat(ok.status()).as(ok.body()).isEqualTo(200);
    }

    void staff(String fullName, String email, String role, String scopeType, String scopeId) {
        Map<String, Object> roleBody = new LinkedHashMap<>();
        roleBody.put("role", role);
        roleBody.put("scopeType", scopeType);
        if (scopeId != null) {
            roleBody.put("scopeId", scopeId);
        }
        created(ngoziB.post("/api/v1/people", Map.of("fullName", fullName, "email", email, "roles", List.of(roleBody))));
    }

    Browser signedIn(String email) {
        Browser b = new Browser(gw, host);
        firstSignIn(b, email);
        return b;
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
                if (e.get("subject").asText().contains(subjectPart) && !e.get("status").asText().equals("QUEUED")) {
                    return e;
                }
            }
            Thread.sleep(300);
        }
        return null;
    }

    boolean bell(Browser b, String titlePart) {
        for (JsonNode n : ok(b.get("/api/v1/notifications"), 200).get("items")) {
            if (n.get("title").asText().contains(titlePart)) {
                return true;
            }
        }
        return false;
    }

    String addStudent(String surname, String first, String matric, String centre, String email) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("surname", surname);
        s.put("firstName", first);
        s.put("matricNumber", matric);
        s.put("programmeCode", "BSC-MTH-ODL");
        s.put("level", 200);
        s.put("centreCode", centre);
        s.put("email", email);
        s.put("sendWelcome", false);
        return created(ngoziB.post("/api/v1/students", s));
    }

    final Set<String> seenCodeMails = new HashSet<>();

    Browser activate(String matric, String email) throws InterruptedException {
        Browser b = new Browser(gw, host);
        b.get("/api/v1/public/context");
        Browser.Res start = b.post("/api/v1/auth/student/activation/start", Map.of("login", matric));
        assertThat(start.status()).as(start.body()).isEqualTo(200);
        String activationId = start.json().get("activationId").asText();
        String found = null;
        long until = System.currentTimeMillis() + 60_000;
        while (found == null && System.currentTimeMillis() < until) {
            for (JsonNode e : chuka.get("/api/v1/dev/emails?to=" + URLEncoder.encode(email, StandardCharsets.UTF_8)).json()) {
                boolean codeMail = e.get("subject").asText().contains("activation code") && !e.get("status").asText().equals("QUEUED");
                if (codeMail && seenCodeMails.add(e.get("body").asText())) {
                    Matcher m = Pattern.compile("\\b(\\d{6})\\b").matcher(e.get("body").asText());
                    if (m.find()) {
                        found = m.group(1);
                    }
                    break;
                }
            }
            if (found == null) {
                Thread.sleep(300);
            }
        }
        assertThat(found).as("activation code for " + email).isNotNull();
        String token = ok(b.post("/api/v1/auth/student/activation/verify", Map.of("activationId", activationId, "code", found)), 200).get("activationToken").asText();
        ok(b.post("/api/v1/auth/student/activation/password", Map.of("activationToken", token, "password", "Student2026", "confirmPassword", "Student2026")), 204);
        ok(b.post("/api/v1/auth/student/activation/complete", Map.of("activationToken", token, "acceptPrivacyNotice", true, "privacyNoticeVersion", "2026-11")), 200);
        return b;
    }

    void register(Browser b, String studentId) {
        ok(put(ngoziB, "/api/v1/dev/registration/fee-status", Map.of("studentId", studentId, "semesterId", semesterId, "status", "PAID")), 204);
        ok(b.post("/api/v1/registration/me/submit", Map.of("electiveIds", List.of(), "confirm", true)), 201);
    }

    /** Puts bytes straight into storage the way the browser does (the dev storage takes a signed PUT). */
    void putBytes(String url, byte[] body, String type) throws Exception {
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(gw + url)).header("X-Odel-Host", host)
                .header("Content-Type", type).PUT(HttpRequest.BodyPublishers.ofByteArray(body)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    }

    /** A direct internal call, as results-service makes it: the internal key and the university in X-Odel-Tenant-Id. */
    JsonNode internal(int port, String path) throws Exception {
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("X-Internal-Key", internalKey)
                .header("X-Odel-Tenant-Id", tenantId).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).as(path + " " + r.body()).isEqualTo(200);
        return JSON.readTree(r.body());
    }

    /** A download: its status and its first bytes (the Browser reads bodies as text, enough to see "%PDF" or "PK"). */
    HttpResponse<byte[]> download(Browser b, String method, String path) throws Exception {
        if (!b.cookies.containsKey("XSRF-TOKEN")) {
            b.get("/api/v1/public/context");
        }
        StringBuilder cookie = new StringBuilder();
        for (Map.Entry<String, String> c : b.cookies.entrySet()) {
            cookie.append(cookie.isEmpty() ? "" : "; ").append(c.getKey()).append('=').append(c.getValue());
        }
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(gw + path)).header("X-Odel-Host", b.host);
        if (!cookie.isEmpty()) {
            req.header("Cookie", cookie.toString());
        }
        if (b.cookies.containsKey("XSRF-TOKEN")) {
            req.header("X-XSRF-TOKEN", b.cookies.get("XSRF-TOKEN"));
        }
        req.method(method, HttpRequest.BodyPublishers.noBody());
        return http.send(req.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    static String start(byte[] body, int length) {
        return new String(body, 0, Math.min(length, body.length), StandardCharsets.ISO_8859_1);
    }

    static List<String> texts(JsonNode items, String field) {
        List<String> out = new ArrayList<>();
        for (JsonNode item : items) {
            out.add(item.at(field).asText());
        }
        return out;
    }

    // ------------------------------------------------------------------ setup

    @BeforeAll
    void setUp() throws Exception {
        ConsoleSignIn.Result provider = ConsoleSignIn.signIn(gw, console, this::code);
        chuka = provider.browser();
        Map<String, Object> u = new LinkedHashMap<>();
        u.put("name", "Wesley University (" + slug + ")");
        u.put("shortName", "Wesley ODeL");
        u.put("slug", slug);
        u.put("googleDomain", domain);
        u.put("firstAdmin", Map.of("fullName", "Ngozi Adebayo", "email", ngozi));
        u.put("branding", Map.of("primaryColor", "#1A2368", "accentColor", "#C27808"));
        tenantId = created(chuka.post("/api/v1/platform/tenants", u));
        anon = new Browser(gw, host);
        ngoziB = signedIn(ngozi);

        String faculty = created(ngoziB.post("/api/v1/academic/faculties", Map.of("name", "Faculty of Science", "code", "SCI")));
        String dept = created(ngoziB.post("/api/v1/academic/departments", Map.of("facultyId", faculty, "name", "Mathematics", "code", "MTH")));
        programmeId = created(ngoziB.post("/api/v1/academic/programmes", Map.of("departmentId", dept, "name", "B.Sc. Mathematics", "code", "BSC-MTH-ODL",
                "degree", "B.Sc.", "durationYears", 4, "entryLevels", List.of(100, 200))));
        akureId = created(ngoziB.post("/api/v1/academic/centres", Map.of("name", "Akure Study Centre", "code", "AKR", "address", "1 Oba Adesida Road",
                "state", "Ondo", "phone", "0803 555 0117")));
        lagosId = created(ngoziB.post("/api/v1/academic/centres", Map.of("name", "Lagos (Ikeja)", "code", "LAG", "address", "2 Allen Avenue",
                "state", "Lagos", "phone", "0803 555 0142")));
        room1 = created(ngoziB.post("/api/v1/academic/centres/" + akureId + "/rooms", Map.of("name", "Room 1", "seats", 30, "computers", 30)));
        hall = created(ngoziB.post("/api/v1/academic/centres/" + akureId + "/rooms", Map.of("name", "Hall", "seats", 120, "computers", 0)));
        Object[][] catalogue = {{"MTH 202", "Linear Algebra II"}, {"MTH 203", "Real Analysis"}, {"MTH 205", "Numerical Methods"}, {"STA 201", "Statistics"},
                {"GST 201", "Entrepreneurship Studies"}};
        for (Object[] c : catalogue) {
            course.put((String) c[0], created(ngoziB.post("/api/v1/academic/courses", Map.of("code", c[0], "title", c[1], "units", 3, "level", 200,
                    "semester", 1, "offeredTo", List.of(Map.of("programmeId", programmeId, "kind", "COMPULSORY"))))));
        }
        LocalDate s1 = today.minusDays(60), e1 = today.plusDays(60), s2 = e1.plusDays(10), e2 = s2.plusDays(120);
        JsonNode s = ok(ngoziB.post("/api/v1/academic/sessions", Map.of("name", sessionName, "makeActive", true, "semesters", List.of(
                Map.of("number", 1, "startsOn", s1.toString(), "endsOn", e1.toString(), "registration",
                        Map.of("opensOn", today.minusDays(1).toString(), "closesOn", today.plusDays(5).toString(), "lateClosesOn", today.plusDays(10).toString())),
                Map.of("number", 2, "startsOn", s2.toString(), "endsOn", e2.toString())))), 201);
        semesterId = s.at("/semesters/0/id").asText();

        String kayodeId = created(ngoziB.post("/api/v1/people", Map.of("fullName", "Mr Kayode Ojo", "email", kayode,
                "roles", List.of(Map.of("role", "EXAM_OFFICER", "scopeType", "UNIVERSITY")))));
        String kunleId = created(ngoziB.post("/api/v1/people", Map.of("fullName", "Prof. Kunle Ade", "email", kunle,
                "roles", List.of(Map.of("role", "LECTURER", "scopeType", "COURSE", "scopeId", course.get("MTH 202"))))));
        String bisiId = created(ngoziB.post("/api/v1/people", Map.of("fullName", "Mrs Bisi Ade", "email", bisi,
                "roles", List.of(Map.of("role", "CENTRE_COORDINATOR", "scopeType", "CENTRE", "scopeId", akureId)))));
        String femiOjoId = created(ngoziB.post("/api/v1/people", Map.of("fullName", "Mr Femi Ojo", "email", femiOjo,
                "roles", List.of(Map.of("role", "CENTRE_COORDINATOR", "scopeType", "CENTRE", "scopeId", lagosId)))));
        staff("Mr Femi Adewale", adewale, "REGISTRY", "UNIVERSITY", null);
        staff("Dr Ronke Afolabi", afolabi, "ODEL_DIRECTOR", "UNIVERSITY", null);
        ok(put(ngoziB, "/api/v1/academic/staffing/courses/" + course.get("MTH 202"), Map.of("lecturerId", kunleId, "examOfficerId", kayodeId, "notify", false)), 200);
        ok(put(ngoziB, "/api/v1/academic/staffing/centres/" + akureId, Map.of("coordinatorId", bisiId, "notify", false)), 200);
        ok(put(ngoziB, "/api/v1/academic/staffing/centres/" + lagosId, Map.of("coordinatorId", femiOjoId, "notify", false)), 200);
        kayodeB = signedIn(kayode);
        kunleB = signedIn(kunle);
        bisiB = signedIn(bisi);
        femiOjoB = signedIn(femiOjo);
        adewaleB = signedIn(adewale);
        afolabiB = signedIn(afolabi);

        adeolaId = addStudent("Okafor", "Adeola", "WU/ODL/24/0153", "AKR", adeolaEmail);
        chidiId = addStudent("Nwosu", "Chidi", "WU/ODL/24/0154", "AKR", "chidi.nwosu@" + studentMail);
        adeola = activate("WU/ODL/24/0153", adeolaEmail);
        register(adeola, adeolaId);
        chidi = activate("WU/ODL/24/0154", "chidi.nwosu@" + studentMail);
        register(chidi, chidiId);
    }

    // ------------------------------------------------------------------ 1. online proctored exam (PR-03, PX-01 … PX-07, PR-01 … PR-02b)

    @Test
    @Order(1)
    void aProctoredOnlineExamIsTakenFlaggedReviewedAndCleared() throws Exception {
        JsonNode bank = ok(kayodeB.post("/api/v1/exam/banks", Map.of("courseId", course.get("MTH 202"), "topics", List.of("Determinants"),
                "reviewRequired", false)), 201);
        String bankId = bank.get("id").asText();
        String topicId = bank.at("/topics/0/id").asText();
        Map<String, String> right = new LinkedHashMap<>();
        for (int i = 1; i <= 4; i++) {
            Map<String, Object> q = new LinkedHashMap<>();
            q.put("type", "SINGLE");
            q.put("text", "Question " + i + ": what is the determinant of [[2, 1], [4, " + (2 + i) + "]]?");
            q.put("options", List.of(Map.of("text", String.valueOf(2 * (2 + i) - 4), "correct", true), Map.of("text", "10", "correct", false),
                    Map.of("text", "-2", "correct", false), Map.of("text", "5", "correct", false)));
            q.put("topicId", topicId);
            q.put("difficulty", "EASY");
            JsonNode added = ok(kayodeB.post("/api/v1/exam/banks/" + bankId + "/questions", q), 201);
            right.put(added.get("id").asText(), added.at("/options/0/id").asText());
        }
        JsonNode exam = ok(kayodeB.post("/api/v1/exam/exams", Map.of("courseId", course.get("MTH 202"), "mode", "CBT")), 201);
        examId = exam.get("id").asText();
        Map<String, Object> setup = new LinkedHashMap<>();
        setup.put("durationMinutes", 60);
        setup.put("rules", List.of(Map.of("topicId", topicId, "easy", 4, "medium", 0, "hard", 0)));
        setup.put("scoresDueOn", today.plusDays(20).toString());
        assertThat(ok(put(kayodeB, "/api/v1/exam/exams/" + examId, setup), 200).at("/check/ok").asBoolean()).isTrue();

        // PR-03: online, proctored. Only the exam officer sets the rules; the window must hold the exam.
        Instant opens = Instant.now().minusSeconds(300);
        Map<String, Object> rules = new LinkedHashMap<>();
        rules.put("online", true);
        rules.put("opensAt", opens.toString());
        rules.put("closesAt", opens.plusSeconds(1800).toString());
        assertThat(ok(put(kayodeB, "/api/v1/exam/exams/" + examId + "/online-rules", rules), 400).at("/fields/closesAt").asText())
                .isEqualTo("The window is shorter than the exam (1 hour).");
        rules.put("closesAt", opens.plusSeconds(3 * 3600).toString());
        assertThat(error(put(kunleB, "/api/v1/exam/exams/" + examId + "/online-rules", rules), 403)).isEqualTo("read_only");
        JsonNode saved = ok(put(kayodeB, "/api/v1/exam/exams/" + examId + "/online-rules", rules), 200);
        assertThat(saved.get("online").asBoolean()).isTrue();
        assertThat(saved.get("snapshotIntervalSeconds").asInt()).isEqualTo(30);
        assertThat(saved.get("maxWarnings").asInt()).isEqualTo(3);
        assertThat(saved.get("allowedTabSwitches").asInt()).isEqualTo(1);
        assertThat(saved.get("keepSnapshotsDays").asInt()).isEqualTo(90);
        ok(kayodeB.post("/api/v1/exam/banks/" + bankId + "/lock", Map.of("until", today.plusDays(30).toString())), 200);
        assertThat(ok(kayodeB.post("/api/v1/exam/exams/" + examId + "/publish", Map.of()), 200).get("status").asText()).isEqualTo("PUBLISHED");

        // PX-01: her online exams; a blocked camera stops her and says why.
        JsonNode mine = ok(adeola.get("/api/v1/exam/online/exams"), 200);
        assertThat(texts(mine.get("items"), "/course/code")).containsExactly("MTH 202");
        assertThat(mine.at("/items/0/step").asText()).isEqualTo("CHECK");
        Browser.Res blocked = adeola.post("/api/v1/exam/online/exams/" + examId + "/check", Map.of("cameraAllowed", false, "browser", "Chrome 131",
                "browserSupported", true, "screenWidth", 1366, "screenHeight", 768));
        assertThat(error(blocked, 409)).isEqualTo("camera_blocked");
        assertThat(blocked.json().get("message").asText()).startsWith("This exam needs your camera, and your browser blocked it.");
        assertThat(error(adeola.post("/api/v1/exam/online/exams/" + examId + "/start", Map.of("deviceId", "laptop-1")), 409)).isEqualTo("check_first");
        JsonNode checked = ok(adeola.post("/api/v1/exam/online/exams/" + examId + "/check", Map.of("cameraAllowed", true, "browser", "Chrome 131",
                "browserSupported", true, "screenWidth", 1366, "screenHeight", 768)), 200);
        assertThat(checked.get("step").asText()).isEqualTo("CONSENT");
        // PX-02: consent recorded; not agreeing is refused with the way to a centre seat.
        assertThat(ok(adeola.post("/api/v1/exam/online/exams/" + examId + "/consent", Map.of("agreed", false)), 400).get("message").asText())
                .contains("ask the ODeL office for a seat at your centre");
        assertThat(ok(adeola.post("/api/v1/exam/online/exams/" + examId + "/consent", Map.of("agreed", true)), 200).get("step").asText()).isEqualTo("START");
        assertThat(error(chidi.get("/api/v1/exam/proctoring/exams"), 403)).isEqualTo("forbidden");

        // PX-04: she starts on her laptop; her phone is refused (noted for the exam officer); the laptop resumes.
        JsonNode started = ok(adeola.post("/api/v1/exam/online/exams/" + examId + "/start", Map.of("deviceId", "laptop-1")), 200);
        sittingId = started.at("/sitting/id").asText();
        assertThat(started.get("questions")).hasSize(4);
        assertThat(started.at("/questions/0/options/0/correct").isMissingNode() || started.at("/questions/0/options/0/correct").isNull()).isTrue();
        assertThat(started.at("/sitting/secondsLeft").asLong()).isBetween(3500L, 3600L);
        assertThat(error(adeola.post("/api/v1/exam/online/exams/" + examId + "/start", Map.of("deviceId", "phone-2")), 409)).isEqualTo("other_device");
        assertThat(ok(adeola.post("/api/v1/exam/online/exams/" + examId + "/start", Map.of("deviceId", "laptop-1")), 200).get("resumed").asBoolean()).isTrue();

        // Webcam photos straight to storage: a 400 KB photo is refused before and after the upload; two good ones are kept.
        String photos = "/api/v1/exam/online/sittings/" + sittingId + "/snapshots";
        assertThat(ok(adeola.post(photos + "/upload-link", Map.of("contentType", "image/jpeg", "size", 400 * 1024)), 400).get("error").asText()).isEqualTo("too_large");
        for (int i = 0; i < 2; i++) {
            JsonNode link = ok(adeola.post(photos + "/upload-link", Map.of("contentType", "image/jpeg", "size", 2048)), 200);
            putBytes(link.get("url").asText(), new byte[2048], "image/jpeg");
            ok(adeola.post(photos, Map.of("key", link.get("key").asText(), "takenAt", Instant.now().toString())), 200);
        }
        JsonNode sneaky = ok(adeola.post(photos + "/upload-link", Map.of("contentType", "image/jpeg", "size", 2048)), 200);
        putBytes(sneaky.get("url").asText(), new byte[400 * 1024], "image/jpeg");
        assertThat(error(adeola.post(photos, Map.of("key", sneaky.get("key").asText())), 400)).isEqualTo("too_large");

        // Two tab switches: two warnings of three.
        String events = "/api/v1/exam/online/sittings/" + sittingId + "/events";
        JsonNode first = ok(adeola.post(events, Map.of("type", "TAB_SWITCH")), 200);
        assertThat(first.get("message").asText()).isEqualTo("Warning 1 of 3: stay on the exam page. After 3 warnings your exam is submitted for review.");
        assertThat(ok(adeola.post(events, Map.of("type", "TAB_SWITCH")), 200).get("warningsLeft").asInt()).isEqualTo(1);

        // Answers autosave; three of four right; she submits.
        List<Map<String, Object>> answers = new ArrayList<>();
        int n = 0;
        for (Map.Entry<String, String> q : right.entrySet()) {
            String option = n < 3 ? q.getValue() : "wrong";
            answers.add(Map.of("questionId", q.getKey(), "optionIds", List.of(option)));
            n++;
        }
        assertThat(ok(put(adeola, "/api/v1/exam/online/sittings/" + sittingId + "/answers", Map.of("answers", answers)), 200).get("answers").asInt()).isEqualTo(4);
        JsonNode submitted = ok(adeola.post("/api/v1/exam/online/sittings/" + sittingId + "/submit", Map.of()), 200);
        assertThat(submitted.get("status").asText()).isEqualTo("SUBMITTED");
        assertThat(submitted.get("receipt").asText()).isEqualTo("MTH-ONL-0153");
        assertThat(submitted.get("result").asText()).isEqualTo("PENDING");
        assertThat(error(put(adeola, "/api/v1/exam/online/sittings/" + sittingId + "/answers", Map.of("answers", answers)), 409)).isEqualTo("already_submitted");

        // Flagged: the result waits (HELD, no score) in what results-service reads.
        JsonNode held = internal(9310, "/internal/exam/results?courseId=" + course.get("MTH 202") + "&semesterId=" + semesterId);
        assertThat(held.at("/items/0/status").asText()).isEqualTo("HELD");
        assertThat(held.at("/items/0/score").isNull() || held.at("/items/0/score").isMissingNode()).isTrue();

        // PR-01: the exam picker and the queue; PR-02: the timeline.
        JsonNode picker = ok(kayodeB.get("/api/v1/exam/proctoring/exams"), 200);
        assertThat(texts(picker.get("items"), "/course/code")).containsExactly("MTH 202");
        assertThat(picker.at("/items/0/toReview").asInt()).isEqualTo(1);
        JsonNode queue = ok(kayodeB.get("/api/v1/exam/proctoring/exams/" + examId + "/sittings"), 200);
        assertThat(queue.get("items")).hasSize(1);
        assertThat(texts(queue.at("/items/0/flags"), "/code")).containsExactly("TAB_SWITCHES", "OTHER_DEVICE");
        assertThat(queue.at("/items/0/flags/0/label").asText()).isEqualTo("Left the exam twice (1 allowed)");
        JsonNode detail = ok(kayodeB.get("/api/v1/exam/proctoring/sittings/" + sittingId), 200);
        assertThat(texts(detail.get("timeline"), "/kind")).containsSubsequence("CHECK", "CHECK", "CONSENT", "STARTED", "OTHER_DEVICE", "RESUMED",
                "TAB_SWITCH", "TAB_SWITCH", "SUBMITTED", "FLAGGED", "FLAGGED");
        assertThat(detail.get("photos")).hasSize(2);
        assertThat(detail.at("/photos/0/url").asText()).isNotBlank();
        assertThat(detail.at("/check/cameraOk").asBoolean()).isTrue();
        assertThat(detail.get("canDecide").asBoolean()).isTrue();

        // PR-02b: only the exam officer decides; a note is required; audited; the student is told.
        assertThat(error(kunleB.post("/api/v1/exam/proctoring/sittings/" + sittingId + "/decision", Map.of("decision", "CLEARED", "note", "Looks fine")), 403))
                .isEqualTo("not_exam_officer");
        assertThat(error(afolabiB.post("/api/v1/exam/proctoring/sittings/" + sittingId + "/decision", Map.of("decision", "CLEARED", "note", "Looks fine")), 403))
                .isEqualTo("read_only");
        assertThat(ok(kayodeB.post("/api/v1/exam/proctoring/sittings/" + sittingId + "/decision", Map.of("decision", "CLEARED", "note", "")), 400)
                .at("/fields/note").asText()).isEqualTo("Write what you saw (at least 5 characters).");
        JsonNode decided = ok(kayodeB.post("/api/v1/exam/proctoring/sittings/" + sittingId + "/decision", Map.of("decision", "CLEARED",
                "note", "Both tab switches were under ten seconds; the phone attempt was the same student, refused at once.")), 200);
        assertThat(decided.at("/review/status").asText()).isEqualTo("CLEARED");
        assertThat(decided.at("/review/by").asText()).isEqualTo("Mr Kayode Ojo");
        assertThat(error(kayodeB.post("/api/v1/exam/proctoring/sittings/" + sittingId + "/decision", Map.of("decision", "REFERRED", "note", "Second thoughts")), 409))
                .isEqualTo("already_decided");
        JsonNode released = internal(9310, "/internal/exam/results?courseId=" + course.get("MTH 202") + "&semesterId=" + semesterId);
        assertThat(released.at("/items/0/status").asText()).isEqualTo("SCORED");
        assertThat(released.at("/items/0/score").asDouble()).isEqualTo(3.0);
        assertThat(ok(adeola.get("/api/v1/exam/online/sittings/" + sittingId), 200).get("resultLabel").asText()).isEqualTo("Reviewed · released for marking");
        assertThat(email(adeolaEmail, "MTH 202 · Linear Algebra II online exam", 30)).as("decision email").isNotNull();
        assertThat(bell(adeola, "online exam")).isTrue();
        // Another student cannot open her sitting.
        assertThat(error(chidi.get("/api/v1/exam/online/sittings/" + sittingId), 404)).isEqualTo("not_found");
    }

    // ------------------------------------------------------------------ 2. transcripts (TR-00 … TR-04, RX-01 … RX-02d)

    @Test
    @Order(2)
    void aTranscriptIsRequestedHeldSignedAndVerified() throws Exception {
        String lastSession = (firstYear - 1) + "/" + firstYear;
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String matric : List.of("WU/ODL/24/0153", "WU/ODL/24/0154")) {
            rows.add(Map.of("matricNumber", matric, "session", lastSession, "semester", 1, "courseCode", "MTH 101", "courseTitle", "Elementary Mathematics I",
                    "units", 3, "grade", "A", "point", 5, "total", 74));
            rows.add(Map.of("matricNumber", matric, "session", lastSession, "semester", 1, "courseCode", "GST 101", "courseTitle", "Use of English",
                    "units", 2, "grade", "B", "point", 4, "total", 63));
        }
        assertThat(ok(ngoziB.post("/api/v1/results/history/imports", Map.of("rows", rows)), 200).get("added").asInt()).isEqualTo(4);

        // A student whose results are held cannot ask.
        ok(adewaleB.post("/api/v1/results/holds", Map.of("studentId", chidiId, "semesterId", semesterId, "reason", "CONDUCT",
                "note", "Exam misconduct panel, case 14")), 201);
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("type", "OFFICIAL");
        request.put("delivery", "EMAIL");
        request.put("receiverName", "MTN Foundation Scholarships");
        request.put("receiverEmail", "scholarships-" + run + "@mtnfoundation.test");
        request.put("purpose", "Scholarship application");
        Browser.Res refused = chidi.post("/api/v1/results/me/transcripts", request);
        assertThat(error(refused, 409)).isEqualTo("on_hold");
        assertThat(refused.json().get("message").asText()).isEqualTo("Results are on hold (a conduct case), so a transcript cannot be issued yet. Contact the Registry.");

        // TR-01: she asks; the receiver's email is required for email delivery.
        assertThat(ok(adeola.post("/api/v1/results/me/transcripts", Map.of("type", "OFFICIAL", "delivery", "EMAIL")), 400).get("fields").has("receiverEmail")).isTrue();
        JsonNode asked = ok(adeola.post("/api/v1/results/me/transcripts", request), 201);
        transcriptId = asked.get("id").asText();
        assertThat(asked.get("number").asText()).isEqualTo("TRN-0001");
        assertThat(asked.get("feeLabel").asText()).isEqualTo("₦5,000");
        assertThat(asked.get("statusLabel").asText()).isEqualTo("Being checked by the Registry");
        assertThat(ok(adeola.get("/api/v1/results/me/transcripts"), 200).get("items")).hasSize(1);
        assertThat(error(adeola.get("/api/v1/results/me/transcripts/" + transcriptId + "/transcript.pdf"), 409)).isEqualTo("not_signed");

        // RX-01: the Registry's list; a lecturer cannot see it; the director reads but cannot sign.
        JsonNode list = ok(adewaleB.get("/api/v1/results/transcripts"), 200);
        assertThat(texts(list.get("items"), "/number")).containsExactly("TRN-0001");
        assertThat(list.at("/counts/TO_CHECK").asInt()).isEqualTo(1);
        assertThat(error(kunleB.get("/api/v1/results/transcripts"), 403)).isEqualTo("forbidden");
        assertThat(error(afolabiB.post("/api/v1/results/transcripts/" + transcriptId + "/sign", Map.of()), 403)).isEqualTo("read_only");

        // RX-02: the full transcript; on hold with a message; release; sign.
        JsonNode check = ok(adewaleB.get("/api/v1/results/transcripts/" + transcriptId), 200);
        assertThat(check.at("/semesters/0/courses")).hasSize(2);
        assertThat(check.get("canSign").asBoolean()).isTrue();
        JsonNode onHold = ok(adewaleB.post("/api/v1/results/transcripts/" + transcriptId + "/hold", Map.of("reason", "The receiver's details need confirming",
                "message", "Please confirm the receiver's email address.")), 200);
        assertThat(onHold.at("/request/status").asText()).isEqualTo("ON_HOLD");
        assertThat(ok(adeola.get("/api/v1/results/me/transcripts/" + transcriptId), 200).get("holdMessage").asText())
                .isEqualTo("Please confirm the receiver's email address.");
        assertThat(error(adewaleB.post("/api/v1/results/transcripts/" + transcriptId + "/sign", Map.of()), 409)).isEqualTo("on_hold");
        ok(adewaleB.post("/api/v1/results/transcripts/" + transcriptId + "/release", Map.of()), 200);
        JsonNode signed = ok(adewaleB.post("/api/v1/results/transcripts/" + transcriptId + "/sign", Map.of()), 200);
        transcriptCode = signed.at("/request/code").asText();
        assertThat(transcriptCode).matches("TRN-[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}");
        assertThat(signed.at("/request/statusLabel").asText()).isEqualTo("Signed and sent");

        // TR-04: anyone checks the code; the receiver opens the signed PDF from the email; she downloads her copy.
        JsonNode verified = ok(anon.get("/api/v1/public/results/verify/" + transcriptCode), 200);
        assertThat(verified.get("document").asText()).isEqualTo("TRANSCRIPT");
        assertThat(verified.at("/student/fullName").asText()).isEqualTo("Adeola Okafor");
        assertThat(verified.get("message").asText()).startsWith("This official transcript is genuine. Signed for the Registrar by Mr Femi Adewale");
        assertThat(error(anon.get("/api/v1/public/results/verify/TRN-2222-2222"), 404)).isEqualTo("not_found");
        HttpResponse<byte[]> pdf = download(anon, "GET", "/api/v1/public/results/verify/" + transcriptCode + "/transcript.pdf");
        assertThat(pdf.statusCode()).isEqualTo(200);
        assertThat(start(pdf.body(), 4)).isEqualTo("%PDF");
        assertThat(email((String) request.get("receiverEmail"), "Official transcript of Adeola Okafor", 30)).as("receiver email").isNotNull();
        HttpResponse<byte[]> copy = download(adeola, "GET", "/api/v1/results/me/transcripts/" + transcriptId + "/transcript.pdf");
        assertThat(copy.statusCode()).isEqualTo(200);
        assertThat(start(copy.body(), 4)).isEqualTo("%PDF");
        assertThat(email(adeolaEmail, "Transcript TRN-0001", 30)).as("student told").isNotNull();
    }

    // ------------------------------------------------------------------ 3. broadsheet and the NUC pack

    @Test
    @Order(3)
    void aBroadsheetAndTheNucPackAreDownloaded() throws Exception {
        // The lecturer opens MTH 202's sheet, so the semester has rows.
        assertThat(ok(kunleB.get("/api/v1/results/sheets"), 200).get("items")).isNotEmpty();
        JsonNode sheet = ok(adewaleB.get("/api/v1/results/broadsheet?semesterId=" + semesterId + "&programmeId=" + programmeId + "&level=200"), 200);
        assertThat(sheet.at("/department/name").asText()).isEqualTo("Mathematics");
        String query = "?semesterId=" + semesterId + "&programmeId=" + programmeId + "&level=200";
        HttpResponse<byte[]> xlsx = download(adewaleB, "GET", "/api/v1/results/broadsheet.xlsx" + query);
        assertThat(xlsx.statusCode()).isEqualTo(200);
        assertThat(start(xlsx.body(), 2)).isEqualTo("PK");
        HttpResponse<byte[]> pdf = download(adewaleB, "GET", "/api/v1/results/broadsheet.pdf" + query);
        assertThat(pdf.statusCode()).isEqualTo(200);
        assertThat(start(pdf.body(), 4)).isEqualTo("%PDF");
        assertThat(error(bisiB.get("/api/v1/results/broadsheet" + query), 403)).isEqualTo("forbidden");

        // The NUC pack: the store is worked out first; a coordinator cannot build it.
        long until = System.currentTimeMillis() + 60_000;
        Browser.Res refresh = ngoziB.post("/api/v1/dev/reporting/refresh", Map.of("nightly", false));
        while (refresh.status() == 409 && System.currentTimeMillis() < until) {
            Thread.sleep(500);
            refresh = ngoziB.post("/api/v1/dev/reporting/refresh", Map.of("nightly", false));
        }
        ok(refresh, 200);
        JsonNode completion = ok(afolabiB.get("/api/v1/reporting/reports/ASSESSMENT_COMPLETION?groupBy=CENTRE"), 200);
        assertThat(completion.get("title").asText()).contains("Assessment completion by centre");
        assertThat(texts(completion.get("columns"), "/key")).containsExactly("group", "students", "withCoursework", "completed", "notStarted");
        JsonNode results = ok(afolabiB.get("/api/v1/reporting/reports/RESULTS?groupBy=CENTRE&centreId=" + akureId), 200);
        assertThat(texts(results.get("rows"), "/0")).containsExactly("Akure Study Centre");
        HttpResponse<byte[]> zip = download(afolabiB, "POST", "/api/v1/reporting/nuc-packs");
        assertThat(zip.statusCode()).isEqualTo(200);
        assertThat(start(zip.body(), 2)).isEqualTo("PK");
        assertThat(zip.headers().firstValue("content-disposition").orElse("")).contains("nuc-pack-" + sessionName.replace('/', '-') + ".zip");
        JsonNode past = ok(afolabiB.get("/api/v1/reporting/nuc-packs"), 200);
        assertThat(past.get("items")).hasSize(1);
        assertThat(past.at("/items/0/files").asInt()).isEqualTo(23);
        HttpResponse<byte[]> again = download(afolabiB, "GET", "/api/v1/reporting/nuc-packs/" + past.at("/items/0/id").asText() + "/download");
        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(again.body()).isEqualTo(zip.body());
        assertThat(error(bisiB.get("/api/v1/reporting/nuc-packs"), 403)).isEqualTo("not_your_centre");
    }

    // ------------------------------------------------------------------ 4. room timetable and the centre issues log (CT-01 … CT-05b)

    @Test
    @Order(4)
    void aTimetableClashIsRefusedAndACentreIssueIsLoggedAndResolved() throws Exception {
        LocalDate day = today.plusDays(2);
        ok(bisiB.post("/api/v1/centre/centres/" + akureId + "/sessions", Map.of("kind", "TUTORIAL", "courseId", course.get("MTH 202"),
                "title", "MTH 202 revision", "roomId", room1, "date", day.toString(), "startTime", "10:00", "endTime", "12:00", "tellStudents", false)), 201);
        Map<String, Object> meeting = new LinkedHashMap<>();
        meeting.put("roomId", room1);
        meeting.put("type", "MEETING");
        meeting.put("title", "Tutors' meeting");
        meeting.put("date", day.toString());
        meeting.put("startTime", "11:00");
        meeting.put("endTime", "13:00");
        Browser.Res clash = bisiB.post("/api/v1/centre/centres/" + akureId + "/bookings", meeting);
        assertThat(error(clash, 409)).isEqualTo("room_busy");
        assertThat(clash.json().get("message").asText()).startsWith("Room 1 has MTH 202 revision at that time").endsWith("Free instead: Hall.");
        assertThat(clash.json().at("/freeRooms/0/name").asText()).isEqualTo("Hall");

        meeting.put("roomId", hall);
        meeting.put("repeatWeeks", 3);
        JsonNode booked = ok(bisiB.post("/api/v1/centre/centres/" + akureId + "/bookings", meeting), 201);
        assertThat(booked.get("bookings")).hasSize(3);
        assertThat(booked.get("message").asText()).isEqualTo("Hall booked for 3 weeks");
        // A tutorial cannot take the Hall over the meeting either.
        assertThat(error(bisiB.post("/api/v1/centre/centres/" + akureId + "/sessions", Map.of("courseId", course.get("MTH 202"), "roomId", hall,
                "date", day.toString(), "startTime", "12:00", "endTime", "14:00", "tellStudents", false)), 409)).isEqualTo("room_busy");
        JsonNode week = ok(bisiB.get("/api/v1/centre/centres/" + akureId + "/timetable?weekOf=" + day), 200);
        Map<String, List<String>> titles = new HashMap<>();
        for (JsonNode room : week.get("rooms")) {
            titles.put(room.get("name").asText(), texts(room.get("entries"), "/title"));
        }
        assertThat(titles.get("Room 1")).contains("MTH 202 revision");
        assertThat(titles.get("Hall")).contains("Tutors' meeting");
        assertThat(week.get("canBook").asBoolean()).isTrue();
        assertThat(error(femiOjoB.get("/api/v1/centre/centres/" + akureId + "/timetable"), 403)).isEqualTo("not_your_centre");

        // Out of use: nothing can be booked in it; back in use.
        ok(bisiB.post("/api/v1/centre/centres/" + akureId + "/rooms/" + room1 + "/out-of-use", Map.of("reason", "The roof is leaking")), 200);
        meeting.put("roomId", room1);
        meeting.put("repeatWeeks", 1);
        meeting.put("date", day.plusDays(1).toString());
        assertThat(error(bisiB.post("/api/v1/centre/centres/" + akureId + "/bookings", meeting), 409)).isEqualTo("room_out_of_use");
        ok(bisiB.post("/api/v1/centre/centres/" + akureId + "/rooms/" + room1 + "/back-in-use", Map.of()), 200);
        assertThat(ok(bisiB.post("/api/v1/centre/centres/" + akureId + "/bookings", meeting), 201).get("bookings")).hasSize(1);
        JsonNode cancelled = ok(bisiB.post("/api/v1/centre/bookings/" + booked.at("/bookings/0/id").asText() + "/cancel",
                Map.of("reason", "Meeting moved online", "series", true)), 200);
        assertThat(cancelled.get("cancelled").asInt()).isEqualTo(3);

        // CT-04: a power issue at Akure that affects exams; the exam officer sees it and is told.
        JsonNode logged = ok(bisiB.post("/api/v1/centre/centres/" + akureId + "/issues", Map.of("type", "POWER", "title", "Generator down since morning",
                "description", "The generator will not start; NEPA supply is off.", "roomId", room1, "affectsExams", true)), 201);
        issueId = logged.at("/issue/id").asText();
        assertThat(logged.at("/issue/status").asText()).isEqualTo("OPEN");
        assertThat(error(femiOjoB.get("/api/v1/centre/issues/" + issueId), 403)).isEqualTo("not_your_centre");
        assertThat(texts(ok(kayodeB.get("/api/v1/centre/issues?affectsExams=true"), 200).get("items"), "/title")).containsExactly("Generator down since morning");
        assertThat(email(kayode, "Akure Study Centre · Generator down since morning", 30)).as("exam officer told").isNotNull();
        // CT-05b: the ODeL office assigns it; the coordinator resolves it; every step is kept.
        assertThat(ok(ngoziB.post("/api/v1/centre/issues/" + issueId + "/updates", Map.of("note", "Electrician booked", "status", "ASSIGNED")), 400)
                .get("fields").has("assignedTo")).isTrue();
        ok(ngoziB.post("/api/v1/centre/issues/" + issueId + "/updates", Map.of("note", "Electrician booked for this afternoon", "status", "ASSIGNED",
                "assignedTo", "Mr Tunde (electrician)")), 200);
        assertThat(bell(bisiB, "Generator down since morning")).isTrue();
        JsonNode resolved = ok(bisiB.post("/api/v1/centre/issues/" + issueId + "/updates", Map.of("note", "Generator repaired, tested for an hour",
                "status", "RESOLVED")), 200);
        assertThat(resolved.at("/issue/status").asText()).isEqualTo("RESOLVED");
        assertThat(texts(resolved.get("history"), "/statusTo")).containsExactly("OPEN", "ASSIGNED", "RESOLVED");
        assertThat(error(adeola.get("/api/v1/centre/issues"), 403)).isEqualTo("forbidden");
    }

    // ------------------------------------------------------------------ 5. provider console (SA-01, SA-05c, SA-06, SA-07b, SA-08 … SA-09)

    @Test
    @Order(5)
    void theProviderSetsUpASecondUniversitySwitchesAFeatureOffAndUsesASupportView() throws Exception {
        JsonNode found = ok(chuka.get("/api/v1/platform/tenants?q=" + slug), 200);
        assertThat(texts(found.get("items"), "/slug")).containsExactly(slug);
        assertThat(found.at("/counts/SETTING_UP").asLong()).isGreaterThan(0);
        assertThat(error(chuka.get("/api/v1/platform/tenants?status=CLOSED"), 400)).isEqualTo("invalid");

        // SA-02 … SA-05: Crestfield from the console alone; its first admin signs in to its own colours (SA-05c).
        Map<String, Object> crest = new LinkedHashMap<>();
        crest.put("name", "Crestfield University (" + crestSlug + ")");
        crest.put("shortName", "CrestODL");
        crest.put("slug", crestSlug);
        crest.put("staffEmailDomain", crestDomain);
        crest.put("firstAdmin", Map.of("fullName", "Dr Yemi Adeoye", "email", yemi));
        crest.put("branding", Map.of("primaryColor", "#0F6E6E", "accentColor", "#E07A2E"));
        crestId = created(chuka.post("/api/v1/platform/tenants", crest));
        JsonNode context = ok(new Browser(gw, crestHost).get("/api/v1/public/context"), 200);
        assertThat(context.toString()).contains("#0F6E6E");
        Browser yemiB = new Browser(gw, crestHost);
        firstSignIn(yemiB, yemi);
        assertThat(ok(chuka.get("/api/v1/platform/tenants/" + crestId), 200).at("/firstAdmin/accepted").asBoolean()).isTrue();

        // SA-07 / SA-07b: switch online exams off for Crestfield, with a reason; its staff are refused with feature_off; Wesley is not.
        JsonNode features = ok(chuka.get("/api/v1/platform/tenants/" + crestId + "/features"), 200);
        assertThat(texts(features.get("items"), "/key")).contains("PROCTORED_EXAMS", "ASSESSMENTS", "FORUMS", "TRANSCRIPTS");
        assertThat(error(put(chuka, "/api/v1/platform/tenants/" + crestId + "/features/PROCTORED_EXAMS", Map.of("enabled", false)), 400)).isEqualTo("invalid");
        JsonNode off = ok(put(chuka, "/api/v1/platform/tenants/" + crestId + "/features/PROCTORED_EXAMS",
                Map.of("enabled", false, "reason", "Crestfield has not agreed its proctoring policy yet")), 200);
        assertThat(off.get("enabled").asBoolean()).isFalse();
        Browser.Res featureOff = yemiB.get("/api/v1/exam/proctoring/exams");
        assertThat(error(featureOff, 403)).isEqualTo("feature_off");
        assertThat(featureOff.json().get("message").asText()).isEqualTo("Online proctored exams are switched off for your university. Ask the ODeL office if you need them.");
        assertThat(ok(kayodeB.get("/api/v1/exam/proctoring/exams"), 200).get("items")).hasSize(1);
        assertThat(texts(ok(chuka.get("/api/v1/platform/audit?tenantId=" + crestId), 200).get("items"), "/action")).contains("FEATURE_SWITCHED");
        assertThat(error(ngoziB.get("/api/v1/platform/tenants/" + crestId + "/features"), 403)).isEqualTo("forbidden");

        // Another university's ids are not found.
        assertThat(error(yemiB.get("/api/v1/results/transcripts/" + transcriptId), 404)).isEqualTo("not_found");
        assertThat(error(yemiB.get("/api/v1/centre/issues/" + issueId), 404)).isEqualTo("not_found");

        // SA-06: platform health (no SMS anywhere).
        JsonNode health = ok(chuka.post("/api/v1/platform/health/check", Map.of()), 200);
        Map<String, Boolean> up = new HashMap<>();
        for (JsonNode s : health.get("services")) {
            up.put(s.get("name").asText(), s.get("up").asBoolean());
        }
        assertThat(up).containsEntry("exam-service", true).containsEntry("results-service", true).containsEntry("tenant-service", true);
        assertThat(health.at("/payments/reachable").asBoolean()).isTrue();
        assertThat(health.has("email")).isTrue();
        assertThat(health.has("video")).isTrue();
        assertThat(health.toString()).doesNotContain("SMS");

        // SA-08: a support view of Adeola's account: reason and ticket required, read-only, audited, ends with its time.
        JsonNode accounts = ok(chuka.get("/api/v1/platform/support-views/accounts?q=" + URLEncoder.encode(adeolaEmail, StandardCharsets.UTF_8)), 200);
        assertThat(accounts.get("items")).hasSize(1);
        String adeolaUser = accounts.at("/items/0/id").asText();
        assertThat(accounts.at("/items/0/kind").asText()).isEqualTo("STUDENT");
        assertThat(accounts.at("/items/0/university/id").asText()).isEqualTo(tenantId);
        Browser.Res noReason = chuka.post("/api/v1/platform/support-views", Map.of("userId", adeolaUser, "ticket", "TK-2047"));
        assertThat(error(noReason, 400)).isEqualTo("reason_required");
        assertThat(noReason.json().at("/fields/reason").asText()).isEqualTo("Say why you need to see this account (at least 10 characters).");
        JsonNode view = ok(chuka.post("/api/v1/platform/support-views", Map.of("userId", adeolaUser, "ticket", "TK-2047",
                "reason", "Adeola cannot see her MTH 202 review result")), 201);
        String viewId = view.get("id").asText();
        assertThat(view.at("/banner/text").asText()).startsWith("Support view of Adeola Okafor · read-only · ends ");
        assertThat(view.at("/banner/minutesLeft").asInt()).isEqualTo(30);
        assertThat(view.at("/account/email").asText()).isEqualTo(adeolaEmail);
        assertThat(texts(view.at("/account/roles"), "/role")).containsExactly("STUDENT");
        JsonNode read = ok(chuka.get("/api/v1/platform/support-views/" + viewId), 200);
        assertThat(read.get("status").asText()).isEqualTo("ACTIVE");
        assertThat(error(ngoziB.get("/api/v1/platform/support-views/" + viewId), 403)).isEqualTo("forbidden");
        ok(chuka.post("/api/v1/dev/support-views/" + viewId + "/expire", Map.of()), 204);
        Browser.Res ended = chuka.get("/api/v1/platform/support-views/" + viewId);
        assertThat(error(ended, 410)).isEqualTo("view_ended");
        assertThat(ended.json().get("message").asText()).startsWith("This support view ended at ");
        assertThat(texts(ok(chuka.get("/api/v1/platform/support-views?userId=" + adeolaUser), 200).get("items"), "/status")).containsExactly("EXPIRED");
        List<String> trail = texts(ok(chuka.get("/api/v1/platform/audit?tenantId=" + tenantId + "&size=200"), 200).get("items"), "/action");
        assertThat(trail).contains("SUPPORT_VIEW_STARTED", "SUPPORT_VIEW_READ");
    }
}
