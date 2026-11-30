# API contract · B7 Centres (centre-service, and small changes in cbt-service)

The centre coordinator runs her study centre from one place: her students with registration, fee and activity status (inactive = no
activity in 14 days, owned by reporting-service), each student's record and notes, Excel and PDF exports, in-person sessions
(tutorials and paper exams) with a register she ticks or a check-in QR that changes every 20 seconds, offline marking sent later,
the centre profile with change requests the ODeL office approves, messages to one or many students (email and the in-app bell),
read-only payments at her centre. The ODeL director messages lecturers, HODs and coordinators from the dashboards. University
management reads and never changes anything. Computers: "back in service" and "record a check" in cbt-service (B5 owns rooms'
out-of-order seats and the exam capacity that follows from them).

Design: staff AA (CD-01 … CD-09), AB, AC, AD (DR-05, DR-05b, DR-05c), student CI (CI-01 … CI-04). Backlog D7 B8, B17, B19 (coordinator
part), D4 B11 / D4-LC08, D2 B26. Owner decisions of 30 Nov 2026 apply: email and bell only (no SMS, no WhatsApp: the design's "In-app
and SMS" is "In-app and email"); web only (the student check-in is a web page on the phone, the browser's camera; no camera →
type the 6-character code under the QR); a person may coordinate several centres and sees exactly those (academic-service staffing
is the one source of truth); `MANAGEMENT` is read-only everywhere (`403 read_only`); the fee split is never shown to university staff;
lists are paginated with live search; summary numbers each open their list.

Same conventions as `docs/api-b0.md`: paths start with `/api/v1`, `X-Odel-Host` on every call, CSRF header on every non-GET, errors
`{"error","message","fields"}`, lists `{"items","page","size","total"}`, dates `YYYY-MM-DD` and times `HH:mm` in **Africa/Lagos**,
instants ISO-8601 UTC with a label next to every instant people see ("Sat 13 Feb · 10:00 am"). Ids from another university → `404`.
Fields that are null are left out of responses (shown below as `|null`).

## Service and routes

| Service | Port | Schema | Gateway prefixes |
|---|---|---|---|
| `centre-service` (new) | 9313 | `centre` | `/api/v1/centre/**`, `/api/v1/dev/centre/**` (dev profile only), `/api-docs/centre` |
| `cbt-service` | 9311 | `cbt` | new `POST /cbt/rooms/{roomId}/seats/{seat}/back-in-service`, `POST/GET /cbt/rooms/{roomId}/checks`, `GET /cbt/rooms/{roomId}/faults`; new internal `GET /internal/cbt/centres/{centreId}/rooms` and `/computers`; changelog `005-seat-faults-and-checks.sql` |
| `registration-service` | 9307 | `registration` | new internal `POST /internal/registration/students/status` (bulk registered or not, for the centre list) |
| `notification-service` | 9303 | `notification` | changelog `015-centre-templates.sql` |

## Words

- **My centres**: the centres the signed-in coordinator coordinates this session (`GET /internal/academic/coordinators`, kept 2 s so a
  replaced coordinator loses the centre at once). The ODeL admin, director and management see every centre.
- **Student of the centre**: a student whose record (student-service) names the centre. Registration (registration-service), fee
  status (payment-service: `PAID`, `CONFIRMING`, `NOT_PAID`, … never the split) and activity (reporting-service) are joined to it.
- **Activity** (owned by reporting-service, computed nightly): `lastActiveAt`, `inactive` (no activity for 14 days, configurable per
  university there), `daysInactive`, `attendancePercent` (tutorials and live classes). When reporting-service cannot be reached the
  list still loads; `activity.available` is `false` and the activity columns are empty ("Activity is being worked out. Try again soon.").
- **In-person session**: a `TUTORIAL` (or revision class) or a `PAPER_EXAM` sitting held at the centre in a room, for one course. Its
  **list** (expected students) = the students of the centre registered for the course this semester, taken when the session is added
  and refreshed when check-in opens. Status `SCHEDULED`, `CANCELLED`; past once it has ended.
- **Mark**: `PRESENT`, `LATE`, `ABSENT`, or not marked (`null`). Marked by `TICK` (the register), `QR` (the student scanned), `CODE`
  (the student typed the code), `OFFLINE` (a batch sent later) or `CORRECTION` (after the register was saved, with a reason).
- **Saved register**: the coordinator pressed Save (CD-06 → CD-06d → toast). Afterwards a change is a **correction** with a reason,
  kept with who and when (CD-05d).
