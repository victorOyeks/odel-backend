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
 * B5 exams end-to-end (Build plan B5, exam-service half), through the api-gateway of a running stack with the dev profile. A fresh
 * university: CSC 201 (Dr Funmi Bello, exam officer Mr Kayode Ojo), GST 201 (Dr Grace Ige, Kayode), CSC 203 (Dr Musa Lawal, no exam
 * officer); Adeola and Chidi (Akure), Emeka and Tola (Lagos) register; Kemi does not. cbt-service is stood in for by exam-service's
 * dev endpoints (/api/v1/dev/exam/papers, /submissions, /absences), which run exactly the internal calls cbt-service makes.
 *
 * Journey: Kayode builds the CSC 201 bank: 120 questions imported, 2 bad rows fixed (XO-04, XO-04c); Dr Bello adds a question, it is
 * returned with a comment and approved after her change (XO-03c); everything is approved and the bank locked (XO-02c). The exam: 40
 * objective questions by topic and difficulty + 3 theory (answer 2), 90 minutes; too few questions (XO-05b), not locked; two previews
 * differ (XO-06); published (70 marks). Adeola's paper is drawn (and is the preview's sample 1), the same paper again; Emeka's differs;
 * Adeola submits 40 + 2 answers: 30 right, marked at once; a replay changes nothing, a late batch revises, another attempt is refused;
 * Emeka and Tola submit, Chidi is absent. Dr Bello is told the scripts are ready, marks the theory without names (LX-02), completes
 * marking (XO-09); Kayode is told. GST 201 is a paper exam: the question paper sealed until its print time, Dr Grace Ige downloads the
 * score sheet and uploads an Excel file (LX-03), fixes a score above 70 and decides a missing student (LX-04 … LX-04c), confirms.
 * All of Adeola's answers are stored exactly once. Plus every refusal along the way.
 *
 * Run: ODEL_E2E_GATEWAY=http://localhost:9300 mvn -pl e2e-tests test -Dtest=ExamJourneyTest
 */
