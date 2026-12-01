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
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B5 CBT end-to-end (Build plan B5, cbt-service's half), through the api-gateway of a running stack with the dev profile. exam-service is
 * the other half: this test uses cbt-service's stand-in exams (/dev/cbt/exams), which answer the same internal interface.
 *
 * A fresh university: Akure (Room 1: 20 computers, A-03 out of order; Room 2: 3) and Lagos (Ikeja) (Room 1: 1 computer) run CBT; Ondo
 * does not. Mr Kayode Ojo (exam officer) timetables CSC 201 on Monday 9:00 (Ondo's student goes to Lagos, Lagos is one computer short so
 * the last student goes to a second slot), MTH 211 on Tuesday and CSC 205 at the same time (the MTH 211 students move to a special slot,
 * XO-08b); he publishes; Chidi has not paid (E-22). Mrs Bisi Ade seats Akure and gives Adeola A-14; slips with slip codes are emailed.
 * On the day (cbt-service's dev clock) Mr Dele Ojo (invigilator) runs Room 1. He sets up the hall computers with a setup code from the
 * console first (the hall link alone signs nobody in; the dev master code is no setup code; the code runs out after 10 minutes). Adeola signs in with her slip code (wrong centre E-29,
 * too early, wrong code refused), answers 20, loses the internet for ten minutes and keeps answering, syncs on return (replays and
 * out-of-order batches change nothing), gets 15 minutes extra (E-31); Tunde has a power cut (E-30, time given back) and is moved to
 * A-15 (A-15's computer is set up too); A-15's computer is then removed while he writes there, he is told to move and carries on on a
 * newly set-up one; Yemi signs in late and loses the internet when time is up (E-28): her answers arrive after the session ended (CO-06b, X-16b);
 * Sola never comes and is absent, then booked into a make-up with a new slip. Every answer is handed over exactly once. GST 201 is on
 * paper (attendance marked by the centre). Exam day at all centres (XO-10), report PDF/CSV, moving and cancelling a slot (B24).
 *
 * Run: ODEL_E2E_GATEWAY=http://localhost:9300 mvn -pl e2e-tests test -Dtest=CbtJourneyTest
 */
@EnabledIfEnvironmentVariable(named = "ODEL_E2E_GATEWAY", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class CbtJourneyTest {
    static final ObjectMapper JSON = new ObjectMapper();
    final String gw = System.getenv("ODEL_E2E_GATEWAY");
    final String base = Optional.ofNullable(System.getenv("ODEL_E2E_BASE_DOMAIN")).orElse("localhost:3000");
    final String console = Optional.ofNullable(System.getenv("ODEL_E2E_CONSOLE_HOST")).orElse("console." + base);
    final String run = Long.toString(System.currentTimeMillis() % 1_000_000, 36) + Integer.toString(new Random().nextInt(1296), 36);
    final String slug = "wes-cbt-" + run, host = slug + "." + base, domain = "wes-cbt-" + run + ".edu.ng";
    final String ngozi = "ngozi.adebayo@" + domain, kayode = "kayode.ojo@" + domain, ade = "bisi.ade@" + domain, dele = "dele.ojo@" + domain;
    final String studentMail = "students-cbt-" + run + ".test";
    final Set<String> usedCodes = new HashSet<>();
    final ZoneId lagos = ZoneId.of("Africa/Lagos");
    final LocalDate today = LocalDate.now(lagos);
    final int firstYear = today.getMonthValue() >= 8 ? today.getYear() : today.getYear() - 1;
    final String sessionName = firstYear + "/" + (firstYear + 1);
    final LocalDate monday = today.plusDays(8).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY));
    final Instant nine = ZonedDateTime.of(monday, LocalTime.of(9, 0), lagos).toInstant();

    Browser chuka, ngoziB, kayodeB, adeB, deleB, anon;
    String semesterId, programmeId, akure, lagosC, ondo, akureRoom1, akureRoom2, lagosRoom, deleId, adeId;
    final Map<String, String> course = new HashMap<>(), exam = new HashMap<>(), student = new HashMap<>(), email = new HashMap<>();
    final Map<String, Browser> students = new HashMap<>();
    String csc201Slot, csc201Special, mth211Slot, csc205Slot, csc205Special, gstSlot, room1Sitting, hallKey, lagosHallKey;
    final Map<String, String> slip = new HashMap<>(), token = new HashMap<>();
    /** The hall computer the next hall call comes from (its secret, sent as X-Cbt-Computer); null = a computer that is not set up. */
    String computer, computer15;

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

    JsonNode mail(String to, String subjectPart, int seconds) throws InterruptedException {
        long until = System.currentTimeMillis() + seconds * 1000L;
        while (System.currentTimeMillis() < until) {
            JsonNode list = chuka.get("/api/v1/dev/emails?to=" + URLEncoder.encode(to, StandardCharsets.UTF_8)).json();
            for (JsonNode e : list) if (e.get("subject").asText().contains(subjectPart) && !e.get("status").asText().equals("QUEUED")) return e;
            Thread.sleep(300);
        }
        return null;
    }

    String addStudent(String surname, String first, String matric, String centre, String mailTo) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("surname", surname);
        s.put("firstName", first);
        s.put("matricNumber", matric);
        s.put("programmeCode", "BSC-CSC-ODL");
        s.put("level", 200);
        s.put("centreCode", centre);
        s.put("email", mailTo);
        s.put("sendWelcome", false);
        return created(ngoziB.post("/api/v1/students", s));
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
        String id = addStudent(surname, first, matric, centre, mailTo);
        student.put(key, id);
        email.put(key, mailTo);
        Browser b = activate(matric, mailTo);
        students.put(key, b);
        ok(put(ngoziB, "/api/v1/dev/registration/fee-status", Map.of("studentId", id, "semesterId", semesterId, "status", "PAID")), 204);
        ok(b.post("/api/v1/registration/me/submit", Map.of("electiveIds", List.of(course.get("CSC 209"), course.get(elective)), "confirm", true)), 201);
    }

    void cbtFee(String key, String status) {
        ok(put(anon, "/api/v1/dev/cbt/fee-status", Map.of("studentId", student.get(key), "semesterId", semesterId, "status", status)), 200);
    }

    void clock(Instant at) {
        ok(put(anon, "/api/v1/dev/cbt/clock", Map.of("at", at.toString())), 200);
    }

    void advance(long seconds) {
        ok(put(anon, "/api/v1/dev/cbt/clock", Map.of("advanceSeconds", seconds)), 200);
    }

    JsonNode jobs() {
        return ok(anon.post("/api/v1/dev/cbt/jobs/run", Map.of()), 200);
    }

    Map<String, Object> slotBody(String examKey, LocalDate date, String time) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("examId", exam.get(examKey));
        m.put("date", date.toString());
        m.put("startTime", time);
        return m;
    }

    /** The exam hall: no cookie, no CSRF header; the set-up computer's secret in X-Cbt-Computer, the attempt token in X-Cbt-Token. */
    Browser.Res hall(String method, String path, Object body, String tok) {
        return hallOn(computer, method, path, body, tok);
    }

    Browser.Res hallOn(String pc, String method, String path, Object body, String tok) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(gw + path)).header("X-Odel-Host", host)
                    .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
            if (body != null) b.header("Content-Type", "application/json");
            if (tok != null) b.header("X-Cbt-Token", tok);
            if (pc != null) b.header("X-Cbt-Computer", pc);
            HttpResponse<String> r = HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.ofString());
            return new Browser.Res(r.statusCode(), r.body(), null);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    JsonNode signIn(String key, String matric, String key2, int status) {
        Browser.Res r = hall("POST", "/api/v1/cbt/hall/sign-in", Map.of("hallKey", key2, "matricNumber", matric, "slipCode", slip.get(key), "deviceId", "pc-" + key), null);
        return ok(r, status);
    }

    static Map<String, Object> ev(int seq, String q, String choice, Instant at) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("seq", seq);
        m.put("questionId", q);
        m.put("answer", Map.of("optionIds", List.of(choice)));
        m.put("at", at.toString());
        return m;
    }

    static Map<String, Object> flag(int seq, String q, boolean on, Instant at) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("seq", seq);
        m.put("questionId", q);
        m.put("flag", on);
        m.put("at", at.toString());
        return m;
    }

    JsonNode sync(String who, List<Map<String, Object>> events, Integer lastSeq, boolean fin, Integer finalSeq) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("events", events);
        if (lastSeq != null) b.put("lastSeq", lastSeq);
        if (fin) b.put("final", true);
        if (finalSeq != null) b.put("finalSeq", finalSeq);
        return ok(hall("POST", "/api/v1/cbt/hall/sync", b, token.get(who)), 200);
    }

    Instant serverNow() {
        return Instant.parse(anon.get("/api/v1/dev/cbt/clock").json().get("now").asText());
    }

    JsonNode seat(JsonNode consoleView, String seatLabel) {
        for (JsonNode s : consoleView.get("seats")) if (s.get("seat").asText().equals(seatLabel)) return s;
        return null;
    }

    // ------------------------------------------------------------------ setup

    @BeforeAll
    void setUp() throws Exception {
        anon = new Browser(gw, host);
        chuka = ConsoleSignIn.signIn(gw, console, this::code).browser();
        Map<String, Object> u = new LinkedHashMap<>();
        u.put("name", "Wesley University (" + slug + ")");
        u.put("shortName", "Wesley ODeL");
        u.put("slug", slug);
        u.put("googleDomain", domain);
        u.put("firstAdmin", Map.of("fullName", "Ngozi Adebayo", "email", ngozi));
        u.put("branding", Map.of("primaryColor", "#1A2368", "accentColor", "#C27808"));
        assertThat(chuka.post("/api/v1/platform/tenants", u).status()).isEqualTo(201);
        ngoziB = new Browser(gw, host);
        firstSignIn(ngoziB, ngozi);
        assertThat(ngoziB.get("/api/v1/cbt/me/timetable").status()).as("cbt-service must be running (staff get 403 here)").isEqualTo(403);

        String faculty = created(ngoziB.post("/api/v1/academic/faculties", Map.of("name", "Faculty of Science", "code", "SCI")));
        String dept = created(ngoziB.post("/api/v1/academic/departments", Map.of("facultyId", faculty, "name", "Computer Science", "code", "CSC")));
        programmeId = created(ngoziB.post("/api/v1/academic/programmes", Map.of("departmentId", dept, "name", "B.Sc. Computer Science", "code", "BSC-CSC-ODL",
                "degree", "B.Sc.", "durationYears", 4, "entryLevels", List.of(100, 200))));
        akure = created(ngoziB.post("/api/v1/academic/centres", Map.of("name", "Akure Study Centre", "code", "AKR", "address", "1 Oba Adesida Road", "state", "Ondo", "phone", "0803 555 0117")));
        lagosC = created(ngoziB.post("/api/v1/academic/centres", Map.of("name", "Lagos (Ikeja)", "code", "LAG", "address", "2 Allen Avenue", "state", "Lagos", "phone", "0803 555 0142")));
        ondo = created(ngoziB.post("/api/v1/academic/centres", Map.of("name", "Ondo Study Centre", "code", "OND", "address", "3 Yaba Street", "state", "Ondo", "phone", "0803 555 0199")));
        akureRoom1 = created(ngoziB.post("/api/v1/academic/centres/" + akure + "/rooms", Map.of("name", "Room 1", "seats", 24, "computers", 20)));
        akureRoom2 = created(ngoziB.post("/api/v1/academic/centres/" + akure + "/rooms", Map.of("name", "Room 2", "seats", 4, "computers", 3)));
        lagosRoom = created(ngoziB.post("/api/v1/academic/centres/" + lagosC + "/rooms", Map.of("name", "Room 1", "seats", 4, "computers", 1)));
        created(ngoziB.post("/api/v1/academic/centres/" + ondo + "/rooms", Map.of("name", "Hall A", "seats", 10, "computers", 0)));
        // The "Runs CBT" switch (B5): Akure and Lagos on, Ondo off.
        for (Object[] c : new Object[][]{{akure, "Akure Study Centre", "AKR", "Ondo", "1 Oba Adesida Road"}, {lagosC, "Lagos (Ikeja)", "LAG", "Lagos", "2 Allen Avenue"}}) {
            JsonNode v = ok(put(ngoziB, "/api/v1/academic/centres/" + c[0], Map.of("name", c[1], "code", c[2], "state", c[3], "address", c[4], "runsCbt", true)), 200);
            assertThat(v.get("runsCbt").asBoolean()).isTrue();
        }
        assertThat(ok(ngoziB.get("/api/v1/academic/centres/" + ondo), 200).get("runsCbt").asBoolean()).isFalse();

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

        created(ngoziB.post("/api/v1/people", Map.of("fullName", "Mr Kayode Ojo", "email", kayode,
                "roles", List.of(Map.of("role", "EXAM_OFFICER", "scopeType", "UNIVERSITY")))));
        adeId = created(ngoziB.post("/api/v1/people", Map.of("fullName", "Mrs Bisi Ade", "email", ade,
                "roles", List.of(Map.of("role", "CENTRE_COORDINATOR", "scopeType", "CENTRE", "scopeId", akure)))));
        // The new INVIGILATOR role (B5), scoped to a centre.
        deleId = created(ngoziB.post("/api/v1/people", Map.of("fullName", "Mr Dele Ojo", "email", dele,
                "roles", List.of(Map.of("role", "INVIGILATOR", "scopeType", "CENTRE", "scopeId", akure)))));
        ok(put(ngoziB, "/api/v1/academic/staffing/centres/" + akure, Map.of("coordinatorId", adeId, "notify", false)), 200);
        kayodeB = new Browser(gw, host);
        firstSignIn(kayodeB, kayode);
        adeB = new Browser(gw, host);
        firstSignIn(adeB, ade);
        deleB = new Browser(gw, host);
        firstSignIn(deleB, dele);
        JsonNode roles = ok(deleB.get("/api/v1/session"), 200).get("roles");
        assertThat(roles.get(0).get("roleLabel").asText() + " · " + roles.get(0).get("scopeLabel").asText()).isEqualTo("Invigilator · Akure Study Centre");

        student("adeola", "Okafor", "Adeola", "WU/ODL/24/0153", "AKR", "MTH 211");
        student("chidi", "Nwosu", "Chidi", "WU/ODL/24/0154", "AKR", "MTH 211");
        student("tunde", "Ajayi", "Tunde", "WU/ODL/24/0155", "AKR", "CSC 211");
        student("sola", "Peters", "Sola", "WU/ODL/24/0156", "AKR", "CSC 211");
        student("yemi", "Alao", "Yemi", "WU/ODL/24/0157", "AKR", "MTH 211");
        student("emeka", "Obi", "Emeka", "WU/ODL/24/0219", "LAG", "MTH 211");
        student("bayo", "Ige", "Bayo", "WU/ODL/24/0301", "OND", "MTH 211");
        for (String k : List.of("adeola", "tunde", "sola", "yemi", "emeka", "bayo")) cbtFee(k, "PAID");
        // Chidi: no override, so payment-service is asked (nothing paid there): NOT_PAID.

        for (Object[] e : new Object[][]{{"CSC 201", "Data Structures", "CBT", 90, 40, 2}, {"MTH 211", "Linear Algebra I", "CBT", 60, 20, 0},
                {"CSC 205", "Discrete Mathematics", "CBT", 60, 20, 0}, {"GST 201", "Entrepreneurship", "PAPER", 120, 0, 4}}) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("courseId", course.get((String) e[0]));
            m.put("courseCode", e[0]);
            m.put("courseTitle", e[1]);
            m.put("semesterId", semesterId);
            m.put("mode", e[2]);
            m.put("durationMinutes", e[3]);
            m.put("objective", e[4]);
            m.put("theory", e[5]);
            exam.put((String) e[0], ok(anon.post("/api/v1/dev/cbt/exams", m), 200).get("id").asText());
        }
        ok(anon.send("DELETE", "/api/v1/dev/cbt/clock", null, null), 200);
    }

    @AfterAll
    void resetClock() {
        if (anon != null) anon.send("DELETE", "/api/v1/dev/cbt/clock", null, null);
    }

    // ------------------------------------------------------------------ who may do what; centres and rooms

    @Test
    @Order(1)
    void rolesAndCentres() {
        assertThat(error(deleB.post("/api/v1/cbt/slots/check", slotBody("CSC 201", monday, "09:00")), 403)).isEqualTo("read_only");
        assertThat(students.get("adeola").get("/api/v1/cbt/slots").status()).isEqualTo(403);
        assertThat(kayodeB.get("/api/v1/cbt/me/timetable").status()).isEqualTo(403);
        JsonNode exams = ok(kayodeB.get("/api/v1/cbt/exams?semesterId=" + semesterId), 200).get("items");
        assertThat(exams).hasSize(4);

        JsonNode centres = ok(kayodeB.get("/api/v1/cbt/centres"), 200).get("items");
        JsonNode ak = null;
        for (JsonNode c : centres) if (c.get("code").asText().equals("AKR")) ak = c;
        assertThat(ak.get("runsCbt").asBoolean()).isTrue();
        assertThat(ak.get("workingSeats").asInt()).isEqualTo(23);
        assertThat(ak.at("/rooms/0/letter").asText()).isEqualTo("A");
        assertThat(ak.at("/rooms/1/letter").asText()).isEqualTo("B");
        // Mrs Ade marks A-03 out of order; she cannot touch Lagos.
        JsonNode r = ok(put(adeB, "/api/v1/cbt/rooms/" + akureRoom1 + "/out-of-order", Map.of("seats", List.of("a-3"), "note", "Monitor broken")), 200);
        assertThat(r.get("outOfOrder")).hasSize(1);
        assertThat(r.at("/outOfOrder/0").asText()).isEqualTo("A-03");
        assertThat(r.get("workingSeats").asInt()).isEqualTo(19);
        assertThat(error(put(adeB, "/api/v1/cbt/rooms/" + akureRoom1 + "/out-of-order", Map.of("seats", List.of("A-41"))), 400)).isEqualTo("invalid");
        assertThat(error(put(adeB, "/api/v1/cbt/rooms/" + lagosRoom + "/out-of-order", Map.of("seats", List.of())), 403)).isEqualTo("not_your_centre");
        // the coordinator and the invigilator only see their centre
        assertThat(ok(deleB.get("/api/v1/cbt/centres"), 200).get("items")).hasSize(1);
    }

    // ------------------------------------------------------------------ XO-08, XO-08c: capacity and a second slot

    @Test
    @Order(2)
    void csc201IsTimetabledWithASecondSlotForLagos() throws Exception {
        JsonNode plan = ok(kayodeB.post("/api/v1/cbt/slots/check", slotBody("CSC 201", monday, "09:00")), 200);
        assertThat(plan.get("label").asText()).endsWith("9:00 – 10:30 am");
        assertThat(plan.get("candidates").asInt()).isEqualTo(6);
        assertThat(plan.get("notPaid").asInt()).isEqualTo(1);
        assertThat(plan.at("/withoutCbtCentre/0/message").asText()).isEqualTo("1 student at Ondo Study Centre: their centre does not run CBT. Send them to a centre that does.");
        // Ondo's student goes to Lagos, which has one computer for two.
        Map<String, Object> body = slotBody("CSC 201", monday, "09:00");
        body.put("centreMoves", List.of(Map.of("fromCentreId", ondo, "toCentreId", lagosC)));
        plan = ok(kayodeB.post("/api/v1/cbt/slots/check", body), 200);
        JsonNode lag = null;
        for (JsonNode c : plan.get("centres")) if (c.at("/centre/code").asText().equals("LAG")) lag = c;
        assertThat(lag.get("candidates").asInt()).isEqualTo(2);
        assertThat(lag.get("shortBy").asInt()).isEqualTo(1);
        assertThat(lag.at("/suggestion/label").asText()).endsWith("11:00 am");
        assertThat(plan.get("problems").toString()).contains("1 more student than working computers at Lagos (Ikeja)");
        Browser.Res full = kayodeB.post("/api/v1/cbt/slots", body);
        assertThat(error(full, 409)).isEqualTo("over_capacity");
        assertThat(full.json().get("message").asText()).isEqualTo("1 more student than working computers at Lagos (Ikeja). Add a second slot for them.");
        body.put("overflow", Map.of("date", monday.toString(), "startTime", "11:00"));
        JsonNode made = ok(kayodeB.post("/api/v1/cbt/slots", body), 201);
        csc201Slot = made.at("/slot/id").asText();
        assertThat(made.get("message").asText()).isEqualTo("CSC 201 timetabled at 2 centres · 7 candidates · 1 in a special slot");
        assertThat(made.at("/slot/status").asText()).isEqualTo("DRAFT");
        assertThat(made.at("/slot/candidates").asInt()).isEqualTo(6);
        assertThat(made.at("/slot/notEligible").asInt()).isEqualTo(1);
        assertThat(made.get("created")).hasSize(1);
        csc201Special = made.at("/created/0/id").asText();
        assertThat(made.at("/created/0/kind").asText()).isEqualTo("SPECIAL");
        assertThat(made.at("/created/0/label").asText()).endsWith("11:00 am – 12:30 pm");
        assertThat(made.at("/created/0/candidates").asInt()).isEqualTo(1);
        // Akure's 4 eligible + Chidi fit in Room 1: one sitting only.
        JsonNode slot = ok(kayodeB.get("/api/v1/cbt/slots/" + csc201Slot), 200);
        for (JsonNode c : slot.get("centres")) if (c.at("/centre/code").asText().equals("AKR")) {
            assertThat(c.get("sittings")).hasSize(1);
            assertThat(c.at("/sittings/0/room").asText()).isEqualTo("Room 1");
            room1Sitting = c.at("/sittings/0/id").asText();
        }
        // bad input
        Browser.Res bad = kayodeB.post("/api/v1/cbt/slots", Map.of("examId", exam.get("CSC 201"), "date", today.minusDays(1).toString(), "startTime", "9am"));
        assertThat(error(bad, 400)).isEqualTo("invalid");
        assertThat(bad.json().at("/fields/startTime").asText()).contains("HH:mm");
    }

    // ------------------------------------------------------------------ XO-08b: a clash for MTH 211 students

    @Test
    @Order(3)
    void clashMovesStudentsToASpecialSlot() {
        LocalDate tuesday = monday.plusDays(1);
        Map<String, Object> mth = slotBody("MTH 211", tuesday, "09:00");
        mth.put("centreMoves", List.of(Map.of("fromCentreId", ondo, "toCentreId", lagosC)));
        mth.put("overflow", Map.of("date", tuesday.toString(), "startTime", "13:00"));
        mth211Slot = ok(kayodeB.post("/api/v1/cbt/slots", mth), 201).at("/slot/id").asText();

        // Bayo (Ondo) is left out here: his centre does not run CBT (a warning only)
        Map<String, Object> c205 = slotBody("CSC 205", tuesday, "09:30");
        JsonNode plan = ok(kayodeB.post("/api/v1/cbt/slots/check", c205), 200);
        assertThat(plan.get("clashCount").asInt()).as("MTH 211 at 9:00: Adeola, Chidi, Yemi, Emeka (Bayo sits it at 1:00 pm)").isEqualTo(4);
        assertThat(plan.at("/clashes/0/with/course").asText()).isEqualTo("MTH 211");
        // Akure Room 1 is busy with MTH 211 at that time: Room 2 is offered.
        for (JsonNode c : plan.get("centres")) if (c.at("/centre/code").asText().equals("AKR"))
            assertThat(c.at("/rooms/0/busyWith").asText()).startsWith("MTH 211");
        Browser.Res clash = kayodeB.post("/api/v1/cbt/slots", c205);
        assertThat(error(clash, 409)).isEqualTo("clash");
        assertThat(clash.json().get("message").asText()).isEqualTo("4 students have another exam at this time. Move them to a special slot.");
        c205.put("clashSlot", Map.of("date", monday.plusDays(2).toString(), "startTime", "09:00"));
        JsonNode made = ok(kayodeB.post("/api/v1/cbt/slots", c205), 201);
        csc205Slot = made.at("/slot/id").asText();
        csc205Special = made.at("/created/0/id").asText();
        assertThat(made.at("/slot/candidates").asInt()).as("Tunde and Sola").isEqualTo(2);
        assertThat(made.at("/created/0/candidates").asInt()).isEqualTo(4);
        // XO-07c: the calendar shows no clash once the special slot is saved
        JsonNode cal = ok(kayodeB.get("/api/v1/cbt/slots?semesterId=" + semesterId), 200).get("items");
        for (JsonNode s : cal) assertThat(s.get("clash").asBoolean()).as(s.toString()).isFalse();
        assertThat(cal.size()).isGreaterThanOrEqualTo(5);
    }

    // ------------------------------------------------------------------ publish; E-22

    @Test
    @Order(4)
    void publishTellsStudentsAndCoordinators() throws Exception {
        JsonNode p = ok(kayodeB.post("/api/v1/cbt/slots/" + csc201Slot + "/publish", Map.of()), 200);
        assertThat(p.get("message").asText()).isEqualTo("Published · 6 students told · 1 not eligible told to pay · 1 special slot published too");
        JsonNode m = mail(email.get("adeola"), "Exam timetable: CSC 201", 20);
        assertThat(m).isNotNull();
        assertThat(m.get("body").asText()).contains("Your seat follows");
        assertThat(mail(email.get("chidi"), "Pay your fee to sit CSC 201", 20)).isNotNull();
        assertThat(mail(ade, "Give seats: CSC 201", 20)).as("the coordinator").isNotNull();

        JsonNode t = ok(students.get("adeola").get("/api/v1/cbt/me/timetable?semesterId=" + semesterId), 200);
        assertThat(t.at("/items/0/state").asText()).isEqualTo("SEAT_TO_FOLLOW");
        assertThat(t.at("/items/0/seatLabel").asText()).isEqualTo("Seat to follow");
        assertThat(t.at("/items/0/next").asBoolean()).isTrue();
        JsonNode ct = ok(students.get("chidi").get("/api/v1/cbt/me/timetable?semesterId=" + semesterId), 200);
        assertThat(ct.at("/items/0/state").asText()).isEqualTo("NOT_ELIGIBLE");
        assertThat(ct.get("notice").asText()).startsWith("Pay your ").endsWith(" fee to get your exam slip and a seat.");
        assertThat(ct.at("/slip/reason").asText()).isEqualTo("Available after payment");
        assertThat(error(students.get("chidi").get("/api/v1/cbt/me/slip.pdf?semesterId=" + semesterId), 409)).isEqualTo("not_eligible");
        ok(kayodeB.post("/api/v1/cbt/slots/" + mth211Slot + "/publish", Map.of()), 200);
    }

    // ------------------------------------------------------------------ CO-01, CO-02, CO-02c, CO-03; slips

    @Test
    @Order(5)
    void mrsAdeSeatsAkureAndSlipsGoOut() throws Exception {
        JsonNode co1 = ok(adeB.get("/api/v1/cbt/centre/slots?semesterId=" + semesterId), 200);
        assertThat(co1.at("/centre/code").asText()).isEqualTo("AKR");
        JsonNode row = null;
        for (JsonNode r : co1.get("items")) if (r.at("/slot/id").asText().equals(csc201Slot)) row = r;
        assertThat(row.get("label").asText()).isEqualTo("Needs allocating");
        assertThat(error(adeB.get("/api/v1/cbt/slots/" + csc201Slot + "/centres/" + lagosC), 403)).isEqualTo("not_your_centre");
        assertThat(error(deleB.post("/api/v1/cbt/slots/" + csc201Slot + "/centres/" + akure + "/seat", Map.of()), 403)).isEqualTo("read_only");

        JsonNode a = ok(adeB.post("/api/v1/cbt/slots/" + csc201Slot + "/centres/" + akure + "/seat", Map.of()), 200);
        assertThat(a.get("message").asText()).isEqualTo("4 seated in Room 1 · 1 not eligible");
        assertThat(a.get("notEligible")).hasSize(1);
        assertThat(a.at("/notEligible/0/eligibilityLabel").asText()).isEqualTo("Fee not paid");
        JsonNode seats = ok(adeB.get("/api/v1/cbt/sittings/" + room1Sitting + "/seats"), 200).get("items");
        assertThat(seats).hasSize(20);
        assertThat(seats.get(0).at("/candidate/student/matricNumber").asText()).isEqualTo("WU/ODL/24/0153");
        assertThat(seats.get(2).get("outOfOrder").asBoolean()).isTrue();
        assertThat(seats.get(2).path("candidate").isMissingNode() || seats.get(2).path("candidate").isNull()).isTrue();
        String adeolaCandidate = seats.get(0).at("/candidate/id").asText();
        // CO-02c: Adeola to A-14; taken and broken seats refused
        assertThat(error(put(adeB, "/api/v1/cbt/candidates/" + adeolaCandidate + "/seat", Map.of("sittingId", room1Sitting, "seat", "A-02")), 409)).isEqualTo("seat_taken");
        assertThat(error(put(adeB, "/api/v1/cbt/candidates/" + adeolaCandidate + "/seat", Map.of("sittingId", room1Sitting, "seat", "A-03")), 409)).isEqualTo("seat_out_of_order");
        assertThat(ok(put(adeB, "/api/v1/cbt/candidates/" + adeolaCandidate + "/seat", Map.of("sittingId", room1Sitting, "seat", "a-14")), 200).get("seat").asText()).isEqualTo("A-14");
        // B9: invigilators for the room
        assertThat(ok(adeB.get("/api/v1/cbt/centres/" + akure + "/invigilators"), 200).at("/items/0/fullName").asText()).isEqualTo("Mr Dele Ojo");
        ok(put(adeB, "/api/v1/cbt/sittings/" + room1Sitting + "/invigilators", Map.of("userIds", List.of(deleId))), 200);
        assertThat(error(put(adeB, "/api/v1/cbt/sittings/" + room1Sitting + "/invigilators", Map.of("userIds", List.of(UUID.randomUUID()))), 400)).isEqualTo("invalid");

        JsonNode conf = ok(adeB.post("/api/v1/cbt/slots/" + csc201Slot + "/centres/" + akure + "/confirm", Map.of()), 200);
        assertThat(conf.get("message").asText()).isEqualTo("Seats confirmed · 4 slips sent");
        Pattern code = Pattern.compile("Slip code: ([2-9A-HJKMNP-Z]{3}-[2-9A-HJKMNP-Z]{3})");
        for (String k : List.of("adeola", "tunde", "sola", "yemi")) {
            JsonNode m = mail(email.get(k), "Your exam slip: CSC 201", 20);
            assertThat(m).as("slip email for " + k).isNotNull();
            Matcher mm = code.matcher(m.get("body").asText());
            assertThat(mm.find()).as(m.get("body").asText()).isTrue();
            slip.put(k, mm.group(1));
        }
        assertThat(mail(email.get("adeola"), "Your exam slip: CSC 201", 1).get("subject").asText()).endsWith("seat A-14");
        JsonNode t = ok(students.get("adeola").get("/api/v1/cbt/me/timetable?semesterId=" + semesterId), 200);
        assertThat(t.at("/items/0/state").asText()).isEqualTo("SEATED");
        assertThat(t.at("/items/0/seatLabel").asText()).isEqualTo("Seat A-14");
        JsonNode js = ok(students.get("adeola").get("/api/v1/cbt/me/slip?semesterId=" + semesterId), 200);
        assertThat(js.at("/rows/0/slipCode").asText()).isEqualTo(slip.get("adeola"));
        Browser.Res pdf = students.get("adeola").get("/api/v1/cbt/me/slip.pdf?semesterId=" + semesterId);
        assertThat(pdf.status()).isEqualTo(200);
        assertThat(pdf.body()).startsWith("%PDF");
        Browser.Res sheet = adeB.get("/api/v1/cbt/sittings/" + room1Sitting + "/attendance-sheet.pdf");
        assertThat(sheet.status()).isEqualTo(200);
        assertThat(sheet.body()).startsWith("%PDF");
        // Lagos: the ODeL admin seats Emeka (Bayo is in the 11:00 slot)
        ok(ngoziB.post("/api/v1/cbt/slots/" + csc201Slot + "/centres/" + lagosC + "/seat", Map.of()), 200);
        ok(ngoziB.post("/api/v1/cbt/slots/" + csc201Slot + "/centres/" + lagosC + "/confirm", Map.of()), 200);
        JsonNode m = mail(email.get("emeka"), "Your exam slip: CSC 201", 20);
        Matcher mm = code.matcher(m.get("body").asText());
        assertThat(mm.find()).isTrue();
        slip.put("emeka", mm.group(1));
        JsonNode cons = ok(ngoziB.get("/api/v1/cbt/slots/" + csc201Slot), 200);
        for (JsonNode c : cons.get("centres")) if (c.at("/centre/code").asText().equals("LAG")) {
            String sid = c.at("/sittings/0/id").asText();
            String link = ok(ngoziB.get("/api/v1/cbt/console/sittings/" + sid), 200).get("hallLink").asText();
            lagosHallKey = link.substring(link.indexOf("room=") + 5);
        }
    }

    // ------------------------------------------------------------------ exam day: sign-in (X-10, E-29), start (CO-04)

    @Test
    @Order(6)
    void examDaySignInAndStart() {
        JsonNode cons = ok(deleB.get("/api/v1/cbt/console/sittings/" + room1Sitting), 200);
        assertThat(cons.get("canEdit").asBoolean()).isTrue();
        assertThat(cons.get("invigilators").get(0).get("fullName").asText()).isEqualTo("Mr Dele Ojo");
        String link = cons.get("hallLink").asText();
        hallKey = link.substring(link.indexOf("room=") + 5);
        assertThat(cons.at("/tiles/expected").asInt()).isEqualTo(4);
        assertThat(cons.get("freeSeats").toString()).contains("A-15").doesNotContain("A-03").doesNotContain("A-14");

        // Hall computers (owner decision of 30 Nov 2026): the hall link alone signs nobody in
        assertThat(cons.at("/computers/label").asText()).isEqualTo("No computers set up yet");
        Browser.Res bare = hallOn(null, "GET", "/api/v1/cbt/hall/rooms/" + hallKey, null, null);
        assertThat(error(bare, 403)).isEqualTo("computer_not_set_up");
        assertThat(bare.json().get("message").asText()).isEqualTo("This computer is not set up for this room. Ask the invigilator to set it up.");
        assertThat(bare.json().at("/room/room").asText()).isEqualTo("Room 1");
        assertThat(error(hallOn(null, "POST", "/api/v1/cbt/hall/sign-in", Map.of("hallKey", hallKey, "matricNumber", "WU/ODL/24/0153", "slipCode", slip.get("adeola")), null), 403))
                .as("the room key and her real slip code, from a computer that is not set up").isEqualTo("computer_not_set_up");
        // Mr Ojo shows a setup code on the console; the hall computers type it (no staff sign-in on them)
        JsonNode code = ok(deleB.post("/api/v1/cbt/console/sittings/" + room1Sitting + "/setup-code", Map.of()), 201);
        assertThat(code.get("code").asText()).matches("[2-9A-HJKMNP-Z]{6}");
        assertThat(code.get("display").asText()).isEqualTo(code.get("code").asText().substring(0, 3) + " " + code.get("code").asText().substring(3));
        assertThat(code.get("validMinutes").asInt()).isEqualTo(10);
        assertThat(error(kayodeB.post("/api/v1/cbt/console/sittings/" + room1Sitting + "/setup-code", Map.of()), 403)).as("the exam officer only watches").isEqualTo("read_only");
        assertThat(error(hallOn(null, "POST", "/api/v1/cbt/hall/computers", Map.of("hallKey", hallKey, "setupCode", "159753"), null), 401))
                .as("the dev master code is not a setup code").isEqualTo("wrong_setup_code");
        JsonNode pc14 = ok(hallOn(null, "POST", "/api/v1/cbt/hall/computers", Map.of("hallKey", hallKey, "setupCode", code.get("display").asText().toLowerCase(), "label", "A-14"), null), 201);
        assertThat(pc14.get("message").asText()).startsWith("This computer is set up for Akure Study Centre · Room 1 (A-14) until ");
        assertThat(pc14.get("computerSecret").asText()).hasSizeGreaterThanOrEqualTo(43);
        computer = pc14.get("computerSecret").asText();
        computer15 = ok(hallOn(null, "POST", "/api/v1/cbt/hall/computers", Map.of("hallKey", hallKey, "setupCode", code.get("code").asText(), "label", "a15"), null), 201)
                .get("computerSecret").asText();
        JsonNode pcs = ok(deleB.get("/api/v1/cbt/console/sittings/" + room1Sitting + "/computers"), 200);
        assertThat(pcs.get("label").asText()).isEqualTo("2 computers set up");
        assertThat(pcs.at("/items/0/label").asText()).isEqualTo("A-14");
        assertThat(pcs.at("/items/1/label").asText()).isEqualTo("A-15");
        assertThat(ok(deleB.get("/api/v1/cbt/console/sittings/" + room1Sitting), 200).at("/computers/count").asInt()).isEqualTo(2);
        // a Room 1 computer cannot open Lagos's room; Lagos's sitting reuses nothing of Room 1
        assertThat(error(hall("GET", "/api/v1/cbt/hall/rooms/" + lagosHallKey, null, null), 403)).isEqualTo("computer_other_room");

        clock(nine.minus(Duration.ofMinutes(90)));
        // the code has run out by then (10 minutes); the computers set up with it stay set up (30 days)
        assertThat(error(hallOn(null, "POST", "/api/v1/cbt/hall/computers", Map.of("hallKey", hallKey, "setupCode", code.get("code").asText()), null), 401))
                .isEqualTo("setup_code_expired");
        JsonNode room = ok(hall("GET", "/api/v1/cbt/hall/rooms/" + hallKey, null, null), 200);
        assertThat(room.get("message").asText()).isEqualTo("CSC 201 starts at 9:00 am. Sign-in opens at 8:00 am.");
        Browser.Res early = hall("POST", "/api/v1/cbt/hall/sign-in", Map.of("hallKey", hallKey, "matricNumber", "WU/ODL/24/0153", "slipCode", slip.get("adeola")), null);
        assertThat(error(early, 409)).isEqualTo("wrong_slot");
        assertThat(early.json().get("message").asText()).endsWith("Sign-in opens at 8:00 am.");
        assertThat(error(hall("GET", "/api/v1/cbt/hall/rooms/nope", null, null), 404)).isEqualTo("not_set_up");

        clock(nine.minus(Duration.ofMinutes(20)));
        // wrong code; E-29 wrong centre (Emeka is booked at Lagos)
        assertThat(error(hall("POST", "/api/v1/cbt/hall/sign-in", Map.of("hallKey", hallKey, "matricNumber", "WU/ODL/24/0153", "slipCode", "ZZZ-ZZZ"), null), 401)).isEqualTo("wrong_details");
        Browser.Res wrong = hall("POST", "/api/v1/cbt/hall/sign-in", Map.of("hallKey", hallKey, "matricNumber", "wu/odl/24/0219", "slipCode", slip.get("emeka").toLowerCase()), null);
        assertThat(error(wrong, 409)).isEqualTo("wrong_centre");
        assertThat(wrong.json().get("message").asText()).startsWith("You are booked at Lagos (Ikeja) · Room 1 for CSC 201").endsWith("only the exams unit can move you.");

        JsonNode a = signIn("adeola", "WU/ODL/24/0153", hallKey, 200);
        token.put("adeola", a.get("token").asText());
        assertThat(a.at("/candidate/seat").asText()).isEqualTo("A-14");
        assertThat(a.get("receiptCode").asText()).matches("CBT-[2-9A-HJKMNP-Z]{4}-\\d{4}");
        assertThat(a.at("/clock/status").asText()).isEqualTo("WAITING");
        JsonNode p1 = ok(hall("GET", "/api/v1/cbt/hall/paper", null, token.get("adeola")), 200);
        assertThat(p1.get("questions").asInt()).isEqualTo(42);
        assertThat(ok(hall("GET", "/api/v1/cbt/hall/paper", null, token.get("adeola")), 200).get("checksum").asText()).isEqualTo(p1.get("checksum").asText());
        token.put("tunde", signIn("tunde", "WU/ODL/24/0155", hallKey, 200).get("token").asText());
        JsonNode p2 = ok(hall("GET", "/api/v1/cbt/hall/paper", null, token.get("tunde")), 200);
        assertThat(p2.get("checksum").asText()).as("a different paper per student").isNotEqualTo(p1.get("checksum").asText());
        assertThat(error(hall("GET", "/api/v1/cbt/hall/paper", null, "nope"), 401)).isEqualTo("signed_out");
        // nothing is stored before the start
        JsonNode early2 = sync("tunde", List.of(ev(1, "q-o-1", "a", nine.minusSeconds(600))), 1, false, null);
        assertThat(early2.at("/rejected/0/reason").asText()).isEqualTo("not_started");

        // CO-04: start, with two not here
        Browser.Res start = deleB.post("/api/v1/cbt/console/sittings/" + room1Sitting + "/start", Map.of());
        assertThat(error(start, 409)).isEqualTo("confirm_start");
        assertThat(start.json().get("startWarning").asText()).startsWith("2 not here. They can sign in until ");
        clock(nine);
        JsonNode started = ok(deleB.post("/api/v1/cbt/console/sittings/" + room1Sitting + "/start", Map.of("confirm", true)), 200);
        assertThat(started.get("status").asText()).isEqualTo("RUNNING");
        assertThat(started.at("/clock/endsAtLabel").asText()).isEqualTo("10:30 am");
        assertThat(seat(started, "A-14").get("state").asText()).isEqualTo("WRITING");
        assertThat(error(adeB.post("/api/v1/cbt/slots/" + csc201Slot + "/centres/" + akure + "/seat", Map.of()), 409)).isEqualTo("started");
    }

    // ------------------------------------------------------------------ answers, the internet cut (E-25, E-26), replays, out of order

    @Test
    @Order(7)
    void answersSurviveTheInternetCut() {
        Instant t0 = serverNow();
        List<Map<String, Object>> first = new ArrayList<>();
        for (int i = 1; i <= 20; i++) first.add(ev(i, "q-o-" + i, "b", t0.plusSeconds(i)));
        JsonNode s1 = sync("adeola", first.subList(0, 10), 10, false, null);
        assertThat(s1.get("ackedThrough").asInt()).isEqualTo(10);
        JsonNode s2 = sync("adeola", first.subList(10, 20), 20, false, null);
        assertThat(s2.get("ackedThrough").asInt()).isEqualTo(20);
        assertThat(s2.get("state").asText()).isEqualTo("WRITING");
        // a replay changes nothing
        JsonNode s3 = sync("adeola", first.subList(5, 15), 20, false, null);
        assertThat(s3.get("acked")).hasSize(10);
        // the internet goes: she keeps answering (21..40) in the browser; ten minutes later the console shows her offline
        List<Map<String, Object>> offline = new ArrayList<>();
        for (int i = 21; i <= 40; i++) offline.add(ev(i, "q-o-" + i, "c", t0.plusSeconds(60 + i * 20)));
        advance(600);
        JsonNode cons = ok(deleB.get("/api/v1/cbt/console/sittings/" + room1Sitting), 200);
        assertThat(seat(cons, "A-14").get("state").asText()).isEqualTo("OFFLINE");
        assertThat(cons.at("/tiles/offline").asInt()).isGreaterThanOrEqualTo(1);
        // back online: the batches arrive out of order, one twice; seq 41 changes q-o-1 again and an older seq never overwrites it
        List<Map<String, Object>> shuffled = new ArrayList<>(offline);
        Collections.reverse(shuffled);
        JsonNode r1 = sync("adeola", shuffled.subList(0, 10), 40, false, null);
        assertThat(r1.get("ackedThrough").asInt()).isEqualTo(20);
        assertThat(r1.get("missing").toString()).contains("21-30");
        JsonNode r2 = sync("adeola", shuffled.subList(5, 20), 40, false, null);
        assertThat(r2.get("ackedThrough").asInt()).isEqualTo(40);
        assertThat(r2.get("missing")).isEmpty();
        JsonNode r3 = sync("adeola", List.of(ev(42, "q-o-1", "d", t0.plusSeconds(900)), ev(41, "q-o-1", "a", t0.plusSeconds(890))), 42, false, null);
        assertThat(r3.get("ackedThrough").asInt()).isEqualTo(42);
        cons = ok(deleB.get("/api/v1/cbt/console/sittings/" + room1Sitting), 200);
        assertThat(seat(cons, "A-14").get("state").asText()).isEqualTo("WRITING");
        assertThat(seat(cons, "A-14").get("answered").asInt()).isEqualTo(40);
        // a question not on her paper is refused, the rest stored
        JsonNode r4 = sync("adeola", List.of(ev(43, "q-x-99", "a", t0.plusSeconds(901))), 43, false, null);
        assertThat(r4.at("/rejected/0/reason").asText()).isEqualTo("not_on_paper");
    }

    // ------------------------------------------------------------------ late sign-in, power cut (E-30), move (CO-05e), extra time (E-31), pause

    @Test
    @Order(8)
    void powerCutMoveExtraTimeAndPause() {
        // Yemi arrives 11 minutes late: she can still sign in (until 9:30), and her time ends with the room
        JsonNode y = signIn("yemi", "WU/ODL/24/0157", hallKey, 200);
        token.put("yemi", y.get("token").asText());
        assertThat(y.at("/clock/endsAtLabel").asText()).isEqualTo("10:30 am");
        ok(hall("GET", "/api/v1/cbt/hall/paper", null, token.get("yemi")), 200);
        Instant t = serverNow();
        sync("yemi", List.of(ev(1, "q-o-1", "a", t), ev(2, "q-o-2", "b", t), ev(3, "q-o-3", "c", t)), 3, false, null);

        // Tunde: answers, then a power cut on his computer for 5 minutes; he signs in again on the same computer
        sync("tunde", List.of(ev(2, "q-o-5", "a", t), ev(3, "q-o-6", "a", t)), 3, false, null);
        advance(300);
        JsonNode again = signIn("tunde", "WU/ODL/24/0155", hallKey, 200);
        assertThat(again.get("resumed").asBoolean()).isTrue();
        assertThat(again.get("pausedSecondsCredited").asInt()).isBetween(280, 300);
        assertThat(again.at("/clock/endsAtLabel").asText()).isEqualTo("10:34 am");
        assertThat(error(hall("POST", "/api/v1/cbt/hall/sync", Map.of("events", List.of()), token.get("tunde")), 401)).isEqualTo("token_revoked");
        token.put("tunde", again.get("token").asText());
        // then his computer freezes: Mr Ojo moves him to A-15 (his clock pauses until he signs in there)
        String tundeId = null;
        for (JsonNode s : ok(deleB.get("/api/v1/cbt/console/sittings/" + room1Sitting), 200).get("seats")) if (s.get("fullName").asText().equals("Tunde Ajayi")) tundeId = s.get("candidateId").asText();
        assertThat(error(deleB.post("/api/v1/cbt/console/candidates/" + tundeId + "/move", Map.of("seat", "A-14")), 409)).isEqualTo("seat_taken");
        JsonNode moved = ok(deleB.post("/api/v1/cbt/console/candidates/" + tundeId + "/move", Map.of("seat", "A-15", "note", "Computer froze")), 200);
        assertThat(moved.get("message").asText()).startsWith("Tunde Ajayi moved to A-15");
        assertThat(seat(moved, "A-15").get("state").asText()).isEqualTo("PAUSED");
        assertThat(error(hall("POST", "/api/v1/cbt/hall/sync", Map.of("events", List.of()), token.get("tunde")), 401)).isEqualTo("token_revoked");
        advance(120);
        // the move works only onto a set-up computer: A-15's
        JsonNode atNew = ok(hallOn(computer15, "POST", "/api/v1/cbt/hall/sign-in", Map.of("hallKey", hallKey, "matricNumber", "WU/ODL/24/0155", "slipCode", slip.get("tunde")), null), 200);
        assertThat(atNew.path("seatNote").isMissingNode() || atNew.path("seatNote").isNull()).isTrue();
        assertThat(atNew.at("/clock/endsAtLabel").asText()).isEqualTo("10:36 am");
        token.put("tunde", atNew.get("token").asText());
        // A-15 is another computer with nothing saved: the server hands back his answers and where the numbering stands
        // (seq 1 was refused before the start, 2 and 3 are stored), never a correct answer or a mark
        assertThat(atNew.get("resumed").asBoolean()).isTrue();
        assertThat(atNew.get("lastSeq").asInt()).isEqualTo(3);
        assertThat(atNew.get("ackedThrough").asInt()).isEqualTo(3);
        assertThat(atNew.get("nextSeq").asInt()).isEqualTo(4);
        assertThat(atNew.get("missing")).isEmpty();
        assertThat(atNew.get("answers")).hasSize(2);
        assertThat(atNew.at("/answers/0/questionId").asText()).isEqualTo("q-o-5");
        assertThat(atNew.at("/answers/0/answer").toString()).isEqualTo("{\"optionIds\":[\"a\"]}");
        assertThat(atNew.at("/answers/0/seq").asInt()).isEqualTo(2);
        assertThat(atNew.at("/answers/1/questionId").asText()).isEqualTo("q-o-6");
        assertThat(atNew.at("/answers/1/seq").asInt()).isEqualTo(3);
        assertThat(atNew.get("answers").toString()).doesNotContain("correct").doesNotContain("mark");
        // he carries on from 4: stored, nothing refused
        JsonNode on = sync("tunde", List.of(ev(4, "q-o-8", "c", serverNow())), 4, false, null);
        assertThat(on.get("acked").toString()).isEqualTo("[4]");
        assertThat(on.get("rejected")).isEmpty();
        assertThat(on.get("ackedThrough").asInt()).isEqualTo(4);
        // signing in once more (another computer again) gives the same picture, now with seq 4
        JsonNode again2 = ok(hallOn(computer15, "POST", "/api/v1/cbt/hall/sign-in", Map.of("hallKey", hallKey, "matricNumber", "WU/ODL/24/0155", "slipCode", slip.get("tunde"), "seat", "A-15"), null), 200);
        token.put("tunde", again2.get("token").asText());
        assertThat(again2.get("lastSeq").asInt()).isEqualTo(4);
        assertThat(again2.get("nextSeq").asInt()).isEqualTo(5);
        assertThat(again2.get("answers")).hasSize(3);
        assertThat(again2.at("/answers/2/questionId").asText()).isEqualTo("q-o-8");
        assertThat(again2.at("/answers/0")).isEqualTo(atNew.at("/answers/0"));
        assertThat(again2.get("flagged")).isEmpty();

        // flags follow him too: flag/unflag are sequenced events like answers (out of order, replayed), the newest per question wins,
        // a flagged question with no answer comes back as well, and flags never become answers
        Instant tf = serverNow();
        JsonNode f1 = sync("tunde", List.of(flag(5, "q-o-5", true, tf), flag(7, "q-o-6", false, tf)), 7, false, null);
        assertThat(f1.get("acked").toString()).isEqualTo("[5,7]");
        assertThat(f1.get("missing").toString()).isEqualTo("[\"6\"]");
        JsonNode f2 = sync("tunde", List.of(flag(6, "q-o-6", true, tf), flag(8, "q-o-9", true, tf)), 8, false, null);
        assertThat(f2.get("acked").toString()).isEqualTo("[6,8]");
        assertThat(f2.get("rejected")).isEmpty();
        assertThat(f2.get("ackedThrough").asInt()).isEqualTo(8);
        assertThat(sync("tunde", List.of(flag(8, "q-o-9", false, tf)), 8, false, null).get("acked").toString()).as("a replayed seq changes nothing").isEqualTo("[8]");
        JsonNode again3 = ok(hallOn(computer15, "POST", "/api/v1/cbt/hall/sign-in", Map.of("hallKey", hallKey, "matricNumber", "WU/ODL/24/0155", "slipCode", slip.get("tunde"), "seat", "A-15"), null), 200);
        token.put("tunde", again3.get("token").asText());
        assertThat(again3.get("lastSeq").asInt()).isEqualTo(8);
        assertThat(again3.get("nextSeq").asInt()).isEqualTo(9);
        assertThat(again3.get("answers")).hasSize(3);
        assertThat(again3.get("flagged")).hasSize(2);
        assertThat(again3.at("/flagged/0/questionId").asText()).isEqualTo("q-o-5");
        assertThat(again3.at("/flagged/0/seq").asInt()).isEqualTo(5);
        assertThat(again3.at("/flagged/1/questionId").asText()).as("flagged, not answered").isEqualTo("q-o-9");
        assertThat(again3.at("/flagged/1/seq").asInt()).isEqualTo(8);
        JsonNode tundeSeat = seat(ok(deleB.get("/api/v1/cbt/console/sittings/" + room1Sitting), 200), "A-15");
        assertThat(tundeSeat.get("answered").asInt()).as("flags never count as answers").isEqualTo(3);

        // A-15's computer is removed while Tunde writes on it (he signed in there last): it stops at once, he is told to move,
        // his clock waits; on a newly set-up computer he carries on with every answer
        assertThat(hallOn(computer15, "GET", "/api/v1/cbt/hall/rooms/" + hallKey, null, null).status()).isEqualTo(200);
        JsonNode list = ok(deleB.get("/api/v1/cbt/console/sittings/" + room1Sitting + "/computers"), 200);
        String pc15Id = list.at("/items/1/id").asText();
        assertThat(list.at("/items/1/candidate/fullName").asText()).isEqualTo("Tunde Ajayi");
        JsonNode removed = ok(deleB.post("/api/v1/cbt/console/sittings/" + room1Sitting + "/computers/" + pc15Id + "/remove", Map.of("reason", "Screen flickering")), 200);
        assertThat(removed.get("message").asText()).startsWith("Computer A-15 removed. Tunde Ajayi was writing there: the clock is paused until Tunde signs in");
        assertThat(removed.get("label").asText()).isEqualTo("1 computer set up");
        assertThat(error(hallOn(computer15, "POST", "/api/v1/cbt/hall/sync", Map.of("events", List.of()), token.get("tunde")), 401)).isEqualTo("computer_removed");
        assertThat(error(hallOn(computer15, "POST", "/api/v1/cbt/hall/sign-in", Map.of("hallKey", hallKey, "matricNumber", "WU/ODL/24/0155", "slipCode", slip.get("tunde")), null), 403))
                .isEqualTo("computer_removed");
        assertThat(seat(ok(deleB.get("/api/v1/cbt/console/sittings/" + room1Sitting), 200), "A-15").get("state").asText()).isEqualTo("PAUSED");
        JsonNode code2 = ok(adeB.post("/api/v1/cbt/console/sittings/" + room1Sitting + "/setup-code", Map.of()), 201);
        computer15 = ok(hallOn(null, "POST", "/api/v1/cbt/hall/computers", Map.of("hallKey", hallKey, "setupCode", code2.get("code").asText(), "label", "A-15"), null), 201)
                .get("computerSecret").asText();
        JsonNode back = ok(hallOn(computer15, "POST", "/api/v1/cbt/hall/sign-in", Map.of("hallKey", hallKey, "matricNumber", "WU/ODL/24/0155", "slipCode", slip.get("tunde")), null), 200);
        token.put("tunde", back.get("token").asText());
        assertThat(back.get("lastSeq").asInt()).isEqualTo(8);
        assertThat(back.get("answers")).hasSize(3);
        assertThat(back.at("/clock/endsAtLabel").asText()).isEqualTo("10:36 am");

        // E-31: 15 minutes for Adeola
        String adeolaId = seat(moved, "A-14").get("candidateId").asText();
        JsonNode x = ok(deleB.post("/api/v1/cbt/console/candidates/" + adeolaId + "/extra-time", Map.of("minutes", 15, "reason", "Slow computer")), 200);
        assertThat(x.get("message").asText()).isEqualTo("15 minutes added for Adeola Okafor");
        JsonNode s = sync("adeola", List.of(), 43, false, null);
        assertThat(s.at("/clock/extraMinutes").asInt()).isEqualTo(15);
        assertThat(s.at("/clock/endsAtLabel").asText()).isEqualTo("10:45 am");

        // a power cut for the whole room: paused, then resumed; every clock moves by the pause
        JsonNode inc = ok(deleB.post("/api/v1/cbt/console/sittings/" + room1Sitting + "/incidents", Map.of("kind", "POWER_CUT", "note", "Generator starting", "pauseRoom", true)), 200);
        assertThat(inc.get("label").asText()).isEqualTo("Power cut");
        assertThat(sync("adeola", List.of(), 43, false, null).at("/clock/status").asText()).isEqualTo("PAUSED");
        advance(240);
        ok(deleB.post("/api/v1/cbt/console/sittings/" + room1Sitting + "/resume", Map.of()), 200);
        assertThat(sync("adeola", List.of(), 43, false, null).at("/clock/endsAtLabel").asText()).isEqualTo("10:49 am");

        // sign-in closes 30 minutes after the start (Sola never came)
        clock(nine.plus(Duration.ofMinutes(31)));
        Browser.Res late = hall("POST", "/api/v1/cbt/hall/sign-in", Map.of("hallKey", hallKey, "matricNumber", "WU/ODL/24/0156", "slipCode", slip.get("sola")), null);
        assertThat(error(late, 409)).isEqualTo("sign_in_closed");
        assertThat(late.json().get("message").asText()).isEqualTo("Sign-in closed at 9:30 am. Please see the invigilator.");
    }

    // ------------------------------------------------------------------ submit (X-16), time up offline (E-28), end (CO-05g), report (CO-06, CO-06b)

    @Test
    @Order(9)
    void submitTimeUpOfflineAndTheSessionReport() throws Exception {
        // five minutes left (E-27)
        clock(nine.plus(Duration.ofMinutes(105)));
        JsonNode five = sync("adeola", List.of(), 43, false, null);
        assertThat(five.at("/clock/warning").asText()).isEqualTo("FIVE_MINUTES");
        // Adeola submits: the final batch says 44, seq 44 has not arrived yet, so it waits for it
        Instant t = serverNow();
        JsonNode f1 = sync("adeola", List.of(), 44, true, 44);
        assertThat(f1.get("submitted").asBoolean()).isFalse();
        assertThat(f1.get("missing").toString()).contains("44");
        JsonNode f2 = sync("adeola", List.of(ev(44, "q-o-2", "d", t)), 44, true, 44);
        assertThat(f2.get("submitted").asBoolean()).isTrue();
        String receipt = f2.get("receiptCode").asText();
        assertThat(f2.get("state").asText()).isEqualTo("SUBMITTED");
        // after submitting: a replay is acknowledged, anything new is refused
        JsonNode after = sync("adeola", List.of(ev(10, "q-o-10", "b", t), ev(45, "q-o-3", "a", t)), 45, false, null);
        assertThat(after.get("acked").toString()).isEqualTo("[10]");
        assertThat(after.at("/rejected/0/reason").asText()).isEqualTo("submitted");
        JsonNode rc = ok(hall("GET", "/api/v1/cbt/hall/receipt", null, token.get("adeola")), 200);
        assertThat(rc.get("receiptCode").asText()).isEqualTo(receipt);
        assertThat(rc.get("answered").asInt()).isEqualTo(40);
        assertThat(error(hall("POST", "/api/v1/cbt/hall/sign-in", Map.of("hallKey", hallKey, "matricNumber", "WU/ODL/24/0153", "slipCode", slip.get("adeola")), null), 409))
                .isEqualTo("already_submitted");

        // Yemi's internet goes; she keeps answering offline (4, 5); her time runs out (E-28): her browser submits by itself and keeps the batch
        List<Map<String, Object>> yemiOffline = List.of(ev(4, "q-o-4", "d", nine.plus(Duration.ofMinutes(70))), ev(5, "q-o-5", "d", nine.plus(Duration.ofMinutes(80))));
        // Tunde keeps writing online until his time is up
        clock(nine.plus(Duration.ofMinutes(90 + 7 + 4 + 2)).plusSeconds(30));
        sync("tunde", List.of(ev(9, "q-o-7", "b", serverNow().minusSeconds(200))), 9, false, null);
        JsonNode j = jobs();
        assertThat(j.get("timeUp").asInt()).isGreaterThanOrEqualTo(1);
        JsonNode cons = ok(deleB.get("/api/v1/cbt/console/sittings/" + room1Sitting), 200);
        assertThat(seat(cons, "A-15").get("state").asText()).as("Tunde: online and caught up when time was up").isEqualTo("SUBMITTED");
        JsonNode yemiSeat = null;
        for (JsonNode s : cons.get("seats")) if (s.get("fullName").asText().equals("Yemi Alao")) yemiSeat = s;
        assertThat(yemiSeat.get("state").asText()).isEqualTo("AWAITING_SYNC");

        // CO-05g: End session? (Adeola has 15 more minutes: time is not up for the room yet)
        Browser.Res e1 = deleB.post("/api/v1/cbt/console/sittings/" + room1Sitting + "/end", Map.of());
        assertThat(error(e1, 409)).isEqualTo("confirm_end");
        assertThat(error(deleB.post("/api/v1/cbt/console/sittings/" + room1Sitting + "/end", Map.of("confirm", true)), 400)).isEqualTo("invalid");
        JsonNode rep = ok(deleB.post("/api/v1/cbt/console/sittings/" + room1Sitting + "/end", Map.of("confirm", true, "reason", "Everyone present has finished")), 200);
        assertThat(rep.get("absent")).hasSize(1);
        assertThat(rep.at("/absent/0/candidate/student/fullName").asText()).isEqualTo("Sola Peters");
        assertThat(rep.get("synced").asBoolean()).isFalse();
        assertThat(rep.get("message").asText()).isEqualTo("Answers are waiting from 1 seat. They arrive when those computers are back online.");
        assertThat(mail(ade, "Session report: CSC 201 at Akure Study Centre · Room 1", 20)).isNotNull();

        // CO-06b → X-16b: Yemi's computer is back an hour later and sends what it kept
        advance(3600);
        JsonNode late = sync("yemi", yemiOffline, 5, true, 5);
        assertThat(late.get("submitted").asBoolean()).isTrue();
        assertThat(late.get("message").asText()).startsWith("Your answers have reached the university.");
        JsonNode rep2 = ok(deleB.get("/api/v1/cbt/console/sittings/" + room1Sitting + "/report"), 200);
        assertThat(rep2.get("synced").asBoolean()).isTrue();
        assertThat(rep2.get("message").asText()).isEqualTo("Every answer is on the server.");
        assertThat(rep2.get("submitted").asInt()).isEqualTo(3);
        assertThat(rep2.get("moves")).hasSize(1);
        Browser.Res pdf = deleB.get("/api/v1/cbt/console/sittings/" + room1Sitting + "/report.pdf");
        assertThat(pdf.status()).isEqualTo(200);
        assertThat(pdf.body()).startsWith("%PDF");
        String csv = deleB.get("/api/v1/cbt/console/sittings/" + room1Sitting + "/report.csv").body();
        assertThat(csv).startsWith("seat,matric_number,name,state").contains("A-14,WU/ODL/24/0153,Adeola Okafor,SUBMITTED,40").contains("Answers synced after the end");

        // the hand-over to exam-service: every attempt once, Adeola's 40 answers exactly once, Yemi's flagged late
        for (int i = 0; i < 20; i++) {
            jobs();
            JsonNode subs = ok(anon.get("/api/v1/dev/cbt/exams/" + exam.get("CSC 201") + "/submissions"), 200).get("items");
            if (subs.size() == 3) break;
            Thread.sleep(500);
        }
        JsonNode subs = ok(anon.get("/api/v1/dev/cbt/exams/" + exam.get("CSC 201") + "/submissions"), 200).get("items");
        assertThat(subs).hasSize(3);
        for (JsonNode s : subs) {
            assertThat(s.get("calls").asInt()).isEqualTo(1);
            if (s.get("answers").asInt() == 40) {
                Set<String> q = new HashSet<>();
                for (JsonNode a : s.get("answerList")) assertThat(q.add(a.get("questionId").asText())).isTrue();
                for (JsonNode a : s.get("answerList")) if (a.get("questionId").asText().equals("q-o-1")) assertThat(a.at("/optionIds/0").asText()).isEqualTo("d");
                for (JsonNode a : s.get("answerList")) if (a.get("questionId").asText().equals("q-o-2")) assertThat(a.at("/optionIds/0").asText()).isEqualTo("d");
                assertThat(s.get("kind").asText()).isEqualTo("ONLINE");
            }
            if (s.get("answers").asInt() == 4) {
                // Tunde: his flags (q-o-5, q-o-9) are not handed over for marking; q-o-9 was flagged but never answered
                assertThat(s.toString()).doesNotContain("flag").doesNotContain("q-o-9");
            }
            if (s.get("answers").asInt() == 5) {
                assertThat(s.get("late").asBoolean()).isTrue();
                assertThat(s.get("kind").asText()).isEqualTo("LATE_SYNC");
            }
        }
        JsonNode receiptMail = mail(email.get("adeola"), "Exam received: CSC 201 · receipt " + receipt, 20);
        assertThat(receiptMail).isNotNull();
        assertThat(receiptMail.get("body").asText()).contains("Answered: 40 of 42 questions");

        JsonNode t2 = ok(students.get("adeola").get("/api/v1/cbt/me/timetable?semesterId=" + semesterId), 200);
        assertThat(t2.at("/items/0/state").asText()).isEqualTo("SUBMITTED");
        assertThat(t2.at("/items/0/receiptCode").asText()).isEqualTo(receipt);
        JsonNode st = ok(students.get("sola").get("/api/v1/cbt/me/timetable?semesterId=" + semesterId), 200);
        assertThat(st.at("/items/0/state").asText()).isEqualTo("ABSENT");
    }

    // ------------------------------------------------------------------ absentees and a make-up (B10); moving a booking (E-29); XO-10

    @Test
    @Order(10)
    void absenteeGetsAMakeUpAndExamDayView() throws Exception {
        JsonNode abs = ok(kayodeB.get("/api/v1/cbt/absentees?semesterId=" + semesterId), 200).get("items");
        assertThat(abs).hasSize(1);
        String sola = abs.at("/0/candidate/id").asText();
        assertThat(abs.at("/0/reasonLabel").asText()).isEqualTo("Did not come");
        assertThat(abs.at("/0/slot/exam/id").asText()).isNotBlank(); // the web books the make-up for this exam
        ok(put(adeB, "/api/v1/cbt/candidates/" + sola + "/absence", Map.of("reason", "SICK_EVIDENCE_SEEN", "note", "Hospital letter")), 200);
        Map<String, Object> mk = slotBody("CSC 201", monday.plusDays(12), "09:00");
        mk.put("kind", "MAKEUP");
        mk.put("candidateIds", List.of(sola));
        JsonNode made = ok(kayodeB.post("/api/v1/cbt/slots", mk), 201);
        String makeup = made.at("/slot/id").asText();
        assertThat(made.at("/slot/kind").asText()).isEqualTo("MAKEUP");
        assertThat(error(kayodeB.post("/api/v1/cbt/slots", mk), 409)).isEqualTo("already_booked");
        ok(kayodeB.post("/api/v1/cbt/slots/" + makeup + "/publish", Map.of()), 200);
        ok(adeB.post("/api/v1/cbt/slots/" + makeup + "/centres/" + akure + "/seat", Map.of()), 200);
        ok(adeB.post("/api/v1/cbt/slots/" + makeup + "/centres/" + akure + "/confirm", Map.of()), 200);
        JsonNode m = mail(email.get("sola"), "Make-up exam: CSC 201", 20);
        assertThat(m).isNotNull();
        assertThat(m.get("body").asText()).contains("Slip code: ").doesNotContain(slip.get("sola"));
        JsonNode st = ok(students.get("sola").get("/api/v1/cbt/me/timetable?semesterId=" + semesterId), 200);
        JsonNode absentRow = null;
        for (JsonNode r : st.get("items")) if (r.get("state").asText().equals("ABSENT")) absentRow = r;
        assertThat(absentRow.at("/makeup/kind").asText()).isEqualTo("MAKEUP");
        assertThat(ok(kayodeB.get("/api/v1/cbt/absentees?semesterId=" + semesterId), 200).at("/items/0/makeup/status").asText()).isEqualTo("PUBLISHED");

        // E-29 "Move a candidate here": Emeka's MTH 211 booking moves from Lagos to Akure; he gets a new slip when seated
        JsonNode mthPlan = ok(ngoziB.get("/api/v1/cbt/slots/" + mth211Slot + "/centres/" + lagosC), 200);
        String emekaCandidate = null;
        for (JsonNode c : mthPlan.get("unseated")) if (c.at("/student/fullName").asText().equals("Emeka Obi")) emekaCandidate = c.get("id").asText();
        JsonNode rb = ok(kayodeB.post("/api/v1/cbt/candidates/" + emekaCandidate + "/rebook", Map.of("centreId", akure)), 200);
        assertThat(rb.at("/centre/code").asText()).isEqualTo("AKR");
        assertThat(mail(email.get("emeka"), "MTH 211 exam: you have been moved", 20)).isNotNull();
        assertThat(error(adeB.post("/api/v1/cbt/candidates/" + emekaCandidate + "/rebook", Map.of("centreId", lagosC)), 403)).isEqualTo("read_only");

        // XO-10: exam day at all centres
        clock(nine.plus(Duration.ofMinutes(5)));
        JsonNode day = ok(kayodeB.get("/api/v1/cbt/exam-day?date=" + monday), 200);
        assertThat(day.get("items").size()).isGreaterThanOrEqualTo(2);
        boolean akureEnded = false;
        for (JsonNode r : day.get("items")) if (r.at("/centre/code").asText().equals("AKR") && r.get("status").asText().equals("ENDED")) akureEnded = true;
        assertThat(akureEnded).isTrue();
        assertThat(day.at("/tiles/centresRunning").asText()).isNotBlank();
        // the exam officer reads any console but cannot run it (XO-10b)
        JsonNode ro = ok(kayodeB.get("/api/v1/cbt/console/sittings/" + room1Sitting), 200);
        assertThat(ro.get("canEdit").asBoolean()).isFalse();
        assertThat(error(kayodeB.post("/api/v1/cbt/console/sittings/" + room1Sitting + "/pause", Map.of()), 403)).isEqualTo("read_only");
    }

    // ------------------------------------------------------------------ paper exam (CO-07); moving and cancelling a slot (B24)

    @Test
    @Order(11)
    void paperExamAndEditingTheTimetable() throws Exception {
        ok(anon.send("DELETE", "/api/v1/dev/cbt/clock", null, null), 200);
        LocalDate thursday = monday.plusDays(3);
        Map<String, Object> g = slotBody("GST 201", thursday, "09:00");
        g.put("centreIds", List.of(ondo));
        JsonNode made = ok(kayodeB.post("/api/v1/cbt/slots", g), 201);
        gstSlot = made.at("/slot/id").asText();
        assertThat(made.at("/slot/exam/mode").asText()).isEqualTo("PAPER");
        assertThat(made.at("/slot/candidates").asInt()).as("Bayo at Ondo: paper needs no computers").isEqualTo(1);
        ok(kayodeB.post("/api/v1/cbt/slots/" + gstSlot + "/publish", Map.of()), 200);
        JsonNode seated = ok(ngoziB.post("/api/v1/cbt/slots/" + gstSlot + "/centres/" + ondo + "/seat", Map.of()), 200);
        assertThat(seated.get("message").asText()).startsWith("1 seated in Hall A");
        ok(ngoziB.post("/api/v1/cbt/slots/" + gstSlot + "/centres/" + ondo + "/confirm", Map.of()), 200);
        JsonNode slipMail = mail(email.get("bayo"), "Your exam slip: GST 201", 20);
        assertThat(slipMail.get("body").asText()).contains("Not needed for a paper exam");
        String sitting = ok(kayodeB.get("/api/v1/cbt/slots/" + gstSlot), 200).at("/centres/0/sittings/0/id").asText();
        clock(ZonedDateTime.of(thursday, LocalTime.of(11, 30), lagos).toInstant());
        JsonNode att = ok(put(ngoziB, "/api/v1/cbt/sittings/" + sitting + "/attendance", Map.of("present", List.of(), "scriptsTo", "Dr Grace Ige")), 200);
        assertThat(att.get("message").asText()).isEqualTo("Saved · 0 present · 1 absent");
        ok(anon.send("DELETE", "/api/v1/dev/cbt/clock", null, null), 200);

        // B24: the MTH 211 slot moves (students told again); the CSC 205 special slot is cancelled
        JsonNode mv = ok(kayodeB.send("PATCH", "/api/v1/cbt/slots/" + mth211Slot, Map.of("date", monday.plusDays(4).toString(), "startTime", "14:00",
                "message", "The hall is needed on Tuesday."), "application/json"), 200);
        assertThat(mv.get("message").asText()).startsWith("Moved to ");
        assertThat(mail(email.get("adeola"), "MTH 211 exam moved to", 20)).isNotNull();
        assertThat(error(kayodeB.send("PATCH", "/api/v1/cbt/slots/" + csc201Slot, Map.of("date", monday.plusDays(5).toString(), "startTime", "09:00"), "application/json"), 409))
                .isEqualTo("started");
        ok(kayodeB.delete("/api/v1/cbt/slots/" + csc205Special, Map.of("message", "Merged with the main sitting.")), 204);
        assertThat(ok(kayodeB.get("/api/v1/cbt/slots/" + csc205Special), 200).get("status").asText()).isEqualTo("CANCELLED");
    }
}
