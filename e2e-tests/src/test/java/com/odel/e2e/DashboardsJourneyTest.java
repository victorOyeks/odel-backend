package com.odel.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B7 dashboards end-to-end (Build plan B7, the reporting side), through the api-gateway of a running stack with the dev profile.
 * A fresh Wesley: Akure (Mrs Bisi Ade coordinating) and Lagos (no coordinator); CSC 201 (Dr Funmi Bello, a week of content) and MTH 211
 * (no lecturer, no content); Adeola (Akure) and Emeka (Lagos) activate, pay and register; Chidi (Akure) never signs in.
 *
 * Journey: the night run decides inactivity; CD-01 shows Akure's students, fee, registration, this week's activity and "1 inactive
 * student" opening the list with Chidi; centre-service's interface gives the same numbers; Dr Afolabi's DR-01 shows activity by centre and
 * MTH 211 not ready (DR-03 "No content for 2 weeks", message the HOD), DR-06 / DR-02 / DR-02b / DR-03b / DR-08 open; Prof. Adebayo (management)
 * opens MG-01, downloads the overview PDF and an Excel report and can change nothing (403 read_only); the ODeL admin refreshes now once
 * (then 429) and sets inactivity to 21 days. Scope: a coordinator reaches nothing outside Akure; another university's ids answer 404 or
 * nothing, through the gateway and on the internal APIs. Done-when: with 3,500 students (the dev fixture) every dashboard loads in under 3 s.
 *
 * Run: ODEL_E2E_GATEWAY=http://localhost:9300 mvn -pl e2e-tests test -Dtest=DashboardsJourneyTest
 */
