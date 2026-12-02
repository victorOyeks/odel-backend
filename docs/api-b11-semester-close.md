# API contract · B11 Close the semester, start the next

There is no Figma design for B11: this contract defines the flow. Same conventions as `docs/api-b0.md`: paths start with `/api/v1`,
`X-Odel-Host` on every call, CSRF header on every non-GET, errors `{"error","message","fields"}`, dates `YYYY-MM-DD` (Africa/Lagos),
times ISO-8601. Ids from another university → `404`.

**The fee is the provider's.** The platform fee (₦15,000 per semester by default, with the provider's and the university's subaccount
shares) is set only by the provider in payment-service's fee settings (console). The director and the ODeL admin never set or change it:
every B11 screen shows it read-only (`amountLabel`), and a `fee` sent in a request body is ignored.

The flow lives in **academic-service** (it owns sessions and semesters). It asks the other services through small internal endpoints
(section 8) and tells students and staff by email and the in-app bell (owner: no SMS, no WhatsApp).

```
1st semester:  close check → preview → close          (director)
2nd semester:  open (dates, window; the fee is shown read-only) → students register (carry-overs pinned) → close check → preview → close
next session:  dates → copy review → promotion preview → start          (undo within 24 hours)
```

## Who may call

| Role | May |
|---|---|
| `ODEL_DIRECTOR`, `ODEL_ADMIN` | everything here |
| `MANAGEMENT` | every GET and the close preview; any write → `403 read_only` "Management can view this but not change it." |
| other staff (lecturer, coordinator, HOD, …) | `GET /academic/close-notice` only; anything else → `403 forbidden` |
| `STUDENT` | `GET /academic/me/semester-summary` only |

## States

- A **semester** is `OPEN` until the director closes it, then `CLOSED` (with `closedAt`, `closedByName`). The 1st closes before the 2nd; only
  the active session's semesters close. Sessions list (`GET /academic/sessions`) now shows each semester's `status`, `closedAt`, `closedByName`
  and `opened` (the 1st always; the 2nd once the director opened it, so the web shows "Not started" until then though its `status` is `OPEN`).
- The `approvals` item's `link` is the first kind waiting: `/staff/registration/approvals` for late registration or course change
  requests, else `/staff/results/changes` when only result change requests wait.
- A **session** is `DRAFT`, `ACTIVE` or `ARCHIVED` (unchanged). The next session is a `DRAFT` until it starts; then it is `ACTIVE` and the
  previous one `ARCHIVED`. An archived session is read-only: `PUT /academic/sessions/{id}` → `409 archived` "2026/2027 is archived and read-only."
- A **student** may now be `GRADUATED` (student-service): she signs in, keeps her results and statements, cannot register, and her card says so.

---

## 1. Close check (per semester)

### `GET /academic/semesters/{id}/close-check`
```json
{"semester":{"id","sessionId","sessionName":"2026/2027","number":1,"label":"2026/2027 · 1st semester","status":"OPEN",
             "startsOn","endsOn","closedAt":null,"closedByName":null},
 "canClose":false,"blocking":1,"warnings":3,
 "items":[
  {"key":"results","state":"BLOCKING","count":1,"title":"Results published",
   "message":"1 of 2 courses have results not yet published. Publish them before closing.",
   "link":"/staff/results/publish?semesterId=…",
   "list":[{"id":"<courseId>","label":"STA 201 Statistics for Computing","detail":"With the lecturer"}]},
  {"key":"exams","state":"DONE","count":0,"title":"Exams finished","message":"No exams were set this semester.","link":"/staff/exams","list":[]},
  {"key":"approvals","state":"DONE","count":0,"title":"Pending approvals","message":"Nothing is waiting for approval.","link":"/staff/registration/approvals","list":[]},
  {"key":"incomplete","state":"WARNING","count":1,"title":"Incomplete grades",
   "message":"1 Incomplete grade is still open. Each becomes a carry-over when the semester closes; a later result change still replaces it.",
   "link":"/staff/results/changes","list":[{"id":"<studentId>","label":"Kemi Ade · WU/ODL/24/0301","detail":"STA 201: Incomplete (I)"}]},
  {"key":"unpaid","state":"WARNING","count":1,"title":"Registered but not paid",
   "message":"1 student registered but has not paid. They cannot register next semester until they pay.","link":"/staff/payments?semesterId=…&status=NOT_PAID","list":[]},
  {"key":"upcoming","state":"WARNING","count":1,"title":"Classes after the close",
   "message":"0 live classes and 1 tutorial are planned after 12 Mar 2027. They will be cancelled and students told.","link":"/staff/live",
   "list":[{"id":null,"label":"Akure Study Centre","detail":"Tutorials"}]}]}
```
Items, always in this order (`order` only when it blocks):