@EnabledIfEnvironmentVariable(named = "ODEL_E2E_GATEWAY", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ExamJourneyTest {
    final String gw = System.getenv("ODEL_E2E_GATEWAY");
    final String base = Optional.ofNullable(System.getenv("ODEL_E2E_BASE_DOMAIN")).orElse("localhost:3000");
    final String console = Optional.ofNullable(System.getenv("ODEL_E2E_CONSOLE_HOST")).orElse("console." + base);
    final String run = Long.toString(System.currentTimeMillis() % 1_000_000, 36) + Integer.toString(new Random().nextInt(1296), 36);
    final String slug = "wes-exam-" + run, host = slug + "." + base, domain = "wes-exam-" + run + ".edu.ng";
    final String ngozi = "ngozi.adebayo@" + domain, kayode = "kayode.ojo@" + domain, bello = "funmi.bello@" + domain, ige = "grace.ige@" + domain,
            lawal = "musa.lawal@" + domain, ade = "bisi.ade@" + domain;
    final String studentMail = "students-exam-" + run + ".test";
    final Set<String> usedCodes = new HashSet<>();
    final ZoneId lagos = ZoneId.of("Africa/Lagos");
    final LocalDate today = LocalDate.now(lagos);
    final int firstYear = today.getMonthValue() >= 8 ? today.getYear() : today.getYear() - 1;
    final String sessionName = firstYear + "/" + (firstYear + 1);
    static final String[] TOPICS = {"Arrays", "Linked lists", "Stacks and queues", "Trees"};
    static final String[] DIFF = {"easy", "medium", "hard"};

    Browser chuka, ngoziB, kayodeB, belloB, igeB, lawalB, adeB, adeola, anon;
    String semesterId, programmeId, akureId, lagosId, kayodeId, belloId, igeId, lawalId, adeId;
    String adeolaId, chidiId, emekaId, tolaId, kemiId;
    final Map<String, String> course = new HashMap<>();
    String bankId, examId, gstExamId, belloQuestionId;
    final Map<String, String> topicIds = new LinkedHashMap<>();
    List<String> theoryIds = new ArrayList<>();
    JsonNode adeolaPaper, preview1;
    String adeolaAttempt = UUID.randomUUID().toString();
    final Map<String, String> submissionOf = new HashMap<>();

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

    void register(Browser b, String studentId) {
        ok(put(ngoziB, "/api/v1/dev/registration/fee-status", Map.of("studentId", studentId, "semesterId", semesterId, "status", "PAID")), 204);
        ok(b.post("/api/v1/registration/me/submit", Map.of("electiveIds", List.of(course.get("CSC 209"), course.get("MTH 211")), "confirm", true)), 201);
    }

    /** Puts bytes straight into storage the way the browser does (the dev storage takes a signed PUT). */
    void putBytes(String url, byte[] body, String type) throws Exception {
        HttpResponse<String> r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(gw + url)).header("X-Odel-Host", host)
                .header("Content-Type", type).PUT(HttpRequest.BodyPublishers.ofByteArray(body)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    }

    String upload(Browser b, String linkPath, String fileName, byte[] body, String type) throws Exception {
        JsonNode link = ok(b.post(linkPath, Map.of("fileName", fileName, "size", body.length)), 200);
        assertThat(link.get("method").asText()).isEqualTo("PUT");
        putBytes(link.get("url").asText(), body, type);
        return link.get("key").asText();
    }

    /** The 120-row question file: 117 objective questions over 4 topics × 3 difficulties and 3 theory questions; rows 5 and 8 are bad. */
    static String questionFile() {
        StringBuilder sb = new StringBuilder("type,topic,difficulty,marks,question,option_a,option_b,option_c,option_d,option_e,option_f,answer,marking_guide\n");
        for (int i = 0; i < 117; i++) {
            String topic = TOPICS[i % 4], diff = DIFF[(i / 4) % 3];
            String q = "Q" + (i + 1) + " on " + topic + " (" + diff + "): which statement is correct?";
            if (i == 3) topic = "Tree";                                   // row 5: "did you mean Trees?"
            if (i % 9 == 8) {
                sb.append("true/false,").append(topic).append(',').append(diff).append(",1,\"").append(q.replace("which statement is correct?", "this statement is true."))
                        .append("\",,,,,,,True,\n");
            } else if (i % 11 == 10) {
                sb.append("multiple,").append(topic).append(',').append(diff).append(",1,\"").append(q).append("\",Right one,Wrong one,Right two,Wrong two,,,A;C,\n");
            } else {
                String answer = i == 6 ? "" : "B";                        // row 8: no correct answer selected
                sb.append("single,").append(topic).append(',').append(diff).append(",1,\"").append(q).append("\",Wrong a,Right b,Wrong c,Wrong d,,,").append(answer).append(",\n");
            }
        }
        String[] theory = {"Explain how you would reverse a singly linked list in place.", "Show how a stack checks that brackets are balanced.",
                "Describe insertion into a binary search tree."};
        for (String t : theory) {
            sb.append("theory,Linked lists,hard,15,\"").append(t).append("\",,,,,,,,\"Idea explained (5); Steps in order (5); Complexity stated (5)\"\n");
        }
        return sb.toString();
    }

    static byte[] xlsx(List<List<String>> rows) throws Exception {
        StringBuilder sheet = new StringBuilder("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
        for (int r = 0; r < rows.size(); r++) {
            sheet.append("<row r=\"").append(r + 1).append("\">");
            for (int c = 0; c < rows.get(r).size(); c++) {
                String v = rows.get(r).get(c), ref = (char) ('A' + c) + Integer.toString(r + 1);
                if (v.matches("\\d+(\\.\\d+)?")) sheet.append("<c r=\"").append(ref).append("\"><v>").append(v).append("</v></c>");
                else sheet.append("<c r=\"").append(ref).append("\" t=\"inlineStr\"><is><t>").append(v).append("</t></is></c>");
            }
            sheet.append("</row>");
        }
        sheet.append("</sheetData></worksheet>");
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bos)) {
            entry(z, "[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>");
            entry(z, "xl/workbook.xml", "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
                    + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets><sheet name=\"Scores\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
            entry(z, "xl/_rels/workbook.xml.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/></Relationships>");
            entry(z, "xl/worksheets/sheet1.xml", sheet.toString());
        }
        return bos.toByteArray();
    }

    static void entry(ZipOutputStream z, String name, String body) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        z.write(body.getBytes(StandardCharsets.UTF_8));
        z.closeEntry();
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
        assertThat(chuka.post("/api/v1/platform/tenants", u).status()).isEqualTo(201);
        anon = new Browser(gw, host);
        ngoziB = new Browser(gw, host);
        firstSignIn(ngoziB, ngozi);
        assertThat(ngoziB.get("/api/v1/exam/banks").status()).as("exam-service must be running").isEqualTo(409); // no session yet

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

        kayodeId = created(ngoziB.post("/api/v1/people", Map.of("fullName", "Mr Kayode Ojo", "email", kayode,
                "roles", List.of(Map.of("role", "EXAM_OFFICER", "scopeType", "UNIVERSITY")))));
        belloId = created(ngoziB.post("/api/v1/people", Map.of("fullName", "Dr Funmi Bello", "email", bello,
                "roles", List.of(Map.of("role", "LECTURER", "scopeType", "COURSE", "scopeId", course.get("CSC 201"))))));
        igeId = created(ngoziB.post("/api/v1/people", Map.of("fullName", "Dr Grace Ige", "email", ige,
                "roles", List.of(Map.of("role", "LECTURER", "scopeType", "COURSE", "scopeId", course.get("GST 201"))))));
        lawalId = created(ngoziB.post("/api/v1/people", Map.of("fullName", "Dr Musa Lawal", "email", lawal,
                "roles", List.of(Map.of("role", "LECTURER", "scopeType", "COURSE", "scopeId", course.get("CSC 203"))))));
        adeId = created(ngoziB.post("/api/v1/people", Map.of("fullName", "Mrs Bisi Ade", "email", ade,
                "roles", List.of(Map.of("role", "CENTRE_COORDINATOR", "scopeType", "CENTRE", "scopeId", akureId)))));
        ok(put(ngoziB, "/api/v1/academic/staffing/courses/" + course.get("CSC 201"), Map.of("lecturerId", belloId, "examOfficerId", kayodeId, "notify", false)), 200);
        ok(put(ngoziB, "/api/v1/academic/staffing/courses/" + course.get("GST 201"), Map.of("lecturerId", igeId, "examOfficerId", kayodeId, "notify", false)), 200);
        ok(put(ngoziB, "/api/v1/academic/staffing/courses/" + course.get("CSC 203"), Map.of("lecturerId", lawalId, "notify", false)), 200);
        ok(put(ngoziB, "/api/v1/academic/staffing/centres/" + akureId, Map.of("coordinatorId", adeId, "notify", false)), 200);
        kayodeB = new Browser(gw, host);
        firstSignIn(kayodeB, kayode);
        belloB = new Browser(gw, host);
        firstSignIn(belloB, bello);
        igeB = new Browser(gw, host);
        firstSignIn(igeB, ige);
        lawalB = new Browser(gw, host);
        firstSignIn(lawalB, lawal);
        adeB = new Browser(gw, host);
        firstSignIn(adeB, ade);

        adeolaId = addStudent("Okafor", "Adeola", "WU/ODL/24/0153", "AKR", "adeola.okafor@" + studentMail);
        chidiId = addStudent("Nwosu", "Chidi", "WU/ODL/24/0154", "AKR", "chidi.nwosu@" + studentMail);
        emekaId = addStudent("Obi", "Emeka", "WU/ODL/24/0219", "LAG", "emeka.obi@" + studentMail);
        tolaId = addStudent("Bakare", "Tola", "WU/ODL/24/0220", "LAG", "tola.bakare@" + studentMail);
        kemiId = addStudent("Ade", "Kemi", "WU/ODL/24/0301", "AKR", "kemi.ade@" + studentMail);
        adeola = activate("WU/ODL/24/0153", "adeola.okafor@" + studentMail);
        register(adeola, adeolaId);
        register(activate("WU/ODL/24/0154", "chidi.nwosu@" + studentMail), chidiId);
        register(activate("WU/ODL/24/0219", "emeka.obi@" + studentMail), emekaId);
        register(activate("WU/ODL/24/0220", "tola.bakare@" + studentMail), tolaId);
    }

    // ------------------------------------------------------------------ XO-01, XO-01b: banks

    @Test
    @Order(1)
    void kayodeSeesHisCoursesAndCreatesTheCsc201Bank() {
        JsonNode list = ok(kayodeB.get("/api/v1/exam/banks"), 200);
        List<String> codes = new ArrayList<>();
        for (JsonNode r : list.get("items")) codes.add(r.at("/course/code").asText());
        assertThat(codes).containsExactly("CSC 201", "GST 201");
        assertThat(list.at("/items/0/status").asText()).isEqualTo("NONE");
        assertThat(list.at("/items/0/canManage").asBoolean()).isTrue();
        JsonNode lawalList = ok(lawalB.get("/api/v1/exam/banks"), 200);
        assertThat(lawalList.get("items")).hasSize(1);
        assertThat(lawalList.at("/items/0/course/code").asText()).isEqualTo("CSC 203");
        assertThat(lawalList.at("/items/0/canManage").asBoolean()).isFalse();

        // A lecturer cannot create a bank; another course is not hers.
        assertThat(error(belloB.post("/api/v1/exam/banks", Map.of("courseId", course.get("CSC 201"), "topics", List.of("Arrays"))), 403)).isEqualTo("read_only");
        assertThat(error(kayodeB.post("/api/v1/exam/banks", Map.of("courseId", course.get("CSC 203"), "topics", List.of("Arrays"))), 403)).isEqualTo("not_your_course");
        assertThat(error(kayodeB.post("/api/v1/exam/banks", Map.of("courseId", course.get("CSC 201"), "topics", List.of("Arrays", "arrays"))), 400)).isEqualTo("invalid");
        assertThat(error(adeola.get("/api/v1/exam/banks"), 403)).isEqualTo("forbidden");

        JsonNode bank = ok(kayodeB.post("/api/v1/exam/banks", Map.of("courseId", course.get("CSC 201"), "topics", List.of(TOPICS), "reviewRequired", true)), 201);
        bankId = bank.get("id").asText();
        for (JsonNode t : bank.get("topics")) topicIds.put(t.get("name").asText(), t.get("id").asText());
        assertThat(topicIds.keySet()).containsExactly(TOPICS);
        assertThat(bank.at("/can/lock").asBoolean()).isTrue();
        assertThat(error(kayodeB.post("/api/v1/exam/banks", Map.of("courseId", course.get("CSC 201"), "topics", List.of("Arrays"))), 409)).isEqualTo("bank_exists");
        assertThat(error(lawalB.get("/api/v1/exam/banks/" + bankId), 403)).isEqualTo("not_your_course");
    }

    // ------------------------------------------------------------------ XO-04, XO-04c: import with a row report

    @Test
    @Order(2)
    void oneHundredAndTwentyQuestionsImportedAfterTwoRowsAreFixed() throws Exception {
        assertThat(ok(kayodeB.post("/api/v1/exam/banks/" + bankId + "/imports/upload-link", Map.of("fileName", "csc201.xls", "size", 100)), 400)
                .at("/fields/fileName").asText()).isEqualTo("Save the file as .xlsx or CSV and upload that.");
        String key = upload(kayodeB, "/api/v1/exam/banks/" + bankId + "/imports/upload-link", "csc201-questions.csv",
                questionFile().getBytes(StandardCharsets.UTF_8), "text/csv");
        JsonNode imp = ok(kayodeB.post("/api/v1/exam/banks/" + bankId + "/imports", Map.of("key", key, "fileName", "csc201-questions.csv")), 201);
        assertThat(imp.get("rowsInFile").asInt()).isEqualTo(120);
        assertThat(imp.get("ready").asInt()).isEqualTo(118);
        assertThat(imp.get("needFixing").asInt()).isEqualTo(2);
        String importId = imp.get("id").asText();
        JsonNode bad = ok(kayodeB.get("/api/v1/exam/banks/" + bankId + "/imports/" + importId + "?status=NEEDS_FIXING"), 200).get("rows");
        assertThat(bad).hasSize(2);
        assertThat(bad.get(0).get("row").asInt()).isEqualTo(5);
        assertThat(bad.get(0).at("/problems/0").asText()).isEqualTo("Topic “Tree” is not in this bank (did you mean “Trees”?)");
        assertThat(bad.get(1).get("row").asInt()).isEqualTo(8);
        assertThat(bad.get(1).at("/problems/0").asText()).isEqualTo("No correct answer selected");

        // XO-04c: fix each row in place.
        for (JsonNode r : bad) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (String f : List.of("type", "topic", "difficulty", "marks", "text", "answer", "markingGuide")) row.put(f, r.path(f).isNull() ? null : r.path(f).asText());
            List<String> opts = new ArrayList<>();
            r.get("options").forEach(o -> opts.add(o.asText()));
            row.put("options", opts);
            if (r.get("row").asInt() == 5) row.put("topic", "Trees");
            else row.put("answer", "B");
            JsonNode fixed = ok(put(kayodeB, "/api/v1/exam/banks/" + bankId + "/imports/" + importId + "/rows/" + r.get("row").asInt(), row), 200);
            assertThat(fixed.get("message").asText()).isEqualTo("Row " + r.get("row").asInt() + " is ready");
        }
        JsonNode added = ok(kayodeB.post("/api/v1/exam/banks/" + bankId + "/imports/" + importId + "/confirm", Map.of()), 200);
        assertThat(added.get("added").asInt()).isEqualTo(120);
        assertThat(added.get("message").asText()).isEqualTo("120 questions added · awaiting review");
        assertThat(error(kayodeB.post("/api/v1/exam/banks/" + bankId + "/imports/" + importId + "/confirm", Map.of()), 409)).isEqualTo("already_added");

        JsonNode bank = ok(kayodeB.get("/api/v1/exam/banks/" + bankId), 200);
        assertThat(bank.at("/counts/all").asInt()).isEqualTo(120);
        assertThat(bank.at("/counts/awaitingReview").asInt()).isEqualTo(120);
        assertThat(bank.at("/counts/theory").asInt()).isEqualTo(3);
        // The same file again: every row is already in the bank.
        String again = upload(kayodeB, "/api/v1/exam/banks/" + bankId + "/imports/upload-link", "again.csv", questionFile().getBytes(StandardCharsets.UTF_8), "text/csv");
        JsonNode dup = ok(kayodeB.post("/api/v1/exam/banks/" + bankId + "/imports", Map.of("key", again, "fileName", "again.csv")), 201);
        assertThat(dup.get("ready").asInt()).isZero();
        assertThat(dup.at("/rows/0/problems").toString()).contains("already in the bank");
    }

    // ------------------------------------------------------------------ XO-03d, XO-03c: a lecturer's question, returned and approved

    @Test
    @Order(3)
    void drBellosQuestionIsReturnedThenApproved() throws Exception {
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("type", "SINGLE");
        q.put("text", "Which structure gives last-in, first-out access?");
        q.put("options", List.of(Map.of("text", "Queue", "correct", false), Map.of("text", "Stack", "correct", true), Map.of("text", "Stack", "correct", false)));
        q.put("topicId", topicIds.get("Stacks and queues"));
        q.put("difficulty", "EASY");
        assertThat(ok(belloB.post("/api/v1/exam/banks/" + bankId + "/questions", q), 400).at("/fields/options").asText()).startsWith("Two options say the same thing");
        q.put("options", List.of(Map.of("text", "Queue", "correct", false), Map.of("text", "Stack", "correct", true), Map.of("text", "Heap", "correct", true)));
        JsonNode created = ok(belloB.post("/api/v1/exam/banks/" + bankId + "/questions", q), 400);
        assertThat(created.at("/fields/options").asText()).startsWith("A single-answer question has one correct answer");
        q.put("options", List.of(Map.of("text", "Queue", "correct", false), Map.of("text", "Stack", "correct", true), Map.of("text", "Heap", "correct", false)));
        JsonNode added = ok(belloB.post("/api/v1/exam/banks/" + bankId + "/questions", q), 201);
        belloQuestionId = added.get("id").asText();
        assertThat(added.get("number").asInt()).isEqualTo(121);
        assertThat(added.get("status").asText()).isEqualTo("AWAITING_REVIEW");
        assertThat(added.get("message").asText()).isEqualTo("Question 121 added · awaiting review");

        // She cannot review; Kayode returns it with a comment and she is told.
        assertThat(error(belloB.post("/api/v1/exam/banks/" + bankId + "/questions/" + belloQuestionId + "/approve", Map.of()), 403)).isEqualTo("read_only");
        assertThat(error(kayodeB.post("/api/v1/exam/banks/" + bankId + "/questions/" + belloQuestionId + "/return", Map.of("comment", "no")), 400)).isEqualTo("invalid");
        JsonNode returned = ok(kayodeB.post("/api/v1/exam/banks/" + bankId + "/questions/" + belloQuestionId + "/return",
                Map.of("comment", "Say \"last-in, first-out (LIFO)\" so nobody misreads it.")), 200);
        assertThat(returned.at("/question/status").asText()).isEqualTo("RETURNED");
        JsonNode mail = email(bello, "question 121 returned", 20);
        assertThat(mail).as("returned email to Dr Bello").isNotNull();
        assertThat(mail.get("body").asText()).contains("last-in, first-out (LIFO)");
        JsonNode mine = ok(belloB.get("/api/v1/exam/banks/" + bankId + "/questions?mine=true&status=RETURNED"), 200);
        assertThat(mine.get("total").asInt()).isEqualTo(1);
        assertThat(mine.at("/counts/returned").asInt()).isEqualTo(1);

        // Another lecturer's question is not hers to change; she fixes hers and it goes back for review.
        String someone = ok(kayodeB.get("/api/v1/exam/banks/" + bankId + "/questions?size=1"), 200).at("/items/0/id").asText();
        Map<String, Object> other = new LinkedHashMap<>(q);
        assertThat(error(put(belloB, "/api/v1/exam/banks/" + bankId + "/questions/" + someone, other), 403)).isEqualTo("not_your_question");
        JsonNode full = ok(belloB.get("/api/v1/exam/banks/" + bankId + "/questions/" + belloQuestionId), 200);
        List<Map<String, Object>> opts = new ArrayList<>();
        for (JsonNode o : full.get("options")) opts.add(Map.of("id", o.get("id").asText(), "text", o.get("text").asText(), "correct", o.get("correct").asBoolean()));
        q.put("text", "Which structure gives last-in, first-out (LIFO) access?");
        q.put("options", opts);
        JsonNode changed = ok(put(belloB, "/api/v1/exam/banks/" + bankId + "/questions/" + belloQuestionId, q), 200);
        assertThat(changed.get("status").asText()).isEqualTo("AWAITING_REVIEW");
        assertThat(changed.get("version").asInt()).isEqualTo(2);
        assertThat(changed.get("options").get(1).get("id").asText()).isEqualTo(full.get("options").get(1).get("id").asText());
        JsonNode approved = ok(kayodeB.post("/api/v1/exam/banks/" + bankId + "/questions/" + belloQuestionId + "/approve", Map.of()), 200);
        assertThat(approved.at("/question/status").asText()).isEqualTo("APPROVED");
        assertThat(approved.at("/next/number").asInt()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ approve all, lock (XO-02c)

    @Test
    @Order(4)
    void everythingIsApprovedAndTheBankLocked() {
        JsonNode all = ok(kayodeB.post("/api/v1/exam/banks/" + bankId + "/questions/approve", Map.of("all", true)), 200);
        assertThat(all.get("approved").asInt()).isEqualTo(120);
        JsonNode list = ok(kayodeB.get("/api/v1/exam/banks"), 200);
        JsonNode row = list.get("items").get(0);
        assertThat(row.get("questions").asInt()).isEqualTo(121);
        assertThat(row.at("/approved/easy").asInt() + row.at("/approved/medium").asInt() + row.at("/approved/hard").asInt()).isEqualTo(121);
        assertThat(row.at("/lastChange/by").asText()).isEqualTo("Mr Kayode Ojo");
    }

    // ------------------------------------------------------------------ XO-05d, XO-05, XO-05b, XO-06, publish

    @Test
    @Order(5)
    void theCsc201ExamIsSetPreviewedAndPublished() {
        assertThat(error(kayodeB.post("/api/v1/exam/exams", Map.of("courseId", course.get("CSC 201"), "mode", "ONLINE")), 400)).isEqualTo("invalid");
        JsonNode list = ok(kayodeB.get("/api/v1/exam/exams"), 200);
        assertThat(texts(list.get("courses"), "code")).containsExactly("CSC 201", "GST 201");
        JsonNode exam = ok(kayodeB.post("/api/v1/exam/exams", Map.of("courseId", course.get("CSC 201"), "mode", "CBT")), 201);
        examId = exam.get("id").asText();
        assertThat(exam.get("status").asText()).isEqualTo("DRAFT");
        assertThat(exam.get("candidates").asInt()).isEqualTo(4);
        assertThat(exam.at("/check/ok").asBoolean()).isFalse();
        assertThat(exam.at("/check/problems/0/code").asText()).isEqualTo("no_questions");
        assertThat(error(kayodeB.post("/api/v1/exam/exams", Map.of("courseId", course.get("CSC 201"), "mode", "CBT")), 409)).isEqualTo("exam_exists");
        assertThat(error(belloB.post("/api/v1/exam/exams/" + examId + "/publish", Map.of()), 403)).isEqualTo("read_only");

        // The theory questions: the three in the bank.
        JsonNode theory = ok(kayodeB.get("/api/v1/exam/banks/" + bankId + "/questions?type=THEORY"), 200);
        theory.get("items").forEach(t -> theoryIds.add(t.get("id").asText()));
        assertThat(theoryIds).hasSize(3);

        // XO-05b: Trees hard asks for 20 — too few.
        List<Map<String, Object>> rules = new ArrayList<>();
        for (String t : TOPICS) rules.add(Map.of("topicId", topicIds.get(t), "easy", 4, "medium", 4, "hard", t.equals("Trees") ? 20 : 2));
        Map<String, Object> setup = new LinkedHashMap<>();
        setup.put("durationMinutes", 90);
        setup.put("rules", rules);
        setup.put("theory", Map.of("questionIds", theoryIds, "answerCount", 2));
        setup.put("instructions", "Answer all of Section A and two of Section B.");
        setup.put("scoresDueOn", today.plusDays(20).toString());
        JsonNode s = ok(put(kayodeB, "/api/v1/exam/exams/" + examId, setup), 200);
        assertThat(s.at("/check/ok").asBoolean()).isFalse();
        JsonNode p = s.at("/check/problems/0");
        assertThat(p.get("code").asText()).isEqualTo("too_few");
        assertThat(p.get("topic").asText()).isEqualTo("Trees");
        assertThat(p.get("difficulty").asText()).isEqualTo("HARD");
        assertThat(p.get("message").asText()).startsWith("The bank has only " + p.get("available").asInt() + " hard Trees questions");
        assertThat(s.at("/rules/3/short/hard").asInt()).isEqualTo(20 - p.get("available").asInt());
        assertThat(error(kayodeB.post("/api/v1/exam/exams/" + examId + "/publish", Map.of()), 409)).isEqualTo("too_few_questions");

        rules.set(3, Map.of("topicId", topicIds.get("Trees"), "easy", 4, "medium", 4, "hard", 2));
        s = ok(put(kayodeB, "/api/v1/exam/exams/" + examId, setup), 200);
        assertThat(s.at("/check/ok").asBoolean()).as(s.at("/check").toString()).isTrue();
        assertThat(s.at("/totals/objective").asInt()).isEqualTo(40);
        assertThat(s.at("/totals/totalMarks").asDouble()).isEqualTo(70.0);
        assertThat(s.at("/theory/label").asText()).isEqualTo("3 shown, answer 2 (15 marks each)");
        assertThat(s.at("/rules/0/inBank/easy").asInt()).isGreaterThanOrEqualTo(4);

        // Not locked yet.
        assertThat(error(kayodeB.post("/api/v1/exam/exams/" + examId + "/publish", Map.of()), 409)).isEqualTo("bank_not_locked");
        JsonNode locked = ok(kayodeB.post("/api/v1/exam/banks/" + bankId + "/lock", Map.of("until", today.plusDays(30).toString())), 200);
        assertThat(locked.get("status").asText()).isEqualTo("LOCKED");
        assertThat(locked.get("version").asInt()).isEqualTo(2);
        assertThat(error(belloB.post("/api/v1/exam/banks/" + bankId + "/questions", Map.of("type", "THEORY", "text", "Late one")), 409)).isEqualTo("bank_locked");

        // XO-06: two sample papers differ; each has 40 + 3 questions, answers shown to staff.
        JsonNode p1 = ok(kayodeB.get("/api/v1/exam/exams/" + examId + "/preview?sample=1"), 200);
        JsonNode p2 = ok(kayodeB.get("/api/v1/exam/exams/" + examId + "/preview?sample=2"), 200);
        assertThat(p1.get("studentLabel").asText()).isEqualTo("Sample paper 1 of 4");
        assertThat(p1.get("questions")).hasSize(43);
        assertThat(p1.at("/questions/0/options/0/correct").isBoolean()).isTrue();
        assertThat(ids(p1)).isNotEqualTo(ids(p2));
        assertThat(p1.get("checksum").asText()).isNotEqualTo(p2.get("checksum").asText());
        assertThat(p1.at("/sections/1/title").asText()).isEqualTo("Section B · theory: answer 2 of 3");

        JsonNode published = ok(kayodeB.post("/api/v1/exam/exams/" + examId + "/publish", Map.of()), 200);
        assertThat(published.get("status").asText()).isEqualTo("PUBLISHED");
        assertThat(published.get("totalMarks").asDouble()).isEqualTo(70.0);
        assertThat(published.get("paperVersion").asInt()).isEqualTo(1);
        assertThat(published.at("/can/unpublish").asBoolean()).isTrue();
        assertThat(error(put(kayodeB, "/api/v1/exam/exams/" + examId, setup), 409)).isEqualTo("published");
        // The preview after publishing draws from the snapshot: the same sample paper.
        preview1 = ok(kayodeB.get("/api/v1/exam/exams/" + examId + "/preview?sample=1"), 200);
        assertThat(ids(preview1)).isEqualTo(ids(p1));
    }

    static List<String> texts(JsonNode array, String field) {
        List<String> out = new ArrayList<>();
        for (JsonNode n : array) out.add(n.get(field).asText());
        return out;
    }

    static List<String> ids(JsonNode paper) {
        List<String> out = new ArrayList<>();
        for (JsonNode q : paper.get("questions")) out.add(q.get("questionId").asText() + ":" + q.get("options"));
        return out;
    }

    // ------------------------------------------------------------------ cbt-service: papers and submissions

    @Test
    @Order(6)
    void eachCandidateGetsTheirOwnPaperOnce() {
        Map<String, Object> req = Map.of("examId", examId, "studentId", adeolaId, "attemptId", adeolaAttempt);
        adeolaPaper = ok(anon.post("/api/v1/dev/exam/papers", req), 200);
        JsonNode again = ok(anon.post("/api/v1/dev/exam/papers", req), 200);
        assertThat(again.get("paperId").asText()).isEqualTo(adeolaPaper.get("paperId").asText());
        assertThat(again.get("checksum").asText()).isEqualTo(adeolaPaper.get("checksum").asText());
        assertThat(adeolaPaper.get("questions")).hasSize(43);
        assertThat(adeolaPaper.get("durationMinutes").asInt()).isEqualTo(90);
        assertThat(adeolaPaper.toString()).doesNotContain("\"correct\"").doesNotContain("markingGuide").doesNotContain("\"topic\"");
        // Adeola is first in the class list by matric number: her paper is the preview's sample 1 (without the answers).
        List<String> mine = new ArrayList<>();
        for (JsonNode q : adeolaPaper.get("questions")) mine.add(q.get("questionId").asText());
        List<String> sample = new ArrayList<>();
        for (JsonNode q : preview1.get("questions")) sample.add(q.get("questionId").asText());
        assertThat(mine).isEqualTo(sample);
        assertThat(adeolaPaper.get("checksum").asText()).isEqualTo(preview1.get("checksum").asText());

        JsonNode emeka = ok(anon.post("/api/v1/dev/exam/papers", Map.of("examId", examId, "studentId", emekaId)), 200);
        assertThat(emeka.get("checksum").asText()).isNotEqualTo(adeolaPaper.get("checksum").asText());
        // A make-up variant is a fresh draw.
        JsonNode makeUp = ok(anon.post("/api/v1/dev/exam/papers", Map.of("examId", examId, "studentId", adeolaId, "variant", 1)), 200);
        assertThat(makeUp.get("paperId").asText()).isNotEqualTo(adeolaPaper.get("paperId").asText());
        // Candidates have the paper: it cannot be unpublished.
        assertThat(error(kayodeB.post("/api/v1/exam/exams/" + examId + "/unpublish", Map.of()), 409)).isEqualTo("in_use");
    }

    /** Answers from the staff preview of the same paper: the first {@code right} objective questions right, the rest wrong. */
    List<Map<String, Object>> answers(JsonNode staffPaper, int right, int theoryCount) {
        List<Map<String, Object>> out = new ArrayList<>();
        int n = 0, t = 0;
        for (JsonNode q : staffPaper.get("questions")) {
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("questionId", q.get("questionId").asText());
            if (q.get("section").asText().equals("A")) {
                List<String> correct = new ArrayList<>(), wrong = new ArrayList<>();
                for (JsonNode o : q.get("options")) (o.get("correct").asBoolean() ? correct : wrong).add(o.get("id").asText());
                a.put("optionIds", n++ < right ? correct : List.of(wrong.get(0)));
            } else {
                if (t++ >= theoryCount) continue;
                a.put("optionIds", List.of());
                a.put("text", "To reverse the list keep three pointers: previous, current and next. Walk the list once and turn each link round. "
                        + "It takes O(n) time and O(1) extra space.");
            }
            out.add(a);
        }
        return out;
    }

    @Test
    @Order(7)
    void adeolaSubmitsAndHerObjectiveAnswersAreMarkedAtOnce() {
        List<Map<String, Object>> answers = answers(preview1, 30, 2);
        assertThat(answers).hasSize(42);
        Map<String, Object> sub = new LinkedHashMap<>();
        sub.put("attemptId", adeolaAttempt);
        sub.put("examId", examId);
        sub.put("studentId", adeolaId);
        sub.put("paperId", adeolaPaper.get("paperId").asText());
        sub.put("submittedAt", Instant.now().toString());
        sub.put("reason", "SUBMITTED");
        sub.put("answers", answers);
        JsonNode r = ok(anon.post("/api/v1/dev/exam/submissions", sub), 200);
        assertThat(r.get("objectiveScore").asDouble()).isEqualTo(30.0);
        assertThat(r.get("objectiveMax").asDouble()).isEqualTo(40.0);
        assertThat(r.get("status").asText()).isEqualTo("AWAITING_THEORY");
        assertThat(r.get("theoryAnswered").asInt()).isEqualTo(2);
        assertThat(r.get("answers").asInt()).isEqualTo(42);
        assertThat(r.get("duplicate").asBoolean()).isFalse();
        submissionOf.put("adeola", r.get("submissionId").asText());

        // The same final batch again (the browser retried after the network came back): nothing changes.
        JsonNode replay = ok(anon.post("/api/v1/dev/exam/submissions", sub), 200);
        assertThat(replay.get("duplicate").asBoolean()).isTrue();
        assertThat(replay.get("submissionId").asText()).isEqualTo(r.get("submissionId").asText());
        // A late batch with one more right answer (accepted by cbt-service after the session ended): marked again.
        Map<String, Object> late = new LinkedHashMap<>(sub);
        late.put("answers", answers(preview1, 31, 2));
        late.put("late", true);
        late.put("reason", "LATE_SYNC");
        JsonNode revised = ok(anon.post("/api/v1/dev/exam/submissions", late), 200);
        assertThat(revised.get("revised").asBoolean()).isTrue();
        assertThat(revised.get("objectiveScore").asDouble()).isEqualTo(31.0);
        // Another attempt for her is refused; a paper that is not hers too.
        Map<String, Object> other = new LinkedHashMap<>(sub);
        other.put("attemptId", UUID.randomUUID().toString());
        assertThat(error(anon.post("/api/v1/dev/exam/submissions", other), 409)).isEqualTo("already_submitted");

        JsonNode emekaPaper = ok(anon.post("/api/v1/dev/exam/papers", Map.of("examId", examId, "studentId", emekaId)), 200);
        Map<String, Object> wrong = new LinkedHashMap<>(sub);
        wrong.put("attemptId", UUID.randomUUID().toString());
        wrong.put("studentId", emekaId);
        assertThat(error(anon.post("/api/v1/dev/exam/submissions", wrong), 400)).isEqualTo("wrong_paper");

        // Emeka: every answer right, all three theory questions answered. Tola: objective only. Chidi: absent.
        JsonNode emekaStaff = ok(kayodeB.get("/api/v1/exam/exams/" + examId + "/preview?sample=3"), 200);
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("attemptId", UUID.randomUUID().toString());
        e.put("examId", examId);
        e.put("studentId", emekaId);
        e.put("paperId", emekaPaper.get("paperId").asText());
        e.put("answers", answers(emekaStaff, 40, 3));
        JsonNode er = ok(anon.post("/api/v1/dev/exam/submissions", e), 200);
        assertThat(er.get("objectiveScore").asDouble()).isEqualTo(40.0);
        assertThat(er.get("theoryAnswered").asInt()).isEqualTo(3);
        submissionOf.put("emeka", er.get("submissionId").asText());
        JsonNode tolaPaper = ok(anon.post("/api/v1/dev/exam/papers", Map.of("examId", examId, "studentId", tolaId)), 200);
        JsonNode tolaStaff = ok(kayodeB.get("/api/v1/exam/exams/" + examId + "/preview?sample=4"), 200);
        Map<String, Object> t = new LinkedHashMap<>(e);
        t.put("attemptId", UUID.randomUUID().toString());
        t.put("studentId", tolaId);
        t.put("paperId", tolaPaper.get("paperId").asText());
        t.put("answers", answers(tolaStaff, 20, 0));
        JsonNode tr = ok(anon.post("/api/v1/dev/exam/submissions", t), 200);
        assertThat(tr.get("status").asText()).isEqualTo("MARKED");
        assertThat(tr.get("objectiveScore").asDouble()).isEqualTo(20.0);
        JsonNode abs = ok(anon.post("/api/v1/dev/exam/absences", Map.of("examId", examId, "studentIds", List.of(chidiId, adeolaId))), 200);
        assertThat(abs.get("marked").asInt()).isEqualTo(1);
        assertThat(abs.get("skipped").asInt()).isEqualTo(1);
        assertThat(ok(kayodeB.get("/api/v1/exam/exams/" + examId), 200).get("status").asText()).isEqualTo("MARKING");
    }

    // ------------------------------------------------------------------ LX-01, LX-02, XO-09: theory marking

    @Test
    @Order(8)
    void drBelloIsToldAndMarksTheTheoryWithoutNames() throws Exception {
        JsonNode job = ok(anon.post("/api/v1/dev/exam/jobs/run", Map.of("after", 0)), 200);
        assertThat(job.get("scriptsReady").asInt()).isEqualTo(1);
        JsonNode mail = email(bello, "CSC 201 theory scripts ready to mark", 20);
        assertThat(mail).as("scripts ready email").isNotNull();
        assertThat(mail.get("body").asText()).contains("3 scripts (4 registered, 1 absent)").contains("Q41–Q43");
        assertThat(ok(anon.post("/api/v1/dev/exam/jobs/run", Map.of("after", 0)), 200).get("scriptsReady").asInt()).as("told once").isZero();

        JsonNode m = ok(belloB.get("/api/v1/exam/exams/" + examId + "/marking"), 200);
        assertThat(m.get("scripts").asInt()).isEqualTo(3);
        assertThat(m.get("absent").asInt()).isEqualTo(1);
        assertThat(m.at("/theory/total").asInt()).isEqualTo(5);
        assertThat(m.at("/theory/questions/0/label").asText()).startsWith("Q41 · ");
        assertThat(m.get("namesShown").asBoolean()).isFalse();
        assertThat(error(belloB.get("/api/v1/exam/exams/" + examId + "/results"), 403)).isEqualTo("names_hidden");
        assertThat(error(kayodeB.get("/api/v1/exam/exams/" + examId + "/marking/questions/" + theoryIds.get(0) + "/next"), 403)).isEqualTo("lecturer_marks");
        assertThat(error(lawalB.get("/api/v1/exam/exams/" + examId + "/marking"), 403)).isEqualTo("not_your_course");

        boolean triedTooHigh = false, triedComplete = false;
        for (JsonNode q : m.at("/theory/questions")) {
            String qid = q.get("questionId").asText();
            JsonNode next = ok(belloB.get("/api/v1/exam/exams/" + examId + "/marking/questions/" + qid + "/next"), 200).get("script");
            while (next != null && !next.isNull()) {
                assertThat(next.get("candidate").asText()).matches("C-\\d+");
                assertThat(next.toString()).doesNotContain("Adeola").doesNotContain("0153");
                assertThat(next.at("/question/markingGuide")).hasSize(3);
                String path = "/api/v1/exam/exams/" + examId + "/marking/questions/" + qid + "/scripts/" + next.get("submissionId").asText();
                if (!triedTooHigh) {
                    assertThat(ok(put(belloB, path, Map.of("marks", 16)), 400).at("/fields/marks").asText()).isEqualTo("Give a mark from 0 to 15 (halves allowed).");
                    assertThat(ok(put(belloB, path, Map.of("marks", 12, "points", List.of(4, 4, 5))), 400).at("/fields/points").asText()).isEqualTo("The points add up to 13, not 12.");
                    triedTooHigh = true;
                }
                if (!triedComplete) {
                    assertThat(error(belloB.post("/api/v1/exam/exams/" + examId + "/marking/complete", Map.of()), 409)).isEqualTo("theory_unmarked");
                    triedComplete = true;
                }
                JsonNode saved = ok(put(belloB, path, Map.of("marks", 12, "points", List.of(4, 3, 5), "comment", "Clear steps; state the space cost.")), 200);
                assertThat(saved.at("/script/mark/marks").asDouble()).isEqualTo(12.0);
                next = saved.get("next");
            }
        }
        // Marking has started on Adeola's script: a late batch can no longer change it.
        Map<String, Object> late = new LinkedHashMap<>();
        late.put("attemptId", adeolaAttempt);
        late.put("examId", examId);
        late.put("studentId", adeolaId);
        late.put("paperId", adeolaPaper.get("paperId").asText());
        late.put("answers", answers(preview1, 35, 2));
        assertThat(error(anon.post("/api/v1/dev/exam/submissions", late), 409)).isEqualTo("marking_started");

        JsonNode progress = ok(kayodeB.get("/api/v1/exam/marking"), 200);
        JsonNode row = null;
        for (JsonNode r : progress.get("items")) if (r.at("/course/code").asText().equals("CSC 201")) row = r;
        assertThat(row).isNotNull();
        assertThat(row.get("theoryLabel").asText()).isEqualTo("3 of 3 scripts");
        assertThat(progress.at("/cards/theoryMarkedPercent").asInt()).isEqualTo(100);

        JsonNode done = ok(belloB.post("/api/v1/exam/exams/" + examId + "/marking/complete", Map.of()), 200);
        assertThat(done.get("status").asText()).isEqualTo("MARKED");
        JsonNode officerMail = email(kayode, "CSC 201 marking complete", 20);
        assertThat(officerMail).as("marking complete email to Kayode").isNotNull();
        JsonNode results = ok(belloB.get("/api/v1/exam/exams/" + examId + "/results"), 200);
        Map<String, JsonNode> byMatric = new HashMap<>();
        for (JsonNode r : results.get("items")) byMatric.put(r.get("matricNumber").asText(), r);
        assertThat(byMatric.get("WU/ODL/24/0153").get("score").asDouble()).isEqualTo(31 + 24.0);
        assertThat(byMatric.get("WU/ODL/24/0153").get("final").asBoolean()).isTrue();
        assertThat(byMatric.get("WU/ODL/24/0219").get("score").asDouble()).as("best 2 of 3").isEqualTo(40 + 24.0);
        assertThat(byMatric.get("WU/ODL/24/0220").get("score").asDouble()).isEqualTo(20.0);
        assertThat(byMatric.get("WU/ODL/24/0154").get("status").asText()).isEqualTo("ABSENT");
        assertThat(results.at("/counts/all").asInt()).as("one result per student").isEqualTo(4);
        assertThat(error(put(belloB, "/api/v1/exam/exams/" + examId + "/marking/questions/" + theoryIds.get(0) + "/scripts/" + submissionOf.get("adeola"),
                Map.of("marks", 10)), 409)).isEqualTo("marking_complete");
        String csv = belloB.get("/api/v1/exam/exams/" + examId + "/results.csv").body();
        assertThat(csv).startsWith("matric_number,full_name,centre,status,objective,theory,score,max_score").contains("WU/ODL/24/0153,Adeola Okafor");
    }

    // ------------------------------------------------------------------ XO-05e/h: the GST 201 paper exam

    @Test
    @Order(9)
    void gst201IsAPaperExamWithASealedQuestionPaper() throws Exception {
        JsonNode exam = ok(kayodeB.post("/api/v1/exam/exams", Map.of("courseId", course.get("GST 201"), "mode", "PAPER")), 201);
        gstExamId = exam.get("id").asText();
        assertThat(exam.get("totalMarks").asDouble()).isEqualTo(70.0);
        assertThat(exam.at("/check/problems").toString()).contains("paper_missing").contains("print_time");
        assertThat(error(kayodeB.post("/api/v1/exam/exams/" + gstExamId + "/publish", Map.of()), 409)).isEqualTo("paper_missing");
        assertThat(ok(kayodeB.post("/api/v1/exam/exams/" + gstExamId + "/question-paper/upload-link", Map.of("fileName", "gst201.docx", "size", 10)), 400)
                .at("/fields/fileName").asText()).isEqualTo("Upload the question paper as a PDF.");
        String key = upload(kayodeB, "/api/v1/exam/exams/" + gstExamId + "/question-paper/upload-link", "GST201-paper.pdf",
                "%PDF-1.4\n% GST 201 first-semester paper\n".getBytes(StandardCharsets.UTF_8), "application/pdf");
        ok(put(kayodeB, "/api/v1/exam/exams/" + gstExamId + "/question-paper", Map.of("key", key, "fileName", "GST201-paper.pdf")), 200);
        Instant print = Instant.now().plus(Duration.ofDays(2));
        JsonNode set = ok(put(kayodeB, "/api/v1/exam/exams/" + gstExamId, Map.of("totalMarks", 70, "printAt", print.toString(),
                "scoresDueOn", today.plusDays(9).toString(), "durationMinutes", 120)), 200);
        assertThat(set.at("/check/ok").asBoolean()).isTrue();
        assertThat(set.at("/paper/fileName").asText()).isEqualTo("GST201-paper.pdf");
        JsonNode pub = ok(kayodeB.post("/api/v1/exam/exams/" + gstExamId + "/publish", Map.of()), 200);
        assertThat(pub.get("status").asText()).isEqualTo("PUBLISHED");
        assertThat(email(ige, "Upload GST 201 paper scores", 20)).as("scores due email to Dr Ige").isNotNull();

        // The centre coordinator cannot open it before its print time; the exam officer can.
        assertThat(error(adeB.get("/api/v1/exam/exams/" + gstExamId + "/question-paper"), 403)).isEqualTo("sealed");
        assertThat(ok(kayodeB.get("/api/v1/exam/exams/" + gstExamId + "/question-paper"), 200).get("url").asText()).isNotBlank();
        // A paper exam has no drawn paper and takes no submissions.
        assertThat(error(anon.post("/api/v1/dev/exam/papers", Map.of("examId", gstExamId, "studentId", adeolaId)), 409)).isEqualTo("not_cbt");
    }

    // ------------------------------------------------------------------ LX-03 … LX-04e: paper scores

    @Test
    @Order(10)
    void drIgeUploadsTheGst201ScoresAndFixesTheProblems() throws Exception {
        String sheet = igeB.get("/api/v1/exam/exams/" + gstExamId + "/score-sheet.csv").body();
        assertThat(sheet).startsWith("matric_number,full_name,centre,score").contains("WU/ODL/24/0153,Adeola Okafor,Akure Study Centre,");
        assertThat(sheet.split("\r\n")).hasSize(5);
        assertThat(error(kayodeB.post("/api/v1/exam/exams/" + gstExamId + "/scores/check", Map.of("rows", List.of())), 403)).isEqualTo("lecturer_marks");

        byte[] file = xlsx(List.of(
                List.of("matric_number", "full_name", "centre", "score"),
                List.of("WU/ODL/24/0153", "Adeola Okafor", "Akure", "58"),
                List.of("WU/ODL/24/0154", "Chidi Nwosu", "Akure", "74"),
                List.of("WU/ODL/24/0219", "Emeka Obi", "Lagos", "ABS"),
                List.of("WU/ODL/24/0301", "Kemi Ade", "Akure", "50"),
                List.of("WU/ODL/24/0998", "Nobody", "Akure", "33")));
        String key = upload(igeB, "/api/v1/exam/exams/" + gstExamId + "/scores/upload-link", "gst201-scores.xlsx", file,
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        JsonNode b = ok(igeB.post("/api/v1/exam/exams/" + gstExamId + "/scores/check", Map.of("key", key, "fileName", "gst201-scores.xlsx")), 201);
        String batch = b.get("id").asText();
        assertThat(b.get("rowsInFile").asInt()).isEqualTo(5);
        assertThat(b.get("ready").asInt()).isEqualTo(2);
        assertThat(b.get("needFixing").asInt()).isEqualTo(3);
        Map<Integer, String> problems = new HashMap<>();
        for (JsonNode r : b.get("rows")) if (r.get("status").asText().equals("NEEDS_FIXING")) problems.put(r.get("row").asInt(), r.at("/problems/0").asText());
        assertThat(problems).containsEntry(3, "Score is above 70").containsEntry(5, "Not registered for GST 201 this semester")
                .containsEntry(6, "No student with this matric number");
        assertThat(texts(b.get("missing"), "fullName")).containsExactlyInAnyOrder("Chidi Nwosu", "Tola Bakare");

        // LX-04d: Chidi's score was 68, typed as 74; the other two rows are skipped.
        JsonNode fixed = ok(put(igeB, "/api/v1/exam/exams/" + gstExamId + "/scores/batches/" + batch + "/rows/3", Map.of("matricNumber", "WU/ODL/24/0154", "score", 68)), 200);
        assertThat(fixed.get("message").asText()).isEqualTo("Row 3 is ready");
        ok(igeB.post("/api/v1/exam/exams/" + gstExamId + "/scores/batches/" + batch + "/rows/5/skip", Map.of()), 200);
        JsonNode skipped = ok(igeB.post("/api/v1/exam/exams/" + gstExamId + "/scores/batches/" + batch + "/rows/6/skip", Map.of()), 200);
        assertThat(texts(skipped.get("missing"), "fullName")).containsExactly("Tola Bakare");
        assertThat(error(igeB.post("/api/v1/exam/exams/" + gstExamId + "/scores/batches/" + batch + "/confirm", Map.of()), 409)).isEqualTo("missing_undecided");
        // LX-04c: Tola sat; her script turned up late with 41.
        assertThat(error(put(igeB, "/api/v1/exam/exams/" + gstExamId + "/scores/batches/" + batch + "/missing/" + tolaId, Map.of("decision", "SCORE", "score", 71)), 400))
                .isEqualTo("invalid");
        ok(put(igeB, "/api/v1/exam/exams/" + gstExamId + "/scores/batches/" + batch + "/missing/" + tolaId, Map.of("decision", "SCORE", "score", 41)), 200);
        JsonNode done = ok(igeB.post("/api/v1/exam/exams/" + gstExamId + "/scores/batches/" + batch + "/confirm", Map.of()), 200);
        assertThat(done.get("added").asInt()).isEqualTo(3);
        assertThat(done.get("absent").asInt()).isEqualTo(1);
        assertThat(done.get("skipped").asInt()).isEqualTo(2);
        assertThat(done.get("registered").asInt()).isEqualTo(4);
        assertThat(done.get("message").asText()).isEqualTo("3 scores added · 1 absent · 0 incomplete");

        JsonNode results = ok(kayodeB.get("/api/v1/exam/exams/" + gstExamId + "/results"), 200);
        Map<String, JsonNode> byMatric = new HashMap<>();
        for (JsonNode r : results.get("items")) byMatric.put(r.get("matricNumber").asText(), r);
        assertThat(byMatric.get("WU/ODL/24/0153").get("score").asDouble()).isEqualTo(58.0);
        assertThat(byMatric.get("WU/ODL/24/0154").get("score").asDouble()).isEqualTo(68.0);
        assertThat(byMatric.get("WU/ODL/24/0220").get("score").asDouble()).isEqualTo(41.0);
        assertThat(byMatric.get("WU/ODL/24/0219").get("status").asText()).isEqualTo("ABSENT");

        // LX-03b: typed scores for one centre go through the same check.
        JsonNode typed = ok(igeB.post("/api/v1/exam/exams/" + gstExamId + "/scores/check", Map.of("centreId", lagosId,
                "rows", List.of(Map.of("matricNumber", "WU/ODL/24/0219", "score", 52), Map.of("matricNumber", "WU/ODL/24/0220", "absent", true)))), 201);
        assertThat(typed.get("source").asText()).isEqualTo("TYPED");
        assertThat(typed.get("ready").asInt()).isEqualTo(2);
        assertThat(typed.get("missingCount").asInt()).as("only Lagos is expected").isZero();

        JsonNode done2 = ok(igeB.post("/api/v1/exam/exams/" + gstExamId + "/marking/complete", Map.of()), 200);
        assertThat(done2.get("status").asText()).isEqualTo("MARKED");
        JsonNode progress = ok(kayodeB.get("/api/v1/exam/marking"), 200);
        assertThat(progress.at("/cards/paperIn").asInt()).isEqualTo(1);
        assertThat(progress.at("/cards/paperTotal").asInt()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ the rest

    @Test
    @Order(11)
    void theListsAndTheRemaining() {
        JsonNode list = ok(belloB.get("/api/v1/exam/exams"), 200);
        assertThat(list.get("items")).hasSize(1);
        assertThat(list.at("/items/0/status").asText()).isEqualTo("MARKED");
        assertThat(list.at("/items/0/questionsLabel").asText()).isEqualTo("40 + 3 theory");
        assertThat(list.at("/items/0/durationLabel").asText()).isEqualTo("1 hr 30 min");
        JsonNode officer = ok(kayodeB.get("/api/v1/exam/exams"), 200);
        assertThat(officer.get("items")).hasSize(2);
        assertThat(officer.get("courses")).isEmpty();
        // The bank can be unlocked with a reason; the published exam keeps its snapshot.
        assertThat(error(kayodeB.post("/api/v1/exam/banks/" + bankId + "/unlock", Map.of("reason", "x")), 400)).isEqualTo("invalid");
        JsonNode open = ok(kayodeB.post("/api/v1/exam/banks/" + bankId + "/unlock", Map.of("reason", "Two questions need a correction before the make-up sitting.")), 200);
        assertThat(open.get("status").asText()).isEqualTo("OPEN");
        assertThat(error(kayodeB.post("/api/v1/exam/exams/" + examId + "/remind", Map.of()), 409)).isEqualTo("marking_complete");
        System.out.println("Load test: java scripts/load/ExamLoad.java --gateway " + gw + " --host " + host + " --exam " + examId);
    }
}
