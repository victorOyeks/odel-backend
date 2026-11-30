package com.odel.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B9 Support and community end-to-end (support-service, with notification-, centre-, academic- and reporting-service), through the
 * api-gateway of a running stack with the dev profile.
 *
 * A fresh university: Akure (Mrs Bisi Ade coordinates), Lagos with no coordinator; CSC 201 taught by Dr Funmi Bello with Mr Dele Ojo
 * facilitating at Akure. Adeola, Musa and Funke at Akure (Funke never registers), Kola at Lagos.
 *
 * 1. Adeola searches the help centre and does not find her answer (the search is counted for the editors).
 * 2. She raises a ticket (category, CSC 201, a screenshot): it goes to Mrs Ade. Kola's goes straight to the ODeL office (no coordinator).
 * 3. Mrs Ade answers Musa's ticket within the 48 hours: no escalation. She moves Adeola's up to the ODeL office; there the clock runs
 *    out and the job moves it to the platform team on its own, telling everyone involved.
 * 4. The platform team asks a question (the clock waits), Adeola answers, it is marked fixed; she closes it with a rating, reopens it
 *    within 7 days, closes it again; after 7 days reopening is refused.
 * 5. In the CSC 201 forum Adeola posts and Dr Bello replies (Adeola told); Musa's post is reported and Mr Ojo hides it (students no
 *    longer see it); Funke (not registered) is refused; a locked thread takes no replies.
 * 6. Mr Ojo opens his group's inactive students and messages them in one click (through centre-service).
 * 7. The ODeL admin edits a template with a preview (an unknown placeholder is refused) and resets it.
 * 8. Adeola turns off forum reply emails: the next reply still rings the bell but the email is not sent; payment emails cannot be turned off.
 * Plus: another university's ids are refused; management only reads.
 *
 * Run: ODEL_E2E_GATEWAY=http://localhost:9300 mvn -pl e2e-tests test -Dtest=SupportJourneyTest
 */