| key | state | what it checks |
|---|---|---|
| `order` | BLOCKING | "Close the 1st semester of 2026/2027 first." / "2025/2026 is not the active session, so its semesters cannot be closed." |
| `results` | BLOCKING | every course with registered students has a `PUBLISHED` sheet. `detail`: "No result sheet yet", "With the lecturer", "Returned to the lecturer", "In the approval chain", "Approved, not published" |
| `exams` | BLOCKING | every exam of the semester is `MARKED`, and no CBT attempt is still writing, waiting for a hall to sync, or not yet handed to exam-service ("3 answer sheets not yet synced from a CBT hall") |
| `approvals` | BLOCKING | no pending late registration, course change or result change requests (one `list` row per kind with "N waiting") |
| `incomplete` | WARNING | Incomplete (I) grades still open (each row a student and course) |
| `unpaid` | WARNING | the **count** of registered students whose fee is not paid. Never names, never the fee split |
| `upcoming` | WARNING | live classes and centre tutorials of the semester planned after now (rows: courses and centres) |

`state` is `DONE`, `WARNING` or `BLOCKING`. `list` holds at most 50 rows; `count` is the full number. `link` is the web path that fixes
the item. A service that does not answer makes its blocking item `BLOCKING` with "Results could not be checked just now. Try again in a
minute." (warnings stay warnings). A closed semester answers `items: []`, `canClose: false`.

---

## 2. Close the semester

### `POST /academic/semesters/{id}/close?preview=true` (no body)
What the close will do, nothing changed. Management may call it.
```json
{"result":"preview","semester":{…},"canClose":true,"blocking":[],
 "effects":{"registrationsFrozen":4,"coursesArchived":2,"liveClassesCancelled":0,"tutorialsCancelled":1,"carryOverStudents":2,
            "carryOverCourses":2,"probation":0,"advisedToWithdraw":0,"eligibleToGraduate":0,"studentsTold":4,"staffTold":4},
 "message":"Ready to close 2026/2027 · 1st semester."}
```
With blocking items: `canClose:false`, `blocking` = the blocking items (as in section 1), message "1 thing must be done before … can close.".

### `POST /academic/semesters/{id}/close` `{"confirm":true}` (director or admin)
- `400 confirm_needed` without `confirm:true`.
- `409 not_ready` "The semester cannot close yet: Results published. Open the checklist to see what to do." with `items` = the blocking items.
- `200` `{"result":"closed","semester":{…,"status":"CLOSED","closedAt","closedByName"},"canClose":false,"blocking":[],"effects":{…},"message":"2026/2027 · 1st semester is closed."}`
  (`effects` as done: `coursesArchived` counts content-service courses, `liveClassesCancelled`/`tutorialsCancelled` what was cancelled).
- Again (or a preview of a closed semester) → `200` `{"result":"already_closed",…,"effects":<as at the close>,"message":"2026/2027 · 1st semester was already closed on 12 Mar 2027 by Dr Ronke Afolabi."}`.

What the close does, in this order (each step is safe to run again; the semester is marked `CLOSED` last, so a failure leaves it open to retry):
1. **Course content** becomes a read-only archive (content-service): students who took a course keep reading it
   (`GET /content/me/courses?semesterId=`); any change → `409 archived` "CSC 201 belongs to 2026/2027 · 1st semester, which is closed. Its
   content is kept as a read-only archive for the students who took it."
2. **Live classes and tutorials** after now are cancelled (live-service, centre-service; paper-exam sittings are left to the exam officer).
3. **Carry-overs** are opened in registration-service (source `RESULTS`) for each failed course **and each Incomplete still open**. A later
   pass, or a result change that turns the I into a pass, clears it there.
4. **Probation and graduation** come from the published results (results-service works them out on publishing); the close counts them
   (`probation`, `advisedToWithdraw`, `eligibleToGraduate`) and keeps the counts on the semester.
