package com.odel.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B11 close the semester, start the next, through the api-gateway of a running stack with the dev profile. A fresh university: B.Sc.
 * Computer Science (4 years) and a Diploma in Computer Science (2 years); 200L courses CSC 201 and STA 201 (1st semester), CSC 202
 * (2nd semester) and CSC 301 (300L, no lecturer yet). Dr Funmi Bello lectures the 200L courses; Dr Ronke Afolabi is the ODeL
 * director; Prof. Bayo Adebayo is management. Results go through one approval step (the director) and are typed on the sheets.
 *
 * Journey: four students register and pay for the 1st semester (Kemi's payment is later reversed). CSC 201 is published; the close
 * check blocks on STA 201's unpublished sheet; a lecturer and management cannot close; STA 201 is published; the preview counts the
 * carry-overs and the tutorial planned after the close; the director closes (and closing again is already_closed): content is
 * archived, the tutorial cancelled, registrations frozen, everyone told. The 2nd semester opens with its dates (the fee is the provider's,
 * read-only); Adeola's failed STA 201 waits as a carry-over (for the next 1st semester, where the course runs); Kemi cannot register until
 * both fees are paid. The 2nd semester's results are published; the next session cannot start while it is open; it closes. The next
 * session is started: dates, the copy review (CSC 301 needs a lecturer), the promotion preview (Adeola 200L → 300L, Tola on
 * probation stays, Tunde graduates), confirm; undo within 24 hours and start again; an undo after 24 hours is refused. The new session
 * is active, the old one archived; Tunde cannot register but downloads his statement; Adeola registers at 300L with STA 201 locked in.
 * Another university's ids are refused.
 *
 * Run: ODEL_E2E_GATEWAY=http://localhost:9300 mvn -pl e2e-tests test -Dtest=SemesterCloseJourneyTest
 */
@EnabledIfEnvironmentVariable(named = "ODEL_E2E_GATEWAY", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SemesterCloseJourneyTest {
    final String gw = System.getenv("ODEL_E2E_GATEWAY");
    final String base = Optional.ofNullable(System.getenv("ODEL_E2E_BASE_DOMAIN")).orElse("localhost:3000");
    final String console = Optional.ofNullable(System.getenv("ODEL_E2E_CONSOLE_HOST")).orElse("console." + base);
    final String run = Long.toString(System.currentTimeMillis() % 1_000_000, 36) + Integer.toString(new Random().nextInt(1296), 36);
    final String slug = "wes-b11-" + run;
    final String host = slug + "." + base;
    final String domain = "wes-b11-" + run + ".edu.ng";
    final String ngozi = "ngozi.adebayo@" + domain;
    final String bello = "funmi.bello@" + domain;
    final String afolabi = "ronke.afolabi@" + domain;
    final String adebayo = "bayo.adebayo@" + domain;
    final String studentMail = "students-b11-" + run + ".test";
    final Set<String> usedCodes = new HashSet<>();
    final ZoneId lagos = ZoneId.of("Africa/Lagos");
    final LocalDate today = LocalDate.now(lagos);
    final int firstYear = today.getMonthValue() >= 8 ? today.getYear() : today.getYear() - 1;
    final String sessionName = firstYear + "/" + (firstYear + 1);
    final String nextName = (firstYear + 1) + "/" + (firstYear + 2);

    Browser chuka;
    Browser ngoziB;
    Browser belloB;
    Browser directorB;
    Browser managementB;
    final Map<String, Browser> students = new HashMap<>();
    final Map<String, String> course = new HashMap<>();
    final Map<String, String> sid = new HashMap<>();
    final Map<String, String> matric = new HashMap<>();
    final Map<String, String> mail = new HashMap<>();
    String sessionId;
    String first;
    String second;
    String bscId;
    String dipId;
    String akureId;
    String tutorialId;
    String nextSessionId;
    String nextFirst;
    String promotionId;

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

    Browser staff(String email, String onHost) {
        Browser browser = new Browser(gw, onHost);
        assertThat(browser.googleSignIn(email)).startsWith("/auth/continue?next=");
        String secret = browser.post("/api/v1/auth/mfa/setup", Map.of()).json().get("secret").asText();
        Browser.Res confirmed = browser.post("/api/v1/auth/mfa/setup/confirm", Map.of("code", code(secret)));
        assertThat(confirmed.status()).as(confirmed.body()).isEqualTo(200);
        return browser;
    }

    static String created(Browser.Res response) {
        assertThat(response.status()).as(response.body()).isEqualTo(201);
        return response.json().get("id").asText();
    }

    static JsonNode ok(Browser.Res response, int status) {
        assertThat(response.status()).as(response.body()).isEqualTo(status);
        if (response.body() == null || response.body().isBlank()) {
            return null;
        }
        return response.json();
    }

    static String error(Browser.Res response, int status) {
        assertThat(response.status()).as(response.body()).isEqualTo(status);
        return response.json().get("error").asText();
    }

    static Browser.Res put(Browser browser, String path, Object body) {
        return browser.send("PUT", path, body, "application/json");
    }

    JsonNode email(String to, String subjectPart, int seconds) throws InterruptedException {
        long until = System.currentTimeMillis() + seconds * 1000L;
        while (System.currentTimeMillis() < until) {
            for (JsonNode sent : chuka.get("/api/v1/dev/emails?to=" + URLEncoder.encode(to, StandardCharsets.UTF_8)).json()) {
                if (sent.get("subject").asText().contains(subjectPart) && !sent.get("status").asText().equals("QUEUED")) {
                    return sent;
                }
            }
            Thread.sleep(300);
        }
        return null;
    }

    String person(String name, String email, String role, String scopeType, String scopeId) {
        Map<String, Object> roleIn = new LinkedHashMap<>();
        roleIn.put("role", role);
        roleIn.put("scopeType", scopeType);
        if (scopeId != null) {
            roleIn.put("scopeId", scopeId);
        }
        return created(ngoziB.post("/api/v1/people", Map.of("fullName", name, "email", email, "roles", List.of(roleIn))));
    }

    void addStudent(String key, String surname, String firstName, String matricNo, String programme) {
        Map<String, Object> student = new LinkedHashMap<>();
        student.put("surname", surname);
        student.put("firstName", firstName);
        student.put("matricNumber", matricNo);
        student.put("programmeCode", programme);
        student.put("level", 200);
        student.put("centreCode", "AKR");
        student.put("email", key + "@" + studentMail);
        student.put("sendWelcome", false);
        sid.put(key, created(ngoziB.post("/api/v1/students", student)));
        matric.put(key, matricNo);
        mail.put(key, key + "@" + studentMail);
    }

    final Set<String> seenCodeMails = new HashSet<>();

    Browser activate(String key) throws InterruptedException {
        Browser browser = new Browser(gw, host);
        browser.get("/api/v1/public/context");
        Browser.Res start = browser.post("/api/v1/auth/student/activation/start", Map.of("login", matric.get(key)));
        assertThat(start.status()).as(start.body()).isEqualTo(200);
        String activationId = start.json().get("activationId").asText();
        String activationCode = null;
        long until = System.currentTimeMillis() + 60_000;
        while (activationCode == null && System.currentTimeMillis() < until) {
            for (JsonNode sent : chuka.get("/api/v1/dev/emails?to=" + URLEncoder.encode(mail.get(key), StandardCharsets.UTF_8)).json()) {
                boolean codeMail = sent.get("subject").asText().contains("activation code") && !sent.get("status").asText().equals("QUEUED");
                if (codeMail && seenCodeMails.add(sent.get("body").asText())) {
                    Matcher matcher = Pattern.compile("\\b(\\d{6})\\b").matcher(sent.get("body").asText());
                    if (matcher.find()) {
                        activationCode = matcher.group(1);
                    }
                    break;
                }
            }
            if (activationCode == null) {
                Thread.sleep(300);
            }
        }
        assertThat(activationCode).as("activation code for " + key).isNotNull();
        String token = ok(browser.post("/api/v1/auth/student/activation/verify", Map.of("activationId", activationId, "code", activationCode)), 200)
                .get("activationToken").asText();
        ok(browser.post("/api/v1/auth/student/activation/password", Map.of("activationToken", token, "password", "Student2026", "confirmPassword", "Student2026")), 204);
        ok(browser.post("/api/v1/auth/student/activation/complete", Map.of("activationToken", token, "acceptPrivacyNotice", true, "privacyNoticeVersion", "2026-11")), 200);
        return browser;
    }

    void fee(String key, String semesterId, String status) {
        ok(put(ngoziB, "/api/v1/dev/registration/fee-status", Map.of("studentId", sid.get(key), "semesterId", semesterId, "status", status)), 204);
    }

    JsonNode register(String key) {
        return ok(students.get(key).post("/api/v1/registration/me/submit", Map.of("electiveIds", List.of(), "confirm", true)), 201);
    }

    /** Every result sheet of the semester (created when the ODeL admin looks), by course code. */
    Map<String, String> sheets(String semesterId) {
        Map<String, String> out = new HashMap<>();
        for (JsonNode sheet : ok(ngoziB.get("/api/v1/results/sheets?semesterId=" + semesterId), 200).get("items")) {
            out.put(sheet.at("/course/code").asText(), sheet.get("id").asText());
        }
        return out;
    }

    /** Dr Bello types coursework and exam for each student, submits; the director approves; then publishes. */
    void publish(String semesterId, String sheetId, Map<String, int[]> scores) {
        for (Map.Entry<String, int[]> entry : scores.entrySet()) {
            int[] score = entry.getValue();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("ca", score[0]);
            if (score[1] >= 0) {
                row.put("exam", score[1]);
            }
            ok(put(belloB, "/api/v1/results/sheets/" + sheetId + "/rows/" + sid.get(entry.getKey()), row), 200);
            if (score[1] < 0) {
                ok(put(belloB, "/api/v1/results/sheets/" + sheetId + "/rows/" + sid.get(entry.getKey()), Map.of("decision", "INCOMPLETE")), 200);
            }
        }
        ok(belloB.post("/api/v1/results/sheets/" + sheetId + "/submit", Map.of("confirm", true)), 200);
        ok(directorB.post("/api/v1/results/sheets/" + sheetId + "/approve", Map.of()), 200);
        ok(directorB.post("/api/v1/results/publish", Map.of("semesterId", semesterId, "when", "NOW", "confirm", true)), 200);
    }

    static JsonNode item(JsonNode check, String key) {
        for (JsonNode item : check.get("items")) {
            if (item.get("key").asText().equals(key)) {
                return item;
            }
        }
        throw new IllegalStateException("no item " + key);
    }

    Map<String, Object> semesterIn(int number, LocalDate starts, LocalDate ends, LocalDate opens, LocalDate closes) {
        Map<String, Object> semester = new LinkedHashMap<>();
        semester.put("number", number);
        semester.put("startsOn", starts.toString());
        semester.put("endsOn", ends.toString());
        if (opens != null) {
            semester.put("registration", Map.of("opensOn", opens.toString(), "closesOn", closes.toString()));
        }
        return semester;
    }

    JsonNode studentRecord(String key) {
        return ok(ngoziB.get("/api/v1/students/" + sid.get(key)), 200);
    }

    // ------------------------------------------------------------------ setup

    @BeforeAll
    void setUp() throws Exception {
        ConsoleSignIn.Result provider = ConsoleSignIn.signIn(gw, console, this::code);
        chuka = provider.browser();
        Map<String, Object> university = new LinkedHashMap<>();
        university.put("name", "Wesley University (" + slug + ")");
        university.put("shortName", "Wesley ODeL");
        university.put("slug", slug);
        university.put("googleDomain", domain);
        university.put("firstAdmin", Map.of("fullName", "Ngozi Adebayo", "email", ngozi));
        university.put("branding", Map.of("primaryColor", "#1A2368", "accentColor", "#C27808"));
        assertThat(chuka.post("/api/v1/platform/tenants", university).status()).isEqualTo(201);
        ngoziB = staff(ngozi, host);

        String facultyId = created(ngoziB.post("/api/v1/academic/faculties", Map.of("name", "Faculty of Science", "code", "SCI")));
        String deptId = created(ngoziB.post("/api/v1/academic/departments", Map.of("facultyId", facultyId, "name", "Computer Science", "code", "CSC")));
        bscId = created(ngoziB.post("/api/v1/academic/programmes", Map.of("departmentId", deptId, "name", "B.Sc. Computer Science", "code", "BSC-CSC-B11",
                "degree", "B.Sc.", "durationYears", 4, "entryLevels", List.of(100, 200), "minUnitsToGraduate", 150)));
        dipId = created(ngoziB.post("/api/v1/academic/programmes", Map.of("departmentId", deptId, "name", "Diploma in Computer Science", "code", "DIP-CSC-B11",
                "degree", "Diploma", "durationYears", 2, "entryLevels", List.of(100))));
        akureId = created(ngoziB.post("/api/v1/academic/centres", Map.of("name", "Akure Study Centre", "code", "AKR", "address", "1 Oba Adesida Road", "state", "Ondo", "phone", "0803 555 0117")));
        Object[][] catalogue = {
                {"CSC 201", "Data Structures", 200, 1}, {"STA 201", "Statistics for Computing", 200, 1},
                {"CSC 202", "Operating Systems", 200, 2}, {"CSC 301", "Software Engineering", 300, 1}};
        for (Object[] row : catalogue) {
            List<Map<String, Object>> offeredTo = new ArrayList<>();
            offeredTo.add(Map.of("programmeId", bscId, "kind", "COMPULSORY"));
            if ((int) row[2] == 200) {
                offeredTo.add(Map.of("programmeId", dipId, "kind", "COMPULSORY"));
            }
            course.put((String) row[0], created(ngoziB.post("/api/v1/academic/courses", Map.of("code", row[0], "title", row[1], "units", 3, "level", row[2],
                    "semester", row[3], "offeredTo", offeredTo))));
        }
        JsonNode session = ok(ngoziB.post("/api/v1/academic/sessions", Map.of("name", sessionName, "makeActive", true, "semesters", List.of(
                semesterIn(1, today.minusDays(100), today.plusDays(30), today.minusDays(1), today.plusDays(5)),
                semesterIn(2, today.plusDays(40), today.plusDays(160), null, null)))), 201);
        sessionId = session.get("id").asText();
        first = session.at("/semesters/0/id").asText();
        second = session.at("/semesters/1/id").asText();

        String belloId = person("Dr Funmi Bello", bello, "LECTURER", "DEPARTMENT", deptId);
        person("Dr Ronke Afolabi", afolabi, "ODEL_DIRECTOR", "UNIVERSITY", null);
        person("Prof. Bayo Adebayo", adebayo, "MANAGEMENT", "UNIVERSITY", null);
        for (String code : List.of("CSC 201", "STA 201", "CSC 202")) {
            ok(put(ngoziB, "/api/v1/academic/staffing/courses/" + course.get(code), Map.of("lecturerId", belloId, "notify", false)), 200);
        }
        belloB = staff(bello, host);
        directorB = staff(afolabi, host);
        managementB = staff(adebayo, host);
        ok(put(ngoziB, "/api/v1/results/settings", Map.of("steps", List.of("DIRECTOR"))), 200);
        ok(put(ngoziB, "/api/v1/registration/rules", Map.of("levels", List.of(
                Map.of("level", 200, "minUnits", 3, "maxUnits", 24, "maxElectives", 3),
                Map.of("level", 300, "minUnits", 3, "maxUnits", 24, "maxElectives", 3)))), 200);

        addStudent("adeola", "Okafor", "Adeola", "WU/ODL/24/0153", "BSC-CSC-B11");
        addStudent("tola", "Bakare", "Tola", "WU/ODL/24/0220", "BSC-CSC-B11");
        addStudent("tunde", "Bello", "Tunde", "WU/ODL/23/0099", "DIP-CSC-B11");
        addStudent("kemi", "Ade", "Kemi", "WU/ODL/24/0301", "BSC-CSC-B11");
        for (String key : List.of("adeola", "tola", "tunde", "kemi")) {
            students.put(key, activate(key));
            fee(key, first, "PAID");
            assertThat(register(key).get("courses")).hasSize(2);
        }
        // Kemi's payment is reversed after she registered.
        fee("kemi", first, "NOT_PAID");
    }

    // ------------------------------------------------------------------ 1. the 1st semester closes once every sheet is published

    @Test
    @Order(1)
    void theFirstSemesterClosesOnceEverySheetIsPublished() throws Exception {
        // Dr Bello opens her CSC 201 course (content-service makes the offering); a tutorial is planned after the close.
        JsonNode courses = ok(belloB.get("/api/v1/content/courses?semesterId=" + first), 200);
        String csc201Offering = null;
        for (JsonNode card : courses.get("items")) {
            if (card.at("/course/code").asText().equals("CSC 201")) {
                csc201Offering = card.get("offeringId").asText();
            }
        }
        assertThat(csc201Offering).isNotNull();
        ok(put(belloB, "/api/v1/content/offerings/" + csc201Offering, Map.of("outline", "Lists, stacks, queues and trees.", "objectives", List.of())), 200);
        JsonNode tutorial = ok(ngoziB.post("/api/v1/centre/centres/" + akureId + "/sessions", Map.of("kind", "TUTORIAL", "courseId", course.get("CSC 201"),
                "date", today.plusDays(3).toString(), "startTime", "10:00", "endTime", "12:00", "tellStudents", false)), 201);
        tutorialId = tutorial.get("id").asText();

        // CSC 201 is published; STA 201 is not yet.
        Map<String, String> sheet = sheets(first);
        assertThat(sheet.keySet()).containsExactlyInAnyOrder("CSC 201", "STA 201");
        publish(first, sheet.get("CSC 201"), Map.of("adeola", new int[]{24, 48}, "tola", new int[]{10, 31}, "tunde", new int[]{20, 42},
                "kemi", new int[]{20, 44}));

        JsonNode check = ok(directorB.get("/api/v1/academic/semesters/" + first + "/close-check"), 200);
        assertThat(check.get("canClose").asBoolean()).isFalse();
        JsonNode results = item(check, "results");
        assertThat(results.get("state").asText()).isEqualTo("BLOCKING");
        assertThat(results.get("count").asInt()).isEqualTo(1);
        assertThat(results.at("/list/0/label").asText()).isEqualTo("STA 201 Statistics for Computing");
        assertThat(results.at("/list/0/detail").asText()).isEqualTo("With the lecturer");
        assertThat(item(check, "exams").get("state").asText()).isEqualTo("DONE");
        assertThat(item(check, "approvals").get("state").asText()).isEqualTo("DONE");
        JsonNode unpaid = item(check, "unpaid");
        assertThat(unpaid.get("state").asText()).isEqualTo("WARNING");
        assertThat(unpaid.get("count").asInt()).isEqualTo(1);
        assertThat(unpaid.get("list")).as("a count only").isEmpty();
        assertThat(unpaid.toString()).doesNotContain("share").doesNotContain("provider");
        JsonNode upcoming = item(check, "upcoming");
        assertThat(upcoming.get("state").asText()).isEqualTo("WARNING");
        assertThat(upcoming.get("message").asText()).startsWith("0 live classes and 1 tutorial are planned after");

        // Refused with the list; a lecturer cannot close; management may look but not close.
        Browser.Res refused = directorB.post("/api/v1/academic/semesters/" + first + "/close", Map.of("confirm", true));
        assertThat(error(refused, 409)).isEqualTo("not_ready");
        assertThat(refused.json().at("/items/0/key").asText()).isEqualTo("results");
        assertThat(error(belloB.post("/api/v1/academic/semesters/" + first + "/close", Map.of("confirm", true)), 403)).isEqualTo("forbidden");
        assertThat(error(belloB.get("/api/v1/academic/semesters/" + first + "/close-check"), 403)).isEqualTo("forbidden");
        assertThat(ok(managementB.post("/api/v1/academic/semesters/" + first + "/close?preview=true", Map.of()), 200).get("result").asText()).isEqualTo("preview");
        assertThat(error(managementB.post("/api/v1/academic/semesters/" + first + "/close", Map.of("confirm", true)), 403)).isEqualTo("read_only");

        // STA 201 is published: Adeola and Tola fail it, Kemi's is Incomplete.
        publish(first, sheet.get("STA 201"), Map.of("adeola", new int[]{10, 25}, "tola", new int[]{10, 31}, "tunde", new int[]{20, 42},
                "kemi", new int[]{20, -1}));
        JsonNode ready = ok(directorB.get("/api/v1/academic/semesters/" + first + "/close-check"), 200);
        assertThat(ready.get("canClose").asBoolean()).isTrue();
        assertThat(ready.get("warnings").asInt()).isEqualTo(3);
        JsonNode incomplete = item(ready, "incomplete");
        assertThat(incomplete.get("state").asText()).isEqualTo("WARNING");
        assertThat(incomplete.at("/list/0/label").asText()).isEqualTo("Kemi Ade · WU/ODL/24/0301");

        JsonNode preview = ok(directorB.post("/api/v1/academic/semesters/" + first + "/close?preview=true", Map.of()), 200);
        assertThat(preview.get("canClose").asBoolean()).isTrue();
        assertThat(preview.at("/effects/registrationsFrozen").asInt()).isEqualTo(4);
        assertThat(preview.at("/effects/carryOverStudents").asInt()).as("Adeola (failed) and Kemi (Incomplete)").isEqualTo(2);
        assertThat(preview.at("/effects/tutorialsCancelled").asInt()).isEqualTo(1);
        assertThat(preview.at("/effects/studentsTold").asInt()).isEqualTo(4);
        assertThat(error(directorB.post("/api/v1/academic/semesters/" + first + "/close", Map.of()), 400)).isEqualTo("confirm_needed");

        JsonNode closed = ok(directorB.post("/api/v1/academic/semesters/" + first + "/close", Map.of("confirm", true)), 200);
        assertThat(closed.get("result").asText()).isEqualTo("closed");
        assertThat(closed.at("/semester/status").asText()).isEqualTo("CLOSED");
        assertThat(closed.at("/semester/closedByName").asText()).isEqualTo("Dr Ronke Afolabi");
        assertThat(closed.at("/effects/tutorialsCancelled").asInt()).isEqualTo(1);
        assertThat(closed.at("/effects/coursesArchived").asInt()).isGreaterThanOrEqualTo(1);
        JsonNode again = ok(directorB.post("/api/v1/academic/semesters/" + first + "/close", Map.of("confirm", true)), 200);
        assertThat(again.get("result").asText()).isEqualTo("already_closed");
        assertThat(again.at("/effects/carryOverCourses").asInt()).isEqualTo(2);

        // What the close did: frozen, archived, cancelled, told, audited.
        assertThat(error(students.get("tola").post("/api/v1/registration/me/late-requests",
                Map.of("semesterId", first, "reasonCategory", "MEDICAL", "reason", "I was in hospital for two weeks.")), 409)).isEqualTo("semester_closed");
        assertThat(error(put(belloB, "/api/v1/content/offerings/" + csc201Offering, Map.of("outline", "Changed after the close", "objectives", List.of())), 409))
                .isEqualTo("archived");
        assertThat(ok(students.get("adeola").get("/api/v1/content/me/courses?semesterId=" + first), 200).get("registered").asBoolean())
                .as("she still reads the courses she took").isTrue();
        assertThat(ok(ngoziB.get("/api/v1/centre/sessions/" + tutorialId), 200).get("status").asText()).isEqualTo("CANCELLED");
        JsonNode closedMail = email(mail.get("adeola"), sessionName + " · 1st semester is closed", 20);
        assertThat(closedMail).as("students are told").isNotNull();
        assertThat(email(bello, sessionName + " · 1st semester is closed", 20)).as("staff are told").isNotNull();
        JsonNode notice = ok(belloB.get("/api/v1/academic/close-notice"), 200);
        assertThat(notice.get("message").asText()).contains(sessionName + " · 1st semester was closed on").contains("Dr Ronke Afolabi");
        JsonNode sessions = ok(ngoziB.get("/api/v1/academic/sessions"), 200);
        assertThat(sessions.at("/items/0/semesters/0/status").asText()).isEqualTo("CLOSED");
        assertThat(sessions.at("/items/0/semesters/1/status").asText()).isEqualTo("OPEN");
    }

    // ------------------------------------------------------------------ 2. the 2nd semester opens; carry-overs; an unpaid fee

    @Test
    @Order(2)
    void theSecondSemesterOpensWithItsFeeAndCarryOversWait() {
        assertThat(error(directorB.post("/api/v1/academic/semesters/" + first + "/open", Map.of("confirm", true)), 409)).isEqualTo("cannot_open");
        JsonNode form = ok(directorB.get("/api/v1/academic/semesters/" + second + "/open"), 200);
        assertThat(form.get("canOpen").asBoolean()).isTrue();
        assertThat(form.at("/fee/amountLabel").asText()).as("the provider's fee, read-only").isEqualTo("₦15,000");

        Map<String, Object> open = new LinkedHashMap<>();
        open.put("startsOn", today.plusDays(40).toString());
        open.put("endsOn", today.plusDays(160).toString());
        open.put("registration", Map.of("opensOn", today.minusDays(1).toString(), "closesOn", today.plusDays(5).toString()));
        open.put("confirm", true);
        open.put("fee", 9000);
        Map<String, Object> tooLate = new LinkedHashMap<>(open);
        tooLate.put("registration", Map.of("opensOn", today.toString(), "closesOn", today.plusDays(200).toString()));
        assertThat(ok(directorB.post("/api/v1/academic/semesters/" + second + "/open", tooLate), 400).at("/fields/registration.closesOn").asText())
                .startsWith("Registration must close before the second semester ends");
        assertThat(error(managementB.post("/api/v1/academic/semesters/" + second + "/open", open), 403)).isEqualTo("read_only");
        JsonNode opened = ok(directorB.post("/api/v1/academic/semesters/" + second + "/open", open), 200);
        assertThat(opened.at("/fee/amountLabel").asText()).as("a fee sent by the university is ignored").isEqualTo("₦15,000");
        assertThat(opened.at("/registration/opensOn").asText()).isEqualTo(today.minusDays(1).toString());
        assertThat(opened.get("openedByName").asText()).isEqualTo("Dr Ronke Afolabi");

        // Adeola's failed STA 201 is an open carry-over from results; it is pinned when STA 201 next runs (a 1st semester).
        JsonNode carry = ok(ngoziB.get("/api/v1/registration/carry-overs?studentId=" + sid.get("adeola")), 200);
        assertThat(carry.at("/items/0/code").asText()).isEqualTo("STA 201");
        assertThat(carry.at("/items/0/status").asText()).isEqualTo("OPEN");
        JsonNode kemiCarry = ok(ngoziB.get("/api/v1/registration/carry-overs?studentId=" + sid.get("kemi")), 200);
        assertThat(kemiCarry.at("/items/0/code").asText()).as("an Incomplete still open at the close carries over").isEqualTo("STA 201");

        // Adeola's semester card.
        JsonNode card = ok(students.get("adeola").get("/api/v1/academic/me/semester-summary"), 200);
        assertThat(card.get("state").asText()).isEqualTo("CLOSED");
        assertThat(card.at("/semester/label").asText()).isEqualTo(sessionName + " · 1st semester");
        assertThat(card.at("/results/standingLabel").asText()).isEqualTo("Good standing");
        assertThat(card.at("/results/gpa").decimalValue()).isEqualByComparingTo("2.50");
        assertThat(card.get("carryOvers").toString()).contains("STA 201");
        assertThat(card.at("/next/semester/id").asText()).isEqualTo(second);
        assertThat(card.at("/next/feeLabel").asText()).isEqualTo("₦15,000");
        assertThat(ok(students.get("tola").get("/api/v1/academic/me/semester-summary"), 200).at("/results/standing").asText()).isEqualTo("GOOD");

        // The 2nd semester is the one students register for now.
        JsonNode choice = ok(students.get("adeola").get("/api/v1/registration/me/courses"), 200);
        assertThat(choice.at("/semester/id").asText()).isEqualTo(second);
        assertThat(choice.at("/compulsory/0/code").asText()).isEqualTo("CSC 202");
        for (String key : List.of("adeola", "tola", "tunde")) {
            fee(key, second, "PAID");
            register(key);
        }
        // Kemi: the 1st semester's fee first, then this semester's.
        Browser.Res earlier = students.get("kemi").post("/api/v1/registration/me/submit", Map.of("electiveIds", List.of(), "confirm", true));
        assertThat(error(earlier, 402)).isEqualTo("earlier_fee_not_paid");
        assertThat(earlier.json().get("message").asText()).startsWith("Pay the ₦15,000 platform fee for " + sessionName + " · 1st semester first");
        fee("kemi", first, "PAID");
        assertThat(error(students.get("kemi").post("/api/v1/registration/me/submit", Map.of("electiveIds", List.of(), "confirm", true)), 402))
                .isEqualTo("fee_not_paid");
        fee("kemi", second, "PAID");
        register("kemi");
    }

    // ------------------------------------------------------------------ 3. the 2nd semester closes

    @Test
    @Order(3)
    void theSecondSemesterCloses() {
        Map<String, Object> nextIn = Map.of("name", nextName, "semesters", List.of(
                semesterIn(1, today.plusDays(170), today.plusDays(290), today.minusDays(1), today.plusDays(5)),
                semesterIn(2, today.plusDays(300), today.plusDays(420), null, null)));
        assertThat(error(directorB.post("/api/v1/academic/sessions/next", nextIn), 409)).isEqualTo("second_semester_open");

        Map<String, String> sheet = sheets(second);
        publish(second, sheet.get("CSC 202"), Map.of("adeola", new int[]{24, 48}, "tola", new int[]{10, 20}, "tunde", new int[]{20, 42},
                "kemi", new int[]{20, 44}));
        JsonNode check = ok(directorB.get("/api/v1/academic/semesters/" + second + "/close-check"), 200);
        assertThat(check.get("canClose").asBoolean()).as(check.toString()).isTrue();
        JsonNode preview = ok(directorB.post("/api/v1/academic/semesters/" + second + "/close?preview=true", Map.of()), 200);
        assertThat(preview.at("/effects/probation").asInt()).as("Tola").isEqualTo(1);
        assertThat(preview.at("/effects/eligibleToGraduate").asInt()).as("Tunde").isEqualTo(1);
        JsonNode closed = ok(directorB.post("/api/v1/academic/semesters/" + second + "/close", Map.of("confirm", true)), 200);
        assertThat(closed.get("result").asText()).isEqualTo("closed");
    }

    // ------------------------------------------------------------------ 4. the next session: dates, copy review, promotion, confirm

    @Test
    @Order(4)
    void theNextSessionStartsWithCopyReviewAndPromotion() throws Exception {
        JsonNode form = ok(directorB.get("/api/v1/academic/sessions/next"), 200);
        assertThat(form.get("canStart").asBoolean()).isTrue();
        assertThat(form.get("suggestedName").asText()).isEqualTo(nextName);
        assertThat(form.at("/fee/amountLabel").asText()).isEqualTo("₦15,000");
        Map<String, Object> nextIn = Map.of("name", nextName, "fee", 9000, "semesters", List.of(
                semesterIn(1, today.plusDays(170), today.plusDays(290), today.minusDays(1), today.plusDays(5)),
                semesterIn(2, today.plusDays(300), today.plusDays(420), null, null)));
        assertThat(error(belloB.post("/api/v1/academic/sessions/next", nextIn), 403)).isEqualTo("forbidden");
        JsonNode created = ok(directorB.post("/api/v1/academic/sessions/next", nextIn), 200);
        nextSessionId = created.at("/draft/id").asText();
        nextFirst = created.at("/draft/semesters/0/id").asText();
        assertThat(created.at("/draft/status").asText()).isEqualTo("DRAFT");
        assertThat(created.at("/fee/amountLabel").asText()).as("a fee sent by the university is ignored").isEqualTo("₦15,000");
        // Sending step 1 again changes the draft's dates; it never makes a second session.
        assertThat(ok(directorB.post("/api/v1/academic/sessions/next", nextIn), 200).at("/draft/id").asText()).isEqualTo(nextSessionId);

        JsonNode review = ok(directorB.get("/api/v1/academic/sessions/" + nextSessionId + "/copy-review"), 200);
        assertThat(review.get("courses").asInt()).isEqualTo(4);
        assertThat(review.at("/staffing/copied").asInt()).isEqualTo(3);
        assertThat(review.at("/staffing/lecturers").asInt()).isEqualTo(3);
        List<String> attention = new ArrayList<>();
        for (JsonNode entry : review.get("needsAttention")) {
            attention.add(entry.get("label").asText() + ": " + entry.get("issue").asText());
        }
        assertThat(attention).contains("CSC 301 Software Engineering: No lecturer", "Akure Study Centre: No coordinator");
        assertThat(review.get("grading").asText()).startsWith("Grading rules carry over");

        JsonNode preview = ok(directorB.get("/api/v1/academic/sessions/" + nextSessionId + "/promotion"), 200);
        assertThat(preview.get("canStart").asBoolean()).isTrue();
        assertThat(preview.at("/counts/promoted").asInt()).as("Adeola and Kemi").isEqualTo(2);
        assertThat(preview.at("/counts/stayed").asInt()).as("Tola").isEqualTo(1);
        assertThat(preview.at("/counts/graduating").asInt()).as("Tunde").isEqualTo(1);
        Map<String, JsonNode> exceptions = new HashMap<>();
        for (JsonNode row : preview.get("exceptions")) {
            exceptions.put(row.get("matricNumber").asText(), row);
        }
        assertThat(exceptions.get(matric.get("tola")).get("reason").asText()).isEqualTo("On probation: stays at 200L");
        assertThat(exceptions.get(matric.get("tunde")).get("outcome").asText()).isEqualTo("GRADUATE");
        assertThat(exceptions).doesNotContainKey(matric.get("adeola"));
        boolean bscRow = false;
        for (JsonNode row : preview.get("byProgramme")) {
            if (row.get("programme").asText().equals("B.Sc. Computer Science") && row.get("level").asInt() == 200) {
                bscRow = true;
                assertThat(row.get("promoted").asInt()).isEqualTo(2);
                assertThat(row.get("toLevel").asInt()).isEqualTo(300);
            }
        }
        assertThat(bscRow).isTrue();

        assertThat(error(managementB.post("/api/v1/academic/sessions/" + nextSessionId + "/start", Map.of("confirm", true)), 403)).isEqualTo("read_only");
        assertThat(error(directorB.post("/api/v1/academic/sessions/" + nextSessionId + "/start", Map.of()), 400)).isEqualTo("confirm_needed");
        JsonNode started = ok(directorB.post("/api/v1/academic/sessions/" + nextSessionId + "/start", Map.of("confirm", true)), 200);
        assertThat(started.get("result").asText()).isEqualTo("started");
        assertThat(started.at("/session/status").asText()).isEqualTo("ACTIVE");
        assertThat(started.at("/promotion/canUndo").asBoolean()).isTrue();
        promotionId = started.at("/promotion/id").asText();
        assertThat(studentRecord("adeola").get("level").asInt()).isEqualTo(300);
        assertThat(studentRecord("tola").get("level").asInt()).isEqualTo(200);
        assertThat(studentRecord("tunde").get("status").asText()).isEqualTo("GRADUATED");
        assertThat(ok(directorB.post("/api/v1/academic/sessions/" + nextSessionId + "/start", Map.of("confirm", true)), 200).get("result").asText())
                .isEqualTo("already_started");
        assertThat(email(mail.get("tunde"), "Congratulations", 20)).isNotNull();
        assertThat(email(mail.get("adeola"), nextName + " has started", 20).get("body").asText()).contains("You are now in 300L.");

        // Undo within 24 hours puts everyone back; starting again applies it again.
        JsonNode undone = ok(directorB.post("/api/v1/academic/promotions/" + promotionId + "/undo", Map.of("confirm", true)), 200);
        assertThat(undone.get("status").asText()).isEqualTo("UNDONE");
        assertThat(studentRecord("adeola").get("level").asInt()).isEqualTo(200);
        assertThat(studentRecord("tunde").get("status").asText()).isEqualTo("ACTIVE");
        assertThat(error(directorB.post("/api/v1/academic/promotions/" + promotionId + "/undo", Map.of("confirm", true)), 409)).isEqualTo("already_undone");
        JsonNode again = ok(directorB.post("/api/v1/academic/sessions/" + nextSessionId + "/start", Map.of("confirm", true)), 200);
        assertThat(again.get("result").asText()).isEqualTo("started");
        promotionId = again.at("/promotion/id").asText();
        assertThat(studentRecord("adeola").get("level").asInt()).isEqualTo(300);
        // After 24 hours the undo is refused.
        ok(directorB.post("/api/v1/dev/academic/promotions/" + promotionId + "/backdate", Map.of("hours", 25)), 200);
        assertThat(error(directorB.post("/api/v1/academic/promotions/" + promotionId + "/undo", Map.of("confirm", true)), 409)).isEqualTo("undo_expired");
        JsonNode applied = ok(directorB.get("/api/v1/academic/sessions/" + nextSessionId + "/promotion"), 200);
        assertThat(applied.at("/applied/status").asText()).isEqualTo("APPLIED");
        assertThat(applied.at("/applied/canUndo").asBoolean()).isFalse();
    }

    // ------------------------------------------------------------------ 5. the new session is live

    @Test
    @Order(5)
    void theNewSessionIsLive() {
        Map<String, String> statuses = new HashMap<>();
        for (JsonNode session : ok(ngoziB.get("/api/v1/academic/sessions"), 200).get("items")) {
            statuses.put(session.get("name").asText(), session.get("status").asText());
        }
        assertThat(statuses).containsEntry(nextName, "ACTIVE").containsEntry(sessionName, "ARCHIVED");
        assertThat(error(put(ngoziB, "/api/v1/academic/sessions/" + sessionId, Map.of("name", sessionName, "semesters", List.of())), 409)).isEqualTo("archived");

        // Tunde has graduated: he cannot register but keeps his statements.
        Browser tunde = students.get("tunde");
        assertThat(ok(tunde.get("/api/v1/registration/me"), 200).at("/blocked/code").asText()).isEqualTo("graduated");
        assertThat(error(tunde.post("/api/v1/registration/me/submit", Map.of("electiveIds", List.of(), "confirm", true)), 403)).isEqualTo("graduated");
        JsonNode card = ok(tunde.get("/api/v1/academic/me/semester-summary"), 200);
        assertThat(card.get("state").asText()).isEqualTo("GRADUATED");
        assertThat(card.at("/graduated/message").asText()).startsWith("Congratulations, Tunde");
        Browser.Res statement = tunde.get(card.at("/graduated/statementPath").asText());
        assertThat(statement.status()).isEqualTo(200);
        assertThat(statement.body()).startsWith("%PDF");

        // Adeola registers at 300L with STA 201 pinned as a carry-over.
        Browser adeola = students.get("adeola");
        JsonNode choice = ok(adeola.get("/api/v1/registration/me/courses"), 200);
        assertThat(choice.at("/semester/id").asText()).isEqualTo(nextFirst);
        assertThat(choice.at("/carryOvers/0/code").asText()).isEqualTo("STA 201");
        assertThat(choice.at("/carryOvers/0/locked").asBoolean()).isTrue();
        assertThat(choice.at("/compulsory/0/code").asText()).isEqualTo("CSC 301");
        fee("adeola", nextFirst, "PAID");
        JsonNode registered = register("adeola");
        List<String> codes = new ArrayList<>();
        for (JsonNode registeredCourse : registered.get("courses")) {
            codes.add(registeredCourse.get("code").asText() + " " + registeredCourse.get("kind").asText());
        }
        assertThat(codes).containsExactlyInAnyOrder("CSC 301 COMPULSORY", "STA 201 CARRY_OVER");
    }

    // ------------------------------------------------------------------ 6. another university's ids

    @Test
    @Order(6)
    void anotherUniversitysIdsAreRefused() {
        String otherSlug = "wes-b11x-" + run;
        String otherHost = otherSlug + "." + base;
        String otherAdmin = "admin@" + otherSlug + ".edu.ng";
        Map<String, Object> university = new LinkedHashMap<>();
        university.put("name", "Other University (" + otherSlug + ")");
        university.put("shortName", "Other ODeL");
        university.put("slug", otherSlug);
        university.put("googleDomain", otherSlug + ".edu.ng");
        university.put("firstAdmin", Map.of("fullName", "Other Admin", "email", otherAdmin));
        university.put("branding", Map.of("primaryColor", "#1A2368", "accentColor", "#C27808"));
        assertThat(chuka.post("/api/v1/platform/tenants", university).status()).isEqualTo(201);
        Browser other = staff(otherAdmin, otherHost);
        assertThat(other.get("/api/v1/academic/semesters/" + first + "/close-check").status()).isEqualTo(404);
        assertThat(other.post("/api/v1/academic/semesters/" + second + "/close", Map.of("confirm", true)).status()).isEqualTo(404);
        assertThat(other.get("/api/v1/academic/semesters/" + second + "/open").status()).isEqualTo(404);
        assertThat(other.get("/api/v1/academic/sessions/" + nextSessionId + "/copy-review").status()).isEqualTo(404);
        assertThat(other.get("/api/v1/academic/sessions/" + nextSessionId + "/promotion").status()).isEqualTo(404);
        assertThat(other.post("/api/v1/academic/promotions/" + promotionId + "/undo", Map.of("confirm", true)).status()).isEqualTo(404);
    }
}
