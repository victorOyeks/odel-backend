# ODeL Platform Backend

The API for the ODeL distance-learning platform. Same shape as hospio-backend and coryd-backend: one Maven
project, one Spring Boot service per module, one Postgres database (a schema per service), one api-gateway.

| Module | Port | Owns |
|---|---|---|
| `api-gateway` | 9300 | The only way in. Routes `/api/v1/**`, works out the university from the browser's host, one Swagger page for all services |
| `identity-service` | 9301 | Staff, student and provider accounts, roles, staff sign-in (Google, Microsoft 365 or emailed code), provider console sign-in (email and password), two-step codes, sessions, student activation, password sign-in and reset, People & roles, the university's audit log |
| `tenant-service` | 9302 | Universities (tenants), branding, provider console |
| `notification-service` | 9303 | Email (Brevo), in-app bell, browser push, templates, background job queue |
| `academic-service` | 9304 | Sessions and semesters, faculties → departments → programmes, course catalogue, study centres and rooms, staffing, versioned grading rules, structure and catalogue CSV imports, the setup checklist (schema `academic`) |
| `student-service` | 9305 | Student records and history, portal CSV import (row-by-row check, then confirm), welcome emails and delivery report, students list and record, moving a student to another centre (schema `student`) |
| `payment-service` | 9306 | The platform fee per student per semester: Paystack (hosted checkout, USSD and transfer by the Charge API) behind a `PaymentGateway` interface with a fake for local work, subaccount split (₦12,000 provider / ₦3,000 centre), signed and idempotent webhook, 30-minute re-check, automatic refund of a second payment, reversals, PDF receipts, the university's payments list and the provider's settlement report (schema `payment`) |
| `registration-service` | 9307 | Course registration per semester: window, compulsory / elective / carry-over courses, unit limits, the fee block (asks payment-service), PDF slip, late registration and course changes decided by the centre coordinator, the registrations report and rules (schema `registration`) |
| `content-service` | 9308 | Teach and learn: a course per semester (offering), weeks that open on a date, ordered items (videos on Bunny Stream behind a `VideoGateway` with a fake for local work, documents in storage, slides and notes converted to PDF by LibreOffice, links, text pages), signed playback per quality with sizes and an audio-only file, progress per student, the lecturer's progress table, announcements, copying last session's course (schema `content`) |
| `live-service` | 9309 | Live classes: the lecturer's Google connection, classes scheduled once or weekly with a Google Meet link (or a pasted Teams/Zoom/other link) behind a `MeetingProvider` with a fake for local work, clash check, reminders 24 h and 30 min before, Join from 10 minutes before, move/cancel told at once, attendance from Meet's participant report or the meeting's participant CSV matched by the matric number in the name, Meet recordings copied from Drive to Bunny into the course week (schema `live`) |
| `exam-service` | 9310 | Exams: a question bank per course (topics, difficulty, single / several answers / true-false / theory with a marking guide, review, CSV or Excel import with a row report, the lock before the exam), exams per course and semester (CBT draw rules by topic and difficulty, a different paper per student drawn from a frozen snapshot, preview, publish; paper exams with a sealed question paper), objective answers marked on submission, theory marked anonymously by the lecturer, paper scores uploaded or typed with a row report, results per student for B6; papers and submissions for cbt-service (schema `exam`) |
| `cbt-service` | 9311 | CBT and the exam timetable: slots by centre, room and time within working computers (centres with "Runs CBT"), carry-over clash check and special slots, eligibility (registered and fee paid), seats and exam slips with a slip code (kept only as a keyed hash), the exam hall (sign-in at the seat by matric number and slip code, the paper cached in the browser, answers synced by sequence number so nothing is lost or counted twice, the server's clock), the exam-day console for invigilators and coordinators, absentees and make-ups; hands finished attempts to exam-service for marking (schema `cbt`) |
| `support-service` | 9317 | Support and community (B9): help tickets that go from the centre coordinator to the ODeL office to the platform team, 48 hours at each level and moved up on their own by a job, a conversation with files and staff-only notes, reopening within 7 days, a rating on close; the help centre (articles with Postgres full-text search, "was this helpful", searches with no answer); course forums with pinned and locked threads, reports and moderation; the facilitator's groups with the inactive students and one-click messages through centre-service (schema `support`) |
| `reporting-service` | 9314 | Reporting: one store per university refreshed every 15 minutes from the other services' internal APIs (students, registrations, fees paid or not, sign-ins, content progress, live attendance, tutorial check-ins, structure, staffing, results); each student's last activity, inactivity decided nightly (14 days, per university), attendance %; the coordinator, director and management dashboards where every number opens its list; course readiness; reports with a preview and an Excel or PDF download; the activity interface centre-service reads (schema `reporting`) |
| `results-service` | 9312 | Results: a score sheet per course and semester (exam scores from exam-service, coursework typed or uploaded until B8), missing scores flagged never zero, totals, grades, GPA and CGPA from each programme's grading rules (read from academic-service, frozen on submission), the approval chain (HOD → faculty board → ODeL director → Senate, configurable; a return always goes to the lecturer), changes after submission (HOD, then the director's sign-off, then Senate notes it), publishing now or scheduled with holds for a conduct case or the university's request (never fees), statements with a verification code, carry-overs to registration, the university portal behind a `PortalGateway` (fake or CSV) with a log per record and retry, the student's results, CGPA history and progress (schema `results`) |
| `centre-service` | 9313 | Study centres (B7): the coordinator's students with registration, fee and activity status (activity from reporting-service), search, filters and paging, a student's record and notes, Excel and PDF exports, in-person sessions (tutorials and paper exams) with a register (present, late, absent, the "some not marked" question, offline batches sent later, corrections with a reason) or a check-in QR that changes every 20 seconds (only listed students, once each, late after a set minute; a typed 6-character code without a camera), centre profile change requests approved by the ODeL office, messages by email and bell to students and (director) to lecturers, HODs and coordinators with delivery per recipient, payments at the centre read-only (schema `centre`) |
| `assessment-service` | 9316 | Assessments (B8): a question bank per course (multiple choice, true/false, fill in the blank, short answer), quizzes with a time limit, attempt limit and open and close dates (the server keeps the clock, every answer is saved on its own, a dropped connection resumes, one tab or device at a time, time-up submits), auto-marking and short answers marked by hand, assignments with a brief, a rubric, a size and type limit, late rules and extensions, uploads with a receipt, an originality check of our own (5-word shingles against the course's other submissions, this session and earlier), marking by the lecturer or the centre's facilitator, release of marks, coursework weights, the gradebook with an Excel export, and the CA sent to the B6 score sheet (schema `assessment`) |
| `common` | (library) | Errors, tenancy, sessions and security, audit log, signed file links, internal calls |
| `e2e-tests` | (tests) | Each build phase's end-to-end journey, run against a running stack |

Later phases add their own services (enrolment and payments, courses, live classes, exams, results...).

How the pieces talk:
- The web app proxies `/api/*` to the gateway with the browser's host in `X-Odel-Host`. The gateway asks
  tenant-service which university that is (cached for a minute) and passes `X-Odel-Tenant-Id` / `-Kind` on.
  Services listen on 127.0.0.1 only, so those headers can be trusted.
- Sessions are in Redis, so every service checks the session cookie itself.
- Services call each other on `/internal/**` with the shared `X-Internal-Key`; the gateway never routes `/internal`.
- Each table carries `tenant_id`; Hibernate `@TenantId` filters every query by the current university.
- One audit log, `app.audit_log`, written by every service.
- Lookups by id go through a repository query (`findInTenant`, or a `findById` overridden with `@Query`): Hibernate's
  `find()` by id skips the `@TenantId` filter, so the inherited `findById` must not be used with an id from a request.

## Code layout

Every service has the same layered packages (as in hospio-backend), the Application class at the root:

```
com.odel.<service>
├── <Service>Application.java   scans com.odel (common included); entities and repositories under it
├── controller                  public endpoints (/api/v1/**), dev-only ones guarded by @ConditionalOnProperty
│   └── internal                /internal/** endpoints for other services
├── service                     business logic (notification-service: service/jobs for the background job queue)
├── repository                  Spring Data repositories
├── entity                      JPA entities
├── dto                         request and response records, grouped per area (<Area>Dtos)
├── client                      calls to other services and outside providers (Google, Brevo, web push)
├── config                      start-up and configuration beans
└── devseed                     dev-only seed data, when a service has any
```

`api-gateway` has `filter` (tenant header, access log) and `config` (service-down handler). `common` keeps its own
sub-packages (audit, files, instrumentation, internal, security, tenancy). Tests mirror the main packages.

## Run locally

```bash
docker compose up -d                 # Postgres :5440 (schemas created on first start), Redis :6390
mvn -q -DskipTests install
scripts/dev/run-all.sh               # every service with the dev profile; logs in target/dev-logs/
scripts/dev/stop-all.sh
```

Gateway: http://localhost:9300. Swagger for every service: http://localhost:9300/swagger-ui.html.
The `dev` profile: a typed-email stand-in for universities' Google and Microsoft sign-in, emails logged (`GET /api/v1/dev/emails`), files on
local disk with signed links, and the provider admin `chuka.obi@odel.dev` created on first start. The provider console signs in
with email and password then the two-step: the first time, use "Set your password" on `console.localhost:3000/sign-in` (the code
is in the dev email log; the journey tests read it from notification-service's `/internal/dev/emails`).
`GET /api/v1/dev/totp?secret=…` gives the current two-step code.

Payments run with the fake gateway locally (`ODEL_PAYSTACK_MODE=fake`, the default): its checkout page is
`/api/v1/dev/payments/checkout/{reference}` and `POST /api/v1/dev/payments/{reference}/simulate` plays any Paystack outcome with a signed
webhook. With `ODEL_PAYSTACK_MODE=paystack` and `ODEL_PAYSTACK_SECRET_KEY` (environment only) it talks to api.paystack.co; Paystack's
webhook URL is `https://<api host>/api/v1/payments/webhooks/paystack`.

CBT (B5): cbt-service asks exam-service (:9310) for papers and hands it submissions (`ODEL_CBT_EXAM_MODE=http`, the default). In the dev
profile `POST /api/v1/dev/cbt/exams` makes a stand-in exam (used by `CbtJourneyTest` and the load test), `PUT /api/v1/dev/cbt/clock`
moves cbt-service's own clock and `POST /api/v1/dev/cbt/jobs/run` runs time-up, auto-end and the hand-over now. The answer-sync load test:
`java scripts/load/CbtSyncLoad.java --host <slug>.localhost:3000 --candidates 500 --offline 0.3` (any existing university's host).

Videos run with the fake host locally (`ODEL_VIDEO_MODE=fake`, the default): an upload goes to `PUT /api/v1/dev/content/videos/{id}/upload`, the
video becomes ready on its own after `ODEL_FAKE_VIDEO_READY_SECONDS` (20) or when `POST /api/v1/dev/content/videos/{id}/simulate` says so (READY,
ENCODING, FAILED), and `POST /api/v1/dev/content/jobs/run` runs the conversion and audio jobs now. With `ODEL_VIDEO_MODE=bunny` and the
`ODEL_BUNNY_*` keys (environment only) the browser uploads straight to Bunny Stream by TUS; Bunny's webhook URL is
`https://<api host>/api/v1/content/webhooks/bunny`. Slides become PDFs only where LibreOffice (`soffice`) is installed; elsewhere they are
kept as the original file. The audio-only file needs `ffmpeg`.

Live classes run with the fake Google locally (`ODEL_LIVE_MODE=fake`, the default): "Connect Google" goes to a typed-email consent page
(`/api/v1/dev/live/google/consent`), Meet links open `/api/v1/dev/live/meet/{code}`, and `/api/v1/dev/live/*` posts a class's participant
report, says when its recording appears, makes links fail or an account need reconnecting, moves live-service's own clock (reminders,
Join, the jobs) and runs the jobs now. With `ODEL_LIVE_MODE=google` and `ODEL_GOOGLE_LIVE_CLIENT_ID` / `_SECRET` (environment only) it
uses Google Calendar, Meet and Drive; Google's redirect URI is `https://<api host>/api/v1/live/google/callback`.

Exams have no outside provider. cbt-service fetches each candidate's paper and hands the answers over on `/internal/exam/**`; in the
dev profile the same calls are open at `/api/v1/dev/exam/{papers,submissions,absences}` (the journey and load tests use them), and
`POST /api/v1/dev/exam/jobs/run` runs the "scripts ready" job now.

Centres (B7): centre-service reads activity (last active, inactive after 14 days, attendance %) from reporting-service (`ODEL_REPORTING_URL`,
:9314); when it is not running the centre lists still load with the activity columns empty. cbt-service keeps a fault per out-of-order seat,
puts a computer back in service and records checks (capacity follows). `POST /api/v1/dev/centre/sessions/{id}/shift {"minutes":-30}` (dev
profile) moves a session so check-in can be tried "now". Contract: `docs/api-b7-centres.md`.

Results (B6) read exam scores from exam-service (`ODEL_EXAM_URL`, :9310) and class lists from registration-service; the grading rules stay in
academic-service (`GET /internal/academic/grading`). The university portal is the fake locally and on dev (`ODEL_RESULTS_PORTAL_MODE=fake`: it rejects
a matric number not in the `AA/AAA/00/0000` format, and the courses `PUT /api/v1/dev/results/portal {"unknownCourses":[…]}` names, so a retry
can be shown) or `csv` (no push: a portal file per batch). `POST /api/v1/dev/results/jobs/run {"now":"…"}` runs scheduled publishing (as if at that
time) and the portal retry now. Anyone checks a statement at `GET /api/v1/public/results/verify/{code}` on the university's host.

Support (B9): support-service routes tickets by the student's centre (academic staffing) and runs the 48-hour clock every 5 minutes
(`ODEL_SUPPORT_JOB_INTERVAL`); in the dev profile `POST /api/v1/dev/support/tickets/{id}/age {"hours":49}` and `POST /api/v1/dev/support/sla/run`
let the clock run out at once. The facilitator's messages are sent by centre-service (`ODEL_CENTRE_URL`), activity comes from reporting-service.
Notification settings and the template editor live in notification-service. Contract: `docs/api-b9-support.md`.

Reporting (B7) has no outside provider: reporting-service reads the other services every 15 minutes (`ODEL_REPORTING_REFRESH`, PT15M) and decides
inactivity each night (`ODEL_REPORTING_NIGHTLY`, 02:00 Africa/Lagos); `ODEL_REPORTING_JOBS=false` stops both. Tutorial check-ins come from
centre-service (`ODEL_CENTRE_URL`, :9313; while it is not running they count as none). In the dev profile `POST /api/v1/dev/reporting/refresh
{"nightly":true}` refreshes now and `POST /api/v1/dev/reporting/fixture` fills the university's store with 3,500 synthetic students for timing.

Semester close and the next session (B11) live in academic-service: it asks registration, results, exam, cbt, live, centre, content,
payment and student-service through small internal endpoints, and tells students and staff through notification-service. In the dev
profile `POST /api/v1/dev/academic/promotions/{id}/backdate {"hours":25}` moves a promotion back in time so an undo after 24 hours can be
tried. Contract: `docs/api-b11-semester-close.md`.

Offline Maven (this machine cannot reach Maven Central): `.mvn/maven.config` lets Maven use what is in `~/.m2`; add `-o`.

## Tests

`mvn verify` runs each module's unit tests. The journeys run through the gateway of a running stack (every service):
`PlatformBaseJourneyTest` (B0: provider creates a university, its first admin signs in with two-step codes),
`AcademicSetupJourneyTest` (B1: W-10 set-up, People & roles, audit log), `StudentsInJourneyTest` (B1: import, welcome
emails, student activation, sign-in and reset, the 3,504-row timing; it builds its programmes and centres through academic-service),
`PaymentsJourneyTest` (B2 payments, fake gateway: fee cards, card declined and closed, paid by webhook before and after the browser returns,
the same webhook twice, transfer confirmed later, USSD and the 30-minute re-check, paid twice and refunded, reversal, reports and the split)
and `RegistrationJourneyTest` (B2: course registration, slip, late and change requests, coordinator scope, A-07, the centre move; it sets
each student's fee answer through the dev-only `PUT /api/v1/dev/registration/fee-status`) and `ContentJourneyTest` (B3: Dr Bello builds CSC 201 week 5
with a video, notes, slides, a link and a page; the video is prepared by the fake Bunny host and its webhook, a second one fails and is uploaded again;
Adeola watches at 360p, switches to audio, reads the slides and finishes the week; Dr Bello's progress table, the coordinator's centre-only view,
the announcement by bell and email, the item menu, copying last session's course, and every refusal) and `LiveJourneyTest` (B4, fake Google: Dr Bello connects Google, schedules CSC 201 weekly with a Meet link,
Adeola is told and reminded 24 h and 30 min before, Join opens 10 minutes before, Meet's participant report is matched (a nickname matched,
a guest dismissed, 20 minutes absent and corrected with a reason), the recording is copied to week 5, the next class moves to Friday;
Google not connected or expired, the link failing, clashes, a cancelled class, joining after the end, no recording after 24 hours,
attendance from a Zoom CSV, a pasted Zoom link and every refusal) and `ExamJourneyTest` (B5 exams, cbt-service stood in for by exam-service's dev
endpoints: Kayode Ojo imports 120 CSC 201 questions and fixes 2 rows, reviews Dr Bello's question, locks the bank, sets 40 objective + 3 theory
(answer 2) for 90 minutes, sees too few questions, previews two different papers and publishes; each candidate's paper is drawn once and
Adeola's equals the preview's sample 1; submissions are marked at once, replays and a late batch are idempotent; Dr Bello marks the theory
without names and completes marking; GST 201 is a paper exam, sealed until its print time, and Dr Grace Ige uploads an Excel score sheet,
fixes a score above 70 and decides a missing student)) and `ResultsJourneyTest` (B6: CSC 201's sheet from B5 paper-exam scores and uploaded coursework, a missing exam
score marked absent, submit and lock, the HOD's return and the resubmission, returns by the dean, the director and Senate, holds (a fee hold refused),
publishing scheduled, cancelled and run by the job, Adeola's GPA 3.28 / CGPA 3.50 with STA 201 carried over into registration, the statement and its
public check, probation, a diploma student who qualifies to graduate, the portal rejecting a course and a matric number until fixed, a declined change
and the CSC 203 change to GPA 3.44 / CGPA 3.56 noted by Senate, the audit trail, new weights refused once scores exist). `CentresJourneyTest` (B7: Akure's dashboard with today's
tutorial and the inactive count (activity from reporting-service, or a stand-in on :9314 when it is not running), messages to the
inactive students and to one student by email and bell, two computers out of service and one back (30 → 28 → 29), check-in by rotating
QR and typed code with expired, not-on-the-list and closed refusals, an offline batch sent twice, "some not marked", a correction, a
tutorial moved and cancelled, a profile change approved and one declined, the director messaging a lecturer with the HOD copied, and
management reading and downloading but changing nothing). `SemesterCloseJourneyTest` (B11: the 1st semester's close check blocks on an
unpublished sheet, a lecturer and management cannot close, the preview, the close and a second close; content archived, a tutorial cancelled,
registrations frozen, everyone told; the 2nd semester opened with its fee; carry-overs (failed and Incomplete); an earlier unpaid fee blocks
registration; the next session refused while the 2nd semester is open; dates, copy review, promotion preview (promoted, probation, graduate),
start, undo within 24 hours and refused after; the graduate cannot register but downloads his statement; Adeola registers at 300L with her
carry-over locked in; another university's ids refused).
management reading and downloading but changing nothing). `SupportJourneyTest` (B9: a help search with no answer, Adeola's ticket to
Mrs Ade and a ticket at a centre with no coordinator straight to the ODeL office, a coordinator answering within the 48 hours, moved up by hand
and then by the clock job to the platform team with everyone told, a question that pauses the clock, fixed, closed with a rating, reopened
within 7 days and refused after, the CSC 201 forum with a reply, a report and a hidden post, the facilitator messaging his inactive students
through centre-service, a template edited with a preview and an unknown placeholder refused, forum reply emails turned off, and another
university's ids refused).

Load test for exam-service (papers and submissions under 500 candidates with 30% offline bursts, no build step):
`java scripts/load/ExamLoad.java --gateway http://localhost:9300 --host <university host> --exam <published CBT exam id> --candidates 500 --offline 0.3`
(ExamJourneyTest prints a ready line). It replays every final submission at the end and fails unless each answer set is stored exactly once.

```bash
ODEL_E2E_GATEWAY=http://localhost:9300 mvn -pl e2e-tests test -Dtest=PlatformBaseJourneyTest
```

Run them one at a time: each sets up the provider's two-step afresh, so between runs clear the provider's two-step and
the `odel:totp-used:*` keys in Redis (a code's time step is refused for two minutes after it is used).

## Database

Liquibase, plain SQL files in each service's `src/main/resources/db/changelog/`, listed in `db.changelog-master.xml`.
Never edit a shipped file: add the next numbered one. `common/.../000-app.sql` (the shared audit log) is included by every service.

## Deploying (dev)

Push `develop`: `.github/workflows/deploy-dev.yml` builds the changed services, copies the jars to the dev VPS and restarts
them in order (tenant, identity, academic, student, payment, registration, content, live, exam, cbt, results, centre, reporting, assessment, support, notification, gateway) with a health check and rollback. One-time box set-up:
`scripts/vps/bootstrap-dev.sh` (database, schemas, `/opt/odel-dev/.env.dev`, systemd units, nginx, certificates).

| What | Where |
|---|---|
| Jars | `/opt/odel-dev/<service>/app.jar` |
| Shared env | `/opt/odel-dev/.env.dev` (chmod 600) |
| Units | `odel-<service>.service`, `odel-web-dev.service` |
| Web | `~/apps/odel-web-dev/current` (node server.js on :3100), deployed by odel-web's workflow |
| Hosts | `odel-dev.oyeksglobal.com` (Wesley portal), `odel-console-dev.oyeksglobal.com` (provider console), `odel-api-dev.oyeksglobal.com` (gateway, Swagger), and every university at `<slug>.odel-dev.oyeksglobal.com` |
| Wildcard | DNS `*.odel-dev.oyeksglobal.com` (Cloudflare) and certificate `odel-dev-wildcard`, issued by DNS-01 with `scripts/vps/certbot/cloudflare-*.sh` (token in `/root/.secrets/cloudflare.ini`, IPv4 only); nginx site `nginx/odel-dev-wildcard` |

## Docs

- `docs/api-b0.md`: the API contract for B0.
- `docs/api-b8-assessments.md`: B8 assessments (quizzes, assignments, originality, marking, extensions, gradebook, CA to the score sheet).
- `docs/api-b1-academic.md`: B1 academic setup (sessions, structure, catalogue, centres, staffing, grading, checklist, People & roles, audit log).
- `docs/api-b1-students.md`: B1 students (import, welcome emails, student activation, sign-in and reset).
- `docs/api-b2-payments.md`: B2 payments (fees per semester, Paystack, webhook, receipts, reports, settlement accounts).
- `docs/api-b2-registration.md`: B2 course registration (window, courses, slip, late and change requests, approvals, report, centre move).
- `docs/api-b3-content.md`: B3 teach and learn (courses, weeks, items, uploads to Bunny Stream and storage, playback, progress, announcements, copy).
- `docs/api-b4-live.md`: B4 live classes (Google connect, scheduling, reminders, move and cancel, Join, attendance, recordings).
- `docs/api-b5-exam.md`: B5 exams (question banks, import, review and lock; exams, per-student papers, preview and publish; marking; paper scores; internal papers and submissions).
- `docs/api-b11-semester-close.md`: B11 close the semester (checklist, preview, close), open the 2nd semester, start the next session (copy review, promotion, undo), the student's card.
- `docs/tech-stack.md`: what each technology is for.
- Build plan: the "Build plan" tab of the presenter's guide (B0–B12).
