package com.odel.e2e;

import com.fasterxml.jackson.databind.JsonNode;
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
 * B6 results end-to-end (Build plan B6), through the api-gateway of a running stack with the dev profile. A fresh university: Faculty of
 * Science → Computer Science with B.Sc. Computer Science (4 years, 150 units) and a Diploma in Computer Science (2 years, 54 units); eight
 * 200L first-semester courses; Dr Funmi Bello lectures CSC 201, Dr Musa Lawal CSC 203, Dr Grace Ige the other six; Mr Kayode Ojo is the
 * exam officer; Prof. Kehinde Adeyemi is HOD, Prof. Aisha Lawal the dean, Dr Ronke Afolabi the ODeL director, Mr Adewale the registry
 * officer. Seven students register; their earlier semesters are imported. Every exam is a paper exam whose scores the lecturer types in
 * exam-service (B5); Chidi's CSC 201 exam is left incomplete there.
 *
 * Journey: Dr Bello opens the CSC 201 sheet: exam scores from B5, Chidi's flagged missing; she uploads coursework (one row above 30 is
 * fixed by typing) and marks Chidi absent; submit is refused while something is missing, then she submits and editing is refused. The
 * others submit. The HOD returns CSC 201 with a comment; Dr Bello types Chidi's make-up exam (51) and resubmits with an answer; the HOD
 * approves it and the rest of the department; the dean returns CSC 205 once, the director returns GST 201 once; each climbs again; Senate
 * does not approve MTH 211 (returned), then approves everything with its minute reference. Holds: conduct (Kemi) and the university's
 * request (Bode); a fee hold is refused. Publishing is scheduled, cancelled, scheduled again and run by the job: released vs held. Adeola is
 * emailed; G-02 shows GPA 3.28, CGPA 3.50 and STA 201 as a carry-over (also in registration); she downloads the statement and anyone can
 * check its code. Tola is on probation, Tunde (final level of the diploma) qualifies with a second class upper. The portal rejects Emeka's
 * CSC 211 (not on the portal) until the ICT unit adds it; Bode's release is rejected for a bad matric number until it is corrected in
 * Students. Dr Lawal's change for Chidi is declined; his change to Adeola's CSC 203 (34 → 42) is approved by the HOD and signed off by the
 * director: Adeola is emailed GPA 3.44, CGPA 3.56, her statement is amended with a new code, and Senate notes it. RS-14 shows every step.
 * New CA/exam weights are refused once scores exist.
 *
 * Run: ODEL_E2E_GATEWAY=http://localhost:9300 mvn -pl e2e-tests test -Dtest=ResultsJourneyTest
 */
