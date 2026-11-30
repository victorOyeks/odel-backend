# API contract · B7 Reporting and dashboards (reporting-service)

One **reporting store** feeds every dashboard: the coordinator's centre dashboard (CD-01 cards), the ODeL director's programme health
(DR-01, DR-01b, DR-02/02b/02c, DR-03/03b, DR-06/06b, DR-08), management's read-only overview (MG-01, MG-03, MG-04, MG-05) and the reports
(DR-04, MG-02, CD-09) with a preview table and an Excel or PDF download. A job refreshes the store every **15 minutes** from the other
services' internal APIs; every response carries `computedAt` (when the numbers were worked out) so a screen can say "updated 6:00 am".
reporting-service also owns **activity**: each student's last activity (sign-ins, course content, live classes, tutorial check-ins),
**inactivity** (no activity for 14 days, configurable per university, decided nightly) and attendance %. centre-service reads it through
the interface in section 7.

Design: staff AA, AB, AC, AD (CD-01, CD-01b, DR-01 … DR-08, MG-01 … MG-05, CD-09). Backlog D7 B8, B18, B19. Owner decisions of B7
apply: email and in-app bell only; web only; a coordinator sees exactly her centres (academic-service staffing is the one source of
truth); management (`MANAGEMENT`) is read-only everywhere (`403 read_only` on any write); the fee split is never shown to university staff
(fees are only **paid / not paid** here); lists are paginated with live search; every summary number opens its list.

Same conventions as `docs/api-b0.md`: paths start with `/api/v1`, `X-Odel-Host` on every call, CSRF header on every non-GET, errors
`{"error","message","fields"}`, lists `{"items",…}`, dates `YYYY-MM-DD` in **Africa/Lagos**, instants ISO-8601 UTC. Ids from another
university → `404`. Fields that are null are left out of responses (shown below as `|null`).

## Service and routes

| Service | Port | Schema | Gateway prefixes |
|---|---|---|---|
| `reporting-service` (new) | 9314 | `reporting` | `/api/v1/reporting/**`, `/api/v1/dev/reporting/**` (dev profile only), `/api-docs/reporting` |
| `identity-service` | 9301 | `identity` | new internal `GET /internal/students/sign-ins` |
| `content-service` | 9308 | `content` | new internal `GET /internal/content/activity`, `GET /internal/content/readiness` |
| `live-service` | 9309 | `live` | new internal `GET /internal/live/classes`, `GET /internal/live/attendance` |
| `registration-service` | 9307 | `registration` | new internal `GET /internal/registration/registrations` |
| `results-service` | 9312 | `results` | new internal `GET /internal/results/overview` |

Already there and only read: academic (`/internal/academic/semesters`, `/reference`, `/grading`, `/teaching`, `/coordinators`,
`/cbt/centres`), student (`/internal/students/roster`), payment (`/internal/payments/summary`: paid student ids only), identity
(`/internal/staff`), tenant (`/internal/tenants`), centre-service (`/internal/centre/attendance`, section 7; while centre-service is not
running, tutorial check-ins count as none).

## Words

- **Semester**: the university's current semester (academic-service). The store always describes it; `semester` on every dashboard is
  `{"id","label":"2026/2027 · 1st semester","week":5,"startsOn","endsOn"}`. `week` = whole weeks since `startsOn` + 1.
- **Students**: every student on the roster (student-service) except `SUSPENDED`. **Registered**: a registration this semester.
  **Fee paid**: the semester's fee is `PAID` (payment-service); confirming, refunded or reversed count as not paid. Amounts and the split
  never appear.
- **Activity**: the latest of a sign-in, a course item opened or watched (content progress), a live class attended (present) and a
  tutorial check-in (present or late). `lastActiveAt` is that instant.
- **Weekly active %**: registered students with activity in the last 7 days ÷ registered students (all students while nobody is
  registered). The trend keeps one point per semester week (the last value worked out that week).
- **Inactive**: no activity for `inactiveDays` (default **14**, 7 … 60 per university). Decided by the **nightly** run (02:00 Lagos):
  a student flagged inactive stays flagged until the next night, **except** that any new activity clears the flag at the next
  15-minute refresh (so a student Mrs Ade messaged and who then signs in drops off the list the same day). `daysInactive` counts
  from `lastActiveAt`, or from the semester's start for a student never active (a new semester has nobody inactive for two weeks).
