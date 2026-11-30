# API contract · B6 Results (results-service)

Coursework (out of 30) and the exam (out of 70) meet on the lecturer's **score sheet** for a course and semester: the exam scores come
from exam-service (B5, CBT or paper), the coursework is typed or uploaded until B8's gradebook feeds it. Totals, grades, GPA and CGPA
follow the programme's grading rules in academic-service (never copied: read through `GET /internal/academic/grading`). Missing scores
are flagged, never counted as zero. The lecturer submits and the sheet locks; it climbs a configurable approval chain (default HOD →
faculty board → ODeL director → Senate), each step locking the one before; any step can return it to the lecturer with a comment.
The ODeL director publishes the approved results now or at a set time; holds only for a conduct case or at the university's request,
never for fees. Students see semester results, a statement with a verification code, CGPA history, progress to graduation and
notices; results go to the university portal (CSV per batch, or an API push) with a log per record and retry. After submission a score
changes only through a change request: reason and evidence, the HOD approves, the director signs off, it applies at once and waits
for Senate to note it.

Design: staff V, W, X, Y (RS-01 … RS-17c, RS-09c), student Z (G-01 … G-04b, E-32 … E-34b). Backlog D6 B11, B16, B17, C23, D6-B8,
D6-B9. Owner decisions of 29 Nov 2026 apply (approval order, publisher, grading read from academic-service, portal by CSV/API with a
fake on dev, email + bell + push only, no fee holds).

Same conventions as `docs/api-b0.md`: paths start with `/api/v1`, `X-Odel-Host` on every call, CSRF header on every non-GET, errors
`{"error","message","fields"}`, lists `{"items",…}`, dates `YYYY-MM-DD` in **Africa/Lagos**, instants ISO-8601 UTC with a label next to
every instant people see ("Mon 28 Jun · 8:00 am"). Ids from another university → `404`. As everywhere on the platform, fields that
are null are left out of responses (shown below as `|null`).

## Service and routes

| Service | Port | Schema | Gateway prefixes |
|---|---|---|---|
| `results-service` (new) | 9312 | `results` | `/api/v1/results/**`, `/api/v1/public/results/**` (statement check, no session), `/api/v1/dev/results/**` (dev profile only), `/api-docs/results` |
| `academic-service` | 9304 | `academic` | new internal `GET /internal/academic/grading?sessionId=` (rules in force per programme + where each course belongs); `PUT /academic/grading…` refuses new CA/exam weights once scores exist (asks results-service) |
| `registration-service` | 9307 | `registration` | new internal `POST /internal/registration/carry-overs/from-results` (carry-overs with source `RESULTS`) |
| `notification-service` | 9303 | `notification` | changelog `014-results-templates.sql` |

## Words

- **Sheet**: one course in one semester (CSC 201 · 2026/2027 · 1st semester). One **row** per registered student (registration-service's
  class list). Status `DRAFT → SUBMITTED → APPROVED → PUBLISHED`, or `RETURNED` (back with the lecturer). While `SUBMITTED` the sheet sits
  at a **step** of the chain. `DRAFT` and `RETURNED` are the only states in which scores can be typed.
- **Row**: `ca` (coursework, 0 … the programme's CA weight, halves allowed), `exam` (the exam score scaled to the exam weight:
  `score ÷ maxScore × examWeight`; with the default 70/70 it is the score), `total` (`ca + exam`, rounded half up to a whole number when the
  rules say `roundTotals`), `grade`, `point`. Each student is graded by **their own programme's** rules (a course can serve several programmes).
- **Missing**: no coursework, or no final exam score (no exam result, marking not complete, the exam `INCOMPLETE`, or `ABSENT` from the
  exam). A missing part is never counted as zero: the row shows `grade:null` and a flag until the lecturer types the score or decides:
  - `ABSENT` "Absent without a reason: 0 for the missing part" (the total is then worked out, usually F);
  - `INCOMPLETE` "Absent with an approved reason: Incomplete (I)" (grade `I`, not counted in GPA; it becomes a grade by a change request).
  A sheet with an undecided missing score cannot be submitted.
- **Exam score source**: exam-service's final result (`GET /internal/exam/results?courseId=&semesterId=`, read again each time a `DRAFT`
  or `RETURNED` sheet is opened). The lecturer may type an exam score only where exam-service has none (a make-up marked elsewhere); the
  row then shows `examSource:"TYPED"`.
