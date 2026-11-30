package com.odel.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.ByteArrayOutputStream;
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
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B8 assessments end-to-end (Build plan B8), through the api-gateway of a running stack with the dev profile. A fresh university with
 * Akure and Lagos centres; CSC 201 lectured by Dr Funmi Bello with Mr Dele Ojo facilitating the Akure group (Lagos has nobody);
 * Dr Musa Lawal lectures CSC 203; Prof. Kehinde Adeyemi is HOD; Prof. Kunle Adebayo is management. Adeola, Tunde, Grace, Femi and Dayo
 * study at Akure, Bola at Lagos; Kemi is a student who has not registered for CSC 201.
 *
 * Journey: Dr Bello builds the CSC 201 bank (multiple choice, true/false, fill-in, short answer) and Quiz 1 (20 minutes, 2 attempts,
 * open now, closes in two days) and Assignment 1 (rubric of 10 marks, due in two days, late work 10% off, 1 MB, PDF/DOCX/TXT). Adeola
 * takes the quiz: answers autosave, the connection drops and she resumes, a second tab is refused, she submits (objective answers marked
 * at once, the short answer waits); her second attempt runs out of time and is submitted; a third is refused. Tunde's attempt is
 * submitted by the timer job. Mr Ojo marks the short answers. Uploads: too large and wrong type refused, Adeola's receipt, uploading
 * again before the due date; Tunde copies Grace's essay and the originality check flags him with the matching passage. The due date
 * passes: Adeola cannot change her work, Bola hands in late, Femi asks for more time and gets it, Dayo never hands in. Mr Ojo marks his
 * group with the rubric (Bola's is not his), Dr Bello marks Lagos; release holds Tunde until he is cleared; a released mark is changed
 * with a reason. Weights that do not add up are refused; the gradebook shows the roll-up; the CA goes to the B6 score sheet as
 * "From assessments" and typing over it is refused. Another university's ids are not found; the HOD and management only read.
 *
 * Run: ODEL_E2E_GATEWAY=http://localhost:9300 mvn -pl e2e-tests test -Dtest=AssessmentsJourneyTest
 */
@EnabledIfEnvironmentVariable(named = "ODEL_E2E_GATEWAY", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AssessmentsJourneyTest {
    final String gw = System.getenv("ODEL_E2E_GATEWAY");
    final String base = Optional.ofNullable(System.getenv("ODEL_E2E_BASE_DOMAIN")).orElse("localhost:3000");
    final String console = Optional.ofNullable(System.getenv("ODEL_E2E_CONSOLE_HOST")).orElse("console." + base);
    final String run = Long.toString(System.currentTimeMillis() % 1_000_000, 36) + Integer.toString(new Random().nextInt(1296), 36);
    final String slug = "wes-asm-" + run, host = slug + "." + base, domain = "wes-asm-" + run + ".edu.ng";
    final String ngozi = "ngozi.adebayo@" + domain, bello = "funmi.bello@" + domain, ojo = "dele.ojo@" + domain, lawal = "musa.lawal@" + domain,
            hod = "kehinde.adeyemi@" + domain, adebayo = "kunle.adebayo@" + domain;
    final String studentMail = "students-asm-" + run + ".test";
    final Set<String> usedCodes = new HashSet<>();
    final ZoneId lagos = ZoneId.of("Africa/Lagos");
    final LocalDate today = LocalDate.now(lagos);
    final int firstYear = today.getMonthValue() >= 8 ? today.getYear() : today.getYear() - 1;
    final String sessionName = firstYear + "/" + (firstYear + 1);
    final HttpClient raw = HttpClient.newHttpClient();

    Browser chuka, ngoziB, belloB, ojoB, lawalB, hodB, managementB;
    final Map<String, Browser> students = new HashMap<>();
    final Map<String, String> course = new HashMap<>(), student = new HashMap<>(), email = new HashMap<>(), question = new HashMap<>();
    final Set<String> seenCodeMails = new HashSet<>();
    String semesterId, akure, lagosCentre, quizId, assignmentId;
    String adeolaAttempt, adeolaSubmission, tundeSubmission, bolaSubmission;

    // ------------------------------------------------------------------ helpers

    String code(String secret) {
        long now = Instant.now().getEpochSecond() / 30;
        for (long s = now - 1; s <= now + 1; s++) {
            String c = PlatformBaseJourneyTest.totp(secret, s);
            if (usedCodes.add(secret + c)) return c;
        }
        throw new IllegalStateException("No unused code in the window");
    }

    Browser staffAt(String email, String portal) {
        Browser b = new Browser(gw, portal);
        assertThat(b.googleSignIn(email)).startsWith("/auth/continue?next=");
        String secret = b.post("/api/v1/auth/mfa/setup", Map.of()).json().get("secret").asText();
        Browser.Res ok = b.post("/api/v1/auth/mfa/setup/confirm", Map.of("code", code(secret)));
        assertThat(ok.status()).as(ok.body()).isEqualTo(200);
        return b;
    }

    Browser staff(String email) {
        return staffAt(email, host);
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

    Browser activate(String matric, String mailTo) throws InterruptedException {
        Browser b = new Browser(gw, host);
        b.get("/api/v1/public/context");
        Browser.Res start = b.post("/api/v1/auth/student/activation/start", Map.of("login", matric));
        assertThat(start.status()).as(start.body()).isEqualTo(200);
        String activationId = start.json().get("activationId").asText();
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

    void addStudent(String key, String surname, String first, String matric, String centre, boolean register) throws InterruptedException {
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
        if (!register) return;
        ok(put(ngoziB, "/api/v1/dev/registration/fee-status", Map.of("studentId", id, "semesterId", semesterId, "status", "PAID")), 204);
        ok(b.post("/api/v1/registration/me/submit", Map.of("electiveIds", List.of(course.get("CSC 209"), course.get("MTH 211")), "confirm", true)), 201);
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

    void putBytes(String url, byte[] body, String type) throws Exception {
        HttpResponse<String> r = raw.send(HttpRequest.newBuilder(URI.create(gw + url)).header("X-Odel-Host", host)
                .header("Content-Type", type).PUT(HttpRequest.BodyPublishers.ofByteArray(body)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    }

    /** The upload as the browser does it: a link, the file straight to storage, then the submission with its receipt. */
    JsonNode handIn(String key, String fileName, byte[] body, String type) throws Exception {
        Browser b = students.get(key);
        JsonNode link = ok(b.post("/api/v1/assessments/me/" + assignmentId + "/upload-link", Map.of("fileName", fileName, "size", body.length)), 200);
        putBytes(link.get("url").asText(), body, type);
        return ok(b.post("/api/v1/assessments/me/" + assignmentId + "/submission", Map.of("key", link.get("key").asText(), "fileName", fileName)), 201);
    }

    String submissionOf(Browser b, String key) {
        JsonNode list = ok(b.get("/api/v1/assessments/" + assignmentId + "/submissions?filter=ALL&size=100"), 200);
        for (JsonNode row : list.get("items")) {
            if (row.at("/student/id").asText().equals(student.get(key))) return row.path("id").asText(null);
        }
        throw new IllegalStateException("no row for " + key);
    }

    /** The rubric's level ids for the marks wanted per line, e.g. [3, 3, 1, 1]. */
    List<Map<String, Object>> rubricChoice(JsonNode detail, double... marks) {
        List<Map<String, Object>> out = new ArrayList<>();
        int i = 0;
        for (JsonNode criterion : detail.get("rubric")) {
            String levelId = null;
            for (JsonNode level : criterion.get("levels")) {
                if (level.get("marks").asDouble() == marks[i]) levelId = level.get("id").asText();
            }
            assertThat(levelId).as("a level worth " + marks[i]).isNotNull();
            out.add(Map.of("criterionId", criterion.get("id").asText(), "levelId", levelId));
            i++;
        }
        return out;
    }

    JsonNode mark(Browser marker, String submissionId, String feedback, double... marks) {
        JsonNode detail = ok(marker.get("/api/v1/assessments/submissions/" + submissionId), 200);
        return ok(put(marker, "/api/v1/assessments/submissions/" + submissionId + "/mark",
                Map.of("criteria", rubricChoice(detail, marks), "feedback", feedback)), 200);
    }

    static byte[] docx(String text) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zip.write("<?xml version=\"1.0\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write(("<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p><w:r><w:t>"
                    + text + "</w:t></w:r></w:p></w:body></w:document>").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    static final String GRACE_ESSAY = "Deleting the last node of a singly linked list needs care. When the last node is deleted the tail pointer must "
            + "also be moved back to the node before it, otherwise the list keeps a reference to a node that no longer exists and every later "
            + "insert at the end is lost. My delete method walks from the head to the node before the tail, unlinks the tail and moves the tail "
            + "pointer, and I tested it with lists of one, two and five nodes.";
    static final String TUNDE_ESSAY = "My answer for the linked list assignment. " + GRACE_ESSAY.replace("My delete method", "The delete method");
    static final String ADEOLA_ESSAY = "A linked list stores each value in a node that points to the next one. To insert at the end I keep a tail "
            + "reference so the insert takes constant time. To delete the last node I walk to the second last node, set its next to null and "
            + "make it the new tail; deleting from a list with one node leaves both head and tail empty. I checked each case with small examples.";

    // ------------------------------------------------------------------ setup

    @BeforeAll
    void setUp() throws Exception {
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
        ngoziB = staff(ngozi);
        assertThat(ngoziB.get("/api/v1/assessments/courses").status()).as("assessment-service must be running (no session yet: 409)").isEqualTo(409);

        String faculty = created(ngoziB.post("/api/v1/academic/faculties", Map.of("name", "Faculty of Science", "code", "SCI")));
        String dept = created(ngoziB.post("/api/v1/academic/departments", Map.of("facultyId", faculty, "name", "Computer Science", "code", "CSC")));
        String programmeId = created(ngoziB.post("/api/v1/academic/programmes", Map.of("departmentId", dept, "name", "B.Sc. Computer Science", "code", "BSC-CSC-ODL",
                "degree", "B.Sc.", "durationYears", 4, "entryLevels", List.of(100, 200))));
        akure = created(ngoziB.post("/api/v1/academic/centres", Map.of("name", "Akure Study Centre", "code", "AKR", "address", "1 Oba Adesida Road", "state", "Ondo", "phone", "0803 412 7712")));
        lagosCentre = created(ngoziB.post("/api/v1/academic/centres", Map.of("name", "Lagos (Ikeja) Study Centre", "code", "LAG", "address", "2 Allen Avenue", "state", "Lagos", "phone", "0803 555 0142")));
        Object[][] catalogue = {
                {"CSC 201", "Data Structures", 3, "COMPULSORY"}, {"CSC 203", "Computer Architecture", 3, "COMPULSORY"},
                {"CSC 205", "Discrete Mathematics", 2, "COMPULSORY"}, {"GST 201", "Entrepreneurship", 2, "COMPULSORY"},
                {"CSC 209", "Web Technologies", 2, "ELECTIVE"}, {"MTH 211", "Linear Algebra I", 3, "ELECTIVE"}};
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

        String belloId = person("Dr Funmi Bello", bello, "LECTURER", "COURSE", course.get("CSC 201"));
        String ojoId = person("Mr Dele Ojo", ojo, "FACILITATOR", "COURSE", course.get("CSC 201"));
        String lawalId = person("Dr Musa Lawal", lawal, "LECTURER", "COURSE", course.get("CSC 203"));
        person("Prof. Kehinde Adeyemi", hod, "HOD", "DEPARTMENT", dept);
        person("Prof. Kunle Adebayo", adebayo, "MANAGEMENT", "UNIVERSITY", null);
        ok(put(ngoziB, "/api/v1/academic/staffing/courses/" + course.get("CSC 201"), Map.of("lecturerId", belloId,
                "facilitators", List.of(Map.of("centreId", akure, "userId", ojoId)), "notify", false)), 200);
        ok(put(ngoziB, "/api/v1/academic/staffing/courses/" + course.get("CSC 203"), Map.of("lecturerId", lawalId, "notify", false)), 200);
        belloB = staff(bello);
        ojoB = staff(ojo);
        lawalB = staff(lawal);
        hodB = staff(hod);
        managementB = staff(adebayo);

        addStudent("adeola", "Okafor", "Adeola", "WU/ODL/24/0153", "AKR", true);
        addStudent("tunde", "Ajayi", "Tunde", "WU/ODL/24/0166", "AKR", true);
        addStudent("grace", "Eze", "Grace", "WU/ODL/24/0171", "AKR", true);
        addStudent("femi", "Ola", "Femi", "WU/ODL/24/0182", "AKR", true);
        addStudent("dayo", "Ige", "Dayo", "WU/ODL/24/0058", "AKR", true);
        addStudent("bola", "Ojo", "Bola", "WU/ODL/24/0190", "LAG", true);
        addStudent("kemi", "Ade", "Kemi", "WU/ODL/24/0301", "AKR", false);
    }

    // ------------------------------------------------------------------ 1. Dr Bello's question bank and Quiz 1 (AB-01 … AB-04b)

    @Test
    @Order(1)
    void drBelloBuildsTheBankAndPublishesQuizOne() {
        String c = course.get("CSC 201");
        JsonNode mine = ok(belloB.get("/api/v1/assessments/courses"), 200);
        assertThat(mine.get("items")).hasSize(1);
        assertThat(mine.at("/items/0/code").asText()).isEqualTo("CSC 201");
        assertThat(mine.at("/items/0/myRole").asText()).isEqualTo("LECTURER");

        // Who may build: not the facilitator, not management, not another course's lecturer.
        Map<String, Object> mcq = Map.of("type", "MCQ", "text", "Which structure gives O(1) access by index?",
                "options", List.of("Array", "Linked list", "Stack", "Queue"), "answer", "0", "marks", 1, "topic", "Arrays");
        assertThat(error(ojoB.post("/api/v1/assessments/courses/" + c + "/questions", mcq), 403)).isEqualTo("lecturer_only");
        assertThat(error(managementB.post("/api/v1/assessments/courses/" + c + "/questions", mcq), 403)).isEqualTo("read_only");
        assertThat(error(lawalB.post("/api/v1/assessments/courses/" + c + "/questions", mcq), 403)).isEqualTo("not_your_course");
        // A multiple-choice question with no right answer is refused field by field.
        Browser.Res noAnswer = belloB.post("/api/v1/assessments/courses/" + c + "/questions", Map.of("type", "MCQ", "text", "Pick one",
                "options", List.of("A", "B")));
        assertThat(error(noAnswer, 400)).isEqualTo("invalid");
        assertThat(noAnswer.json().at("/fields/answer").asText()).isEqualTo("Mark the right option.");

        question.put("mcq", created(belloB.post("/api/v1/assessments/courses/" + c + "/questions", mcq)));
        question.put("tf", created(belloB.post("/api/v1/assessments/courses/" + c + "/questions", Map.of("type", "TRUE_FALSE",
                "text", "A stack is first in, first out.", "answer", "false", "marks", 1, "topic", "Stacks"))));
        question.put("fill", created(belloB.post("/api/v1/assessments/courses/" + c + "/questions", Map.of("type", "FILL_IN",
                "text", "A structure of nodes each pointing to the next is a ____.", "acceptedAnswers", List.of("linked list", "singly linked list"),
                "marks", 1, "topic", "Lists"))));
        question.put("short", created(belloB.post("/api/v1/assessments/courses/" + c + "/questions", Map.of("type", "SHORT_ANSWER",
                "text", "Explain why recursion uses a stack.", "modelAnswer", "Each call is pushed and popped in last-in-first-out order.",
                "marks", 2, "topic", "Stacks"))));
        JsonNode bank = ok(belloB.get("/api/v1/assessments/courses/" + c + "/questions?q=stack"), 200);
        assertThat(bank.get("total").asInt()).as("live search").isEqualTo(2);

        Instant opens = Instant.now().minus(Duration.ofMinutes(5));
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("title", "Quiz 1 · Arrays");
        settings.put("instructions", "Answer every question. Your answers save as you go.");
        settings.put("opensAt", opens.toString());
        settings.put("closesAt", opens.plus(Duration.ofDays(2)).toString());
        settings.put("timeLimitMinutes", 20);
        settings.put("attemptLimit", 2);
        settings.put("showResults", "AFTER_SUBMIT");
        quizId = created(belloB.post("/api/v1/assessments/courses/" + c + "/quizzes", settings));
        Browser.Res empty = belloB.post("/api/v1/assessments/" + quizId + "/publish", Map.of());
        assertThat(error(empty, 409)).isEqualTo("cannot_publish");
        assertThat(empty.json().at("/problems/0").asText()).isEqualTo("Add at least one question.");
        JsonNode quiz = ok(put(belloB, "/api/v1/assessments/" + quizId + "/questions", Map.of("questionIds",
                List.of(question.get("mcq"), question.get("tf"), question.get("fill"), question.get("short")))), 200);
        assertThat(quiz.get("totalMarks").asDouble()).isEqualTo(5.0);
        assertThat(quiz.at("/quiz/questions")).hasSize(4);
        JsonNode published = ok(belloB.post("/api/v1/assessments/" + quizId + "/publish", Map.of()), 200);
        assertThat(published.get("state").asText()).isEqualTo("OPEN");
        assertThat(published.get("stateLabel").asText()).startsWith("Open · closes ");
    }

    // ------------------------------------------------------------------ 2. Assignment 1 with a rubric and late rule (AB-05, AB-05b, AB-05c)

    @Test
    @Order(2)
    void drBelloSetsAssignmentOneWithARubric() {
        Instant opens = Instant.now().minus(Duration.ofMinutes(5));
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("title", "Assignment 1 · Linked lists");
        settings.put("instructions", "Write and test a delete-last method. Upload a PDF, DOCX or TXT file.");
        settings.put("opensAt", opens.toString());
        settings.put("closesAt", opens.plus(Duration.ofDays(2)).toString());
        settings.put("lateRule", "ACCEPT");
        settings.put("latePenaltyPercent", 10);
        settings.put("maxFileMb", 1);
        settings.put("allowedTypes", List.of("pdf", "docx", "txt"));
        settings.put("rubric", List.of(
                Map.of("title", "Correct deletion", "levels", List.of(Map.of("label", "Full", "marks", 4), Map.of("label", "Partly", "marks", 3), Map.of("label", "Missing", "marks", 0))),
                Map.of("title", "Tail kept right", "levels", List.of(Map.of("label", "Full", "marks", 3), Map.of("label", "Partly", "marks", 2), Map.of("label", "Missing", "marks", 0))),
                Map.of("title", "Explained clearly", "levels", List.of(Map.of("label", "Clear", "marks", 2), Map.of("label", "Some", "marks", 1), Map.of("label", "None", "marks", 0))),
                Map.of("title", "Tested with examples", "levels", List.of(Map.of("label", "Yes", "marks", 1), Map.of("label", "No", "marks", 0)))));
        assignmentId = created(belloB.post("/api/v1/assessments/courses/" + course.get("CSC 201") + "/assignments", settings));
        JsonNode assignment = ok(belloB.post("/api/v1/assessments/" + assignmentId + "/publish", Map.of()), 200);
        assertThat(assignment.get("totalMarks").asDouble()).isEqualTo(10.0);
        assertThat(assignment.at("/assignment/rubric")).hasSize(4);
        // AB-05c: Akure is Mr Ojo's group; Lagos has no facilitator.
        Map<String, String> facilitators = new HashMap<>();
        for (JsonNode group : assignment.at("/assignment/groups")) facilitators.put(group.get("centreName").asText(), group.at("/facilitator/name").asText(""));
        assertThat(facilitators).containsEntry("Akure Study Centre", "Mr Dele Ojo").containsEntry("Lagos (Ikeja) Study Centre", "");
        assertThat(assignment.at("/assignment/groupsWithoutFacilitator/0").asText()).isEqualTo("Lagos (Ikeja) Study Centre");

        JsonNode view = ok(belloB.get("/api/v1/assessments/courses/" + course.get("CSC 201")), 200);
        assertThat(view.get("items")).hasSize(2);
        assertThat(view.get("caTotal").asInt()).isEqualTo(30);
    }

    // ------------------------------------------------------------------ 3. Adeola takes the quiz (AS-01 … AS-07, E-35 … E-39)

    @Test
    @Order(3)
    void adeolaTakesTheQuizResumesAfterADropAndRunsOutOfTimeOnHerSecondAttempt() throws Exception {
        Browser adeola = students.get("adeola");
        JsonNode list = ok(adeola.get("/api/v1/assessments/me"), 200);
        assertThat(list.at("/counts/todo").asInt()).isEqualTo(2);
        JsonNode intro = ok(adeola.get("/api/v1/assessments/me/" + quizId), 200);
        assertThat(intro.at("/quiz/canStart").asBoolean()).isTrue();
        assertThat(intro.at("/quiz/attemptLimit").asInt()).isEqualTo(2);

        Browser.Res started = adeola.post("/api/v1/assessments/me/" + quizId + "/attempts", Map.of());
        JsonNode attempt = ok(started, 201);
        adeolaAttempt = attempt.get("attemptId").asText();
        String token = attempt.get("token").asText();
        assertThat(attempt.get("secondsLeft").asLong()).isBetween(1100L, 1200L);
        assertThat(attempt.get("questions")).hasSize(4);
        assertThat(attempt.toString()).as("the right answers never reach the browser").doesNotContain("acceptedAnswers").doesNotContain("modelAnswer");
        String answers = "/api/v1/assessments/me/attempts/" + adeolaAttempt + "/answers/";
        ok(put(adeola, answers + question.get("mcq"), Map.of("token", token, "answer", "0")), 200);
        ok(put(adeola, answers + question.get("tf"), Map.of("token", token, "answer", "false")), 200);

        // The connection drops; she opens the quiz again and resumes the same attempt with both answers saved.
        JsonNode resumed = ok(adeola.post("/api/v1/assessments/me/" + quizId + "/attempts", Map.of()), 200);
        assertThat(resumed.get("attemptId").asText()).isEqualTo(adeolaAttempt);
        assertThat(resumed.get("resumed").asBoolean()).isTrue();
        assertThat(resumed.at("/answers/" + question.get("mcq")).asText()).isEqualTo("0");
        assertThat(resumed.at("/answers/" + question.get("tf")).asText()).isEqualTo("false");
        String newToken = resumed.get("token").asText();
        // The old tab (the other device) can no longer save.
        assertThat(error(put(adeola, answers + question.get("fill"), Map.of("token", token, "answer", "linked list")), 409)).isEqualTo("attempt_moved");
        ok(put(adeola, answers + question.get("fill"), Map.of("token", newToken, "answer", "Linked  List")), 200);
        ok(put(adeola, answers + question.get("short"), Map.of("token", newToken, "answer", "Each call is pushed on the call stack and popped when it returns.")), 200);
        JsonNode result = ok(adeola.post("/api/v1/assessments/me/attempts/" + adeolaAttempt + "/submit", Map.of("token", newToken)), 200);
        assertThat(result.get("status").asText()).isEqualTo("SUBMITTED");
        assertThat(result.get("score").asDouble()).as("MCQ, true/false and fill-in marked at once").isEqualTo(3.0);
        assertThat(result.get("toMark").asInt()).as("the short answer waits for a marker").isEqualTo(1);
        assertThat(result.at("/questions/2/right").asBoolean()).as("fill-in ignores case and spaces").isTrue();

        // Attempt 2: time runs out mid-quiz; the next save submits it.
        JsonNode second = ok(adeola.post("/api/v1/assessments/me/" + quizId + "/attempts", Map.of()), 201);
        assertThat(second.get("number").asInt()).isEqualTo(2);
        String secondId = second.get("attemptId").asText();
        ok(put(adeola, "/api/v1/assessments/me/attempts/" + secondId + "/answers/" + question.get("mcq"), Map.of("token", second.get("token").asText(), "answer", "3")), 200);
        ok(adeola.post("/api/v1/dev/assessments/attempts/" + secondId + "/shift", Map.of("minutes", -30)), 200);
        Browser.Res late = put(adeola, "/api/v1/assessments/me/attempts/" + secondId + "/answers/" + question.get("tf"), Map.of("token", second.get("token").asText(), "answer", "false"));
        assertThat(error(late, 409)).isEqualTo("time_up");
        JsonNode timedOut = ok(adeola.get("/api/v1/assessments/me/attempts/" + secondId), 200);
        assertThat(timedOut.get("status").asText()).isEqualTo("SUBMITTED");
        assertThat(timedOut.get("autoSubmitted").asBoolean()).isTrue();
        assertThat(timedOut.get("score").asDouble()).isEqualTo(0.0);
        assertThat(error(adeola.post("/api/v1/assessments/me/" + quizId + "/attempts", Map.of()), 409)).isEqualTo("no_attempts_left");

        // Tunde starts, answers one question and closes the laptop: the timer job submits his attempt.
        Browser tunde = students.get("tunde");
        JsonNode his = ok(tunde.post("/api/v1/assessments/me/" + quizId + "/attempts", Map.of()), 201);
        ok(put(tunde, "/api/v1/assessments/me/attempts/" + his.get("attemptId").asText() + "/answers/" + question.get("mcq"),
                Map.of("token", his.get("token").asText(), "answer", "0")), 200);
        ok(tunde.post("/api/v1/dev/assessments/attempts/" + his.get("attemptId").asText() + "/shift", Map.of("minutes", -30)), 200);
        JsonNode ran = ok(belloB.post("/api/v1/dev/assessments/jobs/run", Map.of()), 200);
        assertThat(ran.get("autoSubmitted").asInt()).isGreaterThanOrEqualTo(1);
        JsonNode tundeResult = ok(tunde.get("/api/v1/assessments/me/attempts/" + his.get("attemptId").asText()), 200);
        assertThat(tundeResult.get("autoSubmitted").asBoolean()).isTrue();
        assertThat(tundeResult.get("score").asDouble()).isEqualTo(1.0);

        // A student not registered for CSC 201, and staff, cannot take it.
        assertThat(error(students.get("kemi").get("/api/v1/assessments/me/" + quizId), 403)).isEqualTo("not_registered");
        assertThat(error(students.get("kemi").post("/api/v1/assessments/me/" + quizId + "/attempts", Map.of()), 403)).isEqualTo("not_registered");
        assertThat(belloB.post("/api/v1/assessments/me/" + quizId + "/attempts", Map.of()).status()).isEqualTo(403);
        // Another student's attempt is not hers.
        assertThat(tunde.get("/api/v1/assessments/me/attempts/" + adeolaAttempt).status()).isEqualTo(404);
    }

    // ------------------------------------------------------------------ 4. Short answers marked by hand (AB-07, AB-07a, MK-05, MK-05b)

    @Test
    @Order(4)
    void mrOjoMarksTheShortAnswersAndDrBelloSeesTheResults() {
        JsonNode toMark = ok(ojoB.get("/api/v1/assessments/" + quizId + "/short-answers?marked=false"), 200);
        assertThat(toMark.get("total").asInt()).as("Tunde left it blank: scored 0 automatically").isEqualTo(1);
        assertThat(toMark.at("/items/0/student/fullName").asText()).isEqualTo("Adeola Okafor");
        assertThat(toMark.at("/items/0/modelAnswer").asText()).contains("last-in-first-out");
        assertThat(error(belloB.post("/api/v1/assessments/" + quizId + "/short-answers/complete", Map.of()), 409)).isEqualTo("still_to_mark");
        Browser.Res tooMany = put(ojoB, "/api/v1/assessments/attempts/" + adeolaAttempt + "/answers/" + question.get("short") + "/mark", Map.of("marks", 3));
        assertThat(error(tooMany, 400)).isEqualTo("invalid");
        ok(put(ojoB, "/api/v1/assessments/attempts/" + adeolaAttempt + "/answers/" + question.get("short") + "/mark",
                Map.of("marks", 2, "feedback", "Clear and correct.")), 200);
        JsonNode done = ok(belloB.post("/api/v1/assessments/" + quizId + "/short-answers/complete", Map.of()), 200);
        assertThat(done.get("toldStudents").asInt()).isEqualTo(2);

        JsonNode byStudent = ok(belloB.get("/api/v1/assessments/" + quizId + "/attempts?size=50"), 200);
        Map<String, JsonNode> rows = new HashMap<>();
        for (JsonNode row : byStudent.get("items")) rows.put(row.at("/student/fullName").asText(), row);
        assertThat(rows.get("Adeola Okafor").get("bestScore").asDouble()).isEqualTo(5.0);
        assertThat(rows.get("Adeola Okafor").get("attemptsUsed").asInt()).isEqualTo(2);
        assertThat(rows.get("Grace Eze").get("status").asText()).isEqualTo("NOT_ATTEMPTED");
        assertThat(byStudent.at("/summary/attempted").asInt()).isEqualTo(2);
        // A facilitator sees his own centre only: no Lagos student.
        JsonNode ojoView = ok(ojoB.get("/api/v1/assessments/" + quizId + "/attempts?size=50"), 200);
        assertThat(ojoView.toString()).doesNotContain("Bola Ojo");
        JsonNode stats = ok(belloB.get("/api/v1/assessments/" + quizId + "/questions/stats"), 200);
        assertThat(stats.at("/items/0/percentRight").asInt()).as("MCQ: Adeola and Tunde right, Adeola's second attempt wrong").isEqualTo(67);
        assertThat(stats.at("/items/0/mostChosenWrong").asText()).isEqualTo("Option D: Queue");
    }

    // ------------------------------------------------------------------ 5. Uploads and the originality check (AS-09 … AS-12, MK-03)

    @Test
    @Order(5)
    void studentsUploadAndTheOriginalityCheckFlagsTunde() throws Exception {
        Browser adeola = students.get("adeola");
        Browser.Res big = adeola.post("/api/v1/assessments/me/" + assignmentId + "/upload-link", Map.of("fileName", "essay.pdf", "size", 2 * 1024 * 1024));
        assertThat(error(big, 400)).isEqualTo("file_too_large");
        assertThat(big.json().get("message").asText()).isEqualTo("Your file is 2 MB; the limit is 1 MB. Save it smaller (for example as PDF) and try again.");
        Browser.Res wrong = adeola.post("/api/v1/assessments/me/" + assignmentId + "/upload-link", Map.of("fileName", "essay.exe", "size", 100));
        assertThat(error(wrong, 400)).isEqualTo("wrong_type");

        JsonNode first = handIn("adeola", "adeola-draft.txt", "A first draft.".getBytes(StandardCharsets.UTF_8), "text/plain");
        assertThat(first.get("receiptCode").asText()).matches("RC-[A-Z2-9]{6}");
        assertThat(first.get("version").asInt()).isEqualTo(1);
        JsonNode receipt = handIn("adeola", "adeola-linked-lists.txt", ADEOLA_ESSAY.getBytes(StandardCharsets.UTF_8), "text/plain");
        assertThat(receipt.get("version").asInt()).as("uploading again before the due date replaces it").isEqualTo(2);
        assertThat(receipt.get("late").asBoolean()).isFalse();
        assertThat(email(email.get("adeola"), "Received: CSC 201", 30)).as("receipt emailed").isNotNull();
        handIn("grace", "grace.docx", docx(GRACE_ESSAY), "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        handIn("tunde", "tunde.txt", TUNDE_ESSAY.getBytes(StandardCharsets.UTF_8), "text/plain");
        assertThat(error(students.get("kemi").post("/api/v1/assessments/me/" + assignmentId + "/upload-link", Map.of("fileName", "a.txt", "size", 10)), 403))
                .isEqualTo("not_registered");

        ok(belloB.post("/api/v1/dev/assessments/jobs/run", Map.of()), 200);
        tundeSubmission = submissionOf(belloB, "tunde");
        adeolaSubmission = submissionOf(belloB, "adeola");
        JsonNode report = ok(belloB.get("/api/v1/assessments/submissions/" + tundeSubmission + "/originality"), 200);
        assertThat(report.get("status").asText()).isEqualTo("DONE");
        assertThat(report.get("similarityPercent").asInt()).isGreaterThanOrEqualTo(70);
        assertThat(report.get("flagged").asBoolean()).isTrue();
        assertThat(report.at("/sources/0/label").asText()).isEqualTo("Grace Eze · Akure Study Centre · this assignment");
        assertThat(report.at("/passages/0/text").asText()).contains("the tail pointer must also be moved back");
        JsonNode adeolaReport = ok(belloB.get("/api/v1/assessments/submissions/" + adeolaSubmission + "/originality"), 200);
        assertThat(adeolaReport.get("similarityPercent").asInt()).isLessThan(30);
        assertThat(adeolaReport.get("flagged").asBoolean()).isFalse();
        // The report is for staff only.
        assertThat(adeola.get("/api/v1/assessments/submissions/" + adeolaSubmission + "/originality").status()).isEqualTo(403);
        JsonNode onHold = ok(belloB.get("/api/v1/assessments/courses/" + course.get("CSC 201") + "/on-hold"), 200);
        assertThat(onHold.get("items")).hasSize(1);
        assertThat(onHold.at("/items/0/student/fullName").asText()).isEqualTo("Tunde Ajayi");
    }

    // ------------------------------------------------------------------ 6. The due date passes: late, closed, more time (E-40 … E-46, MK-04)

    @Test
    @Order(6)
    void theDueDatePassesBolaIsLateAndFemiGetsMoreTime() throws Exception {
        ok(belloB.post("/api/v1/dev/assessments/" + assignmentId + "/shift", Map.of("minutes", -3 * 24 * 60)), 200);
        Browser.Res change = students.get("adeola").post("/api/v1/assessments/me/" + assignmentId + "/upload-link", Map.of("fileName", "again.txt", "size", 10));
        assertThat(error(change, 409)).isEqualTo("closed");
        assertThat(change.json().get("message").asText()).contains("has passed, so your work can no longer change");

        JsonNode bola = handIn("bola", "bola.docx", docx("Linked lists in my own words. The delete method updates head and tail and frees the old node. "
                + "I tested an empty list, a list of one node and a list of three nodes and every case behaved."), "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        assertThat(bola.get("late").asBoolean()).as("late work is accepted with a late flag").isTrue();

        // Femi asks for more time; Dr Bello approves another date (a date too far away is refused first).
        Browser femi = students.get("femi");
        ok(femi.post("/api/v1/assessments/me/" + assignmentId + "/extension-request", Map.of("reason", "I had malaria from Saturday to Tuesday; clinic note attached.",
                "askedFor", today.plusDays(2).toString())), 201);
        assertThat(error(femi.post("/api/v1/assessments/me/" + assignmentId + "/extension-request", Map.of("reason", "again", "askedFor", today.plusDays(2).toString())), 409))
                .isEqualTo("already_asked");
        assertThat(email(bello, "asks for more time", 30)).as("the lecturer is told").isNotNull();
        JsonNode requests = ok(belloB.get("/api/v1/assessments/" + assignmentId + "/extensions"), 200);
        String requestId = requests.at("/items/0/id").asText();
        assertThat(error(ojoB.send("PUT", "/api/v1/assessments/extensions/" + requestId, Map.of("decision", "APPROVE"), "application/json"), 403)).isEqualTo("lecturer_only");
        Instant tooFar = today.plusDays(9).atTime(12, 0).atZone(lagos).toInstant();
        assertThat(error(put(belloB, "/api/v1/assessments/extensions/" + requestId, Map.of("decision", "APPROVE_OTHER_DATE", "newDueAt", tooFar.toString())), 400))
                .isEqualTo("too_late");
        Instant newDue = today.plusDays(3).atTime(23, 59).atZone(lagos).toInstant();
        JsonNode approved = ok(put(belloB, "/api/v1/assessments/extensions/" + requestId, Map.of("decision", "APPROVE_OTHER_DATE", "newDueAt", newDue.toString(),
                "note", "Get well soon.")), 200);
        assertThat(approved.get("status").asText()).isEqualTo("APPROVED");
        JsonNode femiView = ok(femi.get("/api/v1/assessments/me/" + assignmentId), 200);
        assertThat(Instant.parse(femiView.at("/assignment/dueAt").asText())).isEqualTo(newDue);
        JsonNode femiReceipt = handIn("femi", "femi.txt", ("Femi's answer: keep a tail pointer, walk to the node before it, unlink, move the tail. "
                + "Tested on lists of one and four nodes.").getBytes(StandardCharsets.UTF_8), "text/plain");
        assertThat(femiReceipt.get("late").asBoolean()).as("within his extension: not late").isFalse();
        // Dayo never hands in.
        JsonNode dayo = ok(students.get("dayo").get("/api/v1/assessments/me/" + assignmentId), 200);
        assertThat(dayo.at("/assignment/canSubmit").asBoolean()).as("late work still accepted for a week").isTrue();
    }

    // ------------------------------------------------------------------ 7. Marking with the rubric, release, remark (MK-00 … MK-08b)

    @Test
    @Order(7)
    void markersMarkTheirGroupsAndDrBelloReleasesTheMarks() throws Exception {
        JsonNode mine = ok(ojoB.get("/api/v1/assessments/marking"), 200);
        assertThat(mine.get("items")).hasSize(1);
        assertThat(mine.at("/items/0/centreName").asText()).isEqualTo("Akure Study Centre");
        assertThat(mine.at("/items/0/toMark").asInt()).isEqualTo(4);
        JsonNode notMarked = ok(ojoB.get("/api/v1/assessments/" + assignmentId + "/submissions?filter=NOT_MARKED"), 200);
        assertThat(notMarked.get("total").asInt()).as("Akure only: Adeola, Grace, Tunde, Femi").isEqualTo(4);
        JsonNode flagged = ok(belloB.get("/api/v1/assessments/" + assignmentId + "/submissions?filter=FLAGGED"), 200);
        assertThat(flagged.get("total").asInt()).isEqualTo(1);
        JsonNode lateOnes = ok(belloB.get("/api/v1/assessments/" + assignmentId + "/submissions?filter=LATE"), 200);
        assertThat(lateOnes.at("/items/0/student/fullName").asText()).isEqualTo("Bola Ojo");
        JsonNode missing = ok(belloB.get("/api/v1/assessments/" + assignmentId + "/submissions?filter=NOT_SUBMITTED"), 200);
        assertThat(missing.at("/items/0/student/fullName").asText()).isEqualTo("Dayo Ige");

        JsonNode adeola = mark(ojoB, adeolaSubmission, "Good work. The tail is not updated when you delete the last node.", 3, 3, 1, 1);
        assertThat(adeola.get("finalMark").asDouble()).isEqualTo(8.0);
        mark(ojoB, submissionOf(ojoB, "grace"), "Clear and well tested.", 4, 3, 2, 1);
        mark(ojoB, tundeSubmission, "Mostly correct.", 3, 2, 1, 1);
        mark(ojoB, submissionOf(ojoB, "femi"), "Brief but right.", 3, 2, 1, 1);
        bolaSubmission = submissionOf(belloB, "bola");
        JsonNode bolaDetail = ok(belloB.get("/api/v1/assessments/submissions/" + bolaSubmission), 200);
        assertThat(error(put(ojoB, "/api/v1/assessments/submissions/" + bolaSubmission + "/mark", Map.of("criteria", rubricChoice(bolaDetail, 4, 2, 1, 1))), 403))
                .isEqualTo("not_your_group");
        assertThat(error(ojoB.get("/api/v1/assessments/submissions/" + bolaSubmission), 403)).isEqualTo("not_your_group");
        JsonNode bola = mark(belloB, bolaSubmission, "Handed in one day late, so 1 mark comes off.", 4, 2, 1, 1);
        assertThat(bola.get("mark").asDouble()).isEqualTo(8.0);
        assertThat(bola.get("penalty").asDouble()).isEqualTo(1.0);
        assertThat(bola.get("finalMark").asDouble()).as("8 − 1 late = 7").isEqualTo(7.0);
        JsonNode groups = ok(belloB.get("/api/v1/assessments/" + assignmentId + "/groups"), 200);
        assertThat(groups.at("/items/0/centreName").asText()).isEqualTo("Akure Study Centre");
        assertThat(groups.at("/items/0/marked").asInt()).isEqualTo(4);

        // Release: Tunde waits on hold; the facilitator cannot release.
        assertThat(error(ojoB.post("/api/v1/assessments/" + assignmentId + "/release", Map.of("confirm", true)), 403)).isEqualTo("lecturer_only");
        JsonNode preview = ok(belloB.post("/api/v1/assessments/" + assignmentId + "/release", Map.of("confirm", false)), 200);
        assertThat(preview.get("willRelease").asInt()).isEqualTo(4);
        assertThat(preview.get("onHold").asInt()).isEqualTo(1);
        JsonNode released = ok(belloB.post("/api/v1/assessments/" + assignmentId + "/release", Map.of("confirm", true)), 200);
        assertThat(released.get("released").asInt()).isEqualTo(4);
        assertThat(email(email.get("adeola"), "Your mark for CSC 201", 30)).isNotNull();
        JsonNode adeolaFeedback = ok(students.get("adeola").get("/api/v1/assessments/me/" + assignmentId), 200);
        assertThat(adeolaFeedback.at("/assignment/submission/finalMark").asDouble()).isEqualTo(8.0);
        assertThat(adeolaFeedback.at("/assignment/submission/feedback").asText()).contains("tail is not updated");
        assertThat(adeolaFeedback.at("/assignment/submission/criteria/0/level").asText()).isEqualTo("Partly");
        JsonNode tundeView = ok(students.get("tunde").get("/api/v1/assessments/me/" + assignmentId), 200);
        assertThat(tundeView.at("/assignment/submission/finalMark").isMissingNode()).as("on hold: not released").isTrue();

        // Dr Bello clears Tunde after reading his reply; his mark goes out with the next release.
        assertThat(error(ojoB.send("PUT", "/api/v1/assessments/submissions/" + tundeSubmission + "/originality", Map.of("decision", "CLEAR"), "application/json"), 403))
                .isEqualTo("lecturer_only");
        ok(put(belloB, "/api/v1/assessments/submissions/" + tundeSubmission + "/originality", Map.of("decision", "CLEAR",
                "note", "Revised together from the same notes; marked as his own work after his reply.")), 200);
        assertThat(ok(belloB.post("/api/v1/assessments/" + assignmentId + "/release", Map.of("confirm", true)), 200).get("released").asInt()).isEqualTo(1);

        // A released mark changes only with a reason (audited, the student told).
        Browser.Res noReason = put(ojoB, "/api/v1/assessments/submissions/" + adeolaSubmission + "/mark",
                Map.of("criteria", rubricChoice(ok(ojoB.get("/api/v1/assessments/submissions/" + adeolaSubmission), 200), 4, 3, 1, 1)));
        assertThat(error(noReason, 400)).isEqualTo("reason_needed");
        JsonNode remarked = ok(put(ojoB, "/api/v1/assessments/submissions/" + adeolaSubmission + "/mark", Map.of(
                "criteria", rubricChoice(ok(ojoB.get("/api/v1/assessments/submissions/" + adeolaSubmission), 200), 4, 3, 1, 1),
                "feedback", "Good work. Deletion is fully correct.", "reason", "Re-read: the deletion handles every case.")), 200);
        assertThat(remarked.get("finalMark").asDouble()).isEqualTo(9.0);
        assertThat(email(email.get("adeola"), "has changed", 30)).isNotNull();
        JsonNode audit = ok(ngoziB.get("/api/v1/audit?action=ASSESSMENT_REMARKED"), 200);
        assertThat(audit.toString()).contains("8 → 9");
    }

    // ------------------------------------------------------------------ 7b. Dayo misses the assignment; a quiz attempt for one student (AB-07b)

    @Test
    @Order(8)
    void missedWorkCountsZeroOnceClosedAndAnotherAttemptCanBeGiven() {
        ok(belloB.post("/api/v1/assessments/" + assignmentId + "/close", Map.of()), 200);
        JsonNode dayo = ok(students.get("dayo").get("/api/v1/assessments/me"), 200);
        String status = null;
        for (JsonNode item : dayo.get("items")) if (item.get("id").asText().equals(assignmentId)) status = item.get("myStatus").asText();
        assertThat(status).isEqualTo("CLOSED_MISSED");

        // Grace never took Quiz 1: Dr Bello gives her an attempt until tomorrow.
        Instant until = Instant.now().plus(Duration.ofDays(1));
        JsonNode given = ok(belloB.post("/api/v1/assessments/" + quizId + "/extra-attempts", Map.of("studentId", student.get("grace"),
                "reason", "Power cut at the centre during her slot.", "closesAt", until.toString())), 201);
        assertThat(given.get("attemptLimit").asInt()).isEqualTo(3);
    }

    // ------------------------------------------------------------------ 8. Weights and the gradebook (AB-06, AB-06b, MK-06)

    @Test
    @Order(9)
    void weightsMustAddUpAndTheGradebookRollsUp() throws Exception {
        String c = course.get("CSC 201");
        Browser.Res over = put(belloB, "/api/v1/assessments/courses/" + c + "/weights", Map.of("items", List.of(
                Map.of("assessmentId", quizId, "weight", 10), Map.of("assessmentId", assignmentId, "weight", 25))));
        assertThat(error(over, 400)).isEqualTo("weights_do_not_add_up");
        assertThat(over.json().get("message").asText()).isEqualTo("The weights add up to 35, but coursework is out of 30. Lower one of them by 5.");
        assertThat(error(put(hodB, "/api/v1/assessments/courses/" + c + "/weights", Map.of("items", List.of())), 403)).isEqualTo("read_only");
        JsonNode set = ok(put(belloB, "/api/v1/assessments/courses/" + c + "/weights", Map.of("items", List.of(
                Map.of("assessmentId", quizId, "weight", 10), Map.of("assessmentId", assignmentId, "weight", 20)))), 200);
        assertThat(set.get("weightsOk").asBoolean()).isTrue();

        JsonNode book = ok(belloB.get("/api/v1/assessments/courses/" + c + "/gradebook?size=50"), 200);
        assertThat(book.get("weightsOk").asBoolean()).isTrue();
        assertThat(book.get("total").asInt()).isEqualTo(6);
        Map<String, JsonNode> rows = new HashMap<>();
        for (JsonNode row : book.get("items")) rows.put(row.at("/student/fullName").asText(), row);
        // Adeola: quiz 5/5 of 10 = 10, assignment 9/10 of 20 = 18 → 28.
        assertThat(rows.get("Adeola Okafor").get("ca").asDouble()).isEqualTo(28.0);
        // Bola: no quiz (closed? still open: counts 0 for now), assignment 7/10 of 20 = 14.
        assertThat(rows.get("Bola Ojo").get("ca").asDouble()).isEqualTo(14.0);
        String dayoTag = null;
        for (JsonNode cell : rows.get("Dayo Ige").get("cells")) {
            if (cell.get("assessmentId").asText().equals(assignmentId)) dayoTag = cell.path("tag").asText();
        }
        assertThat(dayoTag).isEqualTo("Not submitted");
        assertThat(rows.get("Dayo Ige").get("ca").asDouble()).isEqualTo(0.0);
        JsonNode search = ok(belloB.get("/api/v1/assessments/courses/" + c + "/gradebook?q=okafor"), 200);
        assertThat(search.get("total").asInt()).isEqualTo(1);
        JsonNode lagosOnly = ok(belloB.get("/api/v1/assessments/courses/" + c + "/gradebook?centreId=" + lagosCentre), 200);
        assertThat(lagosOnly.get("total").asInt()).isEqualTo(1);
        HttpResponse<byte[]> xlsx = raw.send(HttpRequest.newBuilder(URI.create(gw + "/api/v1/assessments/courses/" + c + "/gradebook.xlsx"))
                .header("X-Odel-Host", host).header("Cookie", cookies(belloB)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(xlsx.statusCode()).isEqualTo(200);
        assertThat(new String(xlsx.body(), 0, 2, StandardCharsets.ISO_8859_1)).as("an xlsx is a zip").isEqualTo("PK");
        // The student's own coursework.
        JsonNode mine = ok(students.get("adeola").get("/api/v1/assessments/me/coursework"), 200);
        assertThat(mine.at("/items/0/ca").asDouble()).isEqualTo(28.0);
        assertThat(mine.at("/items/0/caTotal").asInt()).isEqualTo(30);
        // The HOD and management read it; management can change nothing.
        assertThat(ok(hodB.get("/api/v1/assessments/courses/" + c + "/gradebook"), 200).get("total").asInt()).isEqualTo(6);
        assertThat(error(managementB.post("/api/v1/assessments/courses/" + c + "/gradebook/send", Map.of()), 403)).isEqualTo("read_only");
    }

    static String cookies(Browser b) {
        StringBuilder c = new StringBuilder();
        b.cookies.forEach((k, v) -> c.append(c.isEmpty() ? "" : "; ").append(k).append('=').append(v));
        return c.toString();
    }

    // ------------------------------------------------------------------ 9. The CA reaches the B6 score sheet (MK-07, RS-02)

    @Test
    @Order(10)
    void theCourseworkReachesTheScoreSheetWithoutRetyping() {
        JsonNode sent = ok(belloB.post("/api/v1/assessments/courses/" + course.get("CSC 201") + "/gradebook/send", Map.of()), 200);
        assertThat(sent.get("applied").asInt()).isEqualTo(6);
        assertThat(sent.get("skipped").asInt()).isZero();

        String sheetId = null;
        for (JsonNode item : ok(belloB.get("/api/v1/results/sheets"), 200).get("items")) {
            if (item.at("/course/code").asText().equals("CSC 201")) sheetId = item.get("id").asText();
        }
        assertThat(sheetId).isNotNull();
        JsonNode sheet = ok(belloB.get("/api/v1/results/sheets/" + sheetId), 200);
        assertThat(sheet.get("caSource").asText()).isEqualTo("COURSEWORK");
        assertThat(sheet.get("caSourceLabel").asText()).isEqualTo("From assessments");
        Map<String, Double> ca = new HashMap<>();
        for (JsonNode row : sheet.get("rows")) ca.put(row.get("studentId").asText(), row.path("ca").asDouble(-1));
        assertThat(ca.get(student.get("adeola"))).isEqualTo(28.0);
        assertThat(ca.get(student.get("bola"))).isEqualTo(14.0);
        // Typing over it is refused until the lecturer changes the source.
        Browser.Res typed = put(belloB, "/api/v1/results/sheets/" + sheetId + "/rows/" + student.get("adeola"), Map.of("ca", 20));
        assertThat(error(typed, 409)).isEqualTo("ca_from_assessments");
        ok(put(belloB, "/api/v1/results/sheets/" + sheetId + "/ca-source", Map.of("source", "TYPED")), 200);
        ok(put(belloB, "/api/v1/results/sheets/" + sheetId + "/rows/" + student.get("adeola"), Map.of("ca", 20)), 200);
        // Sending again puts the coursework back.
        ok(belloB.post("/api/v1/assessments/courses/" + course.get("CSC 201") + "/gradebook/send", Map.of()), 200);
        JsonNode again = ok(belloB.get("/api/v1/results/sheets/" + sheetId), 200);
        assertThat(again.get("caSource").asText()).isEqualTo("COURSEWORK");
        for (JsonNode row : again.get("rows")) {
            if (row.get("studentId").asText().equals(student.get("adeola"))) assertThat(row.get("ca").asDouble()).isEqualTo(28.0);
        }
        JsonNode book = ok(belloB.get("/api/v1/assessments/courses/" + course.get("CSC 201") + "/gradebook"), 200);
        assertThat(book.at("/sent/count").asInt()).isEqualTo(6);
        assertThat(book.get("changesSinceSending").asInt()).isZero();
    }

    // ------------------------------------------------------------------ 10. Another university's ids

    @Test
    @Order(11)
    void anotherUniversitysIdsAreNotFound() {
        String otherSlug = "wes-asm2-" + run, otherHost = otherSlug + "." + base, otherDomain = "wes-asm2-" + run + ".edu.ng";
        Map<String, Object> u = new LinkedHashMap<>();
        u.put("name", "Other University (" + otherSlug + ")");
        u.put("shortName", "Other ODeL");
        u.put("slug", otherSlug);
        u.put("googleDomain", otherDomain);
        u.put("firstAdmin", Map.of("fullName", "Other Admin", "email", "admin@" + otherDomain));
        u.put("branding", Map.of("primaryColor", "#1A2368", "accentColor", "#C27808"));
        assertThat(chuka.post("/api/v1/platform/tenants", u).status()).isEqualTo(201);
        Browser other = staffAt("admin@" + otherDomain, otherHost);
        LocalDate s1 = today.minusDays(60), e1 = today.plusDays(90), s2 = e1.plusDays(10), e2 = s2.plusDays(120);
        ok(other.post("/api/v1/academic/sessions", Map.of("name", sessionName, "makeActive", true, "semesters", List.of(
                Map.of("number", 1, "startsOn", s1.toString(), "endsOn", e1.toString(), "registration",
                        Map.of("opensOn", today.minusDays(1).toString(), "closesOn", today.plusDays(5).toString(), "lateClosesOn", today.plusDays(10).toString())),
                Map.of("number", 2, "startsOn", s2.toString(), "endsOn", e2.toString())))), 201);

        assertThat(other.get("/api/v1/assessments/" + quizId).status()).isEqualTo(404);
        assertThat(other.get("/api/v1/assessments/courses/" + course.get("CSC 201")).status()).isEqualTo(404);
        assertThat(other.get("/api/v1/assessments/submissions/" + adeolaSubmission).status()).isEqualTo(404);
        assertThat(other.get("/api/v1/assessments/submissions/" + adeolaSubmission + "/originality").status()).isEqualTo(404);
        assertThat(other.post("/api/v1/assessments/" + assignmentId + "/release", Map.of("confirm", true)).status()).isEqualTo(404);
        assertThat(ok(other.get("/api/v1/assessments/courses"), 200).get("items")).isEmpty();
    }
}
