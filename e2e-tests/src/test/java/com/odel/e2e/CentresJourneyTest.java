package com.odel.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B7 Centres end-to-end (Build plan B7, centre-service's half), through the api-gateway of a running stack with the dev profile.
 *
 * A fresh university: Akure (CBT Room 1: 30 computers; Hall B: 100 seats) coordinated by Mrs Bisi Ade, Lagos (Ikeja) with no
 * coordinator, Ondo with no students yet (CD-01b). Adeola pays her fee through the fake Paystack; Adeola, Dayo and Tunde register for
 * MTH 211, Funke does not; Kola is a Lagos student of MTH 211.
 *
 * Activity belongs to reporting-service (built in parallel): when nothing listens on :9314 this test stands in for it with a small
 * server answering the agreed interface (Adeola active; Dayo 16 and Funke 20 days inactive), so CD-01 shows 2 inactive students.
 *
 * 1. CD-01 shows Akure's students, today's MTH 211 tutorial and the inactive count; CD-01b for Ondo before any student.
 * 2. Mrs Ade messages the inactive students by filter (CD-02c) and Adeola alone (CD-08b): they get the email and the bell item;
 *    delivery per recipient; Kola (Lagos) cannot be messaged from Akure.
 * 3. She marks two CBT Room 1 computers out of service (CD-04b): capacity 30 → 28; one back in service (CD-04d) → 29; a check (CD-04g).
 * 4. She opens check-in (CD-06c): Adeola scans the QR (CI-02) and is present (CI-03), again → already; an old code has expired
 *    (CI-02b); Kola and Funke are not on the list (CI-02c); Dayo types the code (CI-02e); closed check-in (CI-02d). Offline batch sent
 *    twice (CD-06b), "some not marked" (CD-06d), saved, a correction with a reason (CD-05d), the register export, the reporting feed.
 * 5. Dr Afolabi (director) sees every centre, reads Akure's students (DR-02c), messages MTH 211's lecturer with the HOD copied (DR-05)
 *    and cannot change a centre; a centre with no coordinator cannot be messaged.
 * 6. Prof. Adebayo (management) opens the centre, downloads the student list and can change nothing.
 * Plus: the centre profile change request approved and declined (CD-07c, B17), notes (CD-03b), payments at the centre (D2 B26),
 * moving and cancelling a tutorial (CD-05c) with the students told, a coordinator refused another centre.
 *
 * Run: ODEL_E2E_GATEWAY=http://localhost:9300 mvn -pl e2e-tests test -Dtest=CentresJourneyTest
 */
@EnabledIfEnvironmentVariable(named = "ODEL_E2E_GATEWAY", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class CentresJourneyTest {
    static final ObjectMapper JSON = new ObjectMapper();
    final String gw = System.getenv("ODEL_E2E_GATEWAY");
    final String base = Optional.ofNullable(System.getenv("ODEL_E2E_BASE_DOMAIN")).orElse("localhost:3000");
    final String console = Optional.ofNullable(System.getenv("ODEL_E2E_CONSOLE_HOST")).orElse("console." + base);
    final String run = Long.toString(System.currentTimeMillis() % 1_000_000, 36) + Integer.toString(new Random().nextInt(1296), 36);
    final String slug = "wes-ctr-" + run, host = slug + "." + base, domain = "wes-ctr-" + run + ".edu.ng";
    final String ngozi = "ngozi.adebayo@" + domain, ade = "bisi.ade@" + domain, afolabi = "ronke.afolabi@" + domain,
            adebayo = "kunle.adebayo@" + domain, bello = "funmi.bello@" + domain, hod = "kehinde.adeyemi@" + domain;
    final String studentMail = "students-ctr-" + run + ".test";
    final Set<String> usedCodes = new HashSet<>();
    final ZoneId lagos = ZoneId.of("Africa/Lagos");
    final LocalDate today = LocalDate.now(lagos);
    final int firstYear = today.getMonthValue() >= 8 ? today.getYear() : today.getYear() - 1;
    final String sessionName = firstYear + "/" + (firstYear + 1);
    final HttpClient raw = HttpClient.newHttpClient();

    Browser chuka, ngoziB, adeB, directorB, managementB, anon;
    String tenantId, semesterId, programmeId, akure, lagosC, ondo, room1, hallB, tutorial, belloId, adeId;
    final Map<String, String> course = new HashMap<>(), student = new HashMap<>(), email = new HashMap<>();
    final Map<String, Browser> students = new HashMap<>();
    /** The stand-in for reporting-service, when it is not running: centreId → its students' activity. */
    HttpServer reportingStub;
    final Map<String, List<Map<String, Object>>> activity = new ConcurrentHashMap<>();

    // ------------------------------------------------------------------ helpers

    String code(String secret) {
        long now = Instant.now().getEpochSecond() / 30;
        for (long s = now - 1; s <= now + 1; s++) {
            String c = PlatformBaseJourneyTest.totp(secret, s);
            if (usedCodes.add(secret + c)) return c;
        }
        throw new IllegalStateException("No unused code in the window");
    }

    void firstSignIn(Browser b, String mail) {
        assertThat(b.googleSignIn(mail)).startsWith("/auth/continue?next=");
        String secret = b.post("/api/v1/auth/mfa/setup", Map.of()).json().get("secret").asText();
        Browser.Res ok = b.post("/api/v1/auth/mfa/setup/confirm", Map.of("code", code(secret)));
        assertThat(ok.status()).as(ok.body()).isEqualTo(200);
    }

    Browser staff(String mail) {
        Browser b = new Browser(gw, host);
        firstSignIn(b, mail);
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

    String person(String name, String mail, String role, String scopeType, String scopeId) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("role", role);
        r.put("scopeType", scopeType);
        if (scopeId != null) r.put("scopeId", scopeId);
        return created(ngoziB.post("/api/v1/people", Map.of("fullName", name, "email", mail, "roles", List.of(r))));
    }

    JsonNode mail(String to, String subjectPart, int seconds) throws InterruptedException {
        long until = System.currentTimeMillis() + seconds * 1000L;
        while (System.currentTimeMillis() < until) {
            JsonNode list = chuka.get("/api/v1/dev/emails?to=" + URLEncoder.encode(to, StandardCharsets.UTF_8)).json();
            for (JsonNode e : list) if (e.get("subject").asText().contains(subjectPart) && !e.get("status").asText().equals("QUEUED")) return e;
            Thread.sleep(300);
        }
        return null;
    }

    boolean bell(Browser b, String title) {
        for (JsonNode n : ok(b.get("/api/v1/notifications"), 200).get("items")) if (n.get("title").asText().equals(title)) return true;
        return false;
    }

    final Set<String> seenCodeMails = new HashSet<>();

    Browser activate(String matric, String mailTo) throws InterruptedException {
        Browser b = new Browser(gw, host);
        b.get("/api/v1/public/context");
        String activationId = ok(b.post("/api/v1/auth/student/activation/start", Map.of("login", matric)), 200).get("activationId").asText();
        String c = null;
        long until = System.currentTimeMillis() + 60_000;
        while (c == null && System.currentTimeMillis() < until) {
            for (JsonNode e : chuka.get("/api/v1/dev/emails?to=" + URLEncoder.encode(mailTo, StandardCharsets.UTF_8)).json()) {
                if (e.get("subject").asText().contains("activation code") && !e.get("status").asText().equals("QUEUED") && seenCodeMails.add(e.get("body").asText())) {
                    Matcher m = Pattern.compile("\\b(\\d{6})\\b").matcher(e.get("body").asText());
                    if (m.find()) c = m.group(1);
                    break;
                }
            }
            if (c == null) Thread.sleep(300);
        }
        assertThat(c).as("activation code for " + mailTo).isNotNull();
        String t = ok(b.post("/api/v1/auth/student/activation/verify", Map.of("activationId", activationId, "code", c)), 200).get("activationToken").asText();
        ok(b.post("/api/v1/auth/student/activation/password", Map.of("activationToken", t, "password", "Student2026", "confirmPassword", "Student2026")), 204);
        ok(b.post("/api/v1/auth/student/activation/complete", Map.of("activationToken", t, "acceptPrivacyNotice", true, "privacyNoticeVersion", "2026-11")), 200);
        return b;
    }

    void student(String key, String surname, String first, String matric, String centre, String elective) throws InterruptedException {
        String mailTo = first.toLowerCase() + "." + surname.toLowerCase() + "@" + studentMail;
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("surname", surname);
        s.put("firstName", first);
        s.put("matricNumber", matric);
        s.put("programmeCode", "BSC-CSC-ODL");
        s.put("level", 200);
        s.put("centreCode", centre);
        s.put("email", mailTo);
        s.put("sendWelcome", false);
        String id = created(ngoziB.post("/api/v1/students", s));
        student.put(key, id);
        email.put(key, mailTo);
        Browser b = activate(matric, mailTo);
        students.put(key, b);
        // registration-service's dev fee override lets them register; payment-service still says "not paid" unless they pay.
        ok(put(ngoziB, "/api/v1/dev/registration/fee-status", Map.of("studentId", id, "semesterId", semesterId, "status", "PAID")), 204);
        ok(b.post("/api/v1/registration/me/submit", Map.of("electiveIds", List.of(course.get("CSC 209"), course.get(elective)), "confirm", true)), 201);
    }

    JsonNode internal(String path) throws Exception {
        String url = Optional.ofNullable(System.getenv("ODEL_E2E_CENTRE_URL")).orElse("http://127.0.0.1:9313");
        String key = Optional.ofNullable(System.getenv("ODEL_E2E_INTERNAL_KEY")).orElse("dev-internal-key");
        HttpResponse<String> res = raw.send(HttpRequest.newBuilder(URI.create(url + path)).header("X-Internal-Key", key)
                .header("X-Odel-Tenant-Id", tenantId).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(res.statusCode()).as(res.body()).isEqualTo(200);
        return JSON.readTree(res.body());
    }

    Map<String, Object> act(String key, boolean inactive, int days) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("studentId", student.get(key));
        m.put("lastActiveAt", Instant.now().minus(Duration.ofDays(days)).toString());
        m.put("inactive", inactive);
        m.put("daysInactive", days);
        m.put("attendancePercent", inactive ? 20 : 90);
        return m;
    }

    /** reporting-service's night run (dev endpoint) as if at {@code at}; waits while another refresh of the university is running. */
    void nightRun(Instant at) throws InterruptedException {
        Map<String, Object> in = Map.of("nightly", true, "at", at.toString());
        long until = System.currentTimeMillis() + 60_000;
        Browser.Res r = ngoziB.post("/api/v1/dev/reporting/refresh", in);
        while (r.status() == 409 && System.currentTimeMillis() < until) {
            Thread.sleep(500);
            r = ngoziB.post("/api/v1/dev/reporting/refresh", in);
        }
        ok(r, 200);
    }

    /** centre-service keeps reporting's activity for up to a minute: waits until Akure's inactive list is (or is no longer) filled. */
    boolean awaitInactive(boolean any) throws Exception {
        long until = System.currentTimeMillis() + 75_000;
        while (true) {
            boolean has = ok(adeB.get("/api/v1/centre/centres/" + akure + "/students?activity=INACTIVE"), 200).path("items").size() > 0;
            if (has == any) return true;
            if (System.currentTimeMillis() > until) return false;
            Thread.sleep(2_000);
        }
    }

    /** The reporting-service interface (docs/api-b7-centres.md section 12), answered from {@link #activity}. */
    void startReportingStub() {
        try {
            reportingStub = HttpServer.create(new InetSocketAddress("127.0.0.1", 9314), 0);
        } catch (IOException e) {
            reportingStub = null;   // reporting-service itself is running: the activity numbers are its own
            return;
        }
        reportingStub.createContext("/internal/reporting/activity", ex -> {
            String path = ex.getRequestURI().getPath();
            String q = Optional.ofNullable(ex.getRequestURI().getQuery()).orElse("");
            Object body;
            if (path.endsWith("/summary")) {
                String centre = path.replaceAll(".*/centres/([^/]+)/summary", "$1");
                List<Map<String, Object>> items = activity.getOrDefault(centre, List.of());
                long inactive = items.stream().filter(m -> Boolean.TRUE.equals(m.get("inactive"))).count();
                body = Map.of("students", items.size(), "inactive", inactive,
                        "weeklyActivePercent", items.isEmpty() ? 0 : Math.round(100f * (items.size() - inactive) / items.size()), "computedAt", Instant.now().toString());
            } else {
                Matcher m = Pattern.compile("centreId=([0-9a-f-]+)").matcher(q);
                String centre = m.find() ? m.group(1) : "";
                body = Map.of("items", activity.getOrDefault(centre, List.of()), "computedAt", Instant.now().toString());
            }
            byte[] out = JSON.writeValueAsBytes(body);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        reportingStub.start();
    }

    @AfterAll
    void stopStub() {
        if (reportingStub != null) reportingStub.stop(0);
    }

    // ------------------------------------------------------------------ setup

    @BeforeAll
    void setUp() throws Exception {
        startReportingStub();
        anon = new Browser(gw, host);
        chuka = ConsoleSignIn.signIn(gw, console, this::code).browser();
        Map<String, Object> u = new LinkedHashMap<>();
        u.put("name", "Wesley University (" + slug + ")");
        u.put("shortName", "Wesley ODeL");
        u.put("slug", slug);
        u.put("googleDomain", domain);
        u.put("firstAdmin", Map.of("fullName", "Ngozi Adebayo", "email", ngozi));
        u.put("branding", Map.of("primaryColor", "#1A2368", "accentColor", "#C27808"));
        Browser.Res t = chuka.post("/api/v1/platform/tenants", u);
        assertThat(t.status()).as(t.body()).isEqualTo(201);
        tenantId = t.json().get("id").asText();
        ngoziB = staff(ngozi);
        assertThat(ngoziB.get("/api/v1/centre/me/sessions").status()).as("centre-service must be running (staff get 403 here)").isEqualTo(403);

        String faculty = created(ngoziB.post("/api/v1/academic/faculties", Map.of("name", "Faculty of Science", "code", "SCI")));
        String dept = created(ngoziB.post("/api/v1/academic/departments", Map.of("facultyId", faculty, "name", "Computer Science", "code", "CSC")));
        programmeId = created(ngoziB.post("/api/v1/academic/programmes", Map.of("departmentId", dept, "name", "B.Sc. Computer Science", "code", "BSC-CSC-ODL",
                "degree", "B.Sc.", "durationYears", 4, "entryLevels", List.of(100, 200))));
        akure = created(ngoziB.post("/api/v1/academic/centres", Map.of("name", "Akure Study Centre", "code", "AKR", "address", "1 Oba Adesida Road", "state", "Ondo", "phone", "0803 412 7712")));
        lagosC = created(ngoziB.post("/api/v1/academic/centres", Map.of("name", "Lagos (Ikeja) Study Centre", "code", "LAG", "address", "2 Allen Avenue", "state", "Lagos", "phone", "0803 555 0142")));
        ondo = created(ngoziB.post("/api/v1/academic/centres", Map.of("name", "Ondo (main campus)", "code", "OND", "address", "3 Yaba Street", "state", "Ondo", "phone", "0803 555 0199")));
        room1 = created(ngoziB.post("/api/v1/academic/centres/" + akure + "/rooms", Map.of("name", "CBT Room 1", "seats", 30, "computers", 30)));
        hallB = created(ngoziB.post("/api/v1/academic/centres/" + akure + "/rooms", Map.of("name", "Hall B", "seats", 100, "computers", 0)));
        created(ngoziB.post("/api/v1/academic/centres/" + lagosC + "/rooms", Map.of("name", "Room 1", "seats", 20, "computers", 0)));
        ok(put(ngoziB, "/api/v1/academic/centres/" + akure, Map.of("name", "Akure Study Centre", "code", "AKR", "address", "1 Oba Adesida Road",
                "state", "Ondo", "phone", "0803 412 7712", "runsCbt", true)), 200);

        Object[][] catalogue = {
                {"CSC 201", "Data Structures", 3, "COMPULSORY"}, {"CSC 203", "Computer Architecture", 3, "COMPULSORY"},
                {"CSC 205", "Discrete Mathematics", 2, "COMPULSORY"}, {"GST 201", "Entrepreneurship", 2, "COMPULSORY"},
                {"CSC 209", "Web Technologies", 2, "ELECTIVE"}, {"MTH 211", "Linear Algebra I", 3, "ELECTIVE"}, {"CSC 211", "Operating Systems", 3, "ELECTIVE"}};
        for (Object[] c : catalogue) {
            course.put((String) c[0], created(ngoziB.post("/api/v1/academic/courses", Map.of("code", c[0], "title", c[1], "units", c[2], "level", 200, "semester", 1,
                    "offeredTo", List.of(Map.of("programmeId", programmeId, "kind", c[3]))))));
        }
        LocalDate s1 = today.minusDays(60), e1 = today.plusDays(90), s2 = e1.plusDays(10), e2 = s2.plusDays(120);
        JsonNode s = ok(ngoziB.post("/api/v1/academic/sessions", Map.of("name", sessionName, "makeActive", true, "semesters", List.of(
                Map.of("number", 1, "startsOn", s1.toString(), "endsOn", e1.toString(), "registration",
                        Map.of("opensOn", today.minusDays(1).toString(), "closesOn", today.plusDays(5).toString(), "lateClosesOn", today.plusDays(10).toString())),
                Map.of("number", 2, "startsOn", s2.toString(), "endsOn", e2.toString())))), 201);
        semesterId = s.at("/semesters/0/id").asText();

        adeId = person("Mrs Bisi Ade", ade, "CENTRE_COORDINATOR", "CENTRE", akure);
        ok(put(ngoziB, "/api/v1/academic/staffing/centres/" + akure, Map.of("coordinatorId", adeId, "notify", false)), 200);
        belloId = person("Dr Funmi Bello", bello, "LECTURER", "COURSE", course.get("MTH 211"));
        person("Prof. Kehinde Adeyemi", hod, "HOD", "DEPARTMENT", dept);
        person("Dr Ronke Afolabi", afolabi, "ODEL_DIRECTOR", "UNIVERSITY", null);
        person("Prof. Kunle Adebayo", adebayo, "MANAGEMENT", "UNIVERSITY", null);
        ok(put(ngoziB, "/api/v1/academic/staffing/courses/" + course.get("MTH 211"), Map.of("lecturerId", belloId, "notify", false)), 200);
        adeB = staff(ade);
        directorB = staff(afolabi);
        managementB = staff(adebayo);

        student("adeola", "Okafor", "Adeola", "WU/ODL/24/0153", "AKR", "MTH 211");
        student("dayo", "Ige", "Dayo", "WU/ODL/24/0058", "AKR", "MTH 211");
        student("tunde", "Ajayi", "Tunde", "WU/ODL/24/0166", "AKR", "MTH 211");
        student("funke", "Ade", "Funke", "WU/ODL/24/0071", "AKR", "CSC 211");
        student("kola", "Obi", "Kola", "WU/ODL/25/0310", "LAG", "MTH 211");

        // Adeola pays the semester fee through the fake Paystack (B2): payment-service then says PAID.
        JsonNode resolved = ok(chuka.post("/api/v1/platform/payments/banks/resolve", Map.of("bankCode", "058", "accountNumber", "0123454521")), 200);
        ok(chuka.send("PUT", "/api/v1/platform/payments/universities/" + tenantId + "/settlement-account",
                Map.of("resolutionId", resolved.get("resolutionId").asText(), "confirmedAccountName", resolved.get("accountName").asText()), "application/json"), 200);
        JsonNode p = ok(students.get("adeola").post("/api/v1/payments", Map.of("method", "CARD")), 201);
        String url = p.at("/checkout/authorizationUrl").asText();
        assertThat(students.get("adeola").get(url + "/success").status()).isEqualTo(302);
        assertThat(ok(students.get("adeola").get("/api/v1/payments/return?reference=" + p.get("reference").asText()), 200).get("status").asText()).isEqualTo("PAID");

        activity.put(akure, List.of(act("adeola", false, 0), act("dayo", true, 16), act("tunde", false, 2), act("funke", true, 20)));
        activity.put(lagosC, List.of(act("kola", false, 1)));

        // Today's MTH 211 tutorial in Hall B: added for tomorrow 10:00 (students told), then moved (dev) to have started 5 minutes ago.
        JsonNode tut = ok(adeB.post("/api/v1/centre/centres/" + akure + "/sessions", Map.of("kind", "TUTORIAL", "courseId", course.get("MTH 211"),
                "title", "MTH 211 revision", "roomId", hallB, "date", today.plusDays(1).toString(), "startTime", "10:00", "endTime", "12:00",
                "facilitator", "Mr Dele Ojo", "tellStudents", true)), 201);
        tutorial = tut.get("id").asText();
        assertThat(tut.get("expected").asInt()).isEqualTo(3);
        assertThat(tut.get("message").asText()).isEqualTo("MTH 211 revision added · 3 students told");
        Instant start = ZonedDateTime.of(today.plusDays(1), LocalTime.of(10, 0), lagos).toInstant();
        long shift = Duration.between(start, Instant.now().minus(Duration.ofMinutes(5))).toMinutes();
        ok(adeB.post("/api/v1/dev/centre/sessions/" + tutorial + "/shift", Map.of("minutes", shift)), 200);
    }

    // ------------------------------------------------------------------ 1. CD-01, CD-01b, CD-02

    @Test
    @Order(1)
    void theCentreDashboardShowsAkuresStudentsTodaysTutorialAndTheInactiveCount() throws Exception {
        JsonNode mine = ok(adeB.get("/api/v1/centre/centres"), 200).get("items");
        assertThat(mine).hasSize(1);
        assertThat(mine.at("/0/name").asText()).isEqualTo("Akure Study Centre");
        assertThat(mine.at("/0/students").asInt()).isEqualTo(4);
        assertThat(mine.at("/0/coordinator/fullName").asText()).isEqualTo("Mrs Bisi Ade");

        JsonNode o = ok(adeB.get("/api/v1/centre/centres/" + akure + "/overview"), 200);
        assertThat(o.get("state").asText()).isEqualTo("READY");
        assertThat(o.at("/cards/students/count").asInt()).isEqualTo(4);
        assertThat(o.at("/cards/feePaid/count").asInt()).isEqualTo(1);
        assertThat(o.at("/cards/feePaid/filter/fee").asText()).isEqualTo("PAID");
        assertThat(o.at("/cards/registered/count").asInt()).isEqualTo(4);
        assertThat(o.get("today")).hasSize(1);
        assertThat(o.at("/today/0/title").asText()).isEqualTo("MTH 211 revision");
        assertThat(o.at("/today/0/room/name").asText()).isEqualTo("Hall B");
        assertThat(o.at("/today/0/expected").asInt()).isEqualTo(3);
        if (reportingStub != null) {
            assertThat(o.at("/cards/inactive/count").asInt()).isEqualTo(2);
            assertThat(o.at("/cards/inactive/label").asText()).isEqualTo("2 inactive students");
            assertThat(o.at("/cards/active/percent").asInt()).isEqualTo(50);
            assertThat(o.at("/activity/available").asBoolean()).isTrue();
        }
        assertThat(o.at("/cards/inactive/filter/activity").asText()).isEqualTo("INACTIVE");
        assertThat(o.at("/computers/total").asInt()).isEqualTo(30);

        // The card's filter opens its list (CD-02c).
        JsonNode list = ok(adeB.get("/api/v1/centre/centres/" + akure + "/students?activity=INACTIVE&sort=lastActive"), 200);
        if (reportingStub != null) {
            assertThat(list.get("total").asInt()).isEqualTo(2);
            assertThat(list.at("/items/0/fullName").asText()).isEqualTo("Funke Ade");
            assertThat(list.at("/items/0/activity/daysInactive").asInt()).isEqualTo(20);
            assertThat(list.at("/counts/inactive").asInt()).isEqualTo(2);
        }
        JsonNode adeola = ok(adeB.get("/api/v1/centre/centres/" + akure + "/students?q=0153"), 200);
        assertThat(adeola.get("total").asInt()).isEqualTo(1);
        assertThat(adeola.at("/items/0/fee/label").asText()).isEqualTo("Paid");
        assertThat(adeola.at("/items/0/registration/label").asText()).isEqualTo("Registered · 6 courses");
        assertThat(ok(adeB.get("/api/v1/centre/centres/" + akure + "/students?fee=NOT_PAID"), 200).get("total").asInt()).isEqualTo(3);
        assertThat(ok(adeB.get("/api/v1/centre/centres/" + akure + "/students?q=zzz"), 200).get("empty").asText()).isEqualTo("No students match. Clear the search or a filter.");
        assertThat(ok(adeB.get("/api/v1/centre/centres/" + akure + "/students?size=2&page=1"), 200).get("showing").asText()).isEqualTo("Showing 3–4 of 4");

        // A coordinator asking for another centre's data is refused; so is another centre's student.
        assertThat(error(adeB.get("/api/v1/centre/centres/" + lagosC + "/overview"), 403)).isEqualTo("not_your_centre");
        assertThat(error(adeB.get("/api/v1/centre/centres/" + lagosC + "/students"), 403)).isEqualTo("not_your_centre");
        assertThat(error(adeB.get("/api/v1/centre/centres/" + akure + "/students/" + student.get("kola")), 403)).isEqualTo("not_your_centre");
        // Students and lecturers have no centre pages.
        assertThat(error(students.get("adeola").get("/api/v1/centre/centres"), 403)).isEqualTo("forbidden");
        // Another university's centre id is unknown here.
        assertThat(error(adeB.get("/api/v1/centre/centres/" + UUID.randomUUID() + "/overview"), 404)).isEqualTo("not_found");

        // CD-01b: a centre with no students yet (the ODeL admin looks at Ondo).
        JsonNode empty = ok(ngoziB.get("/api/v1/centre/centres/" + ondo + "/overview"), 200);
        assertThat(empty.get("state").asText()).isEqualTo("NO_STUDENTS");
        assertThat(empty.at("/cards/students/count").asInt()).isZero();
        assertThat(empty.at("/checklist/0/label").asText()).isEqualTo("Students imported · by the ODeL office");
        assertThat(empty.at("/checklist/0/done").asBoolean()).isFalse();
        assertThat(ok(ngoziB.get("/api/v1/centre/centres/" + ondo + "/students"), 200).get("empty").asText())
                .isEqualTo("No students at this centre yet. The ODeL office imports them.");

        // The students on the list were told about the tutorial.
        assertThat(mail(email.get("adeola"), "MTH 211 revision at Akure Study Centre", 20)).isNotNull();
        boolean told = false;
        for (JsonNode n : ok(students.get("dayo").get("/api/v1/notifications"), 200).get("items")) told |= n.get("title").asText().startsWith("MTH 211 revision · ");
        assertThat(told).as("Dayo's bell item for the tutorial").isTrue();
    }

    // ------------------------------------------------------------------ 2. CD-02c, CD-08, CD-08b

    @Test
    @Order(2)
    void mrsAdeMessagesTheInactiveStudentsAndAdeolaAlone() throws Exception {
        Map<String, Object> filter = new LinkedHashMap<>();
        filter.put("activity", "INACTIVE");
        // With reporting-service itself running, its night run "as if" 15 days from now makes Akure's students inactive (put back below).
        if (reportingStub == null) {
            // The 15-minute refresh (at the real time) can undo the time-travelled night run before centre-service's minute-long cache
            // lets it through: run it again then.
            boolean seen = false;
            for (int i = 0; i < 3 && !seen; i++) {
                nightRun(Instant.now().plus(Duration.ofDays(15)));
                seen = awaitInactive(true);
            }
            assertThat(seen).as("inactive students after the night run").isTrue();
        }
        JsonNode m = ok(adeB.post("/api/v1/centre/centres/" + akure + "/messages", Map.of("to", Map.of("filter", filter),
                "subject", "We miss you at Akure", "body", "Come to Saturday's MTH 211 revision in Hall B. Call 0803 412 7712 if you need help.")), 201);
        if (reportingStub != null) {
            assertThat(m.get("count").asInt()).isEqualTo(2);
            assertThat(m.get("audience").asText()).isEqualTo("2 students · inactive 14+ days");
            assertThat(m.get("message").asText()).isEqualTo("Message sent to 2 students");
            JsonNode dayoMail = mail(email.get("dayo"), "We miss you at Akure", 30);
            assertThat(dayoMail).as("Dayo's email").isNotNull();
            assertThat(dayoMail.get("body").asText()).contains("Call 0803 412 7712").contains("Mrs Bisi Ade").contains("Centre coordinator · Akure Study Centre");
            assertThat(bell(students.get("dayo"), "We miss you at Akure")).isTrue();
            assertThat(bell(students.get("funke"), "We miss you at Akure")).isTrue();
            assertThat(bell(students.get("adeola"), "We miss you at Akure")).isFalse();
        }
        else {
            assertThat(m.get("count").asInt()).isPositive();
            assertThat(mail(email.get("dayo"), "We miss you at Akure", 30)).as("Dayo's email").isNotNull();
            assertThat(bell(students.get("dayo"), "We miss you at Akure")).isTrue();
            nightRun(Instant.now());
            awaitInactive(false);
        }
        assertThat(m.get("from").get("role").asText()).isEqualTo("Centre coordinator");

        // CD-08b: one student, from her record.
        JsonNode one = ok(adeB.post("/api/v1/centre/centres/" + akure + "/messages", Map.of("to", Map.of("studentIds", List.of(student.get("adeola"))),
                "subject", "Your Saturday place", "body", "Your place at the MTH 211 revision is kept.")), 201);
        assertThat(one.get("message").asText()).isEqualTo("Message sent to Adeola Okafor");
        assertThat(mail(email.get("adeola"), "Your Saturday place", 30)).isNotNull();
        assertThat(bell(students.get("adeola"), "Your Saturday place")).isTrue();
        JsonNode detail = ok(adeB.get("/api/v1/centre/messages/" + one.get("id").asText()), 200);
        assertThat(detail.at("/recipients/0/name").asText()).isEqualTo("Adeola Okafor");
        // .test addresses are recorded, never sent (notification-service): the delivery shows that, per recipient.
        assertThat(detail.at("/recipients/0/status").asText()).isIn("SENT", "SKIPPED");
        assertThat(detail.at("/recipients/0/email").asText()).startsWith("a•••@");
        assertThat(detail.at("/recipients/0/bell").asBoolean()).isTrue();
        assertThat(detail.at("/delivery/sent").asInt() + detail.at("/delivery/notSent").asInt()).isEqualTo(1);
        assertThat(ok(adeB.get("/api/v1/centre/messages?centreId=" + akure), 200).get("total").asInt()).isEqualTo(2);

        // Another centre's student cannot be messaged from Akure; empty messages are refused.
        Browser.Res bad = adeB.post("/api/v1/centre/centres/" + akure + "/messages", Map.of("to", Map.of("studentIds", List.of(student.get("adeola"), student.get("kola"))),
                "subject", "x", "body", "y"));
        assertThat(error(bad, 403)).isEqualTo("not_your_centre");
        assertThat(bad.json().get("message").asText()).isEqualTo("Kola Obi is a student at Lagos (Ikeja) Study Centre, not Akure Study Centre.");
        assertThat(error(adeB.post("/api/v1/centre/centres/" + akure + "/messages", Map.of("to", Map.of("studentIds", List.of(student.get("adeola"))),
                "subject", "", "body", "y")), 400)).isEqualTo("invalid");

        // CD-03, CD-03b: the record and a note.
        JsonNode note = ok(adeB.post("/api/v1/centre/centres/" + akure + "/students/" + student.get("adeola") + "/notes",
                Map.of("body", "Phone broken; uses the centre lab on Saturdays.")), 201);
        assertThat(note.get("by").asText()).isEqualTo("Mrs Bisi Ade");
        JsonNode rec = ok(adeB.get("/api/v1/centre/centres/" + akure + "/students/" + student.get("adeola")), 200);
        assertThat(rec.at("/student/matricNumber").asText()).isEqualTo("WU/ODL/24/0153");
        assertThat(rec.at("/registration/registered").asBoolean()).isTrue();
        assertThat(rec.at("/registration/courses")).hasSize(6);
        assertThat(rec.at("/fee/status").asText()).isEqualTo("PAID");
        assertThat(rec.at("/fee/reference").asText()).startsWith("WU-PF-");
        assertThat(rec.at("/notes/0/body").asText()).isEqualTo("Phone broken; uses the centre lab on Saturdays.");
        assertThat(error(adeB.post("/api/v1/centre/centres/" + akure + "/students/" + student.get("kola") + "/notes", Map.of("body", "x")), 403)).isEqualTo("not_your_centre");

        // CD-02b: exports.
        Browser.Res xlsx = adeB.get("/api/v1/centre/centres/" + akure + "/students/export?format=xlsx");
        assertThat(xlsx.status()).isEqualTo(200);
        Browser.Res pdf = adeB.get("/api/v1/centre/centres/" + akure + "/students/export?format=pdf&activity=INACTIVE");
        assertThat(pdf.status()).isEqualTo(200);
        assertThat(pdf.body()).startsWith("%PDF");

        // D2 B26: payments at my centre (read-only, no split).
        JsonNode pay = ok(adeB.get("/api/v1/centre/centres/" + akure + "/payments"), 200);
        assertThat(pay.at("/counts/paid").asInt()).isEqualTo(1);
        assertThat(pay.at("/counts/notPaid").asInt()).isEqualTo(3);
        assertThat(pay.at("/items/0/fullName").asText()).isEqualTo("Adeola Okafor");
        assertThat(pay.at("/items/0/reference").asText()).startsWith("WU-PF-");
        assertThat(pay.toString()).doesNotContain("centreShare").doesNotContain("providerShare").doesNotContain("12000");
    }

    // ------------------------------------------------------------------ 3. CD-04b, CD-04d, CD-04g

    JsonNode akureCbt(Browser b) {
        for (JsonNode c : ok(b.get("/api/v1/cbt/centres"), 200).get("items")) if (c.get("id").asText().equals(akure)) return c;
        throw new AssertionError("Akure not in /cbt/centres");
    }

    @Test
    @Order(3)
    void twoComputersOutOfServiceThenOneBack() {
        JsonNode before = akureCbt(adeB);
        assertThat(before.at("/rooms/0/name").asText()).isEqualTo("CBT Room 1");
        assertThat(before.at("/rooms/0/workingSeats").asInt()).isEqualTo(30);
        JsonNode r = ok(put(adeB, "/api/v1/cbt/rooms/" + room1 + "/out-of-order", Map.of("seats", List.of("A-27", "A-28"), "note", "Monitors broken",
                "backBy", today.plusDays(7).toString())), 200);
        assertThat(r.get("workingSeats").asInt()).isEqualTo(28);
        assertThat(akureCbt(adeB).get("workingSeats").asInt()).isEqualTo(28);
        JsonNode faults = ok(adeB.get("/api/v1/cbt/rooms/" + room1 + "/faults?open=true"), 200).get("items");
        assertThat(faults).hasSize(2);
        assertThat(faults.at("/0/reportedBy").asText()).isEqualTo("Mrs Bisi Ade");
        assertThat(faults.at("/0/note").asText()).isEqualTo("Monitors broken");

        JsonNode back = ok(adeB.post("/api/v1/cbt/rooms/" + room1 + "/seats/A-27/back-in-service", Map.of("fixedOn", today.toString(), "note", "New monitor")), 200);
        assertThat(back.at("/room/workingSeats").asInt()).isEqualTo(29);
        assertThat(back.get("message").asText()).isEqualTo("A-27 back in service · CBT Room 1 has 29 working");
        assertThat(akureCbt(adeB).get("workingSeats").asInt()).isEqualTo(29);
        assertThat(error(adeB.post("/api/v1/cbt/rooms/" + room1 + "/seats/A-27/back-in-service", Map.of()), 409)).isEqualTo("not_out_of_service");

        JsonNode check = ok(adeB.post("/api/v1/cbt/rooms/" + room1 + "/checks", Map.of("checkedOn", today.toString(), "allWorking", true)), 200);
        assertThat(check.get("message").asText()).startsWith("Check recorded · ");
        assertThat(ok(adeB.get("/api/v1/cbt/rooms/" + room1 + "/checks"), 200).get("label").asText()).endsWith("by Mrs Bisi Ade");

        // CD-01 follows.
        JsonNode o = ok(adeB.get("/api/v1/centre/centres/" + akure + "/overview"), 200);
        assertThat(o.at("/computers/working").asInt()).isEqualTo(29);
        assertThat(o.at("/computers/label").asText()).isEqualTo("1 computer out of service");
        assertThat(o.at("/computers/outOfService/0/seat").asText()).isEqualTo("A-28");
        // Management and the director cannot change computers.
        assertThat(error(managementB.post("/api/v1/cbt/rooms/" + room1 + "/seats/A-28/back-in-service", Map.of()), 403)).isEqualTo("read_only");
    }

    // ------------------------------------------------------------------ 4. CD-06c, CI-01 … CI-04, CD-06b, CD-06d, CD-05d

    JsonNode qr() {
        return ok(adeB.get("/api/v1/centre/sessions/" + tutorial + "/check-in"), 200);
    }

    @Test
    @Order(4)
    void saturdayTutorialCheckInByQr() throws Exception {
        JsonNode open = ok(adeB.post("/api/v1/centre/sessions/" + tutorial + "/check-in/open", Map.of("lateAfterMinutes", 15)), 200);
        assertThat(open.get("open").asBoolean()).isTrue();
        assertThat(open.get("rotateSeconds").asInt()).isEqualTo(20);
        assertThat(open.get("url").asText()).contains("/check-in?t=");
        assertThat(open.get("codeLabel").asText()).matches("[2-9A-Z]{3} [2-9A-Z]{3}");
        assertThat(open.get("label").asText()).isEqualTo("0 of 3 checked in");

        // CI-01: the card on Home.
        JsonNode home = ok(students.get("adeola").get("/api/v1/centre/me/sessions"), 200).get("items");
        assertThat(home).hasSize(1);
        assertThat(home.at("/0/checkIn/open").asBoolean()).isTrue();

        // CI-02 → CI-03: Adeola scans; again → already.
        JsonNode r = ok(students.get("adeola").post("/api/v1/centre/me/check-ins", Map.of("token", qr().get("token").asText())), 200);
        assertThat(r.get("result").asText()).isEqualTo("PRESENT");
        assertThat(r.get("message").asText()).startsWith("You're marked present for MTH 211 revision");
        JsonNode again = ok(students.get("adeola").post("/api/v1/centre/me/check-ins", Map.of("token", qr().get("token").asText())), 200);
        assertThat(again.get("result").asText()).isEqualTo("ALREADY");
        assertThat(ok(students.get("adeola").get("/api/v1/centre/me/sessions"), 200).at("/items/0/checkedInLabel").asText()).startsWith("Checked in · ");

        // CI-02c: an unlisted student (Lagos) and one of Akure not registered for MTH 211.
        Browser.Res kola = students.get("kola").post("/api/v1/centre/me/check-ins", Map.of("token", qr().get("token").asText()));
        assertThat(error(kola, 403)).isEqualTo("not_on_list");
        assertThat(kola.json().get("message").asText()).isEqualTo("You are not on the list for MTH 211 revision. It is for students registered for MTH 211 at Akure Study Centre.");
        assertThat(error(students.get("funke").post("/api/v1/centre/me/check-ins", Map.of("token", qr().get("token").asText())), 403)).isEqualTo("not_on_list");
        assertThat(qr().get("refused")).hasSize(2);
        // Staff cannot check in as students.
        assertThat(error(adeB.post("/api/v1/centre/me/check-ins", Map.of("token", qr().get("token").asText())), 403)).isEqualTo("forbidden");

        // CI-02b: a code from two windows ago has expired.
        String old = qr().get("token").asText();
        Instant expires = Instant.parse(qr().get("expiresAt").asText());
        Thread.sleep(Math.max(0, Duration.between(Instant.now(), expires).toMillis()) + 20_500);
        assertThat(error(students.get("dayo").post("/api/v1/centre/me/check-ins", Map.of("token", old)), 410)).isEqualTo("qr_expired");

        // CI-02e: no camera, Dayo types the code under the QR (spaces and case ignored).
        JsonNode typed = ok(students.get("dayo").post("/api/v1/centre/me/check-ins", Map.of("code", qr().get("codeLabel").asText().toLowerCase())), 200);
        assertThat(typed.get("result").asText()).isIn("PRESENT", "LATE");
        assertThat(error(students.get("tunde").post("/api/v1/centre/me/check-ins", Map.of("code", "ZZZ ZZZ")), 400)).isEqualTo("wrong_code");
        JsonNode live = qr();
        assertThat(live.get("label").asText()).isEqualTo("2 of 3 checked in");
        assertThat(live.get("recent")).hasSize(2);

        // CD-06b: an offline batch (made before Adeola's scan) changes nothing she did; sent twice it answers the same.
        String batch = UUID.randomUUID().toString();
        Map<String, Object> mark = new LinkedHashMap<>();
        mark.put("studentId", student.get("adeola"));
        mark.put("mark", "ABSENT");
        mark.put("markedAt", Instant.now().minus(Duration.ofMinutes(4)).toString());
        JsonNode b1 = ok(adeB.post("/api/v1/centre/sessions/" + tutorial + "/attendance/offline", Map.of("batchId", batch, "marks", List.of(mark))), 200);
        JsonNode b2 = ok(adeB.post("/api/v1/centre/sessions/" + tutorial + "/attendance/offline", Map.of("batchId", batch, "marks", List.of(mark))), 200);
        assertThat(b1.get("ignored").asInt()).isEqualTo(1);
        assertThat(b2).isEqualTo(b1);
        assertThat(b1.get("message").asText()).isEqualTo("Back online · attendance sent");

        // CI-02d: check-in closed.
        ok(adeB.post("/api/v1/centre/sessions/" + tutorial + "/check-in/close", Map.of()), 200);
        Browser.Res closed = students.get("tunde").post("/api/v1/centre/me/check-ins", Map.of("code", "ABC DEF"));
        assertThat(closed.status()).isIn(400, 409);
        JsonNode reg = ok(adeB.get("/api/v1/centre/sessions/" + tutorial + "/attendance"), 200);
        assertThat(reg.at("/counts/notMarked").asInt()).isEqualTo(1);

        // CD-06d: Tunde is not marked: asked first, then marked absent.
        Browser.Res ask = put(adeB, "/api/v1/centre/sessions/" + tutorial + "/attendance", Map.of("marks", List.of()));
        assertThat(error(ask, 409)).isEqualTo("some_not_marked");
        assertThat(ask.json().get("message").asText()).isEqualTo("1 student is not marked. Mark them absent, or go back and mark them.");
        JsonNode saved = ok(put(adeB, "/api/v1/centre/sessions/" + tutorial + "/attendance", Map.of("marks", List.of(), "notMarked", "ABSENT")), 200);
        assertThat(saved.get("message").asText()).isEqualTo("Attendance saved · 2 of 3 present");
        assertThat(error(put(adeB, "/api/v1/centre/sessions/" + tutorial + "/attendance", Map.of("marks", List.of(), "notMarked", "ABSENT")), 409)).isEqualTo("already_saved");

        // CD-05d: a correction needs a reason.
        assertThat(error(adeB.post("/api/v1/centre/sessions/" + tutorial + "/attendance/corrections",
                Map.of("studentId", student.get("tunde"), "mark", "LATE", "reason", "")), 400)).isEqualTo("invalid");
        JsonNode fixed = ok(adeB.post("/api/v1/centre/sessions/" + tutorial + "/attendance/corrections",
                Map.of("studentId", student.get("tunde"), "mark", "LATE", "reason", "Arrived after the register was taken")), 200);
        assertThat(fixed.at("/corrections/0/from").asText()).isEqualTo("ABSENT");
        assertThat(fixed.at("/corrections/0/to").asText()).isEqualTo("LATE");
        assertThat(fixed.at("/corrections/0/by").asText()).isEqualTo("Mrs Bisi Ade");
        assertThat(fixed.at("/counts/late").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(adeB.get("/api/v1/centre/sessions/" + tutorial + "/attendance/export?format=xlsx").status()).isEqualTo(200);

        // CI-02d after the register is saved: check-in is closed.
        Browser.Res late = students.get("tunde").post("/api/v1/centre/me/check-ins", Map.of("token", old));
        assertThat(error(late, 409)).isEqualTo("check_in_closed");
        assertThat(late.json().get("message").asText()).contains("Ask Mrs Bisi Ade to mark you.");

        // reporting-service's feed of marks.
        JsonNode feed = internal("/internal/centre/attendance?since=" + URLEncoder.encode(Instant.now().minus(Duration.ofHours(1)).toString(), StandardCharsets.UTF_8));
        assertThat(feed.get("items")).hasSize(3);
        assertThat(feed.at("/items/0/kind").asText()).isEqualTo("TUTORIAL");
        assertThat(feed.at("/items/0/centreId").asText()).isEqualTo(akure);
    }

    // ------------------------------------------------------------------ CD-05c, CD-07c

    @Test
    @Order(5)
    void aTutorialMovedAndCancelledAndAProfileChange() throws Exception {
        JsonNode t = ok(adeB.post("/api/v1/centre/centres/" + akure + "/sessions", Map.of("courseId", course.get("MTH 211"),
                "roomId", hallB, "date", today.plusDays(3).toString(), "startTime", "10:00", "endTime", "12:00", "tellStudents", false)), 201);
        String id = t.get("id").asText();
        assertThat(error(adeB.post("/api/v1/centre/centres/" + akure + "/sessions", Map.of("courseId", course.get("CSC 201"),
                "roomId", hallB, "date", today.plusDays(3).toString(), "startTime", "11:00", "endTime", "13:00")), 409)).isEqualTo("room_busy");
        assertThat(error(adeB.post("/api/v1/centre/centres/" + akure + "/sessions", Map.of("courseId", course.get("CSC 201"),
                "date", today.minusDays(1).toString(), "startTime", "13:00", "endTime", "12:00")), 400)).isEqualTo("invalid");
        JsonNode moved = ok(put(adeB, "/api/v1/centre/sessions/" + id, Map.of("courseId", course.get("MTH 211"), "roomId", hallB,
                "date", today.plusDays(4).toString(), "startTime", "09:00", "endTime", "11:00", "tellStudents", true)), 200);
        assertThat(moved.get("message").asText()).isEqualTo("Tutorial changed · 3 students told");
        assertThat(mail(email.get("dayo"), "MTH 211 tutorial has changed", 30)).isNotNull();
        assertThat(error(adeB.post("/api/v1/centre/sessions/" + id + "/cancel", Map.of("reason", "")), 400)).isEqualTo("invalid");
        JsonNode cancelled = ok(adeB.post("/api/v1/centre/sessions/" + id + "/cancel", Map.of("reason", "Hall B is being painted", "tellStudents", true)), 200);
        assertThat(cancelled.get("status").asText()).isEqualTo("CANCELLED");
        JsonNode gone = mail(email.get("tunde"), "MTH 211 tutorial is cancelled", 30);
        assertThat(gone).isNotNull();
        assertThat(gone.get("body").asText()).contains("Hall B is being painted");
        JsonNode sessions = ok(adeB.get("/api/v1/centre/centres/" + akure + "/sessions?when=ALL"), 200);
        assertThat(sessions.get("total").asInt()).isEqualTo(2);

        // CD-07b/c: the coordinator asks, the ODeL office approves; another request is declined with a reason.
        JsonNode req = ok(adeB.post("/api/v1/centre/centres/" + akure + "/change-requests", Map.of("field", "OPENING_HOURS",
                "proposed", "Mon–Sat 8:00 am – 7:00 pm", "reason", "Saturday tutorials run late")), 201);
        assertThat(req.get("banner").asText()).startsWith("Opening hours: change requested").endsWith("waiting for the ODeL office");
        assertThat(error(adeB.post("/api/v1/centre/centres/" + akure + "/change-requests", Map.of("field", "OPENING_HOURS", "proposed", "24 hours")), 409))
                .isEqualTo("request_open");
        assertThat(ok(adeB.get("/api/v1/centre/centres/" + akure + "/profile"), 200).at("/requests/0/status").asText()).isEqualTo("PENDING");
        assertThat(ok(adeB.get("/api/v1/centre/centres/" + akure + "/overview"), 200).at("/changeRequest/status").asText()).isEqualTo("PENDING");
        assertThat(error(adeB.post("/api/v1/centre/change-requests/" + req.get("id").asText() + "/approve", Map.of()), 403)).isEqualTo("forbidden");
        assertThat(ok(ngoziB.get("/api/v1/centre/change-requests?status=PENDING"), 200).get("pending").asInt()).isEqualTo(1);
        JsonNode approved = ok(ngoziB.post("/api/v1/centre/change-requests/" + req.get("id").asText() + "/approve", Map.of()), 200);
        assertThat(approved.get("banner").asText()).startsWith("Opening hours: approved ").endsWith(" by Ngozi Adebayo");
        JsonNode profile = ok(adeB.get("/api/v1/centre/centres/" + akure + "/profile"), 200);
        assertThat(profile.get("openingHours").asText()).isEqualTo("Mon–Sat 8:00 am – 7:00 pm");
        assertThat(profile.at("/computers/working").asInt()).isEqualTo(29);
        assertThat(mail(ade, "your Opening hours change was approved", 30)).isNotNull();
        JsonNode phone = ok(adeB.post("/api/v1/centre/centres/" + akure + "/change-requests", Map.of("field", "PHONE", "proposed", "0803 412 7799")), 201);
        assertThat(error(ngoziB.post("/api/v1/centre/change-requests/" + phone.get("id").asText() + "/decline", Map.of("reason", "")), 400)).isEqualTo("invalid");
        JsonNode declined = ok(ngoziB.post("/api/v1/centre/change-requests/" + phone.get("id").asText() + "/decline", Map.of("reason", "Use the university line")), 200);
        assertThat(declined.get("banner").asText()).isEqualTo("Phone: declined · Use the university line");
        assertThat(ok(adeB.get("/api/v1/centre/centres/" + akure + "/profile"), 200).at("/centre/phone").asText()).isEqualTo("0803 412 7712");
    }

    // ------------------------------------------------------------------ 5. the director (DR-02c, DR-05, DR-05b)

    @Test
    @Order(6)
    void drAfolabiSeesEveryCentreAndMessagesTheLecturer() throws Exception {
        assertThat(ok(directorB.get("/api/v1/centre/centres"), 200).get("items")).hasSize(3);
        JsonNode list = ok(directorB.get("/api/v1/centre/centres/" + lagosC + "/students"), 200);
        assertThat(list.get("total").asInt()).isEqualTo(1);
        JsonNode m = ok(directorB.post("/api/v1/centre/messages/staff", Map.of("to", "LECTURER", "courseId", course.get("MTH 211"), "copyHod", true,
                "subject", "MTH 211 is not ready", "body", "Week 5 has no content yet. Please add it this week.")), 201);
        assertThat(m.get("audience").asText()).isEqualTo("Dr Funmi Bello (lecturer, MTH 211) · copy: Prof. Kehinde Adeyemi (HOD)");
        JsonNode got = mail(bello, "MTH 211 is not ready", 30);
        assertThat(got).isNotNull();
        assertThat(got.get("body").asText()).contains("Dr Ronke Afolabi").contains("ODeL director");
        assertThat(mail(hod, "MTH 211 is not ready", 30)).isNotNull();
        // DR-05b: Lagos has no coordinator; Akure's is Mrs Ade.
        assertThat(error(directorB.post("/api/v1/centre/messages/staff", Map.of("to", "COORDINATOR", "centreId", lagosC, "subject", "x", "body", "y")), 409))
                .isEqualTo("no_recipient");
        ok(directorB.post("/api/v1/centre/messages/staff", Map.of("to", "COORDINATOR", "centreId", akure, "subject", "Help requests at Akure", "body", "Please look at them.")), 201);
        assertThat(bell(adeB, "Help requests at Akure")).isTrue();
        // The director reads but does not run the centre.
        assertThat(error(directorB.post("/api/v1/centre/centres/" + akure + "/sessions", Map.of("courseId", course.get("MTH 211"),
                "date", today.plusDays(2).toString(), "startTime", "10:00", "endTime", "11:00")), 403)).isEqualTo("read_only");
        assertThat(error(directorB.post("/api/v1/centre/centres/" + akure + "/change-requests", Map.of("field", "PHONE", "proposed", "0803 000 0000")), 403)).isEqualTo("read_only");
        // The coordinator cannot message staff.
        assertThat(error(adeB.post("/api/v1/centre/messages/staff", Map.of("to", "LECTURER", "courseId", course.get("MTH 211"), "subject", "x", "body", "y")), 403))
                .isEqualTo("forbidden");
    }

    // ------------------------------------------------------------------ 6. management (read only)

    @Test
    @Order(7)
    void profAdebayoReadsDownloadsAndCanChangeNothing() {
        assertThat(ok(managementB.get("/api/v1/centre/centres"), 200).get("items")).hasSize(3);
        assertThat(ok(managementB.get("/api/v1/centre/centres/" + akure + "/overview"), 200).at("/cards/students/count").asInt()).isEqualTo(4);
        Browser.Res file = managementB.get("/api/v1/centre/centres/" + akure + "/students/export?format=pdf");
        assertThat(file.status()).isEqualTo(200);
        assertThat(file.body()).startsWith("%PDF");
        assertThat(ok(managementB.get("/api/v1/centre/sessions/" + tutorial + "/attendance"), 200).at("/counts/expected").asInt()).isEqualTo(3);
        String ro = "read_only";
        assertThat(error(managementB.post("/api/v1/centre/centres/" + akure + "/messages", Map.of("to", Map.of("studentIds", List.of(student.get("adeola"))),
                "subject", "x", "body", "y")), 403)).isEqualTo(ro);
        assertThat(error(managementB.post("/api/v1/centre/messages/staff", Map.of("to", "LECTURER", "courseId", course.get("MTH 211"), "subject", "x", "body", "y")), 403)).isEqualTo(ro);
        assertThat(error(managementB.post("/api/v1/centre/centres/" + akure + "/students/" + student.get("adeola") + "/notes", Map.of("body", "x")), 403)).isEqualTo(ro);
        assertThat(error(managementB.post("/api/v1/centre/centres/" + akure + "/sessions", Map.of("courseId", course.get("MTH 211"),
                "date", today.plusDays(2).toString(), "startTime", "10:00", "endTime", "11:00")), 403)).isEqualTo(ro);
        assertThat(error(put(managementB, "/api/v1/centre/sessions/" + tutorial + "/attendance", Map.of("marks", List.of())), 403)).isEqualTo(ro);
        assertThat(error(managementB.post("/api/v1/centre/sessions/" + tutorial + "/check-in/open", Map.of()), 403)).isEqualTo(ro);
        assertThat(error(managementB.post("/api/v1/centre/centres/" + akure + "/change-requests", Map.of("field", "PHONE", "proposed", "0803 000 0000")), 403)).isEqualTo(ro);
        assertThat(error(managementB.get("/api/v1/centre/change-requests"), 403)).isEqualTo(ro);
    }
}