- **CA source** (per sheet): `TYPED` (on the sheet), `UPLOADED` (a CSV), `COURSEWORK` (B8's gradebook through the internal hook), shown as
  `caSourceLabel` "Typed" | "Uploaded" | "From assessments". While the source is `COURSEWORK`, typing coursework on a row or confirming a
  coursework file is refused (`409 ca_from_assessments` "Coursework on CSC 201 comes from Assessments. To type or upload it here instead,
  change the coursework source to Typed first."); `PUT …/ca-source` `{"source":"TYPED"}` lifts it. Courses without assessments keep B6 behaviour.
- **Chain**: the university's ordered approval steps, each one of `HOD`, `FACULTY_BOARD`, `DIRECTOR`, `SENATE` (default all four in that
  order; `SENATE`, when present, last). Each approval moves the sheet to the next step and locks the one before.
- **Return**: any step may return a sheet with a comment. **A return always goes to the lecturer** (status `RETURNED`, editable again);
  when she resubmits, the sheet climbs from the **first step** again (every approver sees the corrected sheet). The step that returned it,
  the comment and the lecturer's answer stay on the timeline.
- **GPA** (semester): `Σ(units × point) ÷ Σ units` over the semester's graded courses (an F counts with 0 points; `I` is left out), two
  decimals, half up. **CGPA**: the same over every graded course to date (earlier results imported plus every published semester); every
  attempt counts. Units passed: courses with `point > 0`.
- **Standing** after a semester: `PROBATION` when the CGPA is below the rules' `probationBelow` (default 1.00); `WITHDRAW` ("advised to
  withdraw") after `withdrawAfterProbationSemesters` probation semesters in a row; else `GOOD`.
- **Carry-over**: a course graded with 0 points (F) that the student has not passed since. Carry-overs go to registration-service
  (source `RESULTS`) when results are published; a later pass clears it there.
- **Graduation**: a student at the programme's final level is `ELIGIBLE` when the units passed reach the programme's `minUnitsToGraduate`
  (or, with none set, at the end of the final level's second semester) and, if the rules say `carryOverBeforeGraduating`, no carry-over is
  outstanding; the class of degree comes from the CGPA and the rules' classes. Otherwise `NOT_ELIGIBLE` with the reasons. The Registry
  confirms graduation; the platform only flags it.
- **Hold**: a student's results for a semester kept back at publishing. Reasons `CONDUCT` (a conduct case) or `UNIVERSITY` (the
  university's request). **Never for fees** (`400 no_fee_holds`).
- **Publication**: one semester's approved sheets released to students, now or at a set time. Each released student gets a
  **statement** with a **verification code** (`ODR-7K2M-X9QP`: 8 characters from `23456789ABCDEFGHJKMNPQRSTUVWXYZ`); a later change issues an amended statement with a new code, the old one
  then verifies as "replaced".

## Who may call

| Who | What |
|---|---|
| `LECTURER` | the sheets of the courses Staffing gives her this session: type and upload CA, decide missing scores, submit, resubmit, change requests on her sheets (RS-01 … RS-07b) |
| `HOD` | sheets of courses in the departments of her `HOD` roles: the HOD step (RS-08 … RS-10), the department broadsheet (RS-09, RS-09c), change requests' first approval (RS-11, RS-11c) |
| `DEAN` | the faculty board step for the faculties of her `DEAN` roles (RS-12 … RS-12c) and their broadsheets, read only |
| `ODEL_DIRECTOR` | the director step (RS-13 … RS-13c), publishing (RS-15 …), holds, change sign-off (RS-11b), portal sync (RS-16), the audit trail (RS-14), settings read |
| `REGISTRY`, `ODEL_ADMIN` | record Senate's decision with the minute reference (RS-17, RS-17b) and Senate noting changes (RS-17c); portal sync and retries; holds; earlier-results import; settings (ODeL admin only); the audit trail. **Senate recorder = `REGISTRY` or `ODEL_ADMIN`** (the registry keeps Senate minutes; the ODeL admin covers universities without a registry officer on the platform) |
| `MANAGEMENT` | read only: sheets, broadsheets, summaries, publication, sync, audit |
| `STUDENT` | `/results/me/**`: her own published results only |
| anyone | `GET /public/results/verify/{code}` |

Refusals: a sheet that is not hers → `403 not_your_course` "You do not lecture CSC 203 this session. Ask the ODeL office to name you on
Staffing."; a step that is not the caller's → `403 not_your_step` "CSC 201 is with the HOD of Computer Science. You can act on it when it
reaches the faculty board."; outside her department/faculty → `403 not_your_department` / `not_your_faculty`; read-only roles →
`403 read_only` "You can view this but not change it."

---

## 1. Score sheets (lecturer · RS-01 … RS-06b)

### `GET /results/sheets?semesterId=&status=` (RS-01; the HOD, dean, director, admin and management see every sheet in their scope)
```json
{"semester":{"id","label":"2026/2027 · 1st semester"},
 "items":[{"id","course":{"id","code":"CSC 201","title":"Data Structures","units":3,"level":200},"lecturer":{"id","fullName":"Dr Funmi Bello"},
           "department":{"id","name"},"status":"DRAFT","statusLabel":"Draft"|"Returned by the HOD"|"With the faculty board"|"Approved by Senate"|"Published",
           "students":168,"caIn":167,"examIn":167,"missing":2,"submittedAt":null,"waitingSinceLabel":null,"canEdit":true}],
 "empty":null|"No courses yet. Ask the ODeL office to name you on Staffing."}
```
Sheets are made the first time a course with registered students is listed (one per course and semester).

### `GET /results/sheets/{id}` (RS-02, RS-02b, RS-05, RS-06)
```json
{"id","course":{…},"semester":{…},"lecturer":{…},"department":{"id","name"},"faculty":{"id","name"},
 "status":"DRAFT","statusLabel","step":null|{"index":0,"kind":"HOD","label":"With the HOD"},"caSource":"TYPED|UPLOADED|COURSEWORK","caSourceLabel":"Typed|Uploaded|From assessments",
 "weights":{"ca":30,"exam":70,"label":"coursework out of 30 + exam out of 70"},
 "rows":[{"studentId","matricNumber","fullName","centre":"Akure Study Centre","programme":"BSC-CSC-ODL",
          "ca":24,"caMax":30,"exam":48,"examMax":70,"examSource":"EXAM|TYPED|NONE","examStatus":"SCORED|ABSENT|INCOMPLETE|AWAITING_THEORY|MARKING|NONE",
          "total":72,"grade":"A","point":5,"decision":null|"ABSENT"|"INCOMPLETE",
          "missing":[]|["CA","EXAM"],"flag":null|"Exam score missing"|"Absent from the exam"|"No coursework","changed":false,
          "was":null|{"ca":21,"exam":48,"total":69,"grade":"B","decision":null|"ABSENT"|"INCOMPLETE","at"}}],
 "stats":{"students":168,"complete":166,"missing":2,"passRate":92,"passed":154,"average":58.4,
          "grades":[{"grade":"A","count":31},…,{"grade":"I","count":1}],"label":"154 of 167 passed (92%)"},
 "timeline":[{"action":"SUBMITTED|RETURNED|RESUBMITTED|APPROVED|SENATE_APPROVED|SENATE_NOT_APPROVED|PUBLISHED","step":"HOD","by":"Prof. Kehinde Adeyemi",
              "at","label":"Returned by Prof. Kehinde Adeyemi · 22 Apr","comment":"…"|null,"answer":"…"|null}],
 "returned":null|{"by","stepLabel":"the HOD","comment","at"},
 "can":{"edit":true,"submit":false,"approve":false,"return":false,"requestChange":false}}
```
Opening a `DRAFT` or `RETURNED` sheet first reads the class list and the exam scores again (a student who registers late appears; a
student no longer registered with no score is dropped). Rows are in matric order.

**Changed rows (RS-06b).** Each return (by any step, Senate's "not approved" included) keeps every row as it is at that moment. `changed`
is `true` when a change request altered the row, **or** when the row differs from what it was at the last return (coursework, exam,
decision, total or grade); in the second case `was` holds the values at the return (exam on the row's exam scale), so the sheet shows old
→ new. This is stored on the server: the lecturer sees it while she fixes the sheet, and every approver sees it on the resubmitted sheet
as it climbs again (and the inbox flags it, below). The next return takes a new snapshot. A row never returned has no `was`.

### `PUT /results/sheets/{id}/rows/{studentId}` (RS-02 typing, RS-02b/c missing, RS-06b fix)
`{"ca":24,"exam":null,"decision":null,"note":null}` → the row. Only fields present change; `"ca":null` clears it. `exam` is accepted only when
exam-service has no final score for her (`409 exam_from_cbt` "Adeola's exam score comes from the CBT marking (48). Ask the exam officer to
correct it there."). Ranges (`400 invalid`, `fields.ca` "Coursework is out of 30: enter 0 to 30."; `fields.exam` "Exam is out of 70.").
`decision` `ABSENT|INCOMPLETE|null` only on a row with something missing (`409 nothing_missing`). Halves allowed (`17.5`). A locked sheet →
`409 sheet_locked` "CSC 201 was submitted on 20 Apr and is locked. Ask for a score change (Request a change)."

### CA upload (RS-02 "Upload coursework")
- `POST /results/sheets/{id}/ca/upload-link` `{"fileName":"csc201-ca.csv","size":2048}` → `{"key","url","method":"PUT","headers","expiresAt"}` (CSV, 2 MB).
- `GET /results/sheets/{id}/ca/template.csv` → `matric_number,full_name,ca` with every student (CA filled where known).
- `POST /results/sheets/{id}/ca/check` `{"key","fileName"}` → `201` `{"id","rows":[{"row":2,"matricNumber","fullName","ca":24,"status":"READY|NEEDS_FIXING","problem":null|"Coursework is above 30"}],
  "ready":166,"needFixing":2,"missingStudents":[{"studentId","matricNumber","fullName"}],"message":"166 ready · 2 need fixing · 1 student not in the file"}`.
  Nothing changes until confirmed. Row problems: unknown matric, not on this sheet, not a number, below 0 or above the CA weight, twice in the file.
- `POST /results/sheets/{id}/ca/uploads/{uploadId}/confirm` → the sheet (READY rows applied; `caSource:"UPLOADED"`). Audited `RESULTS_CA_UPLOADED`.

### `PUT /results/sheets/{id}/ca-source` `{"source":"TYPED|UPLOADED|COURSEWORK"}` → the sheet (lecturer, while editable).

### `POST /results/sheets/{id}/submit` (RS-03 preview is the sheet's `stats`; RS-04 confirm; RS-06c resubmit)
`{"confirm":true,"answer":"Okeke's make-up exam is now in (51)."|null}` → the sheet (`SUBMITTED`, step 0). `answer` (≤ 1,000) is the
lecturer's reply to a return. Refused: `409 missing_scores` "2 students have something missing (1 exam score, 1 coursework). Enter the
score or choose Absent or Incomplete for each." with `extra.students`; `400 confirm_needed`; `409 already_submitted`. The grading rules in
force for each programme are frozen on the sheet at this moment. The first step's approvers get `results.step_waiting`. Audited
`RESULTS_SUBMITTED` / `RESULTS_RESUBMITTED`.

---

## 2. Approvals (RS-08 … RS-13c, RS-17 … RS-17c)

### `GET /results/approvals?semesterId=` (RS-08 HOD inbox, RS-12a dean, RS-13a director, RS-17a Senate recorder)
```json
{"semester":{"id","label":"2026/2027 · 1st semester"},"step":"HOD","stepLabel":"Head of Department",
 "groups":[{"key":"DEPARTMENT:<id>","label":"Department of Computer Science","department":{"id","name"},"faculty":{"id","name"},
            "semesterId","semesterLabel":"2026/2027 · 1st semester",
            "sheets":[{"id","course":{…},"lecturer":"Dr Funmi Bello","students":168,"passRate":92,"waitingSince","waitingLabel":"2 days",
                       "flags":["Pass rate 61%","1 incomplete","Changed since the return: 1 student"]}],
            "coursesIn":13,"coursesTotal":14,"students":212,"summary":"13 of 14 courses in · 1 waiting"}],
 "changes":[<change request waiting for this caller>],
 "counts":{"sheets":3,"changes":1}}
```
The groups are departments for `HOD`, faculties' departments for `FACULTY_BOARD`, faculties for `DIRECTOR`, the whole semester for `SENATE`.
The inbox names its semester (top level and on each group): the web does not need `/results/sheets` for it.

### `POST /results/sheets/{id}/approve` `{"comment":null}` → the sheet (RS-08b one course; the step moves on).
### `POST /results/approvals/approve` (RS-09e confirm, RS-12, RS-13 "Approve …") `{"semesterId","departmentId":null,"facultyId":null,"confirm":true}`
→ `{"approved":14,"notYetHere":0,"nextStep":"FACULTY_BOARD","message":"14 course sheets approved · with the faculty board"}`.
Approves every sheet at the caller's step within the caller's scope (and the department / faculty given). `notYetHere` counts the scope's
sheets still below this step (not approved by this call). `400 confirm_needed`; `409 nothing_to_approve`.
### `POST /results/sheets/{id}/return` · `POST /results/approvals/return` `{"sheetIds":["…"],"comment":"…"}` (RS-10, RS-12b, RS-13b)
Comment 5–1,000 characters, required (`400 fields.comment` "Say what needs fixing (at least 5 characters)."). Only sheets at the caller's
step. → the sheet / `{"returned":3,"message":"Returned to 3 lecturers"}`. The lecturer gets `results.returned`. Audited `RESULTS_RETURNED`.

### Senate (RS-17, RS-17b) — `REGISTRY` or `ODEL_ADMIN`
- `GET /results/senate?semesterId=` → `{"waiting":{"sheets":24,"students":3512,"faculties":[{"id","name","sheets":14}]},"decisions":[{"id","decision","minuteRef",
  "meetingOn","comment","recordedBy","at","sheets":24}],"changesToNote":[<applied change request>]}`.
- `GET /results/senate/waiting?semesterId=` (RS-17a, what goes to the meeting) — Registry, ODeL admin, director, management (others `403`):
```json
{"semester":{"id","label"},"sheets":24,"students":3512,"summary":"24 course sheets · 3,512 students · 2 faculties",
 "faculties":[{"id","name":"Faculty of Science","count":14,"students":2110,
               "departments":[{"id","name":"Computer Science","count":8,"students":212,
                               "sheets":[{"id","course":{…},"lecturer","students","passRate","waitingSince","waitingLabel","flags":[]}]}]}]}
```
  Faculties and departments by name, sheets by course code (the same sheet item as the inbox). A sheet with no faculty or department is
  grouped under "Courses with no faculty" / "Courses with no department" (`id` left out). Students are counted once however many sheets
  they are on. Empty: `sheets:0`, `faculties:[]`, `summary:"Nothing waiting for Senate"`.
- `POST /results/senate/decisions` `{"semesterId","decision":"APPROVED|NOT_APPROVED","minuteRef":"SEN/2027/04/12","meetingOn":"2027-06-24","comment":null,"sheetIds":null}`
  → the decision. `APPROVED`: every sheet waiting at the Senate step (or just `sheetIds`) becomes `APPROVED` ("Approved by Senate · ready
  to publish"); the director is told. `NOT_APPROVED` (RS-17b): `comment` (what Senate asked for) required; the sheets (all waiting, or
  `sheetIds`) are returned to their lecturers with "Senate: …" as the comment. `minuteRef` required (3–60). `meetingOn` not in the future.
  Audited `RESULTS_SENATE_APPROVED` / `RESULTS_SENATE_NOT_APPROVED`.
- `POST /results/senate/changes/note` `{"ids":["…"],"minuteRef":"SEN/2027/07/03"}` (RS-17c) → `{"noted":1}`. Audited `RESULTS_CHANGES_NOTED`.

### Broadsheets and summaries (RS-09, RS-09c, RS-09d, RS-12, RS-13)
- `GET /results/broadsheet?semesterId=&departmentId=&level=200` →
```json
{"department":{…},"level":200,"semester":{…},"finalLevel":false,
 "courses":[{"id","code":"CSC 201","units":3,"status":"SUBMITTED","statusLabel":"With the HOD"}],
 "students":[{"studentId","matricNumber","fullName","centre","programme",
              "cells":[{"courseId","total":72,"grade":"A","missing":false}],
              "units":18,"gpa":3.28,"cgpa":3.50,"provisional":true,"standing":"GOOD",
              "flags":["Carry-over: STA 201"],"graduation":null|{"status":"ELIGIBLE","degreeClass":"Second class upper","reasons":[]}}],
 "cards":{"students":212,"coursesIn":14,"coursesTotal":14,"passRate":88,"probation":7,"carryOvers":19,"eligibleToGraduate":null|{"eligible":38,"of":46}}}
```
  `provisional:true` while the semester is not published (GPA and CGPA as they will be). HOD of the department, the dean of its faculty,
  director, admin, registry, management. `GET /results/broadsheet.csv?…` the same as a file; `GET /results/graduation.csv?semesterId=&departmentId=`
  (RS-09c "Export graduation list").
- `GET /results/summary?semesterId=&facultyId=` (RS-12 departments of a faculty; without `facultyId`, RS-13 faculties, or for a dean her own faculty's departments) →
  `{"semester":{…},"groupBy":"FACULTY|DEPARTMENT","rows":[{"id","name","sheets":14,"approvedHere":14,"students":212,"passRate":88,"probation":7,
  "status":"SUBMITTED:FACULTY_BOARD","statusLabel":"With the faculty board"}],"totals":{…}}` (status = the least advanced sheet of the row; `approvedHere` = sheets past the caller's step).

---

## 3. Changes after submission (RS-07, RS-07b, RS-11, RS-11b, RS-11c, E-34, E-34b)

### `POST /results/sheets/{id}/changes` (RS-07) — the course's lecturer
`{"studentId","part":"CA|EXAM","newScore":42,"reason":"Question 3 was re-marked: 8 marks were not added.","evidence":"Script page 4 re-marked",
"evidenceKey":null}` → `201` the request. Only on a sheet that is `SUBMITTED`, `APPROVED` or `PUBLISHED` (a `DRAFT` or `RETURNED` sheet is
edited directly: `409 sheet_editable`). Reason 10–1,000, evidence 5–1,000 (a file is optional: `POST /results/changes/evidence-link`
`{"fileName","size"}` → presigned PUT, PDF or image, 5 MB). Same range checks as the sheet. One open request per student and course
(`409 change_open`). The HOD of the course's department gets `results.change_waiting`.
```json
{"id","sheetId","course":{…},"student":{"id","matricNumber","fullName"},"part":"EXAM","old":{"score":34,"total":55,"grade":"C","point":3},
 "new":{"score":42,"total":63,"grade":"B","point":4},"reason","evidence","evidenceUrl":null,
 "status":"WAITING_HOD|WAITING_DIRECTOR|APPLIED|DECLINED","statusLabel":"Waiting for the HOD",
 "requestedBy":"Dr Musa Lawal","requestedAt","hod":{"by","at","label"}|null,"director":{"by","at","label"}|null,
 "declined":null|{"by","at","reason","step":"HOD|DIRECTOR"},
 "effect":null|{"gpaBefore":3.28,"gpaAfter":3.44,"cgpaBefore":3.50,"cgpaAfter":3.56},"senateNoted":null|{"minuteRef","at"}}
```
### `GET /results/changes?status=&semesterId=` (RS-07b the lecturer's; RS-11 the HOD's; RS-11b the director's; RS-17c the recorder's)
### `POST /results/changes/{id}/approve` (RS-11, HOD) → `WAITING_DIRECTOR`; the directors get `results.change_waiting`.
### `POST /results/changes/{id}/sign-off` (RS-11b, director) → `APPLIED` at once: the row changes, the student's GPA/CGPA (and every later
semester's CGPA) are worked out again; if the semester is published: a new amended statement (new code), the student gets
`results.changed` (E-34, with old and new GPA/CGPA) and a portal sync record goes out. Listed for Senate to note. The lecturer gets
`results.change_decided`. Audited `RESULTS_CHANGE_APPLIED` with old and new values.
### `POST /results/changes/{id}/decline` `{"reason":"…"}` (RS-11c HOD; RS-11d director) → `DECLINED`; the lecturer (and the HOD, when the director declines) told why.

---

## 4. Publishing and holds (RS-15 … RS-15g, G-01b, G-01c)

### `GET /results/publish?semesterId=` (RS-15)
```json
{"semester":{…},"sheets":{"approved":24,"total":26,"waiting":[{"code":"MTH 211","statusLabel":"With the director"}]},
 "students":{"release":3489,"held":23,"total":3512},"holds":{"conduct":1,"university":22},
 "scheduled":null|{"id","at","label":"Mon 28 Jun · 8:00 am"},"published":[{"id","at","label","released":3489,"held":23,"sheets":24}],
 "note":"Held results are never for fees. Corrections after publishing go through a change request.","canPublish":true}
```
### `POST /results/publish` (RS-15e now, RS-15c later) `{"semesterId","when":"NOW|LATER","at":"2027-06-28T07:00:00Z","confirm":true}`
→ the publication. `NOW` publishes every `APPROVED` sheet of the semester (sheets still in the chain wait for a later publication).
Each student with results in those sheets gets her semester worked out (GPA, CGPA, standing, carry-overs, graduation) and a statement;
held students are not told and see G-01b/G-01c. Released students get `results.published` (E-32) and, on probation, `results.probation`
(E-33). Carry-overs go to registration-service. A portal sync batch starts (released students only). `LATER`: at most 60 days ahead, not in
the past; one schedule per semester (`409 already_scheduled`); the job publishes within a minute of the time. `409 nothing_to_publish`
"No course sheets are approved by Senate yet." Director only. Audited `RESULTS_PUBLISHED` / `RESULTS_PUBLISH_SCHEDULED`.
### `DELETE /results/publish/{id}` (RS-15d "Cancel schedule") → `204`. Audited `RESULTS_PUBLISH_CANCELLED`.

### Holds (RS-15b, RS-15g)
- `GET /results/holds/students?q=&semesterId=&size=8` (RS-15g: find the student to hold) → `{"items":[{"id","matricNumber":"WU/ODL/24/021",
  "fullName":"Adeola Okafor","centre":"Akure Study Centre","programme":"BSC-CSC-ODL","level":200,"held":false}]}`. Matric number (case and
  spaces ignored; an exact match first) or name (every word, any order); at most 20 (`size`, default 8). `held`: already held for
  `semesterId` (false without it). `q` under 2 characters → `400 fields.q` "Type at least 2 letters of the name or matric number.". Read
  only, same roles as placing a hold (others `403 read_only`). It searches the university's student list that a hold is checked against
  (student-service's internal roster, already read by results-service), so the people who place holds need no access to Students: no
  new role on student-service, no contact details or other personal data in the answer.
- `GET /results/holds?semesterId=` → `{"items":[{"id","student":{…},"reason":"CONDUCT|UNIVERSITY","reasonLabel":"Conduct case","note","since","by","status":"ACTIVE|RELEASED"}]}`.
- `POST /results/holds` `{"studentId","semesterId","reason":"CONDUCT|UNIVERSITY","note":"Exam misconduct panel, case 14"}` → `201` the hold.
  Any other reason → `400 no_fee_holds` "Results are held only for a conduct case or at the university's request, never for fees."
  `409 already_held`. If the semester is already published, her results are withdrawn from her view at once (she sees G-01c).
- `POST /results/holds/{id}/release` → the hold; if the semester is published her results are released now (email, statement, portal).
- Director, ODeL admin, Registry. Audited `RESULTS_HELD` / `RESULTS_RELEASED`.

---

## 5. University portal (RS-16, RS-16b, RS-16c, RS-16d)

The portal is behind a `PortalGateway`: `ODEL_RESULTS_PORTAL_MODE=fake` (local and dev: accepts records unless the matric number is not
in the portal's format `AA/AAA/00/0000` — "Matric number WU/ODL/24/021 is not on the university portal. Correct it in Students, then
retry." — or the course is on its "not on the portal" list, set by `PUT /api/v1/dev/results/portal`), or `csv` (no push: each batch is a
file to hand to the ICT unit; downloading it marks its records `SENT_BY_FILE`). A real API joins later behind the same interface.
- `GET /results/sync?semesterId=` → `{"items":[{"id","kind":"PUBLICATION|CHANGE|RELEASE","createdAt","label","records":3489,"accepted":3477,"rejected":12,"pending":0,"mode":"fake"}],
  "withheld":23,"note":"23 withheld records are sent when released."}`.
- `GET /results/sync/batches/{id}?status=REJECTED` →
```json
{"batch":{"id","kind","createdAt","label","records":3489,"accepted":3477,"rejected":12,"pending":0,"sentByFile":0,"mode":"fake"},
 "records":[{"id","student":{"id","matricNumber","fullName"},"courseCode":"CSC 201","status":"PENDING|ACCEPTED|REJECTED|SENT_BY_FILE",
             "reason":null|"Matric number WU/ODL/24/021 is not on the university portal. …","fix":null|"Correct the matric number in Students, then retry.",
             "attempts":2,"lastAttemptAt","acceptedAt":null,"log":[{"at","status","reason"}]}]}
```
  `batch` is the list item above (with `sentByFile`); `records` are filtered by `status` when given; `message` only on a retry (below).
- `GET /results/sync/records/{id}` (RS-16c) → `{"record":{…as in records, with every attempt in log and the fix},"payload":{…the record as
  it is sent to the portal now (matric number, session, semester, course, scores, grade, GPA, CGPA)}}`.
- `POST /results/sync/batches/{id}/retry` (every rejected or pending record) → the same `{batch, records, message}`, `records` being the
  ones just sent again, `message` "12 records accepted" or "1 still rejected: see each record's fix"; with nothing to send, `records:[]` and
  "Nothing to send · all 3,489 accepted". `POST /results/sync/records/{id}/retry` → the record
  (as in `records`). A retry reads the student's current matric number, so a correction in Students is picked up.
- `GET /results/sync/batches/{id}/portal.csv` → `matric_number,full_name,session,semester,course_code,course_title,units,ca,exam,total,grade,point,gpa,cgpa`.
- Director, ODeL admin, Registry; management reads. Audited `RESULTS_SYNC_RETRIED`.

---

## 6. Audit trail (RS-14, backlog B17)

`GET /results/audit?semesterId=&courseId=&actorId=&action=&from=&to=&page=0&size=50` →
`{"items":[{"at","label":"23 Apr · 11:15 am","action":"RESULTS_RESUBMITTED","actionLabel":"Resubmitted","actor":{"id","name","role"},
"course":"CSC 201","summary":"Dr Funmi Bello resubmitted CSC 201","old":{…}|null,"new":{…}|null}],"page","size","total",
"filters":{"courses":[…],"people":[…],"actions":[…]}}`. Every action of results-service (`RESULTS_*`), newest first, with who, when and the
old and new values (a typed score: `{"studentId","matric","ca":21}` → `{"ca":24}`). Director, admin, registry, HOD (her department's
courses), dean (her faculty's), management.

---

## 7. Settings and earlier results

- `GET /results/settings` → `{"steps":[{"kind":"HOD","label":"Head of Department"},…],"available":["HOD","FACULTY_BOARD","DIRECTOR","SENATE"],
  "senateRecorders":["REGISTRY","ODEL_ADMIN"],"publisher":"ODEL_DIRECTOR","portalMode":"fake"}`.
- `PUT /results/settings` `{"steps":["HOD","DIRECTOR","SENATE"]}` (ODeL admin) → the settings. 1–4 distinct steps, `SENATE` last when
  present (`400 fields.steps`). Refused while any sheet is in the chain (`409 in_progress` "3 sheets are being approved. Change the order
  when they are approved or returned."). Audited `RESULTS_SETTINGS_CHANGED`.
- Earlier results (before the platform; feeds CGPA history and graduation): `POST /results/history/upload-link` `{"fileName","size"}`, then
  `POST /results/history/imports` `{"key","fileName"}` or `{"rows":[{"matricNumber","session":"2025/2026","semester":1,"courseCode","courseTitle","units":3,"grade":"A","point":5,"total":74}]}`
  → `{"added":12,"replaced":0,"problems":[{"row":4,"message":"Unknown matric number WU/ODL/24/9999"}]}`. Columns
  `matric_number,session,semester,course_code,course_title,units,grade,point,total`. A student's earlier semester is replaced as a whole.
  ODeL admin, Registry. Audited `RESULTS_HISTORY_IMPORTED`.

---

## 8. Student (G-01 … G-04b, E-32 … E-34b) — her own results only

### `GET /results/me` (G-01 hub)
```json
{"current":{"semester":{…},"state":"NOT_YET|PUBLISHED|HELD","stateLabel","timeline":[{"label":"Exams marked","done":true},{"label":"Approvals","done":false},
            {"label":"Published","done":false}],"held":null|{"reason":"CONDUCT|UNIVERSITY","message":"Your results are held while a conduct case is open. Contact the ODeL office."}},
 "latest":{"semesterId","label","gpa":3.28,"cgpa":3.50}|null,"cgpa":3.50,"standing":"GOOD","standingLabel":"Good standing",
 "notices":[{"kind":"PUBLISHED|PROBATION|CHANGED|HELD|WITHDRAW","title","body","at","link"}]}
```
Before publication: `NOT_YET` with "Your results are being approved. We will tell you by email, push and in the app when they are out."
### `GET /results/me/semesters/{semesterId}` (G-02, G-02c, G-02d, E-34)
```json
{"semester":{…},"courses":[{"code":"CSC 201","title","units":3,"ca":24,"exam":48,"total":72,"grade":"A","point":5,"carryOver":false,
                             "status":"GRADED|INCOMPLETE","note":null|"Not counted in your GPA yet","amended":null|{"at","label":"Corrected 1 Jul"}}],
 "units":18,"points":59,"gpa":3.28,"cgpa":3.50,"gpaNote":null|"1 course pending","standing":"GOOD","carryOvers":["STA 201"],
 "statement":{"code":"ODR-7K2M-X9QP","version":1,"amended":false,"url":"/api/v1/results/me/semesters/{id}/statement.pdf"},
 "changes":[{"courseCode","old":{"grade":"C","total":55},"new":{"grade":"B","total":63},"reason","steps":[{"label":"Lecturer · Dr Musa Lawal · asked 1 Jul"},…],"at"}]}
```
A semester that is not published (or held) → `404 not_published` "Results for this semester are not out yet." / `403 held`.
### `GET /results/me/history` (G-03) → `{"items":[{"semesterId"|null,"label":"2025/2026 · 1st semester","level":100,"units":18,"gpa":3.78,"cgpa":3.78,"standing","source":"EARLIER|PLATFORM","open":true}],"cgpa":3.50,"unitsCounted":54}`.
### `GET /results/me/progress` (G-04, G-04b) → `{"programme":{…},"level":200,"finalLevel":400,"unitsPassed":51,"unitsRequired":150|null,"percent":34,
"carryOvers":[{"code":"STA 201","title","units":3,"from":"2026/2027 · 1st semester"}],"graduation":{"status":"NOT_YET|ELIGIBLE|NOT_ELIGIBLE","degreeClass":null|"Second class upper","reasons":[],"message"}}`.
The class of degree is `degreeClass` everywhere (broadsheet, progress, graduation list).
### `GET /results/me/semesters/{semesterId}/statement.pdf` (G-02b, G-02e) — A4, university header, her details, courses with CA, exam,
total, grade and point, GPA, CGPA, standing, "Amended 1 Jul 2027; replaces the statement of 28 Jun" when amended, and the verification
code with the check address (`<portal>/verify-results`: the web page asks for the code and calls the public check below).
### `GET /public/results/verify/{code}` (no session) → `{"valid":true,"current":true|false,"student":{"fullName","matricNumber"},"university",
"semester":"2026/2027 · 1st semester","gpa":3.28,"cgpa":3.50,"issuedAt","message":"This statement is genuine."|"This statement was replaced by an amended one on 1 Jul 2027."}`;
unknown → `404 not_found` "We could not find a statement with this code. Check the code on the statement."

---

## 9. Internal (`/internal/**`, `X-Internal-Key`, university in `X-Odel-Tenant-Id`) — for B7 (centres, dashboards) and B8 (coursework)

- `GET /internal/results/students/{studentId}` → `{"studentId","terms":[{"semesterId","label","gpa","cgpa","standing","status":"RELEASED|HELD"}],"cgpa","carryOvers":["STA 201"],"courses":[{"courseCode","semesterId","total","grade","point"}]}` (published only).
- `GET /internal/results/courses/{courseId}?semesterId=` → `{"sheet":{"id","status"},"rows":[{"studentId","matricNumber","ca","exam","total","grade","point"}]}`.
- `GET /internal/results/centres/{centreId}?semesterId=` → `{"students":34,"published":34,"passRate":88,"probation":2,"averageGpa":3.01}`.
- `PUT /internal/results/ca` (B8 hook) `{"courseId","semesterId","source":"COURSEWORK","items":[{"studentId","score":24}]}` → `{"applied":167,"skipped":1}`;
  only while the sheet is editable (`409 sheet_locked`); sets the sheet's CA source.
- `GET /internal/results/scores-exist?sessionId=&programmeId=` → `{"exist":true,"sheets":4}` (academic-service, before changing weights).

### academic-service provides (new)
- `GET /internal/academic/grading?sessionId=` → the rules in force for the session (the newest version whose effective session starts on
  or before it): `{"session":{"id","name"},"defaultRules":{"version","caWeight","examWeight","passMark","scale","roundTotals","bands","standing"},
  "programmes":[{"id","code","name","departmentId","facultyId","levels":[100,200,300,400],"finalLevel":400,"minUnitsToGraduate":150|null,"ownRules":false,"rules":{…}}],
  "departments":[{"id","name","code","facultyId"}],"faculties":[{"id","name","code"}],"courses":[{"id","code","departmentId","programmeIds":[…]}]}`.
  A course belongs to the department of the first programme it is compulsory for (else the first programme it is offered to).
- `PUT /academic/grading` and `…/programmes/{id}`: new CA/exam weights for a session whose sheets already hold scores →
  `409 scores_exist` "Scores are already entered for 2026/2027 under 30% CA / 70% exam. Change the weights from the next session (choose it as
  the effective session)." (bands, pass mark and standing may still change; submitted sheets keep the rules frozen at submission).

### registration-service provides (new)
- `POST /internal/registration/carry-overs/from-results` `{"fromSession":"2026/2027","items":[{"studentId","courseId","courseCode","courseTitle","units","semester":1,"failed":true}]}`
  → `{"opened":19,"cleared":3}`: a failed course opens a carry-over (source `RESULTS`) unless one is open; a passed course clears an open one.

---

## 10. Dev only (profile `dev`)
- `PUT /api/v1/dev/results/portal` `{"unknownCourses":["MTH 211"]}` — the fake portal's "course not on the portal" list.
- `POST /api/v1/dev/results/jobs/run` `{"now":"2027-06-28T07:01:00Z"|null}` — runs the scheduled-publishing job (as if at `now`) and the sync retry.

## Messages (notification changelog `014-results-templates.sql`; no SMS)

| Key | To | Channels | When |
|---|---|---|---|
| `results.step_waiting` | the approvers of the next step (HOD, dean, director, registry/admin) | email, bell | a sheet reaches their step |
| `results.returned` | the lecturer | email, bell | a step (or Senate) returns her sheet |
| `results.change_waiting` | the HOD, then the director | email, bell | a change request waits for them |
| `results.change_decided` | the lecturer (and the HOD on a director's decline) | email, bell | applied or declined |
| `results.published` | the student (E-32) | email, bell, push | her results are released |
| `results.probation` | the student (E-33) | email, bell, push | released on probation |
| `results.changed` | the student (E-34) | email, bell, push | a change applied to her published results |
| `results.held` | the student (G-01b/c) | email, bell, push | her results are held at publishing |

## Audit actions
`RESULTS_CA_TYPED`, `RESULTS_EXAM_TYPED`, `RESULTS_DECISION`, `RESULTS_CA_UPLOADED`, `RESULTS_SUBMITTED`, `RESULTS_RESUBMITTED`, `RESULTS_APPROVED`,
`RESULTS_RETURNED`, `RESULTS_SENATE_APPROVED`, `RESULTS_SENATE_NOT_APPROVED`, `RESULTS_PUBLISHED`, `RESULTS_PUBLISH_SCHEDULED`, `RESULTS_PUBLISH_CANCELLED`,
`RESULTS_HELD`, `RESULTS_RELEASED`, `RESULTS_CHANGE_REQUESTED`, `RESULTS_CHANGE_HOD_APPROVED`, `RESULTS_CHANGE_APPLIED`, `RESULTS_CHANGE_DECLINED`,
`RESULTS_CHANGES_NOTED`, `RESULTS_SYNC_RETRIED`, `RESULTS_SETTINGS_CHANGED`, `RESULTS_HISTORY_IMPORTED`, `RESULTS_CA_FROM_COURSEWORK` (B8's hook);
registration-service writes `CARRY_OVERS_FROM_RESULTS`. Each carries `courseId`/`semesterId` in its new value
so the trail can be filtered.

## Environment
| Variable | Default | What |
|---|---|---|
| `RESULTS_PORT` | 9312 | |
| `ODEL_REGISTRATION_URL` | `http://127.0.0.1:9307` | class lists, carry-overs |
| `ODEL_EXAM_URL` | `http://127.0.0.1:9310` | exam scores |
| `ODEL_RESULTS_PORTAL_MODE` | `fake` | `fake` or `csv` |
| `ODEL_RESULTS_JOBS` | true | scheduled publishing and the sync retry |

## What the web needs (screens → endpoints)

| Screen | Calls |
|---|---|
| RS-01 My result sheets | `GET /results/sheets?semesterId=` |
| RS-02 / RS-02b / RS-02c score sheet, missing scores | `GET /results/sheets/{id}`, `PUT …/rows/{studentId}` (CA, exam where none, decision), CA upload (`…/ca/upload-link`, `…/ca/check`, `…/ca/uploads/{id}/confirm`, `…/ca/template.csv`) |
| RS-03 preview · RS-04 confirm | the sheet's `stats`; `POST …/submit {confirm:true}` |
| RS-05 / RS-05b submitted · RS-06 / 06b / 06c returned, fix, resubmit | `GET /results/sheets/{id}` (`timeline`, `returned`, rows' `changed` / `was`); `PUT …/rows/…`; `POST …/submit {answer}` |
| RS-07 request a change · RS-07b my requests | `POST /results/sheets/{id}/changes`, `POST /results/changes/evidence-link`, `GET /results/changes` |
| RS-08 HOD inbox · RS-08b course sheet · RS-08c/d | `GET /results/approvals` (with its `semester`), `GET /results/sheets/{id}` (rows changed since the return), `POST …/approve`, `POST …/return` |
| RS-09 / 09c / 09d broadsheets · RS-09e approve | `GET /results/broadsheet` (+ `.csv`, `graduation.csv`), `POST /results/approvals/approve {departmentId}` |
| RS-10 return · RS-12b / RS-13b returns | `POST /results/approvals/return` |
| RS-11 / 11b / 11c change decisions | `GET /results/changes`, `POST /results/changes/{id}/approve|sign-off|decline` |
| RS-12 / 12a faculty board · RS-13 / 13a director | `GET /results/approvals`, `GET /results/summary`, `POST /results/approvals/approve {facultyId}` |
| RS-14 audit trail | `GET /results/audit` |
| RS-15 / 15b / 15c / 15d / 15e / 15g publish, holds, schedule | `GET|POST /results/publish`, `DELETE /results/publish/{id}`, `GET|POST /results/holds`, `GET /results/holds/students?q=` (find the student), `POST /results/holds/{id}/release` |
| RS-16 / 16b / 16c / 16d portal sync | `GET /results/sync`, `GET /results/sync/batches/{id}`, `GET /results/sync/records/{id}`, retries, `portal.csv` |
| RS-17 / 17a / 17b / 17c Senate | `GET /results/senate` (counts, decisions, changes to note), `GET /results/senate/waiting` (the sheets, by faculty and department), `POST /results/senate/decisions`, `POST /results/senate/changes/note` |
| Settings (approval order) | `GET|PUT /results/settings` |
| G-01 / G-01b / G-01c hub, held | `GET /results/me` |
| G-02 / G-02c / G-02d / E-34 semester | `GET /results/me/semesters/{id}` |
| G-02b / G-02e statement | `GET /results/me/semesters/{id}/statement.pdf`; anyone checks it at `GET /public/results/verify/{code}` |
| G-03 CGPA history · G-04 / G-04b progress | `GET /results/me/history`, `GET /results/me/progress` |
| E-32 / E-33 / E-34 messages | notification-service bell items (`results.*`) link to `/results` and `/results/semesters/{id}` |