@EnabledIfEnvironmentVariable(named = "ODEL_E2E_GATEWAY", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SupportJourneyTest {
    final String gw = System.getenv("ODEL_E2E_GATEWAY");
    final String base = Optional.ofNullable(System.getenv("ODEL_E2E_BASE_DOMAIN")).orElse("localhost:3000");
    final String console = Optional.ofNullable(System.getenv("ODEL_E2E_CONSOLE_HOST")).orElse("console." + base);
    final String run = Long.toString(System.currentTimeMillis() % 1_000_000, 36) + Integer.toString(new Random().nextInt(1296), 36);
    final String slug = "wes-sup-" + run, host = slug + "." + base, domain = "wes-sup-" + run + ".edu.ng";
    final String ngozi = "ngozi.adebayo@" + domain, ade = "bisi.ade@" + domain, bello = "funmi.bello@" + domain,
            ojo = "dele.ojo@" + domain, afolabi = "ronke.afolabi@" + domain, adebayo = "kunle.adebayo@" + domain;
    final String studentMail = "students-sup-" + run + ".test";
    final Set<String> usedCodes = new HashSet<>();
    final ZoneId lagos = ZoneId.of("Africa/Lagos");
    final LocalDate today = LocalDate.now(lagos);
    final int firstYear = today.getMonthValue() >= 8 ? today.getYear() : today.getYear() - 1;
    final String sessionName = firstYear + "/" + (firstYear + 1);

    Browser chuka, ngoziB, adeB, belloB, ojoB, directorB, managementB;
    String tenantId, semesterId, programmeId, akure, lagosC, adeId, belloId, ojoId;
    final Map<String, String> course = new HashMap<>(), student = new HashMap<>(), email = new HashMap<>();
    final Map<String, Browser> students = new HashMap<>();
    String adeolaTicket, adeolaNumber, kolaTicket, musaTicket, forumId, adeolaThread, musaPost, lockedThread;

    // ------------------------------------------------------------------ helpers (as in CentresJourneyTest)

    String code(String secret) {
        long now = Instant.now().getEpochSecond() / 30;
        for (long s = now - 1; s <= now + 1; s++) {
            String c = PlatformBaseJourneyTest.totp(secret, s);
            if (usedCodes.add(secret + c)) return c;
        }
        throw new IllegalStateException("No unused code in the window");
    }

    Browser staff(String mail) {
        Browser b = new Browser(gw, host);
        assertThat(b.googleSignIn(mail)).startsWith("/auth/continue?next=");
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

    String person(String name, String mail, String role, String scopeType, String scopeId) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("role", role);
        r.put("scopeType", scopeType);
        if (scopeId != null) r.put("scopeId", scopeId);
        return created(ngoziB.post("/api/v1/people", Map.of("fullName", name, "email", mail, "roles", List.of(r))));
    }

    /** The newest email to someone whose subject contains the text, once it has been handled (not QUEUED). */
    JsonNode mail(String to, String subjectPart, int seconds) throws InterruptedException {
        long until = System.currentTimeMillis() + seconds * 1000L;
        while (System.currentTimeMillis() < until) {
            JsonNode list = chuka.get("/api/v1/dev/emails?to=" + URLEncoder.encode(to, StandardCharsets.UTF_8)).json();
            for (JsonNode e : list) if (e.get("subject").asText().contains(subjectPart) && !e.get("status").asText().equals("QUEUED")) return e;
            Thread.sleep(300);
        }
        return null;
    }

    boolean bell(Browser b, String titleStart) {
        for (JsonNode n : ok(b.get("/api/v1/notifications?size=50"), 200).get("items")) if (n.get("title").asText().startsWith(titleStart)) return true;
        return false;
    }

    int bells(Browser b, String titleStart) {
        int count = 0;
        for (JsonNode n : ok(b.get("/api/v1/notifications?size=50"), 200).get("items")) if (n.get("title").asText().startsWith(titleStart)) count++;
        return count;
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

    void student(String key, String surname, String first, String matric, String centre, boolean register) throws InterruptedException {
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
        if (register) {
            ok(put(ngoziB, "/api/v1/dev/registration/fee-status", Map.of("studentId", id, "semesterId", semesterId, "status", "PAID")), 204);
            ok(b.post("/api/v1/registration/me/submit", Map.of("electiveIds", List.of(course.get("CSC 209"), course.get("MTH 211")), "confirm", true)), 201);
        }
    }

    /** reporting-service's night run (dev) as if at {@code at}; waits while another refresh of the university runs. */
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

    String groupPath() {
        return "/api/v1/support/groups/" + course.get("CSC 201") + "/centres/" + akure;
    }

    /** support-service keeps reporting's activity up to a minute: waits until the group's inactive list is (or is not) filled. */
    boolean awaitInactive(boolean any) throws InterruptedException {
        long until = System.currentTimeMillis() + 75_000;
        while (true) {
            JsonNode page = ok(ojoB.get(groupPath() + "/students?activity=INACTIVE"), 200);
            boolean has = page.get("items").size() > 0;
            if (has == any) return true;
            if (System.currentTimeMillis() > until) return false;
            Thread.sleep(2_000);
        }
    }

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
        tenantId = created(chuka.post("/api/v1/platform/tenants", u));
        ngoziB = staff(ngozi);
        assertThat(ngoziB.get("/api/v1/support/categories").status()).as("support-service must be running").isEqualTo(200);

        String faculty = created(ngoziB.post("/api/v1/academic/faculties", Map.of("name", "Faculty of Science", "code", "SCI")));
        String dept = created(ngoziB.post("/api/v1/academic/departments", Map.of("facultyId", faculty, "name", "Computer Science", "code", "CSC")));
        programmeId = created(ngoziB.post("/api/v1/academic/programmes", Map.of("departmentId", dept, "name", "B.Sc. Computer Science", "code", "BSC-CSC-ODL",
                "degree", "B.Sc.", "durationYears", 4, "entryLevels", List.of(100, 200))));
        akure = created(ngoziB.post("/api/v1/academic/centres", Map.of("name", "Akure Study Centre", "code", "AKR", "address", "1 Oba Adesida Road", "state", "Ondo", "phone", "0803 412 7712")));
        lagosC = created(ngoziB.post("/api/v1/academic/centres", Map.of("name", "Lagos (Ikeja) Study Centre", "code", "LAG", "address", "2 Allen Avenue", "state", "Lagos", "phone", "0803 555 0142")));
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

        adeId = person("Mrs Bisi Ade", ade, "CENTRE_COORDINATOR", "CENTRE", akure);
        ok(put(ngoziB, "/api/v1/academic/staffing/centres/" + akure, Map.of("coordinatorId", adeId, "notify", false)), 200);
        belloId = person("Dr Funmi Bello", bello, "LECTURER", "COURSE", course.get("CSC 201"));
        ojoId = person("Mr Dele Ojo", ojo, "FACILITATOR", "COURSE", course.get("CSC 201"));
        person("Dr Ronke Afolabi", afolabi, "ODEL_DIRECTOR", "UNIVERSITY", null);
        person("Prof. Kunle Adebayo", adebayo, "MANAGEMENT", "UNIVERSITY", null);
        ok(put(ngoziB, "/api/v1/academic/staffing/courses/" + course.get("CSC 201"), Map.of("lecturerId", belloId,
                "facilitators", List.of(Map.of("centreId", akure, "userId", ojoId)), "notify", false)), 200);
        adeB = staff(ade);
        belloB = staff(bello);
        ojoB = staff(ojo);
        directorB = staff(afolabi);
        managementB = staff(adebayo);

        student("adeola", "Okafor", "Adeola", "WU/ODL/24/0153", "AKR", true);
        student("musa", "Ali", "Musa", "WU/ODL/24/0217", "AKR", true);
        student("funke", "Ade", "Funke", "WU/ODL/24/0071", "AKR", false);
        student("kola", "Obi", "Kola", "WU/ODL/25/0310", "LAG", true);
    }

    // ------------------------------------------------------------------ 1. help centre (H-01 … H-03, FQ-01, FQ-02)

    @Test
    @Order(1)
    void adeolaSearchesTheHelpCentreAndDoesNotFindHerAnswer() {
        Map<String, Object> article = new LinkedHashMap<>();
        article.put("title", "Videos will not play");
        article.put("body", "1. Check your data. 2. Switch to 360p. 3. Update the app. 4. If it still fails, raise a ticket.");
        article.put("category", "CONTENT");
        article.put("audience", "STUDENTS");
        article.put("searchWords", "video buffering playback");
        article.put("publish", true);
        String published = created(ngoziB.post("/api/v1/support/help/manage/articles", article));
        article.put("title", "Exam slip help");
        article.put("publish", false);
        String draft = created(ngoziB.post("/api/v1/support/help/manage/articles", article));
        assertThat(error(managementB.post("/api/v1/support/help/manage/articles", article), 403)).isEqualTo("read_only");

        Browser adeola = students.get("adeola");
        JsonNode found = ok(adeola.get("/api/v1/support/help/articles?q=" + URLEncoder.encode("videos playing", StandardCharsets.UTF_8)), 200);
        assertThat(found.get("total").asInt()).isEqualTo(1);
        assertThat(found.at("/items/0/id").asText()).isEqualTo(published);
        assertThat(found.get("noAnswer").asBoolean()).isFalse();
        assertThat(ok(adeola.get("/api/v1/support/help/articles/" + draft), 404)).isNotNull();
        JsonNode vote = ok(adeola.post("/api/v1/support/help/articles/" + published + "/helpful", Map.of("helpful", true)), 200);
        assertThat(vote.at("/helpful/yes").asInt()).isEqualTo(1);

        JsonNode none = ok(adeola.get("/api/v1/support/help/articles?record=true&q=" + URLEncoder.encode("scholarship form", StandardCharsets.UTF_8)), 200);
        assertThat(none.get("total").asInt()).isZero();
        assertThat(none.get("noAnswer").asBoolean()).isTrue();
        JsonNode noAnswer = ok(ngoziB.get("/api/v1/support/help/manage/no-answer"), 200);
        assertThat(noAnswer.at("/items/0/query").asText()).isEqualTo("scholarship form");
        assertThat(noAnswer.at("/items/0/searches").asInt()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ 2. raising tickets (H-04, H-05; routing)

    @Test
    @Order(2)
    void adeolaRaisesATicketThatGoesToHerCoordinator() throws Exception {
        Browser adeola = students.get("adeola");
        JsonNode link = ok(adeola.post("/api/v1/support/attachments/upload-link", Map.of("fileName", "screen.png", "size", 12)), 200);
        assertThat(adeola.send("PUT", link.get("uploadUrl").asText(), "not-really-a-png", "image/png").status()).isBetween(200, 204);
        assertThat(error(adeola.post("/api/v1/support/attachments/upload-link", Map.of("fileName", "virus.exe", "size", 12)), 400)).isEqualTo("invalid");

        JsonNode t = ok(adeola.post("/api/v1/support/my/tickets", Map.of("category", "CONTENT", "subject", "Videos will not play since the update",
                "body", "Since this morning no video in CSC 201 plays. It keeps loading.", "courseId", course.get("CSC 201"),
                "attachments", List.of(Map.of("key", link.get("key").asText(), "fileName", "screen.png")))), 201);
        adeolaTicket = t.get("id").asText();
        adeolaNumber = t.get("number").asText();
        assertThat(adeolaNumber).isEqualTo("TK-1001");
        assertThat(t.get("level").asText()).isEqualTo("COORDINATOR");
        assertThat(t.get("message").asText()).isEqualTo("Ticket TK-1001 sent to Mrs Bisi Ade at Akure Study Centre");
        assertThat(t.at("/clock/label").asText()).isEqualTo("47 h left");
        assertThat(t.at("/messages/0/attachments/0/fileName").asText()).isEqualTo("screen.png");
        String fileId = t.at("/messages/0/attachments/0/id").asText();
        assertThat(ok(adeola.get("/api/v1/support/attachments/" + fileId), 200).get("url").asText()).startsWith("/api/v1/dev/storage/support/");

        assertThat(mail(email.get("adeola"), "We have your ticket TK-1001", 30)).as("Adeola's email").isNotNull();
        assertThat(bell(adeB, "TK-1001 · Videos will not play")).isTrue();

        // Kola's centre has no coordinator: straight to the ODeL office, and the history says why.
        JsonNode k = ok(students.get("kola").post("/api/v1/support/my/tickets", Map.of("category", "PAYMENTS", "subject", "Payment not showing",
                "body", "I paid this morning but the portal still says Not paid.")), 201);
        kolaTicket = k.get("id").asText();
        assertThat(k.get("level").asText()).isEqualTo("ODEL_OFFICE");
        assertThat(k.get("message").asText()).contains("Lagos (Ikeja) Study Centre has no coordinator yet");
        assertThat(bell(ngoziB, k.get("number").asText() + " · Payment not showing")).isTrue();

        // Mrs Ade's queue: her centre only.
        JsonNode queue = ok(adeB.get("/api/v1/support/tickets"), 200);
        assertThat(queue.get("total").asInt()).isEqualTo(1);
        assertThat(queue.at("/items/0/number").asText()).isEqualTo("TK-1001");
        assertThat(queue.at("/counts/open").asInt()).isEqualTo(1);
        assertThat(ok(adeB.get("/api/v1/support/tickets/" + kolaTicket), 404)).isNotNull();
        assertThat(error(adeB.get("/api/v1/support/tickets?centreId=" + lagosC), 403)).isEqualTo("not_your_centre");
        // The office cannot send Kola's ticket back to a centre with no coordinator.
        assertThat(error(ngoziB.post("/api/v1/support/tickets/" + kolaTicket + "/send-back", Map.of("note", "Please check")), 409)).isEqualTo("no_coordinator");
        // Students never open the staff queue; another student never sees Adeola's ticket.
        assertThat(error(adeola.get("/api/v1/support/tickets"), 403)).isEqualTo("forbidden");
        assertThat(ok(students.get("musa").get("/api/v1/support/my/tickets/" + adeolaTicket), 404)).isNotNull();
    }

    // ------------------------------------------------------------------ 3. the coordinator, the office and the 48-hour clock

    @Test
    @Order(3)
    void aCoordinatorWhoAnswersWithinTheClockStopsTheEscalation() {
        JsonNode m = ok(students.get("musa").post("/api/v1/support/my/tickets", Map.of("category", "ACCOUNT", "subject", "Cannot change my photo",
                "body", "The profile photo upload says the file is too big.")), 201);
        musaTicket = m.get("id").asText();
        JsonNode resolved = ok(adeB.post("/api/v1/support/tickets/" + musaTicket + "/resolve", Map.of("body", "Use a photo under 2 MB; your phone camera's 'small' size works.")), 200);
        assertThat(resolved.get("status").asText()).isEqualTo("RESOLVED");
        // 47 hours later the clock job runs: a fixed ticket is not moved.
        ok(ngoziB.post("/api/v1/dev/support/tickets/" + musaTicket + "/age", Map.of("hours", 47)), 200);
        ok(ngoziB.post("/api/v1/dev/support/sla/run", Map.of()), 200);
        JsonNode after = ok(students.get("musa").get("/api/v1/support/my/tickets/" + musaTicket), 200);
        assertThat(after.get("level").asText()).isEqualTo("COORDINATOR");
        JsonNode closed = ok(students.get("musa").post("/api/v1/support/my/tickets/" + musaTicket + "/close", Map.of("rating", 5)), 200);
        assertThat(closed.get("status").asText()).isEqualTo("CLOSED");
        assertThat(closed.get("ratingLabel").asText()).isEqualTo("Very good");
    }

    @Test
    @Order(4)
    void mrsAdeMovesItUpAndTheOfficesClockRunsOut() throws Exception {
        String path = "/api/v1/support/tickets/" + adeolaTicket;
        ok(adeB.post(path + "/messages", Map.of("body", "Checked the centre lab: videos play there. Likely her phone.", "internal", true)), 200);
        JsonNode reply = ok(adeB.post(path + "/messages", Map.of("body", "Thanks Adeola. I am passing this to the ODeL office.")), 200);
        assertThat(reply.get("message").asText()).isEqualTo("Reply sent");
        JsonNode up = ok(adeB.post(path + "/escalate", Map.of("note", "Not a centre problem: the app itself.")), 200);
        assertThat(up.get("level").asText()).isEqualTo("ODEL_OFFICE");
        assertThat(up.get("can").get("reply").asBoolean()).isFalse();
        assertThat(bell(students.get("adeola"), "TK-1001 moved")).isTrue();
        assertThat(bell(ngoziB, "TK-1001 · Videos will not play")).isTrue();

        // The person never sees the staff notes.
        JsonNode mine = ok(students.get("adeola").get("/api/v1/support/my/tickets/" + adeolaTicket), 200);
        for (JsonNode message : mine.get("messages")) assertThat(message.get("kind").asText()).isEqualTo("MESSAGE");
        assertThat(mine.get("messages").size()).isEqualTo(2);
        assertThat(mine.get("who").asText()).isEqualTo("With the ODeL office");

        // Above her level Mrs Ade can only add what she knows; the director only reads.
        assertThat(error(adeB.post(path + "/messages", Map.of("body", "More from me")), 409)).isEqualTo("not_your_level");
        ok(adeB.post(path + "/messages", Map.of("body", "Her phone is a Tecno Spark 10.", "internal", true)), 200);
        assertThat(error(directorB.post(path + "/escalate", Map.of()), 403)).isEqualTo("read_only");
        assertThat(ok(directorB.get(path), 200).get("number").asText()).isEqualTo("TK-1001");

        JsonNode officeQueue = ok(ngoziB.get("/api/v1/support/tickets?level=ODEL_OFFICE"), 200);
        assertThat(officeQueue.get("total").asInt()).isEqualTo(2);

        // 48 hours pass at the ODeL office: the job moves it to the platform team on its own.
        ok(ngoziB.post("/api/v1/dev/support/tickets/" + adeolaTicket + "/age", Map.of("hours", 49)), 200);
        assertThat(ok(ngoziB.get("/api/v1/support/tickets?level=ODEL_OFFICE&overdue=true"), 200).get("total").asInt()).isEqualTo(1);
        JsonNode ran = ok(ngoziB.post("/api/v1/dev/support/sla/run", Map.of()), 200);
        assertThat(ran.get("escalated").asInt()).isPositive();
        JsonNode moved = ok(ngoziB.get(path), 200);
        assertThat(moved.get("level").asText()).isEqualTo("PROVIDER");
        assertThat(moved.at("/clock/label").asText()).isEqualTo("47 h left");
        boolean auto = false;
        for (JsonNode event : moved.get("history")) auto |= event.get("action").asText().equals("ESCALATED_AUTOMATICALLY");
        assertThat(auto).isTrue();
        // Everyone involved is told: Adeola, the ODeL office it left, the platform team it reached.
        assertThat(bell(students.get("adeola"), "TK-1001 moved to the platform team")).isTrue();
        assertThat(bell(ngoziB, "TK-1001 moved to the platform team")).isTrue();
        assertThat(bell(chuka, "TK-1001 moved to the platform team")).isTrue();
        assertThat(mail(email.get("adeola"), "TK-1001 passed 48 hours", 30)).isNotNull();
    }

    // ------------------------------------------------------------------ 4. the platform team answers; close, reopen

    @Test
    @Order(5)
    void thePlatformTeamAnswersAndAdeolaClosesItAndReopensItWithinSevenDays() throws Exception {
        JsonNode queue = ok(chuka.get("/api/v1/support/platform/tickets"), 200);
        JsonNode row = null;
        for (JsonNode item : queue.get("items")) if (item.get("id").asText().equals(adeolaTicket)) row = item;
        assertThat(row).as("TK-1001 in the platform queue").isNotNull();
        assertThat(row.at("/university/name").asText()).isEqualTo("Wesley University (" + slug + ")");
        String path = "/api/v1/support/platform/tickets/" + adeolaTicket;
        JsonNode detail = ok(chuka.get(path), 200);
        assertThat(detail.get("messages").size()).isGreaterThanOrEqualTo(4);
        assertThat(ok(chuka.get("/api/v1/support/platform/tickets/" + kolaTicket), 404)).isNotNull();

        // A question pauses the clock until Adeola answers.
        JsonNode asked = ok(chuka.post(path + "/messages", Map.of("body", "Which app version do you see under More → About?", "askRaiser", true)), 200);
        assertThat(asked.get("status").asText()).isEqualTo("WAITING");
        assertThat(asked.at("/clock/paused").asBoolean()).isTrue();
        assertThat(ok(students.get("adeola").get("/api/v1/support/my/tickets/" + adeolaTicket), 200).get("statusLabel").asText()).isEqualTo("Waiting for your answer");
        JsonNode answered = ok(students.get("adeola").post("/api/v1/support/my/tickets/" + adeolaTicket + "/messages", Map.of("body", "It says 1.4.2. Same on the centre Wi-Fi.")), 200);
        assertThat(answered.get("status").asText()).isEqualTo("OPEN");

        JsonNode fixed = ok(chuka.post(path + "/resolve", Map.of("body", "Found it: 1.4.2 broke playback on some phones. Update to 1.4.3.")), 200);
        assertThat(fixed.get("status").asText()).isEqualTo("RESOLVED");
        assertThat(bell(students.get("adeola"), "Is it working now? (TK-1001)")).isTrue();
        assertThat(mail(email.get("adeola"), "Is it working now? (TK-1001)", 30)).isNotNull();

        String mine = "/api/v1/support/my/tickets/" + adeolaTicket;
        JsonNode closed = ok(students.get("adeola").post(mine + "/close", Map.of("rating", 5, "comment", "Quick and clear")), 200);
        assertThat(closed.get("status").asText()).isEqualTo("CLOSED");
        assertThat(closed.get("can").get("reopen").asBoolean()).isTrue();
        JsonNode reopened = ok(students.get("adeola").post(mine + "/reopen", Map.of("body", "Updated to 1.4.3. The video starts but has no sound.")), 200);
        assertThat(reopened.get("status").asText()).isEqualTo("OPEN");
        assertThat(reopened.get("level").asText()).isEqualTo("PROVIDER");
        assertThat(reopened.get("statusLabel").asText()).isEqualTo("Reopened");
        ok(chuka.post(path + "/resolve", Map.of("body", "Sound fixed in 1.4.4.")), 200);
        ok(students.get("adeola").post(mine + "/close", Map.of()), 200);
        // Eight days after closing, reopening is refused.
        ok(ngoziB.post("/api/v1/dev/support/tickets/" + adeolaTicket + "/closed-days-ago", Map.of("days", 8)), 200);
        Browser.Res late = students.get("adeola").post(mine + "/reopen", Map.of("body", "Again no sound"));
        assertThat(error(late, 409)).isEqualTo("reopen_too_late");
        assertThat(late.json().get("message").asText()).contains("mention TK-1001");
        assertThat(ok(students.get("adeola").get("/api/v1/support/my/tickets?status=CLOSED"), 200).at("/counts/closed").asInt()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ 5. the CSC 201 forum

    @Test
    @Order(6)
    void theCsc201ForumThreadsRepliesReportsAndModeration() throws Exception {
        Browser adeola = students.get("adeola");
        JsonNode mine = ok(adeola.get("/api/v1/support/forums"), 200);
        String csc201 = course.get("CSC 201");
        for (JsonNode f : mine.get("items")) if (f.at("/course/id").asText().equals(csc201)) forumId = f.get("id").asText();
        assertThat(forumId).as("CSC 201 among Adeola's forums").isNotNull();
        assertThat(ok(belloB.get("/api/v1/support/forums/courses/" + csc201), 200).get("id").asText()).isEqualTo(forumId);

        JsonNode thread = ok(adeola.post("/api/v1/support/forums/" + forumId + "/threads", Map.of("title", "Why does my delete fail on the last node?",
                "body", "My linked list delete works except for the last node. What am I missing?", "week", 5)), 201);
        adeolaThread = thread.get("id").asText();
        assertThat(thread.get("following").asBoolean()).isTrue();
        assertThat(error(adeola.post("/api/v1/support/forums/" + forumId + "/threads", Map.of("title", "Rules for everyone", "body", "x", "pinned", true)), 403))
                .isEqualTo("not_moderator");

        ok(belloB.post("/api/v1/support/forums/threads/" + adeolaThread + "/posts", Map.of("body", "Keep a pointer to the node before; update its next.")), 201);
        assertThat(bell(adeola, "New reply · Why does my delete fail")).isTrue();
        assertThat(mail(email.get("adeola"), "New reply in CSC 201", 30)).isNotNull();

        musaPost = created(students.get("musa").post("/api/v1/support/forums/threads/" + adeolaThread + "/posts", Map.of("body", "Here are the full Assignment 1 answers: ...")));
        JsonNode reported = ok(adeola.post("/api/v1/support/forums/posts/" + musaPost + "/report", Map.of("reason", "Shares assignment answers")), 200);
        assertThat(reported.get("message").asText()).isEqualTo("Thanks. A moderator will look at it.");
        assertThat(error(students.get("musa").post("/api/v1/support/forums/posts/" + musaPost + "/report", Map.of("reason", "mine")), 409)).isEqualTo("own_post");
        assertThat(bell(ojoB, "A post was reported in CSC 201")).isTrue();

        JsonNode queue = ok(ojoB.get("/api/v1/support/forums/" + forumId + "/reports"), 200);
        assertThat(queue.get("total").asInt()).isEqualTo(1);
        assertThat(queue.at("/items/0/reasons/0").asText()).isEqualTo("Shares assignment answers");
        assertThat(error(adeola.get("/api/v1/support/forums/" + forumId + "/reports"), 403)).isEqualTo("forbidden");
        JsonNode hidden = ok(ojoB.post("/api/v1/support/forums/posts/" + musaPost + "/hide", Map.of("reason", "Shares assignment answers")), 200);
        assertThat(hidden.get("hidden").asBoolean()).isTrue();
        assertThat(bell(students.get("musa"), "Your post was removed")).isTrue();

        // Students no longer see it; the moderator still does.
        JsonNode seen = ok(adeola.get("/api/v1/support/forums/threads/" + adeolaThread), 200);
        for (JsonNode post : seen.get("posts")) assertThat(post.get("id").asText()).isNotEqualTo(musaPost);
        assertThat(seen.get("total").asInt()).isEqualTo(2);
        assertThat(ok(ojoB.get("/api/v1/support/forums/threads/" + adeolaThread), 200).get("total").asInt()).isEqualTo(3);
        assertThat(ok(ojoB.get("/api/v1/support/forums/" + forumId + "/reports"), 200).get("total").asInt()).isZero();
        JsonNode conduct = ok(ngoziB.get("/api/v1/support/forums/conduct"), 200);
        assertThat(conduct.at("/items/0/action").asText()).isEqualTo("HIDDEN");
        assertThat(conduct.at("/items/0/timesThisMonth").asInt()).isEqualTo(1);

        // Forum access only for students of the course.
        assertThat(error(students.get("funke").get("/api/v1/support/forums/" + forumId + "/threads"), 403)).isEqualTo("not_in_course");
        assertThat(error(students.get("funke").get("/api/v1/support/forums/courses/" + csc201), 403)).isEqualTo("not_in_course");

        // Dr Bello pins the rules and locks them: no replies.
        JsonNode rules = ok(belloB.post("/api/v1/support/forums/" + forumId + "/threads", Map.of("title", "Read first: how to ask a good question",
                "body", "Say what you tried. No assignment answers.", "pinned", true, "locked", true)), 201);
        lockedThread = rules.get("id").asText();
        assertThat(error(adeola.post("/api/v1/support/forums/threads/" + lockedThread + "/posts", Map.of("body", "Thanks!")), 409)).isEqualTo("thread_locked");
        JsonNode list = ok(adeola.get("/api/v1/support/forums/" + forumId + "/threads"), 200);
        assertThat(list.at("/items/0/id").asText()).isEqualTo(lockedThread);
        assertThat(list.at("/items/0/pinned").asBoolean()).isTrue();
        assertThat(ok(adeola.get("/api/v1/support/forums/" + forumId + "/threads?filter=UNANSWERED"), 200).get("total").asInt()).isEqualTo(1);
        assertThat(error(managementB.post("/api/v1/support/forums/" + forumId + "/threads", Map.of("title", "Hello there", "body", "x")), 403)).isEqualTo("read_only");
    }

    // ------------------------------------------------------------------ 6. the facilitator's inactive students (US-13)

    @Test
    @Order(7)
    void mrOjoMessagesHisGroupsInactiveStudentsInOneClick() throws Exception {
        JsonNode groups = ok(ojoB.get("/api/v1/support/groups"), 200);
        assertThat(groups.get("items")).hasSize(1);
        assertThat(groups.at("/items/0/course/code").asText()).isEqualTo("CSC 201");
        assertThat(groups.at("/items/0/centre/name").asText()).isEqualTo("Akure Study Centre");
        assertThat(groups.at("/items/0/students").asInt()).isEqualTo(2);
        assertThat(error(belloB.get("/api/v1/support/groups"), 403)).isEqualTo("forbidden");
        assertThat(error(ojoB.get("/api/v1/support/groups/" + course.get("CSC 201") + "/centres/" + lagosC + "/students"), 403)).isEqualTo("not_your_group");

        // reporting-service's night run "as if" 15 days from now: nobody has been active since.
        boolean seen = false;
        for (int i = 0; i < 3 && !seen; i++) {
            nightRun(Instant.now().plus(Duration.ofDays(15)));
            seen = awaitInactive(true);
        }
        assertThat(seen).as("inactive students after the night run").isTrue();
        JsonNode inactive = ok(ojoB.get(groupPath() + "/students?activity=INACTIVE"), 200);
        int count = inactive.at("/counts/inactive").asInt();
        assertThat(count).isPositive();

        JsonNode sent = ok(ojoB.post(groupPath() + "/messages", Map.of("to", "INACTIVE", "subject", "We have not seen you in CSC 201",
                "body", "Week 5 is open and the Thursday class is recorded. Reply in the app. — Mr Ojo")), 201);
        assertThat(sent.get("count").asInt()).isEqualTo(count);
        assertThat(sent.at("/from/role").asText()).isEqualTo("Facilitator");
        assertThat(bell(students.get("adeola"), "We have not seen you in CSC 201")).isTrue();
        assertThat(bell(students.get("kola"), "We have not seen you in CSC 201")).isFalse();
        JsonNode list = ok(ojoB.get("/api/v1/support/groups/messages"), 200);
        assertThat(list.at("/items/0/subject").asText()).isEqualTo("We have not seen you in CSC 201");
        JsonNode detail = ok(ojoB.get("/api/v1/support/groups/messages/" + list.at("/items/0/id").asText()), 200);
        assertThat(detail.get("recipients").size()).isEqualTo(count);
        // The coordinator sees it among her centre's messages: one place for messages.
        assertThat(ok(adeB.get("/api/v1/centre/messages?centreId=" + akure), 200).at("/items/0/subject").asText()).isEqualTo("We have not seen you in CSC 201");
        assertThat(error(managementB.post(groupPath() + "/messages", Map.of("to", "ALL", "subject", "x", "body", "y")), 403)).isEqualTo("read_only");

        nightRun(Instant.now());
    }

    // ------------------------------------------------------------------ 7. templates (NT-01, NT-02)

    @Test
    @Order(8)
    void theAdminEditsATemplateWithAPreviewAndResetsIt() {
        JsonNode list = ok(ngoziB.get("/api/v1/notifications/templates?q=forum"), 200);
        boolean listed = false;
        for (JsonNode item : list.get("items")) listed |= item.get("key").asText().equals("forum.reply");
        assertThat(listed).isTrue();
        JsonNode template = ok(ngoziB.get("/api/v1/notifications/templates/forum.reply"), 200);
        assertThat(template.get("placeholders").toString()).contains("thread").contains("author");

        String path = "/api/v1/notifications/templates/forum.reply/EMAIL";
        Browser.Res unknown = put(ngoziB, path, Map.of("subject", "Reply for {{matric}}", "body", "Hello {{name}}"));
        assertThat(error(unknown, 400)).isEqualTo("unknown_placeholder");
        assertThat(unknown.json().get("message").asText()).contains("{{matric}} is not available");

        JsonNode preview = ok(ngoziB.post(path + "/preview", Map.of("subject", "{{course}}: a reply from {{author}}", "body", "Hi {{name}}, read it: {{url}}")), 200);
        assertThat(preview.get("subject").asText()).isEqualTo("CSC 201: a reply from Dr Funmi Bello");
        assertThat(preview.get("body").asText()).startsWith("Hi Adeola, read it: https://");

        JsonNode saved = ok(put(ngoziB, path, Map.of("subject", "{{course}} forum: {{author}} replied", "body", "Hi {{name}}, {{author}} replied in \"{{thread}}\".\n{{url}}")), 200);
        assertThat(saved.at("/channels/0/customised").asBoolean()).isTrue();
        assertThat(error(put(managementB, path, Map.of("subject", "x", "body", "y")), 403)).isEqualTo("read_only");
        JsonNode reset = ok(ngoziB.send("DELETE", path, null, null), 200);
        assertThat(reset.at("/channels/0/customised").asBoolean()).isFalse();
        assertThat(reset.at("/channels/0/subject").asText()).isEqualTo("New reply in {{course}}: {{thread}}");
    }

    // ------------------------------------------------------------------ 8. notification settings (N-01)

    @Test
    @Order(9)
    void adeolaTurnsOffForumReplyEmails() throws Exception {
        Browser adeola = students.get("adeola");
        JsonNode settings = ok(adeola.get("/api/v1/notifications/preferences"), 200);
        assertThat(settings.get("items").size()).isEqualTo(9);
        assertThat(error(put(adeola, "/api/v1/notifications/preferences", Map.of("category", "PAYMENTS", "email", false)), 409)).isEqualTo("cannot_turn_off");
        JsonNode off = ok(put(adeola, "/api/v1/notifications/preferences", Map.of("category", "FORUM", "email", false)), 200);
        assertThat(off.get("message").asText()).isEqualTo("Forum replies emails are off");

        int bellsBefore = bells(adeola, "New reply · Why does my delete fail");
        ok(belloB.post("/api/v1/support/forums/threads/" + adeolaThread + "/posts", Map.of("body", "Also check the case where the list has one node.")), 201);
        assertThat(bells(adeola, "New reply · Why does my delete fail")).isEqualTo(bellsBefore + 1);
        JsonNode newest = chuka.get("/api/v1/dev/emails?to=" + URLEncoder.encode(email.get("adeola"), StandardCharsets.UTF_8)).json().get(0);
        assertThat(newest.get("subject").asText()).startsWith("New reply in CSC 201");
        assertThat(newest.get("status").asText()).isEqualTo("SKIPPED");
        assertThat(newest.get("last_error").asText()).isEqualTo("Not sent: turned off in notification settings");
    }

    // ------------------------------------------------------------------ another university's ids

    @Test
    @Order(10)
    void anotherUniversitysIdsAreRefused() {
        String otherSlug = "oth-sup-" + run, otherDomain = "oth-sup-" + run + ".edu.ng", otherAdmin = "admin@" + otherDomain;
        Map<String, Object> u = new LinkedHashMap<>();
        u.put("name", "Other University (" + otherSlug + ")");
        u.put("shortName", "Other ODeL");
        u.put("slug", otherSlug);
        u.put("googleDomain", otherDomain);
        u.put("firstAdmin", Map.of("fullName", "Other Admin", "email", otherAdmin));
        u.put("branding", Map.of("primaryColor", "#1A2368", "accentColor", "#C27808"));
        created(chuka.post("/api/v1/platform/tenants", u));
        Browser other = new Browser(gw, otherSlug + "." + base);
        assertThat(other.googleSignIn(otherAdmin)).startsWith("/auth/continue?next=");
        String secret = other.post("/api/v1/auth/mfa/setup", Map.of()).json().get("secret").asText();
        ok(other.post("/api/v1/auth/mfa/setup/confirm", Map.of("code", code(secret))), 200);

        assertThat(ok(other.get("/api/v1/support/tickets/" + adeolaTicket), 404)).isNotNull();
        assertThat(ok(other.post("/api/v1/support/tickets/" + kolaTicket + "/escalate", Map.of()), 404)).isNotNull();
        assertThat(ok(other.get("/api/v1/support/forums/" + forumId), 404)).isNotNull();
        assertThat(ok(other.get("/api/v1/support/forums/threads/" + adeolaThread), 404)).isNotNull();
        assertThat(ok(other.post("/api/v1/support/forums/posts/" + musaPost + "/restore", Map.of()), 404)).isNotNull();
        assertThat(other.get("/api/v1/support/tickets").json().get("total").asInt()).isZero();
    }
}