- **Check-in**: opened by the coordinator for a session (CD-06c). While open, a **check-in QR** is shown; it carries a token that
  changes every **20 seconds**, signed by the server with the session's own key. A token is accepted for its own 20-second window and
  the one before (a phone that scanned at 19 s still gets in) — older → `410 qr_expired`. Under the QR the same window's **6-character
  code** (`K7Q2MX`, shown `K7Q 2MX`, unambiguous letters and digits) is shown for students who cannot use the camera. Only students
  on the list, signed in as themselves, once each; after the **late minute** (default 15 minutes after the start) a check-in is
  `LATE`. Check-in closes when the coordinator closes it, or automatically at the session's end.

## Who may call

| Who | What |
|---|---|
| `CENTRE_COORDINATOR` | her centres: everything below (students, records, notes, exports, sessions, registers, check-in, profile change requests, messages to her students, payments at her centre) |
| `ODEL_ADMIN` | every centre, the same as a coordinator; approves or declines profile change requests |
| `ODEL_DIRECTOR` | every centre read-only (students, records, sessions, registers, payments); messages students of any centre and staff (lecturer, HOD, coordinator) |
| `MANAGEMENT` | every centre read-only; any write (messages included) → `403 read_only` |
| `STUDENT` | `/centre/me/**`: her own in-person sessions and check-in |

A coordinator asking for another centre → `403 not_your_centre` "This is Lagos (Ikeja) Study Centre. You can only see the centres you
coordinate." A student of another centre named in a message, a note or a mark → `403 not_your_centre` "Kola Obi is a student at
Lagos (Ikeja) Study Centre, not Akure Study Centre." Read-only staff asking for a change → `403 read_only` "You can view this but not
change it." Other roles → `403 forbidden`.

---

## 1. My centres

### `GET /centre/centres` → `{"items":[{"id","code","name","coordinator":{"id","fullName"}|null,"students":412}]}`
The centre switcher: the coordinator's centres (one item for most), every centre for the ODeL office, director and management.

## 2. Centre dashboard (CD-01, CD-01b)

### `GET /centre/centres/{id}/overview?semesterId=`
```json
{"centre":{"id","code","name"},"semester":{"id","label":"2026/2027 · 1st semester"},
 "state":"READY|NO_STUDENTS|NO_SESSION",
 "cards":{"students":{"count":412,"filter":{}},"feePaid":{"count":389,"filter":{"fee":"PAID"}},
          "registered":{"count":371,"filter":{"registration":"REGISTERED"}},
          "active":{"percent":71,"filter":{"activity":"ACTIVE"}},
          "inactive":{"count":37,"label":"37 inactive students","filter":{"activity":"INACTIVE"}}},
 "activity":{"available":true,"computedAt":"…"},
 "today":[Session…],"thisWeek":[Session…],
 "computers":{"total":70,"working":67,"outOfService":[{"roomId","room":"CBT Room 1","seat":"A-27"}],"label":"3 computers out of service"},
 "changeRequest":ChangeRequest|null,
 "checklist":[{"key":"STUDENTS_IMPORTED","label":"Students imported · by the ODeL office","done":false},
              {"key":"REGISTRATION","label":"Registration · 27 Sep – 16 Oct","done":false},
              {"key":"ROOMS","label":"3 rooms, 70 computers","done":true}]}
```
Every card carries the `filter` that opens its list (`GET /centre/centres/{id}/students` with those parameters). `NO_STUDENTS`
(CD-01b: a new session, before the import): counts are 0 and `checklist` says what comes next. Approvals (D2 A-03), help requests
(D9), live classes (D4) and exams (D5 CO-01) are links to their own pages (cross-page).

## 3. Students (CD-02, CD-02b, CD-02c, CD-03, CD-03b)

### `GET /centre/centres/{id}/students?q=&programmeId=&level=&registration=&fee=&activity=&semesterId=&sort=&page=0&size=25`
- `q`: name or matric number (live search; any part, case-insensitive).
- `registration`: `REGISTERED`, `NOT_REGISTERED`; `fee`: `PAID`, `NOT_PAID` (everything that is not paid, confirming included),
  `CONFIRMING`; `activity`: `ACTIVE`, `INACTIVE`. `sort`: `name` (default), `matric`, `lastActive` (least active first), `attendance`.
```json
{"items":[{"studentId","fullName":"Adeola Okafor","matricNumber":"WU/ODL/24/0153","programme":{"id","code","name"},"level":200,
           "levelLabel":"200 level","status":"ACTIVE",
           "registration":{"registered":true,"courses":7,"units":18,"label":"Registered · 7 courses"},
           "fee":{"status":"PAID","label":"Paid"},
           "activity":{"lastActiveAt":"…|null","lastActiveLabel":"Today|16 days ago|Never","inactive":false,"daysInactive":0,"attendancePercent":67|null}}],
 "page":0,"size":25,"total":412,"showing":"Showing 1–25 of 412",
 "counts":{"all":412,"inactive":37,"notPaid":23,"notRegistered":41},
 "filters":{"programmes":[{"id","code","name"}],"levels":[100,200,300,400]},
 "activity":{"available":true,"computedAt":"…"},"empty":"No students match. Clear the search or a filter."|null}
```