@EnabledIfEnvironmentVariable(named = "ODEL_E2E_GATEWAY", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DashboardsJourneyTest {
    final String gw = System.getenv("ODEL_E2E_GATEWAY");
    final String base = Optional.ofNullable(System.getenv("ODEL_E2E_BASE_DOMAIN")).orElse("localhost:3000");
    final String console = Optional.ofNullable(System.getenv("ODEL_E2E_CONSOLE_HOST")).orElse("console." + base);
    final String internalKey = Optional.ofNullable(System.getenv("ODEL_E2E_INTERNAL_KEY")).orElse("dev-internal-key");
    final String run = Long.toString(System.currentTimeMillis() % 1_000_000, 36) + Integer.toString(new Random().nextInt(1296), 36);
    final String slug = "wes-dash-" + run, host = slug + "." + base, domain = slug + ".edu.ng";
    final String otherSlug = "oth-dash-" + run, otherHost = otherSlug + "." + base, otherDomain = otherSlug + ".edu.ng";
    final String ngozi = "ngozi.adebayo@" + domain, bello = "funmi.bello@" + domain, ade = "bisi.ade@" + domain, afolabi = "ronke.afolabi@" + domain,
            adebayo = "olu.adebayo@" + domain, otherAdmin = "admin@" + otherDomain;
    final String studentMail = "students-dash-" + run + ".test";
    final Set<String> usedCodes = new HashSet<>();
    final ObjectMapper json = new ObjectMapper();
    final HttpClient http = HttpClient.newHttpClient();
    final ZoneId lagos = ZoneId.of("Africa/Lagos");
    final LocalDate today = LocalDate.now(lagos);
    final int firstYear = today.getMonthValue() >= 8 ? today.getYear() : today.getYear() - 1;
    final String sessionName = firstYear + "/" + (firstYear + 1);

    Browser chuka, ngoziB, belloB, adeB, afolabiB, adebayoB, otherB;
    String tenantId, otherTenantId, semesterId, akureId, lagosId, adeolaId, chidiId, emekaId, otherCentreId, otherCourseId;
    final Map<String, String> course = new HashMap<>();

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

    String person(Browser admin, String name, String email, String role, String scopeType, String scopeId) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("role", role);
        r.put("scopeType", scopeType);
        if (scopeId != null) r.put("scopeId", scopeId);
        return created(admin.post("/api/v1/people", Map.of("fullName", name, "email", email, "roles", List.of(r))));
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
        Browser b = new Browser(gw, host);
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

    /** She pays the semester fee through the fake Paystack checkout (payment-service then says PAID), and registers. */
    void payAndRegister(Browser b) {
        JsonNode p = ok(b.post("/api/v1/payments", Map.of("method", "CARD")), 201);
        String url = p.at("/checkout/authorizationUrl").asText();
        assertThat(b.get(url).status()).isEqualTo(200);
        assertThat(b.get(url + "/success").status()).isEqualTo(302);
        assertThat(ok(b.get("/api/v1/payments/return?reference=" + p.get("reference").asText()), 200).get("status").asText()).isEqualTo("PAID");
        ok(b.post("/api/v1/registration/me/submit", Map.of("electiveIds", List.of(course.get("CSC 209"), course.get("MTH 211")), "confirm", true)), 201);
    }

    /** Refreshes now (dev); waits while another refresh of the same university (a job, a settings change) is running. */
    JsonNode refresh(Browser b, boolean nightly) throws InterruptedException {
        long until = System.currentTimeMillis() + 60_000;
        Browser.Res r = b.post("/api/v1/dev/reporting/refresh", Map.of("nightly", nightly));
        while (r.status() == 409 && System.currentTimeMillis() < until) {
            Thread.sleep(500);
            r = b.post("/api/v1/dev/reporting/refresh", Map.of("nightly", nightly));
        }
        return ok(r, 200);
    }

    /** A direct internal call (as centre-service makes it): the internal key and the university in X-Odel-Tenant-Id. */
    JsonNode internal(int port, String path, String tenant) throws Exception {
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("X-Internal-Key", internalKey)
                .header("X-Odel-Tenant-Id", tenant).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).as(path + " " + r.body()).isEqualTo(200);
        return json.readTree(r.body());
    }

    static JsonNode find(JsonNode items, String field, String value) {
        for (JsonNode i : items) if (i.path(field).asText().equals(value)) return i;
        return null;
    }

    Map<String, Object> university(String name, String s, String d, String admin) {
        Map<String, Object> u = new LinkedHashMap<>();
        u.put("name", name + " (" + s + ")");
        u.put("shortName", name);
        u.put("slug", s);
        u.put("googleDomain", d);
        u.put("firstAdmin", Map.of("fullName", "Ngozi Adebayo", "email", admin));
        u.put("branding", Map.of("primaryColor", "#1A2368", "accentColor", "#C27808"));
        return u;
    }

    // ------------------------------------------------------------------ setup

    @BeforeAll
    void setUp() throws Exception {
        ConsoleSignIn.Result provider = ConsoleSignIn.signIn(gw, console, this::code);
        chuka = provider.browser();
        Browser.Res t = chuka.post("/api/v1/platform/tenants", university("Wesley University", slug, domain, ngozi));
        tenantId = created(t);
        ngoziB = new Browser(gw, host);
        firstSignIn(ngoziB, ngozi);
        assertThat(ngoziB.get("/api/v1/reporting/status").status()).as("reporting-service must be running").isEqualTo(200);

        String faculty = created(ngoziB.post("/api/v1/academic/faculties", Map.of("name", "Faculty of Science", "code", "SCI")));
        String dept = created(ngoziB.post("/api/v1/academic/departments", Map.of("facultyId", faculty, "name", "Computer Science", "code", "CSC")));
        String programmeId = created(ngoziB.post("/api/v1/academic/programmes", Map.of("departmentId", dept, "name", "B.Sc. Computer Science", "code", "BSC-CSC-ODL",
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

        String belloId = person(ngoziB, "Dr Funmi Bello", bello, "LECTURER", "COURSE", course.get("CSC 201"));
        String adeId = person(ngoziB, "Mrs Bisi Ade", ade, "CENTRE_COORDINATOR", "CENTRE", akureId);
        person(ngoziB, "Dr Ronke Afolabi", afolabi, "ODEL_DIRECTOR", "UNIVERSITY", null);
        person(ngoziB, "Prof. Olu Adebayo", adebayo, "MANAGEMENT", "UNIVERSITY", null);
        ok(put(ngoziB, "/api/v1/academic/staffing/courses/" + course.get("CSC 201"), Map.of("lecturerId", belloId, "notify", false)), 200);
        ok(put(ngoziB, "/api/v1/academic/staffing/centres/" + akureId, Map.of("coordinatorId", adeId, "notify", false)), 200);
        belloB = new Browser(gw, host);
        firstSignIn(belloB, bello);
        adeB = new Browser(gw, host);
        firstSignIn(adeB, ade);
        afolabiB = new Browser(gw, host);
        firstSignIn(afolabiB, afolabi);
        adebayoB = new Browser(gw, host);
        firstSignIn(adebayoB, adebayo);

        adeolaId = addStudent("Okafor", "Adeola", "WU/ODL/24/0153", "AKR", "adeola.okafor@" + studentMail);
        chidiId = addStudent("Nwosu", "Chidi", "WU/ODL/24/0154", "AKR", "chidi.nwosu@" + studentMail);
        emekaId = addStudent("Obi", "Emeka", "WU/ODL/24/0219", "LAG", "emeka.obi@" + studentMail);
        Browser adeola = activate("WU/ODL/24/0153", "adeola.okafor@" + studentMail);
        Browser emeka = activate("WU/ODL/24/0219", "emeka.obi@" + studentMail);
        JsonNode resolved = ok(chuka.post("/api/v1/platform/payments/banks/resolve", Map.of("bankCode", "058", "accountNumber", "0123454521")), 200);
        ok(chuka.send("PUT", "/api/v1/platform/payments/universities/" + tenantId + "/settlement-account", Map.of("resolutionId",
                resolved.get("resolutionId").asText(), "confirmedAccountName", resolved.get("accountName").asText()), "application/json"), 200);
        payAndRegister(adeola);
        payAndRegister(emeka);

        // CSC 201 has a page in each of its two opened weeks; MTH 211 has none (not ready).
        String offering = null;
        for (JsonNode c : ok(belloB.get("/api/v1/content/courses"), 200).get("items")) {
            if (c.at("/course/code").asText().equals("CSC 201")) offering = c.get("offeringId").asText();
        }
        for (int n = 1; n <= 2; n++) {
            String week = created(belloB.post("/api/v1/content/offerings/" + offering + "/weeks", Map.of("title", "Week " + n, "opensOn", today.minusWeeks(2 - n).toString())));
            ok(belloB.post("/api/v1/content/weeks/" + week + "/items", Map.of("kind", "PAGE", "title", "Notes for week " + n, "body", "Read chapter " + n + ".")), 201);
        }

        // Another university, for scope checks and the 3,500-student timing.
        otherTenantId = created(chuka.post("/api/v1/platform/tenants", university("Other University", otherSlug, otherDomain, otherAdmin)));
        otherB = new Browser(gw, otherHost);
        firstSignIn(otherB, otherAdmin);
        otherCentreId = created(otherB.post("/api/v1/academic/centres", Map.of("name", "Other Centre", "code", "OTH", "address", "1 Road", "state", "Oyo", "phone", "0803 555 0000")));

        refresh(ngoziB, true);       // the night run: inactivity decided
        refresh(otherB, true);
    }

    // ------------------------------------------------------------------ 1. CD-01

    @Test
    @Order(1)
    void mrsAdeSeesAkure() {
        JsonNode mine = ok(adeB.get("/api/v1/reporting/coordinator/centres"), 200);
        assertThat(mine.get("items")).hasSize(1);
        assertThat(mine.at("/items/0/name").asText()).isEqualTo("Akure Study Centre");
        JsonNode d = ok(adeB.get("/api/v1/reporting/coordinator/dashboard"), 200);
        assertThat(d.get("state").asText()).isEqualTo("READY");
        assertThat(d.at("/centre/id").asText()).isEqualTo(akureId);
        assertThat(d.at("/semester/label").asText()).isEqualTo(sessionName + " · 1st semester");
        assertThat(d.at("/semester/week").asInt()).isEqualTo(9);
        assertThat(d.at("/cards/students/value").asInt()).isEqualTo(2);
        assertThat(d.at("/cards/feePaid/value").asInt()).isEqualTo(1);
        assertThat(d.at("/cards/feePaid/otherLabel").asText()).isEqualTo("1 not paid");
        assertThat(d.at("/cards/registered/percent").asInt()).isEqualTo(50);
        assertThat(d.at("/cards/activeThisWeek/percent").asInt()).as("Adeola signed in today; Chidi is not registered").isEqualTo(100);
        assertThat(d.at("/inactive/value").asInt()).isEqualTo(1);
        assertThat(d.at("/inactive/label").asText()).isEqualTo("1 inactive student");
        assertThat(d.at("/inactive/hint").asText()).isEqualTo("No activity for 14 days");
        assertThat(d.at("/inactive/open/list").asText()).isEqualTo("students");
        assertThat(d.at("/inactive/open/query/inactive").asText()).isEqualTo("true");
        assertThat(d.get("computedAtLabel").asText()).startsWith("Today · ");

        // The number opens its list: Chidi, never active, 60 days.
        JsonNode list = ok(adeB.get("/api/v1/reporting/students?centreId=" + akureId + "&inactive=true"), 200);
        assertThat(list.get("total").asInt()).isEqualTo(1);
        assertThat(list.at("/items/0/fullName").asText()).isEqualTo("Chidi Nwosu");
        assertThat(list.at("/items/0/lastActiveLabel").asText()).isEqualTo("Never");
        assertThat(list.at("/items/0/daysInactive").asInt()).isEqualTo(60);
        assertThat(list.at("/counts/all").asInt()).isEqualTo(2);
        assertThat(list.at("/counts/inactive").asInt()).isEqualTo(1);
        assertThat(list.get("showing").asText()).isEqualTo("Showing 1–1 of 1");
        JsonNode search = ok(adeB.get("/api/v1/reporting/students?q=0153"), 200);
        assertThat(search.at("/items/0/fullName").asText()).isEqualTo("Adeola Okafor");
        assertThat(search.at("/items/0/fee").asText()).isEqualTo("PAID");
        assertThat(search.at("/items/0/courseCount").asInt()).isEqualTo(6);
        JsonNode none = ok(adeB.get("/api/v1/reporting/students?q=nobody-by-this-name"), 200);
        assertThat(none.get("empty").asText()).isEqualTo("No students match. Clear a filter or search again.");
    }

    @Test
    @Order(2)
    void centreServiceReadsTheSameActivity() throws Exception {
        JsonNode a = internal(9314, "/internal/reporting/activity/students?centreId=" + akureId, tenantId);
        assertThat(a.get("items")).hasSize(2);
        JsonNode chidi = find(a.get("items"), "studentId", chidiId);
        assertThat(chidi.get("inactive").asBoolean()).isTrue();
        assertThat(chidi.get("daysInactive").asInt()).isEqualTo(60);
        assertThat(chidi.has("lastActiveAt")).isFalse();
        assertThat(a.get("computedAt").asText()).isNotBlank();
        JsonNode byIds = internal(9314, "/internal/reporting/activity/students?ids=" + adeolaId + "," + emekaId, tenantId);
        assertThat(byIds.get("items")).hasSize(2);
        assertThat(find(byIds.get("items"), "studentId", adeolaId).get("inactive").asBoolean()).isFalse();
        JsonNode sum = internal(9314, "/internal/reporting/activity/centres/" + akureId + "/summary", tenantId);
        assertThat(sum.get("students").asInt()).isEqualTo(2);
        assertThat(sum.get("inactive").asInt()).isEqualTo(1);
        assertThat(sum.get("weeklyActivePercent").asInt()).isEqualTo(100);
        // The same ids asked for by another university give nothing.
        assertThat(internal(9314, "/internal/reporting/activity/students?centreId=" + akureId, otherTenantId).get("items")).isEmpty();
        assertThat(internal(9314, "/internal/reporting/activity/centres/" + akureId + "/summary", otherTenantId).get("students").asInt()).isZero();
    }

    @Test
    @Order(3)
    void aCoordinatorReachesNothingOutsideHerCentre() {
        assertThat(error(adeB.get("/api/v1/reporting/coordinator/dashboard?centreId=" + lagosId), 403)).isEqualTo("not_your_centre");
        assertThat(adeB.get("/api/v1/reporting/coordinator/dashboard?centreId=" + lagosId).json().get("message").asText())
                .isEqualTo("Akure Study Centre is the only centre you coordinate. Ask the ODeL office if you also look after another centre.");
        assertThat(error(adeB.get("/api/v1/reporting/students?centreId=" + lagosId), 403)).isEqualTo("not_your_centre");
        assertThat(error(adeB.get("/api/v1/reporting/centres/" + lagosId), 403)).isEqualTo("not_your_centre");
        assertThat(error(adeB.get("/api/v1/reporting/director/dashboard"), 403)).isEqualTo("not_your_centre");
        assertThat(error(adeB.get("/api/v1/reporting/courses"), 403)).isEqualTo("not_your_centre");
        assertThat(error(adeB.get("/api/v1/reporting/programmes"), 403)).isEqualTo("not_your_centre");
        assertThat(error(adeB.get("/api/v1/reporting/management/overview"), 403)).isEqualTo("not_your_centre");
        assertThat(error(adeB.get("/api/v1/reporting/reports/RESULTS"), 403)).isEqualTo("not_your_centre");
        // Lists with no centre named give her centre only.
        JsonNode all = ok(adeB.get("/api/v1/reporting/students"), 200);
        assertThat(all.get("total").asInt()).isEqualTo(2);
        assertThat(ok(adeB.get("/api/v1/reporting/centres"), 200).get("items")).hasSize(1);
        JsonNode types = ok(adeB.get("/api/v1/reporting/reports"), 200);
        assertThat(types.get("items")).extracting(JsonNode::asText).isNotEmpty();
        assertThat(types.get("items").size()).isEqualTo(4);
        JsonNode cd09 = ok(adeB.get("/api/v1/reporting/reports/FEES?groupBy=CENTRE"), 200);
        assertThat(cd09.get("rows")).hasSize(1);
        assertThat(cd09.at("/rows/0/0").asText()).isEqualTo("Akure Study Centre");
        // Other roles: a lecturer sees no dashboard.
        assertThat(error(belloB.get("/api/v1/reporting/director/dashboard"), 403)).isEqualTo("forbidden");
        assertThat(error(belloB.get("/api/v1/reporting/students"), 403)).isEqualTo("forbidden");
    }

    // ------------------------------------------------------------------ 5. DR-01 … DR-08

    @Test
    @Order(4)
    void drAfolabiSeesProgrammeHealth() {
        JsonNode d = ok(afolabiB.get("/api/v1/reporting/director/dashboard"), 200);
        assertThat(d.get("centreCount").asInt()).isEqualTo(2);
        assertThat(d.at("/cards/students/value").asInt()).isEqualTo(3);
        assertThat(d.at("/cards/feePaid/value").asInt()).isEqualTo(2);
        assertThat(d.at("/cards/weeklyActive/percent").asInt()).isEqualTo(100);
        JsonNode bars = d.at("/activeByCentre/items");
        assertThat(bars).hasSize(2);
        assertThat(d.at("/activeByCentre/open/list").asText()).isEqualTo("centres");
        assertThat(d.at("/trend/points")).isNotEmpty();
        assertThat(d.at("/readiness/total").asInt()).isEqualTo(6);
        assertThat(d.at("/readiness/contentThisWeek").asInt()).isEqualTo(1);
        assertThat(d.at("/readiness/noContent2Weeks").asInt()).isEqualTo(5);
        assertThat(d.at("/readiness/rows/2/open/query/filter").asText()).isEqualTo("NO_CONTENT");

        // DR-03: the course not ready; with no lecturer she messages the HOD (DR-05c, centre-service).
        JsonNode notReady = ok(afolabiB.get("/api/v1/reporting/courses?filter=NO_CONTENT&q=MTH"), 200);
        assertThat(notReady.get("items")).hasSize(1);
        JsonNode mth = notReady.at("/items/0");
        assertThat(mth.get("code").asText()).isEqualTo("MTH 211");
        assertThat(mth.has("lecturer")).isFalse();
        assertThat(mth.get("messageTo").asText()).isEqualTo("HOD");
        assertThat(mth.get("students").asInt()).isEqualTo(2);
        assertThat(mth.get("liveLabel").asText()).isEqualTo("0 of 9");
        assertThat(notReady.at("/counts/noLecturer").asInt()).isEqualTo(5);
        JsonNode csc = ok(afolabiB.get("/api/v1/reporting/courses?filter=CONTENT_THIS_WEEK"), 200).at("/items/0");
        assertThat(csc.get("code").asText()).isEqualTo("CSC 201");
        assertThat(csc.at("/lecturer/name").asText()).isEqualTo("Dr Funmi Bello");
        assertThat(csc.get("messageTo").asText()).isEqualTo("LECTURER");
        assertThat(csc.at("/lastContent/week").asInt()).isEqualTo(2);
        JsonNode detail = ok(afolabiB.get("/api/v1/reporting/courses/" + course.get("CSC 201")), 200);
        assertThat(detail.get("weeks")).hasSize(2);
        assertThat(detail.at("/byCentre")).hasSize(2);

        // DR-06, DR-06b, DR-02, DR-02b, DR-08.
        JsonNode centres = ok(afolabiB.get("/api/v1/reporting/centres?sort=weeklyActive"), 200);
        assertThat(centres.get("total").asInt()).isEqualTo(2);
        JsonNode lagos = find(centres.get("items"), "id", lagosId);
        assertThat(lagos.get("coordinatorLabel").asText()).isEqualTo("No coordinator");
        assertThat(lagos.get("needsAttention").asBoolean()).isTrue();
        assertThat(centres.at("/counts/needsAttention").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(find(centres.get("items"), "id", akureId).at("/coordinator/name").asText()).isEqualTo("Mrs Bisi Ade");
        JsonNode dr02 = ok(afolabiB.get("/api/v1/reporting/centres/" + akureId), 200);
        assertThat(dr02.at("/cards/inactive/value").asInt()).isEqualTo(1);
        assertThat(dr02.at("/cards/students/open/query/centreId").asText()).isEqualTo(akureId);
        JsonNode dr02b = ok(afolabiB.get("/api/v1/reporting/centres/" + akureId + "/courses"), 200);
        assertThat(find(dr02b.get("items"), "code", "CSC 201").get("studentsHere").asInt()).isEqualTo(1);
        JsonNode dr02c = ok(afolabiB.get("/api/v1/reporting/students?centreId=" + akureId + "&sort=lastActive"), 200);
        assertThat(dr02c.at("/items/0/fullName").asText()).as("least active first").isEqualTo("Chidi Nwosu");
        JsonNode dr08 = ok(afolabiB.get("/api/v1/reporting/programmes"), 200);
        assertThat(dr08.at("/items/0/name").asText()).isEqualTo("B.Sc. Computer Science");
        assertThat(dr08.at("/items/0/students").asInt()).isEqualTo(3);
        assertThat(dr08.at("/items/0/faculty/name").asText()).isEqualTo("Faculty of Science");
        // Settings are the ODeL admin's; the director may refresh now (test 6).
        assertThat(error(put(afolabiB, "/api/v1/reporting/settings", Map.of("inactiveDays", 21)), 403)).isEqualTo("forbidden");
        assertThat(error(adeB.post("/api/v1/reporting/refresh", Map.of()), 403)).isEqualTo("forbidden");
    }

    // ------------------------------------------------------------------ 6. MG-01, reports, read-only

    @Test
    @Order(5)
    void profAdebayoReadsAndDownloadsButChangesNothing() {
        JsonNode mg = ok(adebayoB.get("/api/v1/reporting/management/overview"), 200);
        assertThat(mg.at("/cards/students/value").asInt()).isEqualTo(3);
        assertThat(mg.at("/cards/centres/value").asInt()).isEqualTo(2);
        assertThat(mg.at("/cards/weeklyActive/targetLabel").asText()).isEqualTo("target 65%");
        assertThat(mg.get("byFaculty").get(0).get("students").asInt()).isEqualTo(3);
        assertThat(mg.get("indicators")).hasSize(3);
        assertThat(mg.at("/indicators/0/thisSession").asText()).isEqualTo("3");
        Browser.Res pdf = adebayoB.get("/api/v1/reporting/management/overview.pdf");
        assertThat(pdf.status()).isEqualTo(200);
        assertThat(pdf.body()).startsWith("%PDF-");
        JsonNode types = ok(adebayoB.get("/api/v1/reporting/reports"), 200);
        assertThat(types.get("items").size()).isEqualTo(9); // B10 added ASSESSMENT_COMPLETION
        JsonNode preview = ok(adebayoB.get("/api/v1/reporting/reports/ENROLMENT?groupBy=CENTRE"), 200);
        assertThat(preview.get("title").asText()).isEqualTo("Enrolment by centre · " + sessionName + " · 1st semester");
        assertThat(preview.get("rows")).hasSize(2);
        assertThat(preview.at("/totals/1").asInt()).isEqualTo(3);
        assertThat(preview.at("/totals/2").asInt()).isEqualTo(2);
        Browser.Res xlsx = adebayoB.get("/api/v1/reporting/reports/ENROLMENT/download?format=xlsx&groupBy=PROGRAMME");
        assertThat(xlsx.status()).isEqualTo(200);
        assertThat(xlsx.body()).startsWith("PK");
        Browser.Res rpdf = adebayoB.get("/api/v1/reporting/reports/CENTRES/download?format=pdf");
        assertThat(rpdf.body()).startsWith("%PDF-");
        assertThat(ok(adebayoB.get("/api/v1/reporting/reports/FEES?groupBy=LEVEL"), 200).at("/columns/2/label").asText()).isEqualTo("Paid");
        assertThat(error(adebayoB.get("/api/v1/reporting/reports/ENROLMENT?groupBy=COURSE"), 400)).isEqualTo("invalid");
        assertThat(error(adebayoB.get("/api/v1/reporting/reports/ENROLMENT/download?format=docx"), 400)).isEqualTo("invalid");
        assertThat(adebayoB.get("/api/v1/reporting/reports/NOPE").status()).isEqualTo(404);
        // Read-only everywhere.
        assertThat(error(adebayoB.post("/api/v1/reporting/refresh", Map.of()), 403)).isEqualTo("read_only");
        assertThat(error(put(adebayoB, "/api/v1/reporting/settings", Map.of("inactiveDays", 21)), 403)).isEqualTo("read_only");
        assertThat(ok(adebayoB.get("/api/v1/reporting/results"), 200).at("/publication/total").asInt()).isZero();
    }

    @Test
    @Order(6)
    void theDirectorRefreshesNowOnceTheLimitIsSharedAndTheAdminSetsInactivity() throws Exception {
        JsonNode st = ok(afolabiB.get("/api/v1/reporting/status"), 200);
        assertThat(st.get("canRefresh").asBoolean()).isTrue();
        assertThat(st.at("/lastRun/status").asText()).isEqualTo("DONE");
        assertThat(ok(afolabiB.post("/api/v1/reporting/refresh", Map.of()), 202).get("status").asText()).isEqualTo("STARTED");
        Thread.sleep(300);
        Browser.Res again = ngoziB.post("/api/v1/reporting/refresh", Map.of());
        assertThat(again.status()).as(again.body()).isIn(409, 429);
        long until = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < until && ok(ngoziB.get("/api/v1/reporting/status"), 200).get("running").asBoolean()) Thread.sleep(300);
        Browser.Res tooSoon = ngoziB.post("/api/v1/reporting/refresh", Map.of());
        assertThat(error(tooSoon, 429)).isEqualTo("too_soon");
        assertThat(tooSoon.json().get("message").asText()).startsWith("The numbers were refreshed at ").contains("You can refresh again from ");
        assertThat(ok(ngoziB.get("/api/v1/reporting/status"), 200).get("canRefresh").asBoolean()).isFalse();
        assertThat(error(afolabiB.post("/api/v1/reporting/refresh", Map.of()), 429)).isEqualTo("too_soon");
        assertThat(error(adebayoB.post("/api/v1/reporting/refresh", Map.of()), 403)).isEqualTo("read_only");

        assertThat(ok(put(ngoziB, "/api/v1/reporting/settings", Map.of("inactiveDays", 3)), 400).at("/fields/inactiveDays").asText()).isEqualTo("Choose between 7 and 60 days.");
        JsonNode set = ok(put(ngoziB, "/api/v1/reporting/settings", Map.of("inactiveDays", 21, "weeklyActiveTarget", 70)), 200);
        assertThat(set.get("inactiveDays").asInt()).isEqualTo(21);
        assertThat(ok(adeB.get("/api/v1/reporting/settings"), 200).get("inactiveDays").asInt()).isEqualTo(21);
        Thread.sleep(1500);
        refresh(ngoziB, true);
        assertThat(ok(adeB.get("/api/v1/reporting/coordinator/dashboard"), 200).at("/inactive/hint").asText()).isEqualTo("No activity for 21 days");
    }

    // ------------------------------------------------------------------ tenant isolation

    @Test
    @Order(7)
    void anotherUniversitysIdsAnswerNothing() throws Exception {
        assertThat(afolabiB.get("/api/v1/reporting/centres/" + otherCentreId).status()).isEqualTo(404);
        assertThat(afolabiB.get("/api/v1/reporting/centres/" + otherCentreId + "/courses").status()).isEqualTo(404);
        assertThat(otherB.get("/api/v1/reporting/centres/" + akureId).status()).isEqualTo(404);
        assertThat(otherB.get("/api/v1/reporting/courses/" + course.get("CSC 201")).status()).isEqualTo(404);
        assertThat(ok(otherB.get("/api/v1/reporting/students?centreId=" + akureId), 200).get("total").asInt()).isZero();
        assertThat(ok(otherB.get("/api/v1/reporting/students?q=Adeola"), 200).get("total").asInt()).isZero();
        assertThat(error(otherB.get("/api/v1/reporting/coordinator/dashboard?centreId=" + akureId), 404)).isEqualTo("not_found");
        // The new internal APIs answer for the university in X-Odel-Tenant-Id only.
        assertThat(internal(9301, "/internal/students/sign-ins", tenantId).get("items")).hasSize(2);
        assertThat(internal(9301, "/internal/students/sign-ins", otherTenantId).get("items")).isEmpty();
        assertThat(internal(9307, "/internal/registration/registrations?semesterId=" + semesterId, tenantId).get("items")).hasSize(2);
        assertThat(internal(9307, "/internal/registration/registrations?semesterId=" + semesterId, otherTenantId).get("items")).isEmpty();
        assertThat(internal(9308, "/internal/content/readiness?semesterId=" + semesterId, tenantId).get("items")).isNotEmpty();
        assertThat(internal(9308, "/internal/content/readiness?semesterId=" + semesterId, otherTenantId).get("items")).isEmpty();
        assertThat(internal(9308, "/internal/content/activity?semesterId=" + semesterId, otherTenantId).get("items")).isEmpty();
        assertThat(internal(9309, "/internal/live/classes?semesterId=" + semesterId, otherTenantId).get("items")).isEmpty();
        assertThat(internal(9309, "/internal/live/attendance?semesterId=" + semesterId, otherTenantId).get("items")).isEmpty();
        assertThat(internal(9312, "/internal/results/overview?semesterId=" + semesterId, otherTenantId).get("sheets")).isEmpty();
    }

    // ------------------------------------------------------------------ done when: under 3 seconds with 3,500 students

    @Test
    @Order(8)
    void dashboardsLoadInUnderThreeSecondsWith3500Students() {
        JsonNode made = ok(otherB.post("/api/v1/dev/reporting/fixture", Map.of("students", 3500, "centres", 28, "programmes", 12, "courses", 194)), 200);
        assertThat(made.get("students").asInt()).isEqualTo(3500);
        String centre = new UUID(7, 100).toString();
        String[] pages = {"/api/v1/reporting/director/dashboard", "/api/v1/reporting/centres?sort=weeklyActive", "/api/v1/reporting/centres/" + centre,
                "/api/v1/reporting/centres/" + centre + "/courses", "/api/v1/reporting/courses?filter=NO_CONTENT", "/api/v1/reporting/programmes",
                "/api/v1/reporting/management/overview", "/api/v1/reporting/results", "/api/v1/reporting/students?sort=lastActive",
                "/api/v1/reporting/students?inactive=true&q=Student 1", "/api/v1/reporting/coordinator/dashboard?centreId=" + centre,
                "/api/v1/reporting/reports/ENGAGEMENT?groupBy=PROGRAMME"};
        Map<String, Long> times = new LinkedHashMap<>();
        for (String p : pages) {
            long t0 = System.nanoTime();
            JsonNode r = ok(otherB.get(p.replace(" ", "%20")), 200);
            long ms = (System.nanoTime() - t0) / 1_000_000;
            times.put(p, ms);
            assertThat(r).isNotNull();
            assertThat(ms).as(p + " with 3,500 students").isLessThan(3000);
        }
        JsonNode d = ok(otherB.get("/api/v1/reporting/director/dashboard"), 200);
        assertThat(d.at("/cards/students/value").asInt()).isEqualTo(3500);
        assertThat(d.get("centreCount").asInt()).isEqualTo(28);
        assertThat(ok(otherB.get("/api/v1/reporting/students"), 200).get("total").asInt()).isEqualTo(3500);
        Browser.Res xlsx = otherB.get("/api/v1/reporting/reports/STUDENTS/download?format=xlsx");
        assertThat(xlsx.status()).isEqualTo(200);
        System.out.println("Dashboard times with 3,500 students (ms): " + times);
        // Wesley's store is untouched by the other university's fixture.
        assertThat(ok(afolabiB.get("/api/v1/reporting/director/dashboard"), 200).at("/cards/students/value").asInt()).isEqualTo(3);
    }
}