@EnabledIfEnvironmentVariable(named = "ODEL_E2E_GATEWAY", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ResultsJourneyTest {
    final String gw = System.getenv("ODEL_E2E_GATEWAY");
    final String base = Optional.ofNullable(System.getenv("ODEL_E2E_BASE_DOMAIN")).orElse("localhost:3000");
    final String console = Optional.ofNullable(System.getenv("ODEL_E2E_CONSOLE_HOST")).orElse("console." + base);
    final String run = Long.toString(System.currentTimeMillis() % 1_000_000, 36) + Integer.toString(new Random().nextInt(1296), 36);
    final String slug = "wes-res-" + run, host = slug + "." + base, domain = "wes-res-" + run + ".edu.ng";
    final String ngozi = "ngozi.adebayo@" + domain, kayode = "kayode.ojo@" + domain, bello = "funmi.bello@" + domain, ige = "grace.ige@" + domain,
            lawal = "musa.lawal@" + domain, adeyemi = "kehinde.adeyemi@" + domain, dean = "aisha.lawal@" + domain, afolabi = "ronke.afolabi@" + domain,
            adewale = "tunde.adewale@" + domain;
    final String studentMail = "students-res-" + run + ".test";
    final Set<String> usedCodes = new HashSet<>();
    final ZoneId lagos = ZoneId.of("Africa/Lagos");
    final LocalDate today = LocalDate.now(lagos);
    final int firstYear = today.getMonthValue() >= 8 ? today.getYear() : today.getYear() - 1;
    final String sessionName = firstYear + "/" + (firstYear + 1), lastSession = (firstYear - 1) + "/" + firstYear;
    static final String[] COURSES = {"CSC 201", "CSC 203", "CSC 205", "GST 201", "STA 201", "CSC 209", "MTH 211", "CSC 211"};

    Browser chuka, ngoziB, kayodeB, belloB, igeB, lawalB, hodB, deanB, directorB, registryB, anon;
    final Map<String, Browser> students = new HashMap<>();
    String semesterId, bscId, dipId, deptId, facultyId, akureId, lagosId, kayodeId, belloId, igeId, lawalId;
    final Map<String, String> course = new HashMap<>(), sheet = new HashMap<>(), sid = new HashMap<>(), matric = new HashMap<>(), mail = new HashMap<>();
    /** student → course → {CA, exam}; null exam = left incomplete in exam-service. */
    final Map<String, Map<String, int[]>> scores = new LinkedHashMap<>();
    String adeolaCode;

    // ------------------------------------------------------------------ helpers

    String code(String secret) {
        long now = Instant.now().getEpochSecond() / 30;
        for (long s = now - 1; s <= now + 1; s++) {
            String c = PlatformBaseJourneyTest.totp(secret, s);
            if (usedCodes.add(secret + c)) return c;
        }
        throw new IllegalStateException("No unused code in the window");
    }

    Browser staff(String email) {
        Browser b = new Browser(gw, host);
        assertThat(b.googleSignIn(email)).startsWith("/auth/continue?next=");
        String secret = b.post("/api/v1/auth/mfa/setup", Map.of()).json().get("secret").asText();
        Browser.Res ok = b.post("/api/v1/auth/mfa/setup/confirm", Map.of("code", code(secret)));
        assertThat(ok.status()).as(ok.body()).isEqualTo(200);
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
            for (JsonNode e : chuka.get("/api/v1/dev/emails?to=" + URLEncoder.encode(to, StandardCharsets.UTF_8)).json()) {
                if (e.get("subject").asText().contains(subjectPart) && !e.get("status").asText().equals("QUEUED")) return e;
            }
            Thread.sleep(300);
        }
        return null;
    }

    String person(String name, String email, String role, String scopeType, String scopeId) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("role", role);
        r.put("scopeType", scopeType);
        if (scopeId != null) r.put("scopeId", scopeId);
        return created(ngoziB.post("/api/v1/people", Map.of("fullName", name, "email", email, "roles", List.of(r))));
    }

    String addStudent(String key, String surname, String first, String matricNo, String programme, String centre) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("surname", surname);
        s.put("firstName", first);
        s.put("matricNumber", matricNo);
        s.put("programmeCode", programme);
        s.put("level", 200);
        s.put("centreCode", centre);
        s.put("email", key + "@" + studentMail);
        s.put("sendWelcome", false);
        String id = created(ngoziB.post("/api/v1/students", s));
        sid.put(key, id);
        matric.put(key, matricNo);
        mail.put(key, key + "@" + studentMail);
        return id;
    }

    final Set<String> seenCodeMails = new HashSet<>();

    Browser activate(String key) throws InterruptedException {
        Browser b = new Browser(gw, host);
        b.get("/api/v1/public/context");
        Browser.Res start = b.post("/api/v1/auth/student/activation/start", Map.of("login", matric.get(key)));
        assertThat(start.status()).as(start.body()).isEqualTo(200);
        String activationId = start.json().get("activationId").asText();
        String c = null;
        long until = System.currentTimeMillis() + 60_000;
        while (c == null && System.currentTimeMillis() < until) {
            for (JsonNode e : chuka.get("/api/v1/dev/emails?to=" + URLEncoder.encode(mail.get(key), StandardCharsets.UTF_8)).json()) {
                if (e.get("subject").asText().contains("activation code") && !e.get("status").asText().equals("QUEUED") && seenCodeMails.add(e.get("body").asText())) {
                    Matcher m = Pattern.compile("\\b(\\d{6})\\b").matcher(e.get("body").asText());
                    if (m.find()) c = m.group(1);
                    break;
                }
            }
            if (c == null) Thread.sleep(300);
        }
        assertThat(c).as("activation code for " + key).isNotNull();
        String token = ok(b.post("/api/v1/auth/student/activation/verify", Map.of("activationId", activationId, "code", c)), 200).get("activationToken").asText();
        ok(b.post("/api/v1/auth/student/activation/password", Map.of("activationToken", token, "password", "Student2026", "confirmPassword", "Student2026")), 204);
        ok(b.post("/api/v1/auth/student/activation/complete", Map.of("activationToken", token, "acceptPrivacyNotice", true, "privacyNoticeVersion", "2026-11")), 200);
        return b;
    }

    void register(String key, String... electives) {
        ok(put(ngoziB, "/api/v1/dev/registration/fee-status", Map.of("studentId", sid.get(key), "semesterId", semesterId, "status", "PAID")), 204);
        List<String> ids = Arrays.stream(electives).map(course::get).toList();
        ok(students.get(key).post("/api/v1/registration/me/submit", Map.of("electiveIds", ids, "confirm", true)), 201);
    }

    void putBytes(String url, byte[] body, String type) throws Exception {
        HttpResponse<String> r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(gw + url)).header("X-Odel-Host", host)
                .header("Content-Type", type).PUT(HttpRequest.BodyPublishers.ofByteArray(body)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    }

    String upload(Browser b, String linkPath, String fileName, byte[] body, String type) throws Exception {
        JsonNode link = ok(b.post(linkPath, Map.of("fileName", fileName, "size", body.length)), 200);
        putBytes(link.get("url").asText(), body, type);
        return link.get("key").asText();
    }

    Browser lecturerOf(String code) {
        return code.equals("CSC 201") ? belloB : code.equals("CSC 203") ? lawalB : igeB;
    }

    List<String> takers(String code) {
        return scores.entrySet().stream().filter(e -> e.getValue().containsKey(code)).map(Map.Entry::getKey).toList();
    }

    /** A paper exam in exam-service (B5) whose scores the lecturer types; a student with no exam score is decided "incomplete" there. */
    void paperExam(String code) throws Exception {
        String id = created(kayodeB.post("/api/v1/exam/exams", Map.of("courseId", course.get(code), "mode", "PAPER")));
        String key = upload(kayodeB, "/api/v1/exam/exams/" + id + "/question-paper/upload-link", code.replace(" ", "") + "-paper.pdf",
                ("%PDF-1.4\n% " + code + " paper\n").getBytes(StandardCharsets.UTF_8), "application/pdf");
        ok(put(kayodeB, "/api/v1/exam/exams/" + id + "/question-paper", Map.of("key", key, "fileName", code.replace(" ", "") + "-paper.pdf")), 200);
        ok(put(kayodeB, "/api/v1/exam/exams/" + id, Map.of("totalMarks", 70, "printAt", Instant.now().plus(Duration.ofDays(2)).toString(),
                "scoresDueOn", today.plusDays(9).toString(), "durationMinutes", 120)), 200);
        ok(kayodeB.post("/api/v1/exam/exams/" + id + "/publish", Map.of()), 200);
        Browser lect = lecturerOf(code);
        List<Map<String, Object>> rows = new ArrayList<>();
        List<String> incomplete = new ArrayList<>();
        for (String s : takers(code)) {
            int[] v = scores.get(s).get(code);
            if (v[1] < 0) incomplete.add(s);
            else rows.add(Map.of("matricNumber", matric.get(s), "score", v[1]));
        }
        JsonNode batch = ok(lect.post("/api/v1/exam/exams/" + id + "/scores/check", Map.of("rows", rows)), 201);
        assertThat(batch.get("needFixing").asInt()).as(batch.toString()).isZero();
        for (String s : incomplete) {
            ok(put(lect, "/api/v1/exam/exams/" + id + "/scores/batches/" + batch.get("id").asText() + "/missing/" + sid.get(s), Map.of("decision", "INCOMPLETE")), 200);
        }
        ok(lect.post("/api/v1/exam/exams/" + id + "/scores/batches/" + batch.get("id").asText() + "/confirm", Map.of()), 200);
        ok(lect.post("/api/v1/exam/exams/" + id + "/marking/complete", Map.of()), 200);
    }

    JsonNode sheetOf(Browser b, String code) {
        return ok(b.get("/api/v1/results/sheets/" + sheet.get(code)), 200);
    }

    JsonNode row(JsonNode sheetView, String key) {
        for (JsonNode r : sheetView.get("rows")) if (r.get("studentId").asText().equals(sid.get(key))) return r;
        throw new IllegalStateException("no row for " + key);
    }

    void typeCa(String code) {
        Browser lect = lecturerOf(code);
        for (String s : takers(code)) {
            ok(put(lect, "/api/v1/results/sheets/" + sheet.get(code) + "/rows/" + sid.get(s), Map.of("ca", scores.get(s).get(code)[0])), 200);
        }
    }

    JsonNode submit(String code, String answer) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("confirm", true);
        if (answer != null) body.put("answer", answer);
        return ok(lecturerOf(code).post("/api/v1/results/sheets/" + sheet.get(code) + "/submit", body), 200);
    }

    /** Through every step after the one given (index into HOD, dean, director) for one sheet, by bulk approvals as each approver does. */
    void climb(String code) {
        ok(hodB.post("/api/v1/results/sheets/" + sheet.get(code) + "/approve", Map.of()), 200);
        ok(deanB.post("/api/v1/results/sheets/" + sheet.get(code) + "/approve", Map.of()), 200);
        ok(directorB.post("/api/v1/results/sheets/" + sheet.get(code) + "/approve", Map.of()), 200);
    }

    static List<String> texts(JsonNode arr, String field) {
        List<String> out = new ArrayList<>();
        for (JsonNode n : arr) out.add(n.get(field).asText());
        return out;
    }

    // ------------------------------------------------------------------ setup

    void scoresTable() {
        // CA (out of 30), exam (out of 70); -1 exam = left incomplete in exam-service.
        scores.put("adeola", new LinkedHashMap<>(Map.of("CSC 201", new int[]{24, 48}, "CSC 203", new int[]{21, 34}, "CSC 205", new int[]{25, 50},
                "GST 201", new int[]{20, 45}, "STA 201", new int[]{10, 25}, "CSC 209", new int[]{22, 40}, "MTH 211", new int[]{18, 35})));
        scores.put("chidi", new LinkedHashMap<>(Map.of("CSC 201", new int[]{20, -1}, "CSC 203", new int[]{20, 40}, "CSC 205", new int[]{20, 40},
                "GST 201", new int[]{20, 40}, "STA 201", new int[]{20, 40}, "CSC 209", new int[]{20, 40}, "MTH 211", new int[]{20, 40})));
        scores.put("emeka", new LinkedHashMap<>(Map.of("CSC 201", new int[]{22, 44}, "CSC 203", new int[]{22, 44}, "CSC 205", new int[]{22, 44},
                "GST 201", new int[]{22, 44}, "STA 201", new int[]{22, 44}, "CSC 209", new int[]{22, 44}, "CSC 211", new int[]{22, 44})));
        scores.put("tola", new LinkedHashMap<>(Map.of("CSC 201", new int[]{12, 30}, "CSC 203", new int[]{10, 20}, "CSC 205", new int[]{15, 32},
                "GST 201", new int[]{12, 30}, "STA 201", new int[]{8, 20}, "CSC 209", new int[]{12, 30}, "MTH 211", new int[]{12, 30})));
        Map<String, int[]> all = new LinkedHashMap<>();
        for (String c : List.of("CSC 201", "CSC 203", "CSC 205", "GST 201", "STA 201", "CSC 209", "MTH 211")) all.put(c, new int[]{26, 60});
        scores.put("tunde", all);
        Map<String, int[]> b = new LinkedHashMap<>();
        for (String c : List.of("CSC 201", "CSC 203", "CSC 205", "GST 201", "STA 201", "CSC 209", "MTH 211")) b.put(c, new int[]{20, 40});
        scores.put("kemi", b);
        scores.put("bode", new LinkedHashMap<>(b));
    }

    @BeforeAll
    void setUp() throws Exception {
        scoresTable();
        ConsoleSignIn.Result provider = ConsoleSignIn.signIn(gw, console, this::code);
        chuka = provider.browser();
        Map<String, Object> u = new LinkedHashMap<>();
        u.put("name", "Wesley University (" + slug + ")");
        u.put("shortName", "Wesley ODeL");
        u.put("slug", slug);
        u.put("googleDomain", domain);
        u.put("firstAdmin", Map.of("fullName", "Ngozi Adebayo", "email", ngozi));
        u.put("branding", Map.of("primaryColor", "#1A2368", "accentColor", "#C27808"));
        assertThat(chuka.post("/api/v1/platform/tenants", u).status()).isEqualTo(201);
        anon = new Browser(gw, host);
        ngoziB = staff(ngozi);
        assertThat(ngoziB.get("/api/v1/results/sheets").status()).as("results-service must be running").isEqualTo(409); // no session yet

        facultyId = created(ngoziB.post("/api/v1/academic/faculties", Map.of("name", "Faculty of Science", "code", "SCI")));
        deptId = created(ngoziB.post("/api/v1/academic/departments", Map.of("facultyId", facultyId, "name", "Computer Science", "code", "CSC")));
        bscId = created(ngoziB.post("/api/v1/academic/programmes", Map.of("departmentId", deptId, "name", "B.Sc. Computer Science", "code", "BSC-CSC-ODL",
                "degree", "B.Sc.", "durationYears", 4, "entryLevels", List.of(100, 200), "minUnitsToGraduate", 150)));
        dipId = created(ngoziB.post("/api/v1/academic/programmes", Map.of("departmentId", deptId, "name", "Diploma in Computer Science", "code", "DIP-CSC-ODL",
                "degree", "Diploma", "durationYears", 2, "entryLevels", List.of(100), "minUnitsToGraduate", 54)));
        akureId = created(ngoziB.post("/api/v1/academic/centres", Map.of("name", "Akure Study Centre", "code", "AKR", "address", "1 Oba Adesida Road", "state", "Ondo", "phone", "0803 555 0117")));
        lagosId = created(ngoziB.post("/api/v1/academic/centres", Map.of("name", "Lagos (Ikeja)", "code", "LAG", "address", "2 Allen Avenue", "state", "Lagos", "phone", "0803 555 0142")));
        Object[][] catalogue = {
                {"CSC 201", "Data Structures", 3, "COMPULSORY"}, {"CSC 203", "Computer Architecture", 3, "COMPULSORY"},
                {"CSC 205", "Discrete Mathematics", 2, "COMPULSORY"}, {"GST 201", "Entrepreneurship Studies", 2, "COMPULSORY"},
                {"STA 201", "Statistics for Computing", 3, "COMPULSORY"}, {"CSC 209", "Web Technologies", 2, "ELECTIVE"},
                {"MTH 211", "Linear Algebra I", 3, "ELECTIVE"}, {"CSC 211", "Mobile Computing", 2, "ELECTIVE"}};
        for (Object[] c : catalogue) {
            course.put((String) c[0], created(ngoziB.post("/api/v1/academic/courses", Map.of("code", c[0], "title", c[1], "units", c[2], "level", 200, "semester", 1,
                    "offeredTo", List.of(Map.of("programmeId", bscId, "kind", c[3]), Map.of("programmeId", dipId, "kind", c[3]))))));
        }
        LocalDate s1 = today.minusDays(100), e1 = today.plusDays(30), s2 = e1.plusDays(10), e2 = s2.plusDays(120);
        JsonNode s = ok(ngoziB.post("/api/v1/academic/sessions", Map.of("name", sessionName, "makeActive", true, "semesters", List.of(
                Map.of("number", 1, "startsOn", s1.toString(), "endsOn", e1.toString(), "registration",
                        Map.of("opensOn", today.minusDays(1).toString(), "closesOn", today.plusDays(5).toString(), "lateClosesOn", today.plusDays(10).toString())),
                Map.of("number", 2, "startsOn", s2.toString(), "endsOn", e2.toString())))), 201);
        semesterId = s.at("/semesters/0/id").asText();

        kayodeId = person("Mr Kayode Ojo", kayode, "EXAM_OFFICER", "UNIVERSITY", null);
        belloId = person("Dr Funmi Bello", bello, "LECTURER", "COURSE", course.get("CSC 201"));
        lawalId = person("Dr Musa Lawal", lawal, "LECTURER", "COURSE", course.get("CSC 203"));
        igeId = person("Dr Grace Ige", ige, "LECTURER", "DEPARTMENT", deptId);
        person("Prof. Kehinde Adeyemi", adeyemi, "HOD", "DEPARTMENT", deptId);
        person("Prof. Aisha Lawal", dean, "DEAN", "FACULTY", facultyId);
        person("Dr Ronke Afolabi", afolabi, "ODEL_DIRECTOR", "UNIVERSITY", null);
        person("Mr Tunde Adewale", adewale, "REGISTRY", "UNIVERSITY", null);
        for (String c : COURSES) {
            String lect = c.equals("CSC 201") ? belloId : c.equals("CSC 203") ? lawalId : igeId;
            ok(put(ngoziB, "/api/v1/academic/staffing/courses/" + course.get(c), Map.of("lecturerId", lect, "examOfficerId", kayodeId, "notify", false)), 200);
        }
        kayodeB = staff(kayode);
        belloB = staff(bello);
        lawalB = staff(lawal);
        igeB = staff(ige);
        hodB = staff(adeyemi);
        deanB = staff(dean);
        directorB = staff(afolabi);
        registryB = staff(adewale);

        addStudent("adeola", "Okafor", "Adeola", "WU/ODL/24/0153", "BSC-CSC-ODL", "AKR");
        addStudent("chidi", "Nwosu", "Chidi", "WU/ODL/24/0154", "BSC-CSC-ODL", "AKR");
        addStudent("emeka", "Obi", "Emeka", "WU/ODL/24/0219", "BSC-CSC-ODL", "LAG");
        addStudent("tola", "Bakare", "Tola", "WU/ODL/24/0220", "BSC-CSC-ODL", "LAG");
        addStudent("tunde", "Bello", "Tunde", "WU/ODL/23/0099", "DIP-CSC-ODL", "AKR");
        addStudent("kemi", "Ade", "Kemi", "WU/ODL/24/0301", "BSC-CSC-ODL", "AKR");
        addStudent("bode", "Ajayi", "Bode", "WU/ODL/24/031", "BSC-CSC-ODL", "AKR"); // a matric number the portal does not know
        for (String k : scores.keySet()) students.put(k, activate(k));
        for (String k : scores.keySet()) {
            if (k.equals("emeka")) register(k, "CSC 209", "CSC 211");
            else register(k, "CSC 209", "MTH 211");
        }

        // Earlier results (before the platform): Adeola 100L 68/18 and 62/18 (CGPA 3.61), Tola 18/18 (1.00), Tunde 72/18 twice.
        List<Map<String, Object>> rows = new ArrayList<>();
        hist(rows, "adeola", 1, new Object[][]{{"CSC 101", 3, "A", 5}, {"MTH 101", 3, "A", 5}, {"PHY 101", 3, "B", 4}, {"CHM 101", 3, "B", 4}, {"GST 101", 2, "C", 3}, {"GST 103", 2, "D", 2}, {"CSC 103", 2, "D", 2}});
        hist(rows, "adeola", 2, new Object[][]{{"CSC 102", 3, "A", 5}, {"MTH 102", 3, "B", 4}, {"PHY 102", 3, "B", 4}, {"STA 102", 3, "C", 3}, {"GST 102", 2, "C", 3}, {"CSC 104", 2, "D", 2}, {"CSC 106", 2, "D", 2}});
        hist(rows, "tola", 2, new Object[][]{{"CSC 102", 3, "E", 1}, {"MTH 102", 3, "E", 1}, {"PHY 102", 3, "E", 1}, {"STA 102", 3, "E", 1}, {"GST 102", 2, "E", 1}, {"CSC 104", 2, "E", 1}, {"CSC 106", 2, "E", 1}});
        for (int sem = 1; sem <= 2; sem++) {
            hist(rows, "tunde", sem, new Object[][]{{"CSC 10" + sem, 3, "B", 4}, {"MTH 10" + sem, 3, "B", 4}, {"PHY 10" + sem, 3, "B", 4}, {"CHM 10" + sem, 3, "B", 4},
                    {"GST 10" + sem, 2, "B", 4}, {"GST 11" + sem, 2, "B", 4}, {"CSC 11" + sem, 2, "B", 4}});
        }
        rows.add(Map.of("matricNumber", "WU/ODL/24/9999", "session", lastSession, "semester", 1, "courseCode", "CSC 101", "units", 3, "grade", "A", "point", 5));
        JsonNode imported = ok(ngoziB.post("/api/v1/results/history/imports", Map.of("rows", rows)), 200);
        assertThat(imported.get("added").asInt()).isEqualTo(rows.size() - 1);
        assertThat(imported.at("/problems/0/message").asText()).isEqualTo("Unknown matric number WU/ODL/24/9999");

        for (String c : COURSES) paperExam(c);
    }

    void hist(List<Map<String, Object>> rows, String key, int sem, Object[][] courses) {
        for (Object[] c : courses) {
            rows.add(Map.of("matricNumber", matric.get(key), "session", lastSession, "semester", sem, "courseCode", c[0], "courseTitle", c[0] + " (earlier)",
                    "units", c[1], "grade", c[2], "point", c[3]));
        }
    }

    // ------------------------------------------------------------------ 1. RS-01, RS-02: the CSC 201 sheet

    @Test
    @Order(1)
    void drBelloOpensTheCsc201SheetUploadsCourseworkAndMarksChidiAbsent() throws Exception {
        JsonNode list = ok(belloB.get("/api/v1/results/sheets"), 200);
        assertThat(texts(list.get("items"), "status")).containsOnly("DRAFT");
        assertThat(list.get("items")).hasSize(1);
        assertThat(list.at("/items/0/course/code").asText()).isEqualTo("CSC 201");
        sheet.put("CSC 201", list.at("/items/0/id").asText());
        // Every sheet exists once the ODeL admin looks (8 courses with registered students).
        JsonNode all = ok(ngoziB.get("/api/v1/results/sheets"), 200);
        for (JsonNode it : all.get("items")) sheet.put(it.at("/course/code").asText(), it.get("id").asText());
        assertThat(sheet.keySet()).containsExactlyInAnyOrder(COURSES);
        // Another lecturer's sheet is not hers.
        assertThat(error(lawalB.get("/api/v1/results/sheets/" + sheet.get("CSC 201")), 403)).isEqualTo("not_your_course");

        JsonNode s = sheetOf(belloB, "CSC 201");
        assertThat(s.at("/weights/label").asText()).isEqualTo("coursework out of 30 + exam out of 70");
        assertThat(s.get("rows")).hasSize(7);
        JsonNode adeola = row(s, "adeola");
        assertThat(adeola.get("exam").asDouble()).as("exam score from B5").isEqualTo(48.0);
        assertThat(adeola.get("examSource").asText()).isEqualTo("EXAM");
        assertThat(adeola.path("grade").isMissingNode()).as("no coursework yet: never graded as zero").isTrue();
        JsonNode chidi = row(s, "chidi");
        assertThat(chidi.get("examStatus").asText()).isEqualTo("INCOMPLETE");
        assertThat(chidi.get("flag").asText()).isEqualTo("No coursework · exam score missing");

        // Coursework by file (RS-02 "Upload coursework"): Chidi's row says 34, above 30.
        String template = belloB.get("/api/v1/results/sheets/" + sheet.get("CSC 201") + "/ca/template.csv").body();
        assertThat(template).startsWith("matric_number,full_name,ca").contains("WU/ODL/24/0153,Adeola Okafor,");
        StringBuilder csv = new StringBuilder("matric_number,full_name,ca\n");
        for (String k : takers("CSC 201")) csv.append(matric.get(k)).append(",x,").append(k.equals("chidi") ? 34 : scores.get(k).get("CSC 201")[0]).append('\n');
        csv.append("WU/ODL/24/7777,Nobody,20\n");
        String key = upload(belloB, "/api/v1/results/sheets/" + sheet.get("CSC 201") + "/ca/upload-link", "csc201-ca.csv", csv.toString().getBytes(StandardCharsets.UTF_8), "text/csv");
        JsonNode check = ok(belloB.post("/api/v1/results/sheets/" + sheet.get("CSC 201") + "/ca/check", Map.of("key", key, "fileName", "csc201-ca.csv")), 201);
        assertThat(check.get("ready").asInt()).isEqualTo(6);
        assertThat(check.get("needFixing").asInt()).isEqualTo(2);
        Map<String, String> problems = new HashMap<>();
        for (JsonNode r : check.get("rows")) if (r.hasNonNull("problem")) problems.put(r.get("matricNumber").asText(), r.get("problem").asText());
        assertThat(problems).containsEntry("WU/ODL/24/0154", "Coursework is above 30").containsKey("WU/ODL/24/7777");
        assertThat(sheetOf(belloB, "CSC 201").at("/stats/complete").asInt()).as("nothing applied before confirming").isZero();
        JsonNode confirmed = ok(belloB.post("/api/v1/results/sheets/" + sheet.get("CSC 201") + "/ca/uploads/" + check.get("id").asText() + "/confirm", Map.of()), 200);
        assertThat(confirmed.get("caSource").asText()).isEqualTo("UPLOADED");
        assertThat(row(confirmed, "adeola").get("total").asInt()).isEqualTo(72);
        assertThat(row(confirmed, "adeola").get("grade").asText()).isEqualTo("A");
        // She fixes Chidi's coursework by typing it; out-of-range is refused.
        assertThat(ok(put(belloB, "/api/v1/results/sheets/" + sheet.get("CSC 201") + "/rows/" + sid.get("chidi"), Map.of("ca", 34)), 400).at("/fields/ca").asText())
                .isEqualTo("Coursework is out of 30: enter 0 to 30 (halves allowed).");
        ok(put(belloB, "/api/v1/results/sheets/" + sheet.get("CSC 201") + "/rows/" + sid.get("chidi"), Map.of("ca", 20)), 200);
        // Exam scores from B5 cannot be overtyped.
        assertThat(error(put(belloB, "/api/v1/results/sheets/" + sheet.get("CSC 201") + "/rows/" + sid.get("adeola"), Map.of("exam", 50)), 409)).isEqualTo("exam_from_cbt");
        // RS-02b: one missing exam score is flagged; submit is refused until she decides.
        JsonNode before = sheetOf(belloB, "CSC 201");
        assertThat(before.at("/stats/missing").asInt()).isEqualTo(1);
        assertThat(row(before, "chidi").get("flag").asText()).isEqualTo("Exam score missing");
        Browser.Res refused = belloB.post("/api/v1/results/sheets/" + sheet.get("CSC 201") + "/submit", Map.of("confirm", true));
        assertThat(error(refused, 409)).isEqualTo("missing_scores");
        assertThat(refused.json().get("message").asText()).isEqualTo("1 student has something missing (1 exam score). Enter the score or choose Absent or Incomplete for each.");
        assertThat(refused.json().at("/students/0/matricNumber").asText()).isEqualTo("WU/ODL/24/0154");
        assertThat(error(put(belloB, "/api/v1/results/sheets/" + sheet.get("CSC 201") + "/rows/" + sid.get("adeola"), Map.of("decision", "ABSENT")), 409)).isEqualTo("nothing_missing");
        // RS-02c: absent without a reason → 0 for the exam.
        JsonNode absent = ok(put(belloB, "/api/v1/results/sheets/" + sheet.get("CSC 201") + "/rows/" + sid.get("chidi"), Map.of("decision", "ABSENT")), 200);
        assertThat(absent.get("total").asInt()).isEqualTo(20);
        assertThat(absent.get("grade").asText()).isEqualTo("F");
        assertThat(absent.get("flag").asText()).isEqualTo("Absent without a reason: 0 for the exam");
    }

    // ------------------------------------------------------------------ 2. RS-03, RS-04: preview and submit; locked

    @Test
    @Order(2)
    void shePreviewsAndSubmitsAndEditingIsRefused() {
        JsonNode s = sheetOf(belloB, "CSC 201");
        assertThat(s.at("/stats/label").asText()).isEqualTo("6 of 7 passed (86%)");
        assertThat(error(belloB.post("/api/v1/results/sheets/" + sheet.get("CSC 201") + "/submit", Map.of()), 400)).isEqualTo("confirm_needed");
        JsonNode done = submit("CSC 201", null);
        assertThat(done.get("status").asText()).isEqualTo("SUBMITTED");
        assertThat(done.get("statusLabel").asText()).isEqualTo("With the HOD");
        assertThat(done.at("/can/edit").asBoolean()).isFalse();
        assertThat(error(put(belloB, "/api/v1/results/sheets/" + sheet.get("CSC 201") + "/rows/" + sid.get("adeola"), Map.of("ca", 25)), 409)).isEqualTo("sheet_locked");
        // The approval order cannot change while sheets are in the chain; a bad order is refused anyway.
        assertThat(ok(put(ngoziB, "/api/v1/results/settings", Map.of("steps", List.of("SENATE", "HOD"))), 400).at("/fields/steps").asText()).isEqualTo("Senate must be the last step.");
        assertThat(error(put(ngoziB, "/api/v1/results/settings", Map.of("steps", List.of("HOD", "DIRECTOR", "SENATE"))), 409)).isEqualTo("in_progress");
        // The others type their coursework and submit.
        for (String c : COURSES) {
            if (c.equals("CSC 201")) continue;
            typeCa(c);
            assertThat(submit(c, null).get("status").asText()).isEqualTo("SUBMITTED");
        }
    }

    // ------------------------------------------------------------------ 3. RS-08, RS-10, RS-06: the HOD returns CSC 201; fixed and resubmitted

    @Test
    @Order(3)
    void theHodReturnsCsc201AndDrBelloFixesOneScoreAndResubmits() throws Exception {
        JsonNode inbox = ok(hodB.get("/api/v1/results/approvals"), 200);
        assertThat(inbox.get("step").asText()).isEqualTo("HOD");
        assertThat(inbox.at("/groups/0/label").asText()).isEqualTo("Computer Science");
        assertThat(inbox.at("/groups/0/sheets")).hasSize(8);
        assertThat(inbox.at("/groups/0/summary").asText()).isEqualTo("8 of 8 courses in");
        assertThat(email(adeyemi, "Results waiting for you: CSC 201", 20)).isNotNull();
        // The dean cannot act before the faculty board step.
        assertThat(error(deanB.post("/api/v1/results/sheets/" + sheet.get("CSC 201") + "/approve", Map.of()), 403)).isEqualTo("not_your_step");
        assertThat(error(deanB.post("/api/v1/results/approvals/approve", Map.of("confirm", true)), 409)).isEqualTo("nothing_to_approve");
        assertThat(ok(hodB.post("/api/v1/results/sheets/" + sheet.get("CSC 201") + "/return", Map.of("comment", "x")), 400).at("/fields/comment").asText())
                .isEqualTo("Say what needs fixing (at least 5 characters).");
        String comment = "Chidi Nwosu's make-up exam has now been marked (51/70). Please replace the absence before resubmitting.";
        JsonNode returned = ok(hodB.post("/api/v1/results/sheets/" + sheet.get("CSC 201") + "/return", Map.of("comment", comment)), 200);
        assertThat(returned.get("status").asText()).isEqualTo("RETURNED");
        assertThat(email(bello, "CSC 201 results returned to you", 20)).isNotNull();

        JsonNode s = sheetOf(belloB, "CSC 201");
        assertThat(s.get("statusLabel").asText()).isEqualTo("Returned by the HOD");
        assertThat(s.at("/returned/comment").asText()).isEqualTo(comment);
        assertThat(s.at("/can/edit").asBoolean()).isTrue();
        // RS-06b: she types the make-up exam (exam-service has none for him) and the absence falls away.
        JsonNode fixed = ok(put(belloB, "/api/v1/results/sheets/" + sheet.get("CSC 201") + "/rows/" + sid.get("chidi"), Map.of("exam", 51)), 200);
        assertThat(fixed.get("examSource").asText()).isEqualTo("TYPED");
        assertThat(fixed.path("decision").isMissingNode()).isTrue();
        assertThat(fixed.get("total").asInt()).isEqualTo(71);
        assertThat(fixed.get("grade").asText()).isEqualTo("A");
        // The fix is marked by the server (old → new), not by the browser: changed since the HOD's return.
        assertThat(fixed.get("changed").asBoolean()).isTrue();
        assertThat(fixed.at("/was/decision").asText()).isEqualTo("ABSENT");
        assertThat(fixed.at("/was/total").asInt()).isNotEqualTo(71);
        JsonNode fixedSheet = sheetOf(belloB, "CSC 201");
        assertThat(row(fixedSheet, "chidi").get("changed").asBoolean()).isTrue();
        assertThat(row(fixedSheet, "adeola").get("changed").asBoolean()).as("untouched since the return").isFalse();
        assertThat(row(fixedSheet, "adeola").path("was").isMissingNode()).isTrue();
        JsonNode again = submit("CSC 201", "Chidi's make-up exam is in (51); the absence is replaced.");
        assertThat(texts(again.get("timeline"), "action")).containsExactly("SUBMITTED", "RETURNED", "RESUBMITTED");
        assertThat(again.at("/timeline/2/answer").asText()).isEqualTo("Chidi's make-up exam is in (51); the absence is replaced.");
        assertThat(again.get("statusLabel").asText()).isEqualTo("With the HOD");
        // RS-06b on resubmit: the HOD sees what changed since her return, on the sheet and in her inbox (which carries the semester).
        JsonNode seen = sheetOf(hodB, "CSC 201");
        assertThat(row(seen, "chidi").get("changed").asBoolean()).isTrue();
        assertThat(row(seen, "chidi").at("/was/decision").asText()).isEqualTo("ABSENT");
        JsonNode back = ok(hodB.get("/api/v1/results/approvals"), 200);
        assertThat(back.at("/semester/id").asText()).isEqualTo(semesterId);
        assertThat(back.at("/groups/0/semesterId").asText()).isEqualTo(semesterId);
        assertThat(back.at("/groups/0/semesterLabel").asText()).isEqualTo(back.at("/semester/label").asText()).isNotBlank();
        JsonNode csc201 = null;
        for (JsonNode x : back.at("/groups/0/sheets")) if (x.get("id").asText().equals(sheet.get("CSC 201"))) csc201 = x;
        assertThat(csc201).isNotNull();
        assertThat(csc201.get("flags").toString()).contains("Changed since the return: 1 student");

        // RS-08b: the HOD approves the one course, then the rest of the department (RS-09e).
        JsonNode one = ok(hodB.post("/api/v1/results/sheets/" + sheet.get("CSC 201") + "/approve", Map.of()), 200);
        assertThat(one.get("statusLabel").asText()).isEqualTo("With the faculty board");
        assertThat(error(hodB.post("/api/v1/results/approvals/approve", Map.of("departmentId", deptId)), 400)).isEqualTo("confirm_needed");
        JsonNode bulk = ok(hodB.post("/api/v1/results/approvals/approve", Map.of("departmentId", deptId, "confirm", true)), 200);
        assertThat(bulk.get("approved").asInt()).isEqualTo(7);
        assertThat(bulk.get("message").asText()).isEqualTo("7 course sheets approved · with the faculty board");
    }

    // ------------------------------------------------------------------ 4. RS-12, RS-13, RS-17: dean, director (each returns once), Senate

    @Test
    @Order(4)
    void theChainReturnsByTheDeanAndTheDirectorThenSenateApproves() throws Exception {
        // RS-12b: the dean returns CSC 205; Dr Ige resubmits; it climbs again from the HOD.
        JsonNode deanInbox = ok(deanB.get("/api/v1/results/approvals"), 200);
        assertThat(deanInbox.get("step").asText()).isEqualTo("FACULTY_BOARD");
        assertThat(deanInbox.at("/groups/0/sheets")).hasSize(8);
        JsonNode r = ok(deanB.post("/api/v1/results/approvals/return", Map.of("sheetIds", List.of(sheet.get("CSC 205")), "comment", "Check the CSC 205 coursework: two scores look swapped.")), 200);
        assertThat(r.get("returned").asInt()).isEqualTo(1);
        assertThat(sheetOf(igeB, "CSC 205").get("statusLabel").asText()).isEqualTo("Returned by the faculty board");
        submit("CSC 205", "Checked: the coursework is right.");
        ok(hodB.post("/api/v1/results/sheets/" + sheet.get("CSC 205") + "/approve", Map.of()), 200);
        assertThat(ok(deanB.post("/api/v1/results/approvals/approve", Map.of("departmentId", deptId, "confirm", true)), 200).get("approved").asInt()).isEqualTo(8);

        // RS-13b: the director returns GST 201; it climbs again.
        JsonNode dirInbox = ok(directorB.get("/api/v1/results/approvals"), 200);
        assertThat(dirInbox.at("/groups/0/label").asText()).isEqualTo("Faculty of Science");
        ok(directorB.post("/api/v1/results/sheets/" + sheet.get("GST 201") + "/return", Map.of("comment", "GST 201 has no grade spread note; confirm the exam total.")), 200);
        submit("GST 201", "Exam total confirmed: 70.");
        ok(hodB.post("/api/v1/results/sheets/" + sheet.get("GST 201") + "/approve", Map.of()), 200);
        ok(deanB.post("/api/v1/results/sheets/" + sheet.get("GST 201") + "/approve", Map.of()), 200);
        JsonNode summary = ok(directorB.get("/api/v1/results/summary"), 200);
        assertThat(summary.at("/rows/0/name").asText()).isEqualTo("Faculty of Science");
        assertThat(summary.at("/rows/0/sheets").asInt()).isEqualTo(8);
        assertThat(ok(directorB.post("/api/v1/results/approvals/approve", Map.of("facultyId", facultyId, "confirm", true)), 200).get("approved").asInt()).isEqualTo(8);
        assertThat(sheetOf(belloB, "CSC 201").get("statusLabel").asText()).isEqualTo("Waiting for Senate");
        // The director cannot record Senate's decision.
        assertThat(error(directorB.post("/api/v1/results/senate/decisions", Map.of("semesterId", semesterId, "decision", "APPROVED", "minuteRef", "SEN/1", "meetingOn", today.toString())), 403)).isEqualTo("read_only");

        // RS-17a: what waits for Senate, by faculty and department, with counts (the HOD does not read it).
        JsonNode waiting = ok(registryB.get("/api/v1/results/senate/waiting?semesterId=" + semesterId), 200);
        assertThat(waiting.at("/semester/id").asText()).isEqualTo(semesterId);
        assertThat(waiting.get("sheets").asInt()).isEqualTo(8);
        assertThat(waiting.get("students").asInt()).isEqualTo(7);
        assertThat(waiting.get("summary").asText()).isEqualTo("8 course sheets · 7 students · 1 faculty");
        assertThat(waiting.at("/faculties/0/name").asText()).isEqualTo("Faculty of Science");
        assertThat(waiting.at("/faculties/0/count").asInt()).isEqualTo(8);
        assertThat(waiting.at("/faculties/0/departments/0/name").asText()).isEqualTo("Computer Science");
        assertThat(waiting.at("/faculties/0/departments/0/sheets")).hasSize(8);
        assertThat(waiting.at("/faculties/0/departments/0/sheets/0/course/code").asText()).isEqualTo("CSC 201");
        assertThat(error(hodB.get("/api/v1/results/senate/waiting?semesterId=" + semesterId), 403)).isEqualTo("forbidden");

        // RS-17b: Senate does not approve MTH 211; RS-17: the registry records the approval of the rest with the minute.
        JsonNode senate = ok(registryB.get("/api/v1/results/senate?semesterId=" + semesterId), 200);
        assertThat(senate.at("/waiting/sheets").asInt()).isEqualTo(8);
        assertThat(senate.at("/waiting/students").asInt()).isEqualTo(7);
        assertThat(ok(registryB.post("/api/v1/results/senate/decisions", Map.of("semesterId", semesterId, "decision", "APPROVED", "meetingOn", today.plusDays(2).toString())), 400)
                .at("/fields/minuteRef").asText()).isEqualTo("Enter Senate's minute reference (for example SEN/2027/04/12).");
        assertThat(ok(registryB.post("/api/v1/results/senate/decisions", Map.of("semesterId", semesterId, "decision", "NOT_APPROVED", "minuteRef", "SEN/2027/06/11",
                "meetingOn", today.toString(), "sheetIds", List.of(sheet.get("MTH 211")))), 400).at("/fields/comment").asText()).isEqualTo("Say what Senate asked for (at least 5 characters).");
        JsonNode no = ok(registryB.post("/api/v1/results/senate/decisions", Map.of("semesterId", semesterId, "decision", "NOT_APPROVED", "minuteRef", "SEN/2027/06/11",
                "meetingOn", today.toString(), "comment", "Moderate MTH 211: the pass rate is out of line.", "sheetIds", List.of(sheet.get("MTH 211")))), 200);
        assertThat(no.get("sheets").asInt()).isEqualTo(1);
        JsonNode mth = sheetOf(igeB, "MTH 211");
        assertThat(mth.get("statusLabel").asText()).isEqualTo("Returned by Senate");
        assertThat(mth.at("/returned/comment").asText()).isEqualTo("Senate: Moderate MTH 211: the pass rate is out of line.");
        JsonNode yes = ok(registryB.post("/api/v1/results/senate/decisions", Map.of("semesterId", semesterId, "decision", "APPROVED", "minuteRef", "SEN/2027/06/24",
                "meetingOn", today.toString())), 200);
        assertThat(yes.get("sheets").asInt()).isEqualTo(7);
        submit("MTH 211", "Moderated by the department; no change to the scores.");
        climb("MTH 211");
        assertThat(ok(registryB.post("/api/v1/results/senate/decisions", Map.of("semesterId", semesterId, "decision", "APPROVED", "minuteRef", "SEN/2027/06/25",
                "meetingOn", today.toString())), 200).get("sheets").asInt()).isEqualTo(1);
        assertThat(sheetOf(belloB, "CSC 201").get("statusLabel").asText()).isEqualTo("Approved by Senate · ready to publish");
    }

    // ------------------------------------------------------------------ RS-09, RS-09c: the broadsheet before publishing

    @Test
    @Order(5)
    void theBroadsheetShowsProvisionalGpaCarryOverProbationAndGraduation() {
        JsonNode b = ok(hodB.get("/api/v1/results/broadsheet?departmentId=" + deptId + "&level=200"), 200);
        assertThat(b.get("finalLevel").asBoolean()).as("the diploma's final level is 200").isTrue();
        assertThat(b.at("/cards/eligibleToGraduate/eligible").asInt()).isEqualTo(1);
        assertThat(b.at("/cards/eligibleToGraduate/of").asInt()).isEqualTo(1);
        Map<String, JsonNode> by = new HashMap<>();
        for (JsonNode s : b.get("students")) by.put(s.get("matricNumber").asText(), s);
        JsonNode adeola = by.get("WU/ODL/24/0153");
        assertThat(adeola.get("gpa").decimalValue()).isEqualByComparingTo("3.28");
        assertThat(adeola.get("cgpa").decimalValue()).isEqualByComparingTo("3.50");
        assertThat(adeola.get("provisional").asBoolean()).isTrue();
        assertThat(adeola.get("flags").toString()).contains("Carry-over: STA 201");
        assertThat(by.get("WU/ODL/24/0220").get("standing").asText()).isEqualTo("PROBATION");
        JsonNode tunde = by.get("WU/ODL/23/0099");
        assertThat(tunde.at("/graduation/status").asText()).isEqualTo("ELIGIBLE");
        assertThat(tunde.at("/graduation/degreeClass").asText()).isEqualTo("Second class upper");
        assertThat(tunde.get("flags").toString()).contains("Eligible · Second class upper");
        String grad = hodB.get("/api/v1/results/graduation.csv?departmentId=" + deptId + "&level=200").body();
        assertThat(grad).startsWith("matric_number,full_name,programme,cgpa,status,class_of_degree,reasons").contains("WU/ODL/23/0099,Tunde Bello,DIP-CSC-ODL,4.33,ELIGIBLE,Second class upper,");
        // The lecturer does not see broadsheets.
        assertThat(belloB.get("/api/v1/results/broadsheet?departmentId=" + deptId).status()).isEqualTo(403);
    }

    // ------------------------------------------------------------------ 5. RS-15: holds and publishing (scheduled)

    @Test
    @Order(6)
    void drAfolabiHoldsTwoAndPublishesOnTheScheduledTime() throws Exception {
        // RS-15g: the Registry finds the student to hold by matric number or name (minimal fields; read only); a lecturer cannot.
        JsonNode found = ok(registryB.get("/api/v1/results/holds/students?q=" + URLEncoder.encode("wu/odl/24/031", StandardCharsets.UTF_8) + "&semesterId=" + semesterId), 200);
        assertThat(found.at("/items/0/id").asText()).isEqualTo(sid.get("bode"));
        assertThat(found.at("/items/0/fullName").asText()).isEqualTo("Bode Ajayi");
        assertThat(found.at("/items/0/centre").asText()).isEqualTo("Akure Study Centre");
        assertThat(found.at("/items/0/held").asBoolean()).isFalse();
        assertThat(found.at("/items/0").has("email")).isFalse();
        assertThat(ok(registryB.get("/api/v1/results/holds/students?q=kemi%20ade"), 200).at("/items/0/matricNumber").asText()).isEqualTo("WU/ODL/24/0301");
        assertThat(ok(registryB.get("/api/v1/results/holds/students?q=k"), 400).at("/fields/q").asText()).isEqualTo("Type at least 2 letters of the name or matric number.");
        assertThat(error(belloB.get("/api/v1/results/holds/students?q=bode"), 403)).isEqualTo("read_only");
        assertThat(ok(directorB.post("/api/v1/results/holds", Map.of("studentId", sid.get("kemi"), "semesterId", semesterId, "reason", "FEE", "note", "Tuition unpaid")), 400)
                .get("error").asText()).isEqualTo("no_fee_holds");
        ok(directorB.post("/api/v1/results/holds", Map.of("studentId", sid.get("kemi"), "semesterId", semesterId, "reason", "CONDUCT", "note", "Exam misconduct panel, case 14")), 201);
        ok(ngoziB.post("/api/v1/results/holds", Map.of("studentId", sid.get("bode"), "semesterId", semesterId, "reason", "UNIVERSITY", "note", "Registry is checking his admission record")), 201);
        assertThat(error(directorB.post("/api/v1/results/holds", Map.of("studentId", sid.get("bode"), "semesterId", semesterId, "reason", "UNIVERSITY", "note", "again")), 409)).isEqualTo("already_held");
        assertThat(ok(registryB.get("/api/v1/results/holds/students?q=Bode&semesterId=" + semesterId), 200).at("/items/0/held").asBoolean()).isTrue();

        JsonNode preview = ok(directorB.get("/api/v1/results/publish?semesterId=" + semesterId), 200);
        assertThat(preview.at("/sheets/approved").asInt()).isEqualTo(8);
        assertThat(preview.at("/students/release").asInt()).isEqualTo(5);
        assertThat(preview.at("/students/held").asInt()).isEqualTo(2);
        assertThat(preview.at("/holds/conduct").asInt()).isEqualTo(1);
        assertThat(preview.get("canPublish").asBoolean()).isTrue();
        assertThat(error(ngoziB.post("/api/v1/results/publish", Map.of("semesterId", semesterId, "when", "NOW", "confirm", true)), 403)).isEqualTo("read_only");
        assertThat(error(directorB.post("/api/v1/results/publish", Map.of("semesterId", semesterId, "when", "NOW")), 400)).isEqualTo("confirm_needed");

        // RS-15c/d: scheduled for tomorrow 8:00, cancelled, scheduled again; the job publishes it at the time.
        Instant at = today.plusDays(1).atTime(8, 0).atZone(lagos).toInstant();
        JsonNode sch = ok(directorB.post("/api/v1/results/publish", Map.of("semesterId", semesterId, "when", "LATER", "at", at.toString(), "confirm", true)), 200);
        assertThat(sch.get("status").asText()).isEqualTo("SCHEDULED");
        assertThat(error(directorB.post("/api/v1/results/publish", Map.of("semesterId", semesterId, "when", "LATER", "at", at.toString(), "confirm", true)), 409)).isEqualTo("already_scheduled");
        ok(directorB.delete("/api/v1/results/publish/" + sch.get("id").asText(), null), 204);
        assertThat(ok(directorB.get("/api/v1/results/publish?semesterId=" + semesterId), 200).path("scheduled").isMissingNode()).isTrue();
        JsonNode again = ok(directorB.post("/api/v1/results/publish", Map.of("semesterId", semesterId, "when", "LATER", "at", at.toString(), "confirm", true)), 200);
        assertThat(ok(directorB.get("/api/v1/results/publish?semesterId=" + semesterId), 200).at("/scheduled/id").asText()).isEqualTo(again.get("id").asText());
        // The portal has no CSC 211 for this session yet (backlog B16).
        ok(put(ngoziB, "/api/v1/dev/results/portal", Map.of("unknownCourses", List.of("CSC 211"))), 200);
        // Not yet: the job before the time publishes nothing.
        assertThat(ok(ngoziB.post("/api/v1/dev/results/jobs/run", Map.of("now", at.minusSeconds(60).toString())), 200).get("published").asInt()).isZero();
        assertThat(ok(ngoziB.post("/api/v1/dev/results/jobs/run", Map.of("now", at.plusSeconds(30).toString())), 200).get("published").asInt()).isEqualTo(1);
        JsonNode after = ok(directorB.get("/api/v1/results/publish?semesterId=" + semesterId), 200);
        assertThat(after.at("/published/0/released").asInt()).isEqualTo(5);
        assertThat(after.at("/published/0/held").asInt()).isEqualTo(2);
        assertThat(after.at("/published/0/sheets").asInt()).isEqualTo(8);
        assertThat(sheetOf(belloB, "CSC 201").get("status").asText()).isEqualTo("PUBLISHED");
        assertThat(error(directorB.post("/api/v1/results/publish", Map.of("semesterId", semesterId, "when", "NOW", "confirm", true)), 409)).isEqualTo("nothing_to_publish");
    }

    // ------------------------------------------------------------------ G-02, G-02b, G-03, G-04, E-32, E-33, G-01b/c

    @Test
    @Order(7)
    void adeolaSeesGpa328Cgpa350AndStaAsACarryOverAndDownloadsHerStatement() throws Exception {
        JsonNode mailOut = email(mail.get("adeola"), "results are out", 20);
        assertThat(mailOut).as("E-32 email").isNotNull();
        assertThat(mailOut.get("body").asText()).contains("GPA 3.28 · CGPA 3.50");
        Browser adeola = students.get("adeola");
        JsonNode me = ok(adeola.get("/api/v1/results/me"), 200);
        assertThat(me.at("/current/state").asText()).isEqualTo("PUBLISHED");
        assertThat(me.at("/latest/gpa").decimalValue()).isEqualByComparingTo("3.28");
        assertThat(me.get("standingLabel").asText()).isEqualTo("Good standing");
        JsonNode g02 = ok(adeola.get("/api/v1/results/me/semesters/" + semesterId), 200);
        assertThat(g02.get("gpa").decimalValue()).isEqualByComparingTo("3.28");
        assertThat(g02.get("cgpa").decimalValue()).isEqualByComparingTo("3.50");
        assertThat(g02.get("units").asInt()).isEqualTo(18);
        assertThat(g02.get("points").asInt()).isEqualTo(59);
        assertThat(g02.get("carryOvers").toString()).isEqualTo("[\"STA 201\"]");
        assertThat(g02.get("courses")).hasSize(7);
        JsonNode csc201 = null;
        for (JsonNode c : g02.get("courses")) if (c.get("code").asText().equals("CSC 201")) csc201 = c;
        assertThat(csc201.get("total").asInt()).isEqualTo(72);
        assertThat(csc201.get("grade").asText()).isEqualTo("A");
        adeolaCode = g02.at("/statement/code").asText();
        assertThat(adeolaCode).matches("ODR-[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}");
        Browser.Res pdf = adeola.get("/api/v1/results/me/semesters/" + semesterId + "/statement.pdf");
        assertThat(pdf.status()).isEqualTo(200);
        assertThat(pdf.body()).startsWith("%PDF");
        JsonNode v = ok(anon.get("/api/v1/public/results/verify/" + adeolaCode), 200);
        assertThat(v.get("current").asBoolean()).isTrue();
        assertThat(v.get("message").asText()).isEqualTo("This statement is genuine.");
        assertThat(v.at("/student/fullName").asText()).isEqualTo("Adeola Okafor");
        assertThat(v.get("gpa").decimalValue()).isEqualByComparingTo("3.28");
        assertThat(error(anon.get("/api/v1/public/results/verify/ODR-2222-2222"), 404)).isEqualTo("not_found");
        // G-03, G-04.
        JsonNode hist = ok(adeola.get("/api/v1/results/me/history"), 200);
        assertThat(hist.get("items")).hasSize(3);
        assertThat(hist.at("/items/0/gpa").decimalValue()).isEqualByComparingTo("3.78");
        assertThat(hist.at("/items/1/gpa").decimalValue()).isEqualByComparingTo("3.44");
        assertThat(hist.get("unitsCounted").asInt()).isEqualTo(54);
        JsonNode prog = ok(adeola.get("/api/v1/results/me/progress"), 200);
        assertThat(prog.get("unitsPassed").asInt()).isEqualTo(51);
        assertThat(prog.get("unitsRequired").asInt()).isEqualTo(150);
        assertThat(prog.get("percent").asInt()).isEqualTo(34);
        assertThat(prog.at("/carryOvers/0/code").asText()).isEqualTo("STA 201");
        assertThat(prog.at("/graduation/status").asText()).isEqualTo("NOT_YET");
        // The carry-over reached registration (source RESULTS).
        JsonNode co = ok(ngoziB.get("/api/v1/registration/carry-overs?studentId=" + sid.get("adeola")), 200);
        assertThat(co.at("/items/0/code").asText()).isEqualTo("STA 201");
        assertThat(co.at("/items/0/source").asText()).isEqualTo("RESULTS");
        // A student only ever sees her own; staff routes refuse her.
        assertThat(adeola.get("/api/v1/results/sheets").status()).isEqualTo(403);

        // E-33: Tola on probation; G-04b: Tunde qualifies.
        assertThat(email(mail.get("tola"), "Academic probation", 20)).isNotNull();
        assertThat(ok(students.get("tola").get("/api/v1/results/me"), 200).get("standing").asText()).isEqualTo("PROBATION");
        JsonNode tunde = ok(students.get("tunde").get("/api/v1/results/me/progress"), 200);
        assertThat(tunde.at("/graduation/status").asText()).isEqualTo("ELIGIBLE");
        assertThat(tunde.at("/graduation/degreeClass").asText()).isEqualTo("Second class upper");
        // G-01c: Kemi's results are held for a conduct case.
        JsonNode kemi = ok(students.get("kemi").get("/api/v1/results/me"), 200);
        assertThat(kemi.at("/current/state").asText()).isEqualTo("HELD");
        assertThat(kemi.at("/current/held/reason").asText()).isEqualTo("CONDUCT");
        assertThat(error(students.get("kemi").get("/api/v1/results/me/semesters/" + semesterId), 403)).isEqualTo("held");
        assertThat(email(mail.get("kemi"), "results are held", 20)).isNotNull();
        assertThat(email(mail.get("kemi"), "results are out", 2)).isNull();
    }

    // ------------------------------------------------------------------ 6. RS-16: the portal sync

    @Test
    @Order(8)
    void thePortalRejectsOneRecordAndTheRetrySucceedsAfterTheFix() throws Exception {
        JsonNode sync = ok(directorB.get("/api/v1/results/sync?semesterId=" + semesterId), 200);
        assertThat(sync.get("items")).hasSize(1);
        JsonNode batch = sync.at("/items/0");
        assertThat(batch.get("records").asInt()).isEqualTo(35);
        assertThat(batch.get("accepted").asInt()).isEqualTo(34);
        assertThat(batch.get("rejected").asInt()).isEqualTo(1);
        assertThat(sync.get("note").asText()).isEqualTo("2 withheld records are sent when released.");
        String batchId = batch.get("id").asText();
        JsonNode rejected = ok(directorB.get("/api/v1/results/sync/batches/" + batchId + "?status=REJECTED"), 200);
        assertThat(rejected.get("records")).hasSize(1);
        String recordId = rejected.at("/records/0/id").asText();
        JsonNode detail = ok(directorB.get("/api/v1/results/sync/records/" + recordId), 200);
        assertThat(detail.at("/record/reason").asText()).isEqualTo("Course CSC 211 is not on the portal for " + sessionName + ".");
        assertThat(detail.at("/record/fix").asText()).isEqualTo("Ask the ICT unit to add CSC 211 to " + sessionName + " on the portal, then retry.");
        assertThat(detail.at("/payload/grade").asText()).isEqualTo("B");
        // Retrying before the fix still fails; after the ICT unit adds the course it is accepted; then there is nothing to send.
        assertThat(ok(directorB.post("/api/v1/results/sync/records/" + recordId + "/retry", Map.of()), 200).get("status").asText()).isEqualTo("REJECTED");
        ok(put(ngoziB, "/api/v1/dev/results/portal", Map.of("unknownCourses", List.of())), 200);
        JsonNode retried = ok(registryB.post("/api/v1/results/sync/batches/" + batchId + "/retry", Map.of()), 200);
        assertThat(retried.get("message").asText()).isEqualTo("1 record accepted");
        assertThat(retried.at("/batch/accepted").asInt()).isEqualTo(35);
        assertThat(ok(directorB.get("/api/v1/results/sync/records/" + recordId), 200).at("/record/attempts").asInt()).isEqualTo(3);
        assertThat(ok(directorB.post("/api/v1/results/sync/batches/" + batchId + "/retry", Map.of()), 200).get("message").asText()).isEqualTo("Nothing to send · all 35 accepted");
        String file = directorB.get("/api/v1/results/sync/batches/" + batchId + "/portal.csv").body();
        assertThat(file).startsWith("matric_number,full_name,session,semester,course_code").contains("WU/ODL/24/0153,Adeola Okafor," + sessionName + ",1,CSC 201,Data Structures,3,24,48,72,A,5,3.28,3.50");

        // Bode's results are released; his matric number is not in the portal's format until it is corrected in Students.
        String holdId = null;
        for (JsonNode h : ok(directorB.get("/api/v1/results/holds?semesterId=" + semesterId), 200).get("items")) {
            if (h.at("/student/id").asText().equals(sid.get("bode"))) holdId = h.get("id").asText();
        }
        ok(directorB.post("/api/v1/results/holds/" + holdId + "/release", Map.of()), 200);
        assertThat(email(mail.get("bode"), "results are out", 20)).isNotNull();
        assertThat(ok(students.get("bode").get("/api/v1/results/me/semesters/" + semesterId), 200).get("gpa").decimalValue()).isEqualByComparingTo("4.00");
        JsonNode release = ok(directorB.get("/api/v1/results/sync?semesterId=" + semesterId), 200).at("/items/0");
        assertThat(release.get("kind").asText()).isEqualTo("RELEASE");
        assertThat(release.get("rejected").asInt()).isEqualTo(7);
        JsonNode bad = ok(directorB.get("/api/v1/results/sync/batches/" + release.get("id").asText() + "?status=REJECTED"), 200);
        assertThat(bad.at("/records/0/reason").asText()).isEqualTo("Matric number WU/ODL/24/031 is not on the university portal.");
        assertThat(bad.at("/records/0/fix").asText()).isEqualTo("Correct the matric number in Students, then retry.");
        ok(ngoziB.send("PATCH", "/api/v1/students/" + sid.get("bode"), Map.of("matricNumber", "WU/ODL/24/0310"), "application/json"), 200);
        JsonNode fixed = ok(ngoziB.post("/api/v1/results/sync/batches/" + release.get("id").asText() + "/retry", Map.of()), 200);
        assertThat(fixed.at("/batch/accepted").asInt()).isEqualTo(7);
        assertThat(fixed.at("/batch/rejected").asInt()).isZero();
    }

    // ------------------------------------------------------------------ 7. RS-07, RS-11, RS-11b, RS-11c, E-34, RS-17c

    @Test
    @Order(9)
    void drLawalsChangeToAdeolasCsc203MovesHerToGpa344Cgpa356() throws Exception {
        assertThat(error(put(lawalB, "/api/v1/results/sheets/" + sheet.get("CSC 203") + "/rows/" + sid.get("adeola"), Map.of("ca", 22)), 409)).isEqualTo("sheet_locked");
        // RS-11c: a change declined by the HOD.
        JsonNode declineMe = ok(lawalB.post("/api/v1/results/sheets/" + sheet.get("CSC 203") + "/changes", Map.of("studentId", sid.get("chidi"), "part", "EXAM",
                "newScore", 46, "reason", "Question 4 should have had 6 more marks.", "evidence", "Script page 2")), 201);
        ok(hodB.post("/api/v1/results/changes/" + declineMe.get("id").asText() + "/decline", Map.of("reason", "Question 4 was already counted in the exam total, so the score stands.")), 200);
        assertThat(email(lawal, "Score change for CSC 203 declined", 20)).isNotNull();

        assertThat(ok(lawalB.post("/api/v1/results/sheets/" + sheet.get("CSC 203") + "/changes", Map.of("studentId", sid.get("adeola"), "part", "EXAM",
                "newScore", 71, "reason", "short", "evidence", "x")), 400).get("fields").size()).isEqualTo(3);
        JsonNode req = ok(lawalB.post("/api/v1/results/sheets/" + sheet.get("CSC 203") + "/changes", Map.of("studentId", sid.get("adeola"), "part", "EXAM",
                "newScore", 42, "reason", "Question 3 was re-marked: 8 marks were not added to the total.", "evidence", "Script page 4 re-marked by the moderator")), 201);
        assertThat(req.at("/old/grade").asText()).isEqualTo("C");
        assertThat(req.at("/new/grade").asText()).isEqualTo("B");
        assertThat(req.at("/new/total").asInt()).isEqualTo(63);
        assertThat(req.get("statusLabel").asText()).isEqualTo("Waiting for the HOD");
        assertThat(error(lawalB.post("/api/v1/results/sheets/" + sheet.get("CSC 203") + "/changes", Map.of("studentId", sid.get("adeola"), "part", "EXAM",
                "newScore", 43, "reason", "Question 3 was re-marked again.", "evidence", "Script page 4")), 409)).isEqualTo("change_open");
        String id = req.get("id").asText();
        assertThat(error(directorB.post("/api/v1/results/changes/" + id + "/sign-off", Map.of()), 409)).isEqualTo("not_waiting");
        JsonNode inbox = ok(hodB.get("/api/v1/results/approvals"), 200);
        assertThat(inbox.at("/counts/changes").asInt()).isEqualTo(1);
        assertThat(ok(hodB.post("/api/v1/results/changes/" + id + "/approve", Map.of()), 200).get("status").asText()).isEqualTo("WAITING_DIRECTOR");
        JsonNode applied = ok(directorB.post("/api/v1/results/changes/" + id + "/sign-off", Map.of()), 200);
        assertThat(applied.get("status").asText()).isEqualTo("APPLIED");
        assertThat(applied.at("/effect/gpaBefore").decimalValue()).isEqualByComparingTo("3.28");
        assertThat(applied.at("/effect/gpaAfter").decimalValue()).isEqualByComparingTo("3.44");
        assertThat(applied.at("/effect/cgpaBefore").decimalValue()).isEqualByComparingTo("3.50");
        assertThat(applied.at("/effect/cgpaAfter").decimalValue()).isEqualByComparingTo("3.56");

        JsonNode e34 = email(mail.get("adeola"), "Your CSC 203 result was corrected", 20);
        assertThat(e34).as("E-34 email").isNotNull();
        assertThat(e34.get("body").asText()).contains("GPA 3.28 → 3.44").contains("CGPA 3.50 → 3.56");
        JsonNode g02 = ok(students.get("adeola").get("/api/v1/results/me/semesters/" + semesterId), 200);
        assertThat(g02.get("gpa").decimalValue()).isEqualByComparingTo("3.44");
        assertThat(g02.get("cgpa").decimalValue()).isEqualByComparingTo("3.56");
        assertThat(g02.at("/statement/amended").asBoolean()).isTrue();
        assertThat(g02.at("/changes/0/steps/2").asText()).startsWith("ODeL director · Dr Ronke Afolabi · signed off");
        String newCode = g02.at("/statement/code").asText();
        assertThat(newCode).isNotEqualTo(adeolaCode);
        assertThat(ok(anon.get("/api/v1/public/results/verify/" + adeolaCode), 200).get("current").asBoolean()).isFalse();
        assertThat(ok(anon.get("/api/v1/public/results/verify/" + newCode), 200).get("gpa").decimalValue()).isEqualByComparingTo("3.44");
        assertThat(ok(students.get("adeola").get("/api/v1/results/me"), 200).get("notices").toString()).contains("CSC 203 was corrected: C → B");
        // The portal got the change.
        assertThat(ok(directorB.get("/api/v1/results/sync?semesterId=" + semesterId), 200).at("/items/0/kind").asText()).isEqualTo("CHANGE");

        // RS-17c: waits for Senate to note.
        JsonNode senate = ok(registryB.get("/api/v1/results/senate?semesterId=" + semesterId), 200);
        assertThat(senate.get("changesToNote")).hasSize(1);
        assertThat(ok(registryB.post("/api/v1/results/senate/changes/note", Map.of("ids", List.of(id), "minuteRef", "SEN/2027/07/03")), 200).get("noted").asInt()).isEqualTo(1);
        assertThat(ok(registryB.get("/api/v1/results/senate?semesterId=" + semesterId), 200).get("changesToNote")).isEmpty();
        assertThat(ok(lawalB.get("/api/v1/results/changes"), 200).at("/items/0/statusLabel").asText()).isEqualTo("Applied · noted by Senate");
    }

    // ------------------------------------------------------------------ 8. RS-14, and weights after scores

    @Test
    @Order(10)
    void theAuditTrailShowsEveryStepAndWeightsCannotChangeUnderScores() {
        JsonNode trail = ok(directorB.get("/api/v1/results/audit?courseId=" + course.get("CSC 201") + "&size=200"), 200);
        List<String> actions = texts(trail.get("items"), "action");
        assertThat(actions).contains("RESULTS_CA_UPLOADED", "RESULTS_CA_TYPED", "RESULTS_DECISION", "RESULTS_SUBMITTED", "RESULTS_RETURNED", "RESULTS_EXAM_TYPED",
                "RESULTS_RESUBMITTED", "RESULTS_APPROVED");
        assertThat(actions.stream().filter(a -> a.equals("RESULTS_APPROVED")).count()).as("HOD, faculty board, director").isEqualTo(3);
        JsonNode typed = null;
        for (JsonNode i : trail.get("items")) if (i.get("action").asText().equals("RESULTS_EXAM_TYPED")) typed = i;
        assertThat(typed.at("/actor/name").asText()).isEqualTo("Dr Funmi Bello");
        assertThat(typed.at("/old/grade").asText()).isEqualTo("F");
        assertThat(typed.at("/new/grade").asText()).isEqualTo("A");
        assertThat(texts(trail.at("/filters/people"), "label")).contains("Dr Funmi Bello", "Prof. Kehinde Adeyemi", "Prof. Aisha Lawal", "Dr Ronke Afolabi");
        JsonNode all = ok(directorB.get("/api/v1/results/audit?semesterId=" + semesterId + "&size=200"), 200);
        List<String> every = texts(all.get("items"), "action");
        assertThat(every).contains("RESULTS_SENATE_APPROVED", "RESULTS_SENATE_NOT_APPROVED", "RESULTS_PUBLISH_SCHEDULED", "RESULTS_PUBLISH_CANCELLED",
                "RESULTS_PUBLISHED", "RESULTS_HELD", "RESULTS_RELEASED", "RESULTS_CHANGE_REQUESTED", "RESULTS_CHANGE_HOD_APPROVED", "RESULTS_CHANGE_APPLIED",
                "RESULTS_CHANGE_DECLINED", "RESULTS_CHANGES_NOTED", "RESULTS_SYNC_RETRIED");
        JsonNode change = ok(directorB.get("/api/v1/results/audit?action=RESULTS_CHANGE_APPLIED"), 200);
        assertThat(change.at("/items/0/summary").asText()).contains("GPA 3.28 → 3.44, CGPA 3.50 → 3.56");
        assertThat(change.at("/items/0/old/grade").asText()).isEqualTo("C");
        assertThat(change.at("/items/0/new/grade").asText()).isEqualTo("B");
        assertThat(belloB.get("/api/v1/results/audit").status()).isEqualTo(403);

        // Weights changed after scores exist → refused; bands may still change.
        JsonNode rules = ok(ngoziB.get("/api/v1/academic/grading"), 200);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("caWeight", 40);
        body.put("examWeight", 60);
        body.put("passMark", rules.get("passMark").asInt());
        body.put("scale", rules.get("scale").asInt());
        body.put("roundTotals", true);
        body.put("bands", rules.get("bands"));
        body.put("standing", rules.get("standing"));
        Browser.Res refused = put(ngoziB, "/api/v1/academic/grading", body);
        assertThat(error(refused, 409)).isEqualTo("scores_exist");
        assertThat(refused.json().get("message").asText()).isEqualTo("Scores are already entered for " + sessionName
                + " under 30% CA / 70% exam. Change the weights from the next session (choose it as the effective session).");
        body.put("caWeight", 30);
        body.put("examWeight", 70);
        ok(put(ngoziB, "/api/v1/academic/grading", body), 200);
    }
}