5. The semester becomes `CLOSED`: **registrations are frozen**. registration-service refuses a submit, late request or course change for it:
   `409 semester_closed` "2026/2027 · 1st semester is closed, so registrations can no longer change. Your registered courses and slip stay as
   they are." A closed semester is never the default registration semester (the next open one is).
6. Audited `SEMESTER_CLOSED` (with the effects); students get `semester.closed` and staff `semester.closed_staff` (email + bell).

### `GET /academic/close-notice` (any staff role)
The read-only notice for coordinators, lecturers and everyone else: `{"semester":{…}|null,"message":"2026/2027 · 1st semester was closed on 12 Mar 2027 by Dr Ronke Afolabi. Its registrations are frozen and its course content is read-only."|null}`
(the newest closed semester of the active session).

---

## 3. Open the 2nd semester (within a session)

Students cannot see or pay the 2nd semester's fee until it is opened here: payment-service answers `404 semester_not_open` before that
(owner, 1 Dec 2026). `GET /internal/academic/semesters` carries `openForPayment` on each semester (a 1st semester always; a 2nd once opened).

### `GET /academic/semesters/{id}/open` (the form)
```json
{"semester":{…},"previous":{… the 1st semester},"registration":{"opensOn","closesOn","lateClosesOn"}|null,
 "fee":{"amount":15000,"amountLabel":"₦15,000"},
 "canOpen":true,"reason":null,"openedAt":null,"openedByName":null}
```
`canOpen:false` with `reason`: "Close the 1st semester of 2026/2027 before opening the 2nd." · "Only the 2nd semester is opened here. A new
session's 1st semester opens with Start the next session." · "… is already closed." · "… is not the active session."

### `POST /academic/semesters/{id}/open`
`{"startsOn":"2027-03-15","endsOn":"2027-07-30","registration":{"opensOn":"2027-03-01","closesOn":"2027-03-15","lateClosesOn":null},"confirm":true}`
→ the form as saved. `fee` is the university's current fee from the provider's settings (read-only; a `fee` in the body is ignored).
payment-service keeps a snapshot of it against the semester for the record. Each semester has its own fee record, payment and receipt.
- `409 cannot_open` with the reason above; `400 confirm_needed`.
- `400 invalid` with `fields` (`startsOn`, `endsOn`, `registration.opensOn`, `registration.closesOn`, `registration.lateClosesOn`): the
  Sessions & semesters rules ("Registration must close before the second semester ends (30 Jul 2027).", "The second semester must start after
  the first one ends (…)."). `409 overlap` when the dates run into another session.
- Audited `SEMESTER_OPENED`; students get `semester.opened` (dates and fee). Opening again changes the dates and fee.

Registration then opens on its own on `opensOn`. Each student's open carry-overs **for courses that run in this semester** are on her list,
ticked and locked (registration-service already pins them; nothing to call).

---

## 4. Start the next session (after the 2nd semester is closed)

One call per wizard step, then a confirm.

### Step 1 · `GET /academic/sessions/next` (form) · `POST /academic/sessions/next` (save the dates)
```json
{"from":<session as in GET /academic/sessions>,"draft":<the next session>|null,"canStart":true,"reason":null,
 "suggestedName":"2027/2028","suggestedSemesters":[{"number":1,"startsOn","endsOn","registration":{…}},{"number":2,…}],
 "fee":{"amount":15000,"amountLabel":"₦15,000"}}
```
`suggested*` are the active session's dates one year on; `fee` is the provider's fee, read-only.
`canStart:false` with "Close the 2nd semester of 2026/2027 before starting the next session." while it is open.

`POST` `{"name":"2027/2028","semesters":[{"number":1,"startsOn","endsOn","registration":{"opensOn","closesOn","lateClosesOn"}},{"number":2,"startsOn","endsOn"}]}`
→ the form with `draft` set. The first call creates the session as `DRAFT` and **copies the staffing** (lecturers, facilitators, exam
officers, coordinators; the Staffing copy rules: only empty places, suspended people or people without the role are skipped). Calling again
changes the draft's dates; it never makes a second session. A snapshot of the fee in force is recorded for the new 1st semester (a
`fee` in the body is ignored).
- `409 second_semester_open`; `400 invalid` with `fields` (`name`, `semesters[0].startsOn`, …: both semesters' dates and the 1st semester's
  registration window are required); `409 name_taken`, `409 overlap` (Sessions & semesters).