- **Attendance %**: (live classes present + tutorials present or late) ÷ (live classes with attendance taken + tutorials on her list),
  this semester. `null` until there is at least one.
- **Pass rate**: published course results with a grade point above 0 ÷ published course results with a grade, in the **results
  semester**: the latest semester with published results (results-service decides). `null` when there is none.
- **Course readiness** (per course offered this semester):
  - **content this week**: the latest week that has opened (content-service `opensOn` ≤ today) has at least one visible item;
  - **no content for 2 weeks**: the two latest opened weeks are both empty (or the course has no weeks, from week 3 of the semester);
  - **live class this week**: a class not cancelled starts this Monday … Sunday;
  - **live classes held**: classes not cancelled that have ended, "1 of 5" = held of semester weeks so far;
  - **lecturer**: the lecturer named on Staffing (academic-service), `null` = "No lecturer yet";
  - **results**: the course's sheet in the results semester: `DRAFT`, `SUBMITTED` (with the step), `RETURNED`, `APPROVED`, `PUBLISHED`,
    or `NONE`. **Results pending** = a sheet that is not `PUBLISHED`.
- **Centre status** (DR-06): `NO_DATA` (no registered students yet), `NEEDS_A_CALL` (weekly active below 50 %), `LOW_ACTIVITY` (below the
  university's target, default 65 %), `HEALTHY`. **Needs attention** = not healthy, or no coordinator.
- **Open**: every number carries the list it opens: `"open":{"list":"students|centres|courses|programmes","query":{…}}`; the web calls
  `GET /api/v1/reporting/<list>` with that query (keys below) and shows it with the filter chip on.

## Who may call

| Role (active) | Sees | Writes |
|---|---|---|
| `CENTRE_COORDINATOR` | her centres only (academic-service staffing for the current session): coordinator dashboard, students list, reports `STUDENTS`, `ATTENDANCE`, `FEES` and `ENGAGEMENT` for her centres | none |
| `ODEL_DIRECTOR` | everything | refresh now (messages are centre-service's, DR-05) |
| `ODEL_ADMIN` | everything | refresh now, settings |
| `MANAGEMENT` | everything, read-only | none: any write `403 read_only` "You can view this but not change it." |
| anyone else | — | `403 forbidden` |

A coordinator asking for another centre (or any director-wide page) → `403 not_your_centre` "Akure Study Centre is the only centre you
coordinate. Ask the ODeL office if you also look after Lagos (Ikeja)." (the first of her centres named). A coordinator with no centre this
session → `403 no_centre` "You do not coordinate a study centre this session. Ask the ODeL office to name you on Staffing."

Every response of section 1 … 5 has `"computedAt":"…"` and `"computedAtLabel":"Today · 6:00 am"`; before the first refresh of a
university `computedAt` is absent and the numbers are empty (`state:"NO_DATA"`).

## 1. Coordinator (CD-01, CD-01b)

### `GET /reporting/coordinator/centres` → `{"items":[{"id","code","name"}]}` (her centres, for the centre switcher).

### `GET /reporting/coordinator/dashboard?centreId=` (CD-01; `centreId` may be left out when she has one centre)
```json
{"centre":{"id","code":"AKR","name":"Akure Study Centre"},
 "semester":{"id","label":"2026/2027 · 1st semester","week":5,"startsOn":"2026-12-07","endsOn":"2027-04-30"},
 "state":"READY|NO_DATA",
 "cards":{
   "students":{"value":412,"change":38,"changeLabel":"+38 on last semester","open":{"list":"students","query":{"centreId":"…"}}},
   "feePaid":{"value":389,"percent":94,"other":23,"otherLabel":"23 not paid","open":{"list":"students","query":{"centreId":"…","fee":"PAID"}},
              "openOther":{"list":"students","query":{"centreId":"…","fee":"NOT_PAID"}}},
   "registered":{"value":371,"percent":90,"other":41,"otherLabel":"41 not registered","open":{…"registered":"true"},"openOther":{…"registered":"false"}},
   "activeThisWeek":{"percent":71,"change":-4,"changeLabel":"-4 pts on last week","open":{…"active":"true"},"openOther":{…"active":"false"}}},
 "inactive":{"value":37,"days":14,"label":"37 inactive students","hint":"No activity for 14 days","open":{"list":"students","query":{"centreId":"…","inactive":"true"}}},
 "liveClassesThisWeek":[{"classId","courseId","courseCode":"CSC 201","startsAt","label":"6:00 pm Thu","students":34}],
 "newSession":{"imported":0,"registrationOpensOn":"2027-09-27","registrationClosesOn":"2027-10-16","rooms":3,"computers":70}|null,
 "computedAt":"…"}
```
- `state:"NO_DATA"` (CD-01b): no student at the centre yet, or no refresh yet. Cards show 0 and `newSession` carries the checklist facts
  (registration window of the current semester from academic-service; rooms and computers from the centre's CBT rooms).
- Tutorials, approvals, help requests and out-of-service computers on CD-01 come from centre-service / registration / cbt (not here).
- The director, admin and management may open any centre's CD-01 with `centreId` (required for them: `400 invalid` "Choose a centre.").
  A centre of another university → `404`.

## 2. Students list (every "open" with `list:"students"`; DR-02c; the read-only twin of CD-02)

### `GET /reporting/students?centreId=&programmeId=&level=&fee=PAID|NOT_PAID&registered=true|false&active=true|false&inactive=true|false&q=&sort=&page=&size=`
- `q`: name or matric number (contains, any case). `sort`: `name` (default), `lastActive` (least recent first), `attendance`,
  `daysInactive` (most first). `size` 1 … 100 (default 25).
- A coordinator: `centreId` must be one of hers (left out = all her centres).
```json
{"items":[{"studentId","matricNumber":"WU/ODL/24/0153","fullName":"Adeola Okafor","programme":{"id","code","name"},"level":200,
           "centre":{"id","name"},"status":"ACTIVE","registered":true,"courseCount":7,"units":18,"fee":"PAID|NOT_PAID",
           "lastActiveAt":"…|null","lastActiveLabel":"Today · 9:14 am|Never","inactive":false,"daysInactive":0,"attendancePercent":83|null}],
 "page":0,"size":25,"total":412,"showing":"Showing 1–25 of 412","counts":{"all":412,"inactive":37,"notPaid":23,"notRegistered":41},
 "filters":{"programmes":[{"id","label"}],"levels":[100,200,300,400]},"computedAt":"…"}
```
Empty: `items:[]`, `total:0`, `empty:"No students match. Clear a filter or search again."`.

## 3. Director (DR-01 … DR-08) — `ODEL_DIRECTOR`, `ODEL_ADMIN`, `MANAGEMENT`

### `GET /reporting/director/dashboard` (DR-01, DR-01b)
```json
{"semester":{…},"state":"READY|NO_DATA","centreCount":28,
 "cards":{"students":{"value":3512,"change":9,"changeLabel":"+9% on last session","open":{"list":"centres","query":{"sort":"students"}}},
          "feePaid":{"value":3301,"percent":94,"other":211,"otherLabel":"211 not paid","open":{"list":"centres","query":{"sort":"feePaid"}}},
          "weeklyActive":{"percent":71,"change":-3,"changeLabel":"-3 pts on last week","open":{"list":"centres","query":{"sort":"weeklyActive"}}},
          "resultsWaiting":{"value":2,"unit":"faculties","label":"2 faculties","hint":"in the approval chain","other":12,"otherLabel":"12 courses in the approval chain",
                            "semesterLabel":"2025/2026 · 2nd semester"}},
 "activeByCentre":{"items":[{"centreId","name":"Port Harcourt","percent":48}],"label":"Week 5 · lowest 6 of 28","open":{"list":"centres","query":{"sort":"weeklyActive"}}},
 "trend":{"points":[{"week":1,"percent":58},…],"weeks":12},
 "readiness":{"total":194,"contentThisWeek":176,"liveThisWeek":151,"noContent2Weeks":9,
              "open":{"list":"courses","query":{"filter":"…"}}  (one per row: CONTENT_THIS_WEEK, LIVE_THIS_WEEK, NO_CONTENT)},
 "resultsChain":{"semesterLabel":"2025/2026 · 2nd semester","steps":[{"kind":"LECTURER","label":"With lecturers","count":12,"unit":"courses"},
                 {"kind":"HOD","label":"With HODs","count":38,"unit":"courses"},{"kind":"FACULTY_BOARD","label":"With faculty boards","count":2,"unit":"faculties"},
                 {"kind":"DIRECTOR","label":"With the ODeL director","count":2,"unit":"courses"},{"kind":"SENATE","label":"With Senate",…}]},
 "passRateLowest":{"items":[{"centreId","name","passRate":61}],"open":{"list":"centres","query":{"sort":"passRate"}}},
 "newSession":{"items":[{"centreId","name","imported":430,"paid":0,"registered":0}],"registrationOpensOn":"…","registrationClosesOn":"…"}|null,
 "computedAt":"…"}
```
`resultsChain` and `resultsWaiting` link to D6 (RS-13 / RS-15), not to a list here; the web shows the `DIRECTOR` row as "Waiting for you"
to the director. `newSession` is present while nobody has registered this semester (DR-01b).

### `GET /reporting/centres?sort=students|name|feePaid|weeklyActive|passRate|computers&dir=asc|desc&status=NEEDS_ATTENTION&q=&page=&size=` (DR-06, DR-06b, MG-03)
```json
{"items":[{"id","code","name":"Akure","coordinator":{"id","name":"Mrs Bisi Ade"}|null,"coordinatorLabel":"Mrs Bisi Ade|No coordinator",
           "students":412,"registered":371,"feePaid":389,"feePaidPercent":94,"weeklyActivePercent":71,"inactive":37,
           "computers":70,"rooms":3,"passRate":78|null,"status":"HEALTHY|LOW_ACTIVITY|NEEDS_A_CALL|NO_DATA","statusLabel":"Healthy","needsAttention":false}],
 "counts":{"all":28,"needsAttention":4},"page","size","total","computedAt"}
```
Default sort: `students` descending; `weeklyActive` and `passRate` default ascending (lowest first). A coordinator gets her centres only.
Working computers (out of service) belong to cbt / centre-service; `computers` is the rooms' total.

### `GET /reporting/centres/{centreId}` (DR-02 overview)
`{"centre":{…row as above},"cards":{"students","feePaid","weeklyActive":{"percent":48,"programme":71,…},"inactive","passRate":{"value":61,"programme":74,"semesterLabel"}},"trend":{"centre":[{"week","percent"}],
"all":[{"week","percent"}]},"computedAt"}`. A coordinator may open her own centre.

### `GET /reporting/centres/{centreId}/courses?q=&page=&size=` (DR-02b)
`{"items":[{"courseId","code","title","lecturer":{"id","name"}|null,"facilitators":[{"id","name"}],"studentsHere":34,"weeklyActivePercent":62,
"liveAttendancePercent":70|null}],"page","size","total","computedAt"}`.

### `GET /reporting/courses?filter=ALL|CONTENT_THIS_WEEK|NO_CONTENT|LIVE_THIS_WEEK|NO_LIVE_THIS_WEEK|RESULTS_PENDING|NO_LECTURER&q=&page=&size=` (DR-03)
```json
{"items":[{"courseId","code":"MTH 211","title":"Linear Algebra I","lecturer":{"id","name"}|null,"hod":{"id","name"}|null,
           "lastContent":{"week":3,"opensOn":"2027-01-25","label":"Week 3 · 25 Jan"}|null,"contentThisWeek":false,"noContent2Weeks":true,
           "liveHeld":1,"liveWeeks":5,"liveLabel":"1 of 5","liveThisWeek":false,"students":612,
           "results":{"status":"SUBMITTED","step":"HOD","label":"With the HOD"}|null,"messageTo":"LECTURER|HOD"}],
 "counts":{"all":194,"noContent":9,"noLiveThisWeek":43,"resultsPending":12,"noLecturer":3,"contentThisWeek":176,"liveThisWeek":151},"resultsSemesterLabel":"2025/2026 · 2nd semester",
 "page","size","total","computedAt"}
```
`messageTo`: `HOD` when the course has no lecturer, else `LECTURER` (the DR-03 row's link; DR-05/05c are centre-service's).

### `GET /reporting/courses/{courseId}` (DR-03b)
`{"course":{…row},"weeks":[{"number":1,"title","opensOn","opened":true,"items":4}],"live":{"held":1,"scheduled":12,"attendancePercent":64|null},
"byCentre":[{"centreId","name","students":34,"weeklyActivePercent":62}],"passRate":71|null,"computedAt"}`.

### `GET /reporting/programmes?q=&sort=students|name|feePaid|weeklyActive|passRate&page=&size=` (DR-08, MG-04)
`{"items":[{"id","code","name","faculty":{"id","name"},"students":412,"feePaidPercent":93,"weeklyActivePercent":68,"passRate":74|null}],"page","size","total","computedAt"}`.

## 4. Management (MG-01, MG-05) — read-only

### `GET /reporting/management/overview` (MG-01)
```json
{"semester":{…},"sessionLabel":"2026/2027","cards":{"students":{"value":3512,"change":9,"changeLabel":"+9% on last session","open":{"list":"centres"}},
 "centres":{"value":28,"open":{"list":"centres"}},"weeklyActive":{"percent":71,"target":65,"targetLabel":"target 65%","open":{"list":"centres","query":{"sort":"weeklyActive"}}},
 "passRate":{"value":74,"change":3,"semesterLabel":"2025/2026 · 2nd semester","open":{"list":"programmes","query":{"sort":"passRate"}}}},
 "byFaculty":[{"facultyId","name":"Science","students":1240}],"trend":{"points":[…]},
 "indicators":[{"key":"STUDENTS_PER_LECTURER","label":"Students per lecturer","thisSession":"38","lastSession":"41|null","note":"NUC guide for ODL: 60 or fewer"},
               {"key":"FULL_CONTENT","label":"Courses with full content","thisSession":"91%","lastSession":…},
               {"key":"RESULTS_PUBLISHED","label":"Results published · 2025/2026 · 2nd semester","thisSession":"180 of 194 courses","lastSession":…}],
 "computedAt"}
```
### `GET /reporting/management/overview.pdf` → `application/pdf` ("odel-overview-2026-2027.pdf"; the MG-01 numbers on one A4 page). Audited `REPORT_DOWNLOADED`.
### `GET /reporting/results` (MG-05) → `{"semesterLabel","passRate":74|null,"byFaculty":[{"id","name","passRate"}],"byProgramme":[{"id","name","passRate"}],
"publication":{"total":194,"published":180,"inChain":12,"draft":2},"computedAt"}`.

## 5. Reports (DR-04, MG-02, CD-09; exports of DR-02, DR-03, DR-06)

### `GET /reporting/reports` → the types and their options
```json
{"items":[{"type":"ENROLMENT","label":"Enrolment","groupBy":["CENTRE","PROGRAMME","LEVEL"],"filters":["centreId","programmeId","level"]},
          {"type":"ATTENDANCE","label":"Attendance","groupBy":["CENTRE","PROGRAMME","LEVEL"],…},
          {"type":"FEES","label":"Fee status (paid or not)",…},{"type":"RESULTS","label":"Results (pass rate)","groupBy":["CENTRE","PROGRAMME","COURSE"]},
          {"type":"ENGAGEMENT","label":"Engagement",…},{"type":"STUDENTS","label":"Students list"},{"type":"CENTRES","label":"All centres"},
          {"type":"COURSES","label":"Course readiness"}]}
```
A coordinator sees `STUDENTS`, `ATTENDANCE`, `FEES`, `ENGAGEMENT` (CD-09), always for her centres.

### `GET /reporting/reports/{type}?groupBy=&centreId=&programmeId=&level=` (preview, "Show report")
`{"type","title":"Enrolment by centre · 2026/2027 · 1st semester","columns":[{"key","label"}],"rows":[["Akure",412,371,90]],"totals":["All",3512,…],
"rowCount":28,"truncated":false,"computedAt"}` — at most 200 preview rows (`truncated:true` beyond; the download has them all).

Columns: ENROLMENT `[group, students, registered, registered %, not registered]`; ATTENDANCE `[group, students, average attendance %,
below 50 %, no attendance taken yet]` (live classes and tutorials together, as the students list's Attendance %); FEES `[group, students,
paid, not paid, paid %]`; RESULTS `[group, students, pass rate %]` (the results semester); ENGAGEMENT `[group, students, active this week %,
inactive, never active]`; a percentage with nothing to count is "–"; STUDENTS `[matric, name, programme, level, centre, registered, fee, last active, attendance %]`
(the students list filters apply); CENTRES = DR-06 columns; COURSES = DR-03 columns (`filter` applies).

### `GET /reporting/reports/{type}/download?format=xlsx|pdf&…same filters` → the file (`Content-Disposition: attachment; filename="enrolment-by-centre.xlsx"`).
Excel: one sheet, a header row, totals last. PDF: A4 landscape table with the university's name, the title, the semester and
"Worked out <computedAt label>". Each download is audited (`REPORT_DOWNLOADED`, type and filters).

Errors: unknown `type` → `404`; a `groupBy` the type does not have → `400 invalid` "Choose one of: centre, programme, level.";
`format` other than xlsx/pdf → `400 invalid`.

## 6. Freshness and settings

### `GET /reporting/status` → `{"computedAt"|null,"computedAtLabel","running":false,"lastRun":{"trigger":"SCHEDULE|NIGHTLY|MANUAL|SETTINGS|DEV","startedAt","finishedAt",
"durationMs","status":"DONE|FAILED","message"|null},"nextRunAt","nightlyAt":"02:00","canRefresh":true,"refreshAvailableAt"|null}` (all four roles).
### `POST /reporting/refresh` (`ODEL_ADMIN`, `ODEL_DIRECTOR`) → `202 {"status":"STARTED"}` and the refresh runs in the background. At most once every **5
minutes** per university, shared by the admin and the director: `429 too_soon` "The numbers were refreshed at 10:02 am. You can refresh again from 10:07 am." Already
running → `409 running` "A refresh is running. The numbers update in a minute." Management → `403 read_only`; anyone else → `403 forbidden`.
Audited `REPORTING_REFRESHED`.
### `GET /reporting/settings` → `{"inactiveDays":14,"weeklyActiveTarget":65}`; `PUT /reporting/settings` (`ODEL_ADMIN`) same body;
`inactiveDays` 7 … 60, `weeklyActiveTarget` 10 … 100 → `400 invalid` with `fields`. Audited `REPORTING_SETTINGS_CHANGED`. The new days
apply at once: saving starts a refresh in the background that decides inactivity again with the new days (trigger `SETTINGS`).

## 7. Internal (`/internal/**`, `X-Internal-Key`, university in `X-Odel-Tenant-Id`)

### reporting-service provides (the interface with centre-service)
- `GET /internal/reporting/activity/students?centreId=&ids=` (`ids` comma-separated student ids; left out = every student of the centre;
  `centreId` left out with `ids` = those students wherever they are) →
  `{"items":[{"studentId","lastActiveAt":"…|null","inactive":true,"daysInactive":16,"attendancePercent":67|null}],"computedAt":"…"}`.
  Unknown ids are left out. Null fields are left out (as everywhere).
- `GET /internal/reporting/activity/centres/{centreId}/summary` → `{"students":412,"inactive":37,"weeklyActivePercent":71,"computedAt":"…"}`
  (`weeklyActivePercent` left out when there is nobody to count). An unknown centre → zeros.

### reporting-service reads from centre-service (built by the Centres agent)
- `GET /internal/centre/attendance?since=` → `{"items":[{"studentId","centreId","sessionId","kind":"TUTORIAL","status":"PRESENT|LATE|ABSENT","at"}]}`.
  One item per student on a session's list once the register is taken (`ABSENT` included, "not marked" left out). reporting-service asks
  with `since` = the semester's start. A 404 / 503 (centre-service not deployed or restarting) → no tutorial check-ins this run.

### new read-only internal endpoints in other services (added for B7)
- identity: `GET /internal/students/sign-ins` → `{"items":[{"studentId","userId","lastSignInAt"}]}` (student accounts that have signed in).
- content: `GET /internal/content/activity?semesterId=` → `{"items":[{"studentId","courseId","lastSeenAt"}]}` (latest progress per student per
  course of the semester's offerings); `GET /internal/content/readiness?semesterId=` → `{"items":[{"courseId","offeringId","weeks":[{"number",
  "title","opensOn","items"}]}]}` (`items` = visible items that are ready to open: not hidden, not still uploading/processing, not failed).
- live: `GET /internal/live/classes?semesterId=` → `{"items":[{"classId","courseId","startsAt","endsAt","cancelled","attendanceTaken"}]}`;
  `GET /internal/live/attendance?semesterId=` → `{"items":[{"studentId","courseId","present","total","lastAttendedAt"|null}]}` (per student per
  course, classes with attendance `READY`).
- registration: `GET /internal/registration/registrations?semesterId=` → `{"semesterId","items":[{"studentId","centreId","courseCount","totalUnits","courseIds":[…]}]}`.
- results: `GET /internal/results/overview?semesterId=` (left out: the latest semester with published results, else the latest with any sheet)
  → `{"semesterId"|null,"sessionName","semesterNumber","sheets":[{"courseId","courseCode","departmentId","facultyId","status","stepKind"|null}],
  "outcomes":[{"centreId","programmeId","courseId","graded":34,"passed":29}]}` (outcomes from `PUBLISHED` sheets only).

## 8. Dev only (profile `dev`)

- `POST /api/v1/dev/reporting/refresh` (signed-in staff of the university) → runs the refresh now, synchronously, no rate limit; returns
  `{"computedAt","durationMs","students"}`. `{"nightly":true}` also decides inactivity as the night run does; `{"at":"…"}` pretends it is that time.
- `POST /api/v1/dev/reporting/fixture` `{"students":3500,"centres":28,"programmes":12,"courses":194}` → fills **this university's** store with
  synthetic numbers (the real aggregation over generated source data) for the performance check; `{"computedAt","durationMs"}`.

## Audit actions
`REPORTING_REFRESHED` (manual), `REPORTING_SETTINGS_CHANGED`, `REPORT_DOWNLOADED`.

## Environment
`REPORTING_PORT` (9314), `ODEL_REPORTING_JOBS` (true; false stops the 15-minute and nightly jobs), `ODEL_REPORTING_REFRESH` (`PT15M`),
`ODEL_REPORTING_NIGHTLY` (cron, `0 0 2 * * *` Africa/Lagos), `ODEL_REGISTRATION_URL`, `ODEL_CONTENT_URL`, `ODEL_LIVE_URL`, `ODEL_RESULTS_URL`,
`ODEL_CENTRE_URL` (`http://127.0.0.1:9313`).

## What the web needs (screens → endpoints)

| Screen | Endpoint(s) |
|---|---|
| CD-01 Centre dashboard (cards, inactive, live classes this week) | `GET /reporting/coordinator/dashboard?centreId=`; cards' `open` → `GET /reporting/students?…` (or centre-service's CD-02 with the same filter keys) |
| CD-01b New session | same, `state:"NO_DATA"` + `newSession` |
| CD-02c "Inactive 14+ days" chip | `GET /reporting/students?centreId=&inactive=true` (selection and messaging: centre-service) |
| CD-09 Centre reports | `GET /reporting/reports` (her types), preview `GET /reporting/reports/{type}?centreId=`, download `…/download?format=` |
| DR-01 Programme health | `GET /reporting/director/dashboard` |
| DR-01b Week 1 of a new session | same, `state:"NO_DATA"` + `newSession.items` |
| DR-02 Centre in detail | `GET /reporting/centres/{id}` |
| DR-02b Centre · courses | `GET /reporting/centres/{id}/courses` |
| DR-02c Centre · students | `GET /reporting/students?centreId=&sort=lastActive` |
| DR-03 Course readiness (chips) | `GET /reporting/courses?filter=` ; Export → `GET /reporting/reports/COURSES/download?format=xlsx&filter=` |
| DR-03b Course in detail | `GET /reporting/courses/{id}` (Message lecturer / HOD: centre-service DR-05/05c with `lecturer.id` / `hod.id`) |
| DR-04 / MG-02 Reports | `GET /reporting/reports`, preview, download |
| DR-06 / DR-06b / MG-03 Centres | `GET /reporting/centres?sort=&status=` ; Export → `GET /reporting/reports/CENTRES/download?format=xlsx` |
| DR-08 / MG-04 Programmes | `GET /reporting/programmes` |
| MG-01 Overview | `GET /reporting/management/overview`; Download overview → `GET /reporting/management/overview.pdf` |
| MG-05 Results | `GET /reporting/results` |
| "Updated 6:00 am" / Refresh now (admin, director) | `GET /reporting/status`, `POST /reporting/refresh` |
| Inactivity days (admin settings) | `GET/PUT /reporting/settings` |

## Not here yet (gaps, for the next phase or another service)
- **Working computers** on DR-06 ("70 (67 working)"): out-of-service seats live in cbt-service (B5, the Centres agent's CD-04 changes);
  `computers` here is the rooms' total. When cbt-service exposes a read-only count per centre, the refresh adds `workingComputers`.
- **Region chips** on DR-06 ("South-West 11", "North 7"): centres carry a state but no region; needs a region on the centre (academic) first.
- **"Results overdue"** (DR-03): there is no due date for results yet; the chip is "results pending" (not published) for the results semester.
- **Help requests** (DR-02 tab, CD-01 "Needs you"): D9.
- **Tutorials, approvals and out-of-service computers on CD-01**: centre-service / registration-service / cbt-service; the web composes them.