### `GET /centre/centres/{id}/students/export?format=xlsx|pdf&…same filters`
A file (`akure-students.xlsx` / `.pdf`): Name, Matric number, Programme, Level, Registered, Courses, Fee, Last active, Inactive,
Attendance %. `ids=a,b,c` exports only the ticked rows. Audited `CENTRE_STUDENTS_EXPORTED`.

### `GET /centre/centres/{id}/students/{studentId}` (CD-03)
```json
{"student":{"id","fullName","matricNumber","email","programme","level","levelLabel","status","centre":{"id","name"}},
 "registration":{"registered":true,"semesterLabel","courses":[{"id","code","title","units"}],"units":18,"slipNumber"},
 "fee":{"status":"PAID","label":"Paid · 4 Dec 2026","reference":"WU-PF-88213","paidAt"},
 "activity":{…as in the list},
 "tutorials":{"held":3,"attended":2,"items":[{"sessionId","label":"MTH 211 tutorial · Sat 6 Feb","startsAt","mark":"PRESENT|LATE|ABSENT|null"}]},
 "notes":[Note…]}
```
A student of another centre → `403 not_your_centre`.

### Notes (CD-03b) · `POST /centre/centres/{id}/students/{studentId}/notes` `{"body":"Phone broken; uses the centre lab."}` → `201` Note
`{"id","body","by":"Mrs Bisi Ade","at","atLabel"}`. 1–2,000 characters. Notes are seen by the centre's coordinator, the ODeL office
and the director (never by the student). `GET …/notes` → `{"items":[Note…]}` newest first. Audited `CENTRE_NOTE_ADDED`.

## 4. In-person sessions (CD-05, CD-05b, CD-05c, CD-05d, CD-06e)

Session:
```json
{"id","kind":"TUTORIAL|PAPER_EXAM","course":{"id","code":"MTH 211","title"},"title":"MTH 211 revision","centre":{"id","name"},
 "room":{"id","name":"Hall B"}|null,"date":"2027-02-13","startTime":"10:00","endTime":"12:00","label":"Sat 13 Feb · 10:00 am – 12:00 pm",
 "facilitator":"Mr Dele Ojo"|null,"status":"SCHEDULED|CANCELLED","when":"UPCOMING|TODAY|PAST","cancelReason"|null,
 "expected":24,"marked":{"present":19,"late":0,"absent":2,"notMarked":5},"saved":true,"savedLabel":"21 of 26 · saved 10:40 am"|null,
 "checkIn":{"open":false,"closesAt"|null,"lateAfterMinutes":15,"checkedIn":0}}
```

- `GET /centre/centres/{id}/sessions?when=UPCOMING|PAST|ALL&kind=&page=&size=` (CD-05; chips This week / Earlier / Upcoming).
- `POST /centre/centres/{id}/sessions` (CD-05b) `{"kind":"TUTORIAL","courseId","title"?,"roomId"?,"date","startTime","endTime","facilitator"?,
  "lateAfterMinutes"?:15,"tellStudents":true}` → `201` Session. The course must be taught this semester; `400 invalid` with `fields`
  (`date` in the past, `endTime` before `startTime`, a room of another centre). A room already used at an overlapping time → `409
  room_busy` "Hall B has GST 201 tutorial at that time." With `tellStudents` every student on the list gets email + bell
  (`centre.session_added`). Audited `CENTRE_SESSION_ADDED`.