### Step 2 · `GET /academic/sessions/{id}/copy-review`
```json
{"session":{"id","name":"2027/2028"},"from":{"id","name":"2026/2027"},"courses":4,
 "coursesByLevel":[{"level":200,"semester":1,"courses":2},{"level":200,"semester":2,"courses":1},{"level":300,"semester":1,"courses":1}],
 "staffing":{"copied":3,"lecturers":3,"facilitators":0,"examOfficers":0,"coordinators":0,"skipped":[{"what","reason"}]},
 "needsAttentionCount":2,
 "needsAttention":[{"kind":"COURSE","id","label":"CSC 301 Software Engineering","issue":"No lecturer"},
                   {"kind":"CENTRE","id","label":"Akure Study Centre","issue":"No coordinator"}],
 "grading":"Grading rules carry over: the default rules (version 1, coursework 30 / exam 70).",
 "roles":"2 heads of department and 1 dean stay as they are: university roles are not tied to a session.",
 "editPath":"/staff/academic/staffing?sessionId=…"}
```
Course offerings are the catalogue (courses offered to a programme run every session), so they carry over by themselves. Grading rules are
versioned by session and stay in force. HODs and deans are roles, not per session. **Needs attention never blocks** (at most 100 rows).
Edits are made on the existing Staffing screen with the new `sessionId` (`PUT /academic/staffing/courses/{courseId}` `{"sessionId",…}`).

### Step 3 · `GET /academic/sessions/{id}/promotion?page=0&size=25`
```json
{"session":{…},"from":{…},"counts":{"students":4,"promoted":2,"stayed":1,"graduating":1},
 "byProgramme":[{"programmeId","programme":"B.Sc. Computer Science","level":200,"students":3,"promoted":2,"stayed":1,"graduating":0,"toLevel":300},
                {"programmeId","programme":"Diploma in Computer Science","level":200,"students":1,"promoted":0,"stayed":0,"graduating":1,"toLevel":300}],
 "exceptions":[{"studentId","matricNumber","fullName","programme","level":200,"outcome":"GRADUATE","reason":"Eligible to graduate · Second class upper"},
               {"studentId","matricNumber","fullName","programme","level":200,"outcome":"STAY","reason":"On probation: stays at 200L"}],
 "page":0,"size":25,"exceptionsTotal":2,"applied":null,"canStart":true,"reason":null}
```
The rules (each student's latest published semester of the session that ended, the 2nd, else the 1st):
- good standing below the programme's final level → **+100**;
- `PROBATION` → stays ("On probation: stays at 200L"); `WITHDRAW` → stays ("Advised to withdraw: stays at 300L");
- results say `ELIGIBLE` to graduate (programme's final level, units, no Incomplete, CGPA reaches a class) → **GRADUATED**;
- final level, not yet eligible → stays ("Final level, not yet eligible to graduate (Units passed 120 of 150): stays at 400L");
- no published results in the session → stays; suspended → stays; already graduated → left out.

`exceptions` = everyone not simply promoted, graduates first; paged (`size` ≤ 100). After the start the same call answers `applied` (below)
with its counts, `exceptions: []`, `canStart:false`.

### Step 4 · `POST /academic/sessions/{id}/start` `{"confirm":true}`
Applies the promotion (student-service, one batch), makes the session `ACTIVE` and the previous one `ARCHIVED`.
```json
{"result":"started","session":<session>,"promotion":{"id","status":"APPLIED","appliedAt","appliedByName","undoUntil","canUndo":true,
 "undoneAt":null,"undoneByName":null,"counts":{…}},"message":"2027/2028 has started. The promotion can be undone until 1 Dec 2027."}
```
- Again → `{"result":"already_started",…}`.
- `400 confirm_needed`; `409 second_semester_open`; `400 incomplete` (both semesters' dates and a registration window are needed).
- Audited `SESSION_STARTED` (counts); students get `session.started` ("You are now in 300L." / "On probation: stays at 200L. Your study centre
  can tell you what comes next.") or `session.graduated` (Congratulations).

### Undo · `POST /academic/promotions/{id}/undo` `{"confirm":true}`
Within 24 hours of the start: every student's level and status go back (from the stored before/after). The session stays active; calling
Start again applies the promotion again (worked out afresh). → the promotion with `status:"UNDONE"`. Audited `PROMOTION_UNDONE`.
- `409 undo_expired` "A promotion can only be undone within 24 hours, and this one was applied on 1 Dec 2026. Change individual students' levels in Students instead."
- `409 already_undone`; `400 confirm_needed`.

---

## 5. The student's card · `GET /academic/me/semester-summary` (STUDENT)
```json
{"state":"CLOSED","status":"ACTIVE","semester":{… the newest closed semester},
 "results":{"semesterId","gpa":2.50,"cgpa":2.50,"standing":"GOOD","standingLabel":"Good standing"},
 "carryOvers":["STA 201"],
 "next":{"semester":{…},"opensOn","closesOn","fee":15000,"feeLabel":"₦15,000"}|null,
 "graduated":null,
 "message":"2026/2027 · 1st semester is closed. Registration for 2026/2027 · 2nd semester opens on 1 Mar 2027; the platform fee is ₦15,000."}
```
- `state`: `NONE` (nothing closed yet: show nothing), `CLOSED` (the card), `GRADUATED`.
- `results` is null while her results are held or not out. `standingLabel`: Good standing, On probation, Advised to withdraw.
- `GRADUATED`: `{"state":"GRADUATED","graduated":{"programme","message":"Congratulations, Tunde: you have met the requirements of …",
  "statementPath":"/api/v1/results/me/semesters/{id}/statement.pdf","progressPath":"/results/progress"},"results":{… her latest released semester}}`.
  A graduate's registration answers `403 graduated` "You have graduated, so there is nothing more to register. Your results and statements stay under Results."

## 6. Registration changes (registration-service)
- Closed semester → `409 semester_closed` (submit, late request, course change); never the default semester.
- Graduated → `GET /registration/me` `blocked.code:"graduated"`, submit `403 graduated`.
- **Earlier fee not paid**: a student who registered for an earlier semester whose fee is still `NOT_PAID` (a reversal, or the block was off)
  → `blocked.code:"earlier_fee_not_paid"`, submit `402 earlier_fee_not_paid` "Pay the ₦15,000 platform fee for 2026/2027 · 1st semester
  first: you registered for that semester but its fee is not paid. Registration opens as soon as it is confirmed." (`payPath:"/payments"`).
- The fee in `GET /registration/me` gains `amountLabel` ("₦15,000", the provider's fee) while it is not paid, and the `fee_not_paid` and
  `earlier_fee_not_paid` messages use it (without it when payment-service cannot say: "Pay the platform fee for … first.").

## 7. Payments (payment-service)
What a student pays for any semester is the university's fee from the provider's fee settings (unchanged from B2). `semester_fees` only
keeps a snapshot of that fee taken when a semester is opened or a session started, for the record; it never changes what anyone pays.
Staff never see the split.

## 8. Internal endpoints added (`/internal/**`, `X-Internal-Key`, university in `X-Odel-Tenant-Id`)

| Service | Endpoint | Answer |
|---|---|---|
| registration | `GET /internal/registration/semesters/{id}/close` | `{"semesterId","registered":4,"courses":[{"courseId","code","title","students"}],"lateRequestsPending","changeRequestsPending","registeredNotPaid":1|null}` |
| results | `GET /internal/results/semesters/{id}/close` | `{"semesterId","sheets":[{"courseId","courseCode","status"}],"changeRequestsPending","incompletes":[{"studentId","matricNumber","fullName","courseId","courseCode"}],"outcomes":[{"studentId","matricNumber","fullName","level","gpa","cgpa","standing","carryOvers":[{"courseId","courseCode","courseTitle","units","semester","reason":"FAILED|INCOMPLETE"}],"graduation":"ELIGIBLE|NOT_ELIGIBLE|null","degreeClass","graduationReasons":[]}]}` |
| cbt | `GET /internal/cbt/unsynced` | `{"items":[{"examId","attempts"}]}` (still writing, waiting for a hall's sync, or not handed to exam-service) |
| live | `GET /internal/live/semesters/{id}/upcoming?after=` · `POST …/cancel-upcoming` `{"after","message","byName"}` | `{"classes","courses":[]}` · `{"cancelled"}` |
| centre | `GET /internal/centre/semesters/{id}/upcoming?after=` · `POST …/cancel-upcoming` `{"after","reason"}` | `{"tutorials","centres":[]}` · `{"cancelled"}` (tutorials only) |
| content | `POST /internal/content/semesters/{id}/archive` | `{"archived"}` |
| payment | `GET /internal/payments/semesters/{id}/fee` · `POST …/fee-snapshot` `{"byName"}` | `{"semesterId","amount","amountLabel"}` (the provider's fee; the POST records a snapshot) |
| student | `POST /internal/students/promotions` `{"items":[{"studentId","level","status"}],"reason","actorUserId","actorName"}` | `{"changed"}` (one batch; status changes in the history) |
| academic | `GET /internal/academic/semesters`, `/calendar`, `/semesters/{id}` | each semester now has `status` (`OPEN`/`CLOSED`); the current semester skips closed ones |

academic-service also uses the existing `GET /internal/exam/exams?semesterId=`, `POST /internal/registration/carry-overs/from-results`,
`GET /internal/students/roster`, `/by-user/{id}`, `GET /internal/results/students/{id}`, `GET /internal/staff`.

Dev profile: `POST /api/v1/dev/academic/promotions/{id}/backdate` `{"hours":25}` (director or admin) moves a promotion back in time.

## 9. Messages (notification changelog `019-semester-close-templates.sql`, email + bell)

| key | to | vars |
|---|---|---|
| `semester.closed` | students (active, with an account) | `name, semesterLabel, closedOn, cancelledNote, nextStep, url` |
| `semester.closed_staff` | every staff member not suspended | `name, semesterLabel, closedOn, closedBy, cancelledNote, url` |
| `semester.opened` | students | `name, semesterLabel, opensOn, closesOn, fee (the provider's), url` |
| `session.started` | students promoted or kept at their level | `name, sessionName, outcome, nextStep, url` |
| `session.graduated` | students who graduate | `name, programme, degreeClass, url` |

Audit actions: `SEMESTER_CLOSED`, `SEMESTER_OPENED`, `SESSION_STARTED`, `PROMOTION_UNDONE` (academic), `LIVE_CLASSES_CANCELLED_AT_CLOSE`
(live), `CENTRE_SESSIONS_CANCELLED_AT_CLOSE` (centre), plus the existing `SESSION_CREATED`, `STAFFING_COPIED`, `SESSION_ACTIVATED`,
`CARRY_OVERS_FROM_RESULTS`.

## 10. What the web needs

| Screen (staff web) | Calls |
|---|---|
| Sessions & semesters: a "Close semester" button per open semester, "Open 2nd semester" after the 1st closes, "Start the next session" after the 2nd closes; closed semesters show "Closed 12 Mar 2027 by Dr Ronke Afolabi" | `GET /academic/sessions` (semester `status`, `closedAt`, `closedByName`) |
| **Close page** step 1 Checklist: one row per item (state icon, title, message, count, "Open" → `link`, expandable `list`) | `GET /academic/semesters/{id}/close-check` |
| Close step 2 Preview: what will happen (effects as plain sentences), the blocking items if any | `POST /academic/semesters/{id}/close?preview=true` |
| Close step 3 Confirm: tick box, "Close the semester"; result page; already closed | `POST /academic/semesters/{id}/close` `{"confirm":true}` |
| **Open the 2nd semester**: dates, registration window, the fee shown read-only (no field to change it), confirm | `GET` / `POST /academic/semesters/{id}/open` |
| **Next-session wizard** 1 Dates (pre-filled with `suggested*`; `fee` shown read-only) | `GET` / `POST /academic/sessions/next` |
| 2 Copy review (counts, needs attention with "Fix" → Staffing with the new `sessionId`, grading and roles lines) | `GET /academic/sessions/{id}/copy-review` |
| 3 Promotion preview (table by programme and level, exceptions list with paging and live search left to the web on the page) | `GET /academic/sessions/{id}/promotion?page=&size=` |
| 4 Confirm and the result (undo until …) | `POST /academic/sessions/{id}/start`; `POST /academic/promotions/{id}/undo` |
| Read-only notice banner for coordinators, lecturers and other staff | `GET /academic/close-notice` |
| Management: the same pages read-only (no buttons) | the GETs and the preview |

| Screen (student web) | Calls |
|---|---|
| Home "Semester closed" card: GPA/CGPA, standing, carry-overs, next registration date and fee; "Congratulations" for a graduate with the statement download | `GET /academic/me/semester-summary` |
| Registration: the `semester_closed`, `graduated` and `earlier_fee_not_paid` states (the last with Pay) | `GET /registration/me`, `POST /registration/me/submit` |
| A closed semester's courses (read-only) | `GET /content/me/courses?semesterId=` |

The fee split is never shown to university staff; the unpaid item is a count only.