- `GET /centre/sessions/{id}` → Session.
- `PUT /centre/sessions/{id}` (CD-05c edit) same body → Session; with `tellStudents` → `centre.session_changed` ("Tutorial moved ·
  24 students told"). A past or cancelled session → `409 session_closed`.
- `POST /centre/sessions/{id}/cancel` `{"reason":"Hall B is being painted","tellStudents":true}` → Session (`centre.session_cancelled`).
  Reason required.

## 5. Attendance (CD-06, CD-06b, CD-06d, CD-05d, CD-06e)

### `GET /centre/sessions/{id}/attendance`
```json
{"session":Session,"counts":{"present":19,"late":0,"absent":2,"notMarked":5,"expected":26},
 "items":[{"studentId","fullName","matricNumber","mark":"PRESENT|LATE|ABSENT|null","source":"TICK|QR|CODE|OFFLINE|CORRECTION"|null,
           "markedAt"|null,"markedBy":"Mrs Bisi Ade"|null,"scriptCollected":false}],
 "corrections":[{"studentId","fullName","from":"ABSENT","to":"PRESENT","reason","by","at","atLabel"}],
 "refused":[{"name":"Kola Obi","matricNumber","reason":"NOT_ON_LIST","at"}]}
```
`scriptCollected` is used for paper exams (CD-06e). `refused`: students who tried to check in and were not on the list (CD-06c).

### `PUT /centre/sessions/{id}/attendance` (Save attendance; CD-06 → CD-06d)
`{"marks":[{"studentId","mark":"PRESENT|LATE|ABSENT|null","scriptCollected"?}],"notMarked":"ASK|ABSENT|LEAVE"}`
- `notMarked` `ASK` (default) and some students still not marked → `409 some_not_marked` with `extra`
  `{"notMarked":5,"names":[…]}` "5 students are not marked. Mark them absent, or go back and mark them." (CD-06d). `ABSENT` marks
  them absent, `LEAVE` saves them as not marked.
- → `{"session":Session,"message":"Attendance saved · 19 of 26 present"}` (present + late of the list). More than an hour before the
  start → `409 not_started` "You can mark the register from an hour before MTH 211 revision starts (Sat 13 Feb · 10:00 am)." A cancelled
  session → `409 session_closed`. Saving also closes an open check-in.
- Once saved, the register is read-only (CD-05d): saving again → `409 already_saved`; a change is a correction (below). Audited
  `CENTRE_ATTENDANCE_SAVED`.
- A student not on the list → `400 invalid` "Kola Obi is not on this tutorial's list."

### `POST /centre/sessions/{id}/attendance/offline` (CD-06b, offline then back) — idempotent
`{"batchId":"uuid made by the browser","marks":[{"studentId","mark","markedAt":"…when it was ticked…"}],"save":false}`
The same `batchId` sent again returns the first answer and changes nothing. A mark only replaces one made earlier (a later QR check-in
is never overwritten by an older offline tick; a time in the future counts as now, one more than an hour before the start as that hour);
once the register is saved an offline mark only fills a student not yet marked. Students not on the list are ignored. With `save:true`
the register is saved as with `PUT … notMarked:"LEAVE"`. → `{"batchId","applied":12,"ignored":2,"message":"Back online · attendance sent"}`.
The same `batchId` for another session → `409 batch_reused`.

### `POST /centre/sessions/{id}/attendance/corrections` (CD-05d "Correct attendance")
`{"studentId","mark":"PRESENT","reason":"Arrived after the register was taken"}` → the attendance. Reason required (`400`). Only for a
saved register or a session that has ended (`409 not_saved` "The register is still open. Mark the student on the register and save it.");
the same mark again → `409 no_change`. Audited `CENTRE_ATTENDANCE_CORRECTED` with old and new.

### `GET /centre/sessions/{id}/attendance/export?format=xlsx|pdf` → the register as a file.

## 6. Check-in QR (CD-06c, CD-06f, CD-06g; student CI-01 … CI-04)

### Staff
- `POST /centre/sessions/{id}/check-in/open` `{"lateAfterMinutes":15}` → the QR (below). Opening more than 60 minutes before the start
  → `409 too_early`; a session that has ended or is cancelled → `409 session_closed`. The list is refreshed (late registrants join).
  Audited `CENTRE_CHECK_IN_OPENED`.
- `GET /centre/sessions/{id}/check-in` (poll every 3–5 s while shown) →
```json
{"open":true,"token":"…","code":"K7Q2MX","codeLabel":"K7Q 2MX","url":"https://wesley.…/check-in?t=…",
 "expiresAt":"…","refreshInSeconds":14,"rotateSeconds":20,"closesAt":"…","lateAfterMinutes":15,"lateFrom":"10:15 am",
 "checkedIn":22,"expected":26,"label":"22 of 26 checked in",
 "recent":[{"fullName","matricNumber","mark":"PRESENT|LATE","at","atLabel":"10:04"}],
 "refused":[{"name":"Kola Obi","matricNumber":"WU/ODL/25/0310","reason":"NOT_ON_LIST","label":"Not on this tutorial's list"}]}
```
  Draw the QR from `url` (the phone's own camera opens the web page; CI-04 asks her to sign in first). Closed → `{"open":false,"closedAt",…}`
  with no token. `checkedIn` counts present + late however marked; `recent` lists QR and typed-code check-ins, newest first. Only the
  centre's coordinator and the ODeL admin see the QR.
- `POST /centre/sessions/{id}/check-in/close` → the attendance (CD-06g). Audited `CENTRE_CHECK_IN_CLOSED`.

### Student (`STUDENT`)
- `GET /centre/me/sessions` (CI-01 card on Home) → `{"items":[{"id","label","course","room","centre","checkIn":{"open":true},
  "mark":"PRESENT|LATE|ABSENT|null","checkedInAt"|null,"checkedInLabel":"Checked in · 10:04"|null}]}`: today's and the next 7 days'
  sessions she is on the list of.
- `POST /centre/me/check-ins` `{"token":"…"}` (scanned, CI-02) or `{"code":"K7Q 2MX"}` (typed; spaces and case ignored) →
```json
{"result":"PRESENT|LATE|ALREADY","session":{"id","label","room","centre"},"at","atLabel":"10:04",
 "message":"You're marked present for MTH 211 tutorial · Sat 13 Feb."}
```
  (CI-03; `ALREADY` when she had already checked in: "You checked in at 10:04." — never a second mark).
  Errors: `410 qr_expired` "This code has changed. Scan the code on the screen again." (CI-02b); `403 not_on_list` "You are not on the
  list for MTH 211 tutorial. It is for students registered for MTH 211 at Akure Study Centre." (CI-02c; logged for the coordinator);
  `409 check_in_closed` "Check-in for MTH 211 tutorial closed at 10:15. Ask Mrs Bisi Ade to mark you." (CI-02d); a typed code that
  matches no open check-in → `400 wrong_code` "That code is not right. Check the code under the QR and try again.", except a code shown
  in the last two minutes of a check-in closed within the hour → `409 check_in_closed` (as above) Five wrong codes
  in 10 minutes → `429 too_many_tries`. CI-02e (no camera permission) is the browser's; the page offers the typed code.

## 7. Centre profile and change requests (CD-07, CD-07b, CD-07c; backlog D7 B17)

### `GET /centre/centres/{id}/profile` (CD-07)
`{"centre":{"id","code","name","phone"},"coordinator":{"id","fullName"}|null,"rooms":[{"id","name","seats","computers",
"working"}],"computers":{"total":70,"working":67},"lastCheck":{"checkedOn","by","label":"Last checked 9 Feb by Bisi Ade"}|null,
"openingHours":"Mon–Sat 8:00 am – 6:00 pm"|null,"powerBackup":"Generator, 20 kVA"|null,"requests":[ChangeRequest…]}` — the open requests
first, then the last five decided. (The address is on academic-service's centre, `GET /academic/centres/{id}`; academic's internal
reference does not carry it, so the web reads it there.)

ChangeRequest: `{"id","field":"OPENING_HOURS|PHONE|POWER_BACKUP","fieldLabel":"Opening hours","current","proposed","reason",
"status":"PENDING|APPROVED|DECLINED|WITHDRAWN","requestedBy","requestedAt","requestedLabel":"9 Feb","decidedBy"|null,"decidedAt"|null,
"declineReason"|null,"banner":"Opening hours: change requested 9 Feb · waiting for the ODeL office"}`.

- `POST /centre/centres/{id}/change-requests` `{"field":"OPENING_HOURS","proposed":"Mon–Sat 8:00 am – 7:00 pm","reason"}` (coordinator,
  ODeL admin) → `201` ChangeRequest. One open request per field (`409 request_open` "There is already a request for opening hours
  waiting. Withdraw it first."). The ODeL admins are told (`centre.change_requested`, email + bell).
- `POST /centre/change-requests/{id}/withdraw` (the person who asked, or the ODeL admin) → ChangeRequest.
- `GET /centre/change-requests?status=PENDING&centreId=` (ODeL admin, W-14 "Change requests 1" banner) → `{"items":[ChangeRequest + "centre"]}`.
- `POST /centre/change-requests/{id}/approve` (ODeL admin) → applied at once (opening hours and power backup are kept in centre-service;
  the phone is the centre's in academic-service and is shown from here until the ODeL office edits W-14b). The coordinator is told
  (`centre.change_decided`).
- `POST /centre/change-requests/{id}/decline` `{"reason"}` (ODeL admin; reason required) → ChangeRequest.
Audited `CENTRE_CHANGE_REQUESTED`, `…_WITHDRAWN`, `…_APPROVED`, `…_DECLINED`.

## 8. Messages (CD-08, CD-08b, DR-05, DR-05b, DR-05c)

Recipients are always worked out on the server: the browser names students or a filter, or a role and a course or centre, never
email addresses. Each recipient gets email + the in-app bell (template `centre.message`), with the sender's name and role. No SMS.

### Coordinator, ODeL admin, director → students of one centre · `POST /centre/centres/{id}/messages`
```json
{"to":{"studentIds":["…"]} | {"filter":{"activity":"INACTIVE","q":null,"programmeId":null,"level":null,"registration":null,"fee":null}},
 "subject":"We miss you at Akure","body":"…"}
```
`studentIds` (CD-02c ticked rows, CD-08b one student) must all be students of this centre (`403 not_your_centre`). `filter`
("Message these 37") resolves the list as `GET …/students` does at the time of sending. Subject 1–150, body 1–5,000 characters;
at most 5,000 recipients. → `201` Message. `MANAGEMENT` → `403 read_only`.

### Director (and ODeL admin) → staff · `POST /centre/messages/staff`
`{"to":"LECTURER|HOD|COORDINATOR","courseId"?,"centreId"?,"copyHod":false,"subject","body"}`
- `LECTURER` + `courseId` (DR-05): the course's lecturer this session; `copyHod` adds the HOD of the course's department.
- `HOD` + `courseId` (DR-05c): the HOD of the course's department, the lecturer copied.
- `COORDINATOR` + `centreId` (DR-05b): the centre's coordinator.
Nobody holds that place → `409 no_recipient` "MTH 211 has no lecturer this session. Ask the ODeL office to name one on Staffing."
→ `201` Message.

Message: `{"id","centre":{"id","name"}|null,"subject","body","from":{"name":"Mrs Bisi Ade","role":"Centre coordinator"},
"audience":"3 students · inactive 14+ days"|"Prof. Kunle Ade (lecturer, MTH 211) · copy: Dr Bola Ojo (HOD)","sentAt","count":3,
"delivery":{"sent":2,"queued":1,"failed":0,"notSent":0},"message":"Message sent to 3 students"}` (`notSent`: no email address, or an
address notification-service records but never sends, such as a `.test` address on dev)

- `GET /centre/messages?centreId=&page=&size=` → messages I can see (a coordinator: her centres'; the director and ODeL admin: all).
- `GET /centre/messages/{id}` → Message + `"recipients":[{"name","matricNumber"|null,"role":"Student|Lecturer|HOD|Coordinator",
  "copy":false,"email":"a•••@gmail.com","status":"QUEUED|SENT|FAILED|SKIPPED|NO_EMAIL","error"|null,"bell":true}]` (status from
  notification-service, each time; `bell` = the person has an account, so the bell item was made).
Audited `CENTRE_MESSAGE_SENT` (sender, audience, count; the body is in the message, not the audit row).

## 9. Payments at my centre (backlog D2 B26) — read-only

### `GET /centre/centres/{id}/payments?semesterId=&q=&status=PAID|NOT_PAID|CONFIRMING&page=&size=`
`{"semester":{"id","label"},"counts":{"paid":389,"notPaid":23,"confirming":0},"items":[{"studentId","fullName","matricNumber",
"status":"PAID","label":"Paid","reference":"WU-PF-88213","paidAt","paidLabel":"4 Dec 2026","amount":15000}],"page","size","total"}`
The amount is what the student paid. The fee split is never shown here.

## 10. Live classes at my centre (backlog D4 B11 / D4-LC08) — already in live-service

No new endpoint: live-service already lets `CENTRE_COORDINATOR` read classes (`GET /live/classes?tab=…`) and limits every attendance
list to her centres' students (`GET /live/classes/{id}/attendance?centreId=`, `GET /live/attendance/by-student?centreId=`, CSV).
See `docs/api-b4-live.md`. The web adds the coordinator's "Live classes · Akure Study Centre" page on those.

## 11. Computers (cbt-service · CD-04, CD-04b, CD-04d, CD-04g, CD-04h)

B5's `PUT /cbt/rooms/{roomId}/out-of-order` `{"seats":["A-27","A-28"],"note"}` (the whole set; CD-04b) is unchanged and now also keeps a
**fault** per seat: when reported, by whom, the note, and a `backBy` date if given (`"backBy":"2027-02-20"`, optional). Capacity follows
as before (`GET /cbt/centres` `workingSeats`).

- `POST /cbt/rooms/{roomId}/seats/{seat}/back-in-service` `{"fixedOn":"2027-02-10","note":"New monitor"}` (CD-04d; coordinator of the
  room's centre, ODeL admin) → the room (`RoomView`, `workingSeats` one more) with `"message":"A-27 back in service · CBT Room 1 has 40
  working"`. A seat that is not out of service → `409 not_out_of_service`. Audited `CBT_SEAT_BACK_IN_SERVICE`.
- `GET /cbt/rooms/{roomId}/faults?open=true|false` → `{"items":[{"seat","note","reportedAt","reportedBy","backBy"|null,"fixedOn"|null,
  "fixedBy"|null,"fixNote"|null}]}` (the Out of service column and its history).
- `POST /cbt/rooms/{roomId}/checks` `{"checkedOn":"2027-02-09","allWorking":true}` or `{"checkedOn","allWorking":false,"faultySeats":["C-11"],
  "note"}` (CD-04g) → `{"room":RoomView,"check":Check,"message":"Check recorded · 9 Feb"}`. `faultySeats` are added to the room's
  out-of-order seats (same rules as the PUT: a seat given to a candidate in a sitting not yet ended → `409 seat_in_use`).
  `checkedOn` in the future → `400`. Audited `CBT_ROOM_CHECKED`.
- `GET /cbt/rooms/{roomId}/checks` → `{"last":Check|null,"label":"Last checked 9 Feb by Bisi Ade","items":[Check…]}` with Check =
  `{"id","checkedOn","allWorking","faultySeats":[],"note","by","at"}`.
- Internal (reporting-service, DR-06): `GET /internal/cbt/centres/{centreId}/computers` → `{"total":70,"working":67,"outOfService":3}`
  (read-only; an unknown centre answers zeros).
- Internal: `GET /internal/cbt/centres/{centreId}/rooms` → `{"items":[{"id","name","letter","seats","computers","outOfOrder":["A-27"],
  "workingSeats":39}],"lastCheck":Check|null}` (centre-service's CD-01 and CD-07).

## 12. Internal (`/internal/**`, `X-Internal-Key`, university in `X-Odel-Tenant-Id`)

### centre-service serves (to reporting-service)
- `GET /internal/centre/attendance?since=<instant>` → `{"items":[{"studentId","centreId","sessionId","kind":"TUTORIAL","status":"PRESENT|LATE|ABSENT","at"}]}`
  every mark made or changed at or after `since` (both kinds of session; `kind` is `TUTORIAL` or `PAPER_EXAM`; cancelled sessions left
  out; at most 50,000 rows per call, oldest first — call again with the last `at`). `ABSENT` rows are included, "not marked" students are
  not; `LATE` counts as attended. reporting-service treats a 404 or 503 from here as "no check-ins".

### centre-service serves (to support-service, B9)
- `POST /internal/centre/centres/{centreId}/messages` `{"studentIds","subject","body","sender":{"userId","name","role":"FACILITATOR"}}` → `201`
  Message: a facilitator's message to his group, sent and kept exactly as section 8 (same checks, `centre.message`, audited
  `CENTRE_MESSAGE_SENT`). It shows in the centre's message list. `GET /internal/centre/messages/{id}` → Message with recipients.
  See `docs/api-b9-support.md`.

### centre-service reads (from reporting-service, `ODEL_REPORTING_URL`, default `http://127.0.0.1:9314`)
- `GET /internal/reporting/activity/students?centreId=&ids=` → `{"items":[{"studentId","lastActiveAt":"…|null","inactive":true,
  "daysInactive":16,"attendancePercent":67|null}],"computedAt":"…"}`. With `ids` omitted: every student of the centre.
- `GET /internal/reporting/activity/centres/{centreId}/summary` → `{"students":412,"inactive":37,"weeklyActivePercent":71,"computedAt"}`.
Null fields are left out of reporting-service's replies (a never-active student has no `lastActiveAt`; `attendancePercent` is absent
until there is a register): centre-service reads both as empty. Not reachable → activity marked unavailable, never an error to the coordinator.

### Other services centre-service reads
academic `GET /internal/academic/semesters`, `/internal/academic/coordinators`, `/internal/academic/reference` (programmes, centres with
phone), `/internal/academic/cbt/centres` (rooms), `/internal/academic/teaching?sessionId=` (lecturers), `/internal/academic/grading?sessionId=`
(each course's department, for the HOD); student `GET /internal/students/roster`; registration (new) `POST /internal/registration/students/status`
`{"semesterId","studentIds"}` → `{"semesterId","items":[{"studentId","registered","courseCount","totalUnits"}]}`,
`GET /internal/registration/students/{id}/courses?semesterId=`, `GET /internal/registration/courses/{courseId}/students?semesterId=`;
payment `POST /internal/payments/fee-status/bulk`; cbt (new) `GET /internal/cbt/centres/{centreId}/rooms`; identity `GET /internal/staff?role=`,
`GET /internal/users/{id}`; tenant `GET /internal/tenants/{id}`; notification `POST /internal/messages/bulk`, `POST /internal/messages/status`.

## 13. Dev only (profile `dev`)
- `POST /dev/centre/sessions/{id}/shift` `{"minutes":-30}` moves a session's start and end by that many minutes (the clock stays the
  server's), so a journey can hold a tutorial "now", go past the late minute, or make it past.

## Messages (notification changelog `015-centre-templates.sql`; email + bell, no SMS)

| Key | To | When |
|---|---|---|
| `centre.message` | students or staff | a message from the coordinator, ODeL office or director (subject and body as written, signed with name, role and centre) |
| `centre.session_added` | students on the list | a tutorial or paper-exam sitting added |
| `centre.session_changed` | students on the list | moved or changed |
| `centre.session_cancelled` | students on the list | cancelled, with the reason |
| `centre.change_requested` | ODeL admins | a centre profile change asked for |
| `centre.change_decided` | the person who asked | approved or declined (with the reason) |

## Audit actions
`CENTRE_NOTE_ADDED`, `CENTRE_STUDENTS_EXPORTED`, `CENTRE_SESSION_ADDED`, `CENTRE_SESSION_CHANGED`, `CENTRE_SESSION_CANCELLED`,
`CENTRE_ATTENDANCE_SAVED`, `CENTRE_ATTENDANCE_CORRECTED`, `CENTRE_ATTENDANCE_OFFLINE`, `CENTRE_CHECK_IN_OPENED`, `CENTRE_CHECK_IN_CLOSED`,
`CENTRE_CHANGE_REQUESTED`, `CENTRE_CHANGE_WITHDRAWN`, `CENTRE_CHANGE_APPROVED`, `CENTRE_CHANGE_DECLINED`, `CENTRE_MESSAGE_SENT`;
cbt-service `CBT_SEAT_BACK_IN_SERVICE`, `CBT_ROOM_CHECKED`.

## Environment

| Variable | Default | Meaning |
|---|---|---|
| `CENTRE_PORT` | `9313` | |
| `ODEL_REPORTING_URL` | `http://127.0.0.1:9314` | reporting-service (activity) |
| `ODEL_REGISTRATION_URL`, `ODEL_CBT_URL` | `:9307`, `:9311` | |
| `ODEL_CENTRE_QR_SECONDS` | `20` | how often the check-in code changes |
| `ODEL_CENTRE_LATE_MINUTES` | `15` | default late minute |

## What the web needs (screens → endpoints)

| Screen | Endpoints |
|---|---|
| Centre switcher (several centres) | `GET /centre/centres` |
| CD-01 Centre dashboard, CD-01b new session | `GET /centre/centres/{id}/overview`; each card's `filter` → CD-02 |
| CD-02 Students, CD-02c filtered and selected | `GET /centre/centres/{id}/students` (search as she types, 300 ms debounce; chips = `activity`/`fee`/`registration`; Programme/Level from `filters`) |
| CD-02b Export | `GET /centre/centres/{id}/students/export?format=xlsx|pdf` (+ `ids` for the ticked rows); toast "Export ready · akure-students.xlsx" |
| CD-03 Student record, CD-03b notes | `GET /centre/centres/{id}/students/{studentId}`, `POST …/notes` |
| CD-04 Rooms and computers, CD-04b/d/e/g/h | `GET /cbt/centres` (rooms, working seats), `PUT /cbt/rooms/{roomId}/out-of-order`, `POST /cbt/rooms/{roomId}/seats/{seat}/back-in-service`, `GET/POST /cbt/rooms/{roomId}/checks`, `GET /cbt/rooms/{roomId}/faults`; editing rooms is academic's `PUT /academic/rooms/{id}` (ODeL admin) |
| CD-05 In-person sessions, CD-05b add, CD-05c edit/cancel, CD-05f exam week | `GET /centre/centres/{id}/sessions`, `POST …/sessions`, `PUT /centre/sessions/{id}`, `POST …/cancel` |
| CD-05d Past register | `GET /centre/sessions/{id}/attendance`, `POST …/attendance/corrections`, `GET …/attendance/export` |
| CD-06 Mark attendance, CD-06d not marked, CD-06e paper exam | `GET`/`PUT /centre/sessions/{id}/attendance` (`409 some_not_marked` → CD-06d; resend with `notMarked:"ABSENT"`) |
| CD-06b Offline | keep ticks in IndexedDB with a `batchId`; on reconnect `POST …/attendance/offline`; toast from `message` |
| CD-06c / CD-06f QR, CD-06g after check-in | `POST …/check-in/open`, poll `GET …/check-in`, `POST …/check-in/close` |
| CD-07 Centre profile, CD-07b request, CD-07c change requested | `GET /centre/centres/{id}/profile`, `POST …/change-requests`, `POST /centre/change-requests/{id}/withdraw` |
| W-14 / W-14b (ODeL admin) change requests | `GET /centre/change-requests?status=PENDING`, `POST …/approve`, `POST …/decline` |
| CD-08 message students, CD-08b one student | `POST /centre/centres/{id}/messages` (ticked `studentIds`, or the `filter` for "Message these 37"); `GET /centre/messages/{id}` for delivery |
| DR-05 lecturer, DR-05b coordinator, DR-05c HOD | `POST /centre/messages/staff` |
| DR-02c Centre · students (director, read-only) | the CD-02 endpoints (reads) |
| Payments at my centre (D2 B26) | `GET /centre/centres/{id}/payments` |
| Live classes at my centre (D4 B11) | live-service as it is (section 10) |
| CI-01 / CI-01b Home card | `GET /centre/me/sessions` |
| CI-02 scan, CI-02e typed code, CI-03 present, CI-02b/c/d, CI-04 | the QR opens `/check-in?t=…` on the university host; signed out → sign in (CI-04) then `POST /centre/me/check-ins {"token"}`; typed → `{"code"}` |
