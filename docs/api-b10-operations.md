# API contract · B10 Full operations

Everything needed to run the programme for a full session without help from the provider: online proctored exams with a review queue,
transcripts with a verification code, broadsheets and reports as PDF and Excel with an NUC-ready pack, the centre room timetable and issues
log, and the provider console's universities list, feature switches, platform health and support view. No new service: exam-service,
results-service, reporting-service, centre-service, tenant-service and identity-service are extended (small read-only health endpoints in
payment-, notification- and content-service). Design D10 (staff PR, RX, RP, CT, SA; student PX, TR). Spec M8, M9, M10, M12, super admin.

Same conventions as `docs/api-b0.md`: paths start with `/api/v1`, `X-Odel-Host` on every call, CSRF header on every non-GET, errors
`{"error","message","fields"}` (some add keys beside them, named below), lists paged `{"items","page","size","total"}`, dates `YYYY-MM-DD`
in **Africa/Lagos**, instants ISO-8601 UTC with a ready-made label beside the ones people see. Ids of another university → `404`.
Management (`MANAGEMENT`) is read-only everywhere: `403 read_only` on any write. Email and the in-app bell only (no SMS, no WhatsApp).

## Service and routes

| Service | What is new | Gateway |
|---|---|---|
| `exam-service` (9310) | online proctored exams (rules, the student's sitting, photos, events, review) · changelog `002-proctoring.sql` | existing `/api/v1/exam/**`, `/api/v1/dev/exam/**` |
| `results-service` (9312) | transcripts, broadsheet per programme as PDF / Excel, `HELD` exam scores · changelog `003-transcripts.sql` | existing `/api/v1/results/**`, `/api/v1/public/results/**` |
| `reporting-service` (9314) | assessment-completion report, results filtered by centre / programme, NUC pack · changelog `002-nuc-packs.sql` | existing `/api/v1/reporting/**` |
| `centre-service` (9313) | room timetable, bookings, rooms out of use, centre issues · changelog `002-timetable-and-issues.sql` | existing `/api/v1/centre/**` |
| `tenant-service` (9302) | universities search, feature switches, platform health · changelog `005-operations.sql` | existing `/api/v1/platform/**` |
| `identity-service` (9301) | support view · changelog `004-support-views.sql` | **new** `/api/v1/platform/support-views/**` and `/api/v1/dev/support-views/**` → identity (order -1, ahead of tenant-service) |
| `notification-service` (9303) | templates · changelog `018-operations-templates.sql`; `GET /internal/notifications/health/email` | — |
| `payment-service` (9306) | `GET /internal/payments/health` · changelog `003-webhook-received-index.sql` | — |
| `content-service` (9308) | `GET /internal/content/health/video` | — |
| `common` | `FeatureSwitches` (one cached internal call), `StorageService.delete` | — |

## Words

- **Online proctored exam**: a CBT exam (questions drawn per student from the bank, as in B5) that is sat from home in a **window**
  (`opensAt` … `closesAt`), with the camera on. It is not in cbt-service's CBT list (`/internal/exam/exams?mode=CBT` leaves it out;
  `mode=ONLINE` lists it). Each student has one **sitting**: `CHECKING` (camera and browser checked, consent) → `IN_PROGRESS` → `SUBMITTED`.
- **Rules** (PR-03, per exam): a photo every `snapshotIntervalSeconds` (default 30), a flag when no photo arrives for more than
  `snapshotGapMinutes` (2), photos at most `snapshotMaxKb` (300 KB), `maxWarnings` (3) before the exam is submitted for review,
  `allowedTabSwitches` (1: more raises a flag), photos deleted `keepSnapshotsDays` (90) after they are taken. Fixed once a student starts.
- **Warning**: a `TAB_SWITCH`, `BLUR` (left the window), `COPY` or `PASTE` event. The web sends **one** event each time she leaves (a
  tab switch, not also the blur it causes). `OFFLINE`, `ONLINE`, `FULLSCREEN_EXIT` are recorded but are not warnings.
- **Flags** (worked out at submission; no face matching): `NO_SNAPSHOT` "No photo for 6 minutes (1:22 pm – 1:28 pm)", `TAB_SWITCHES`
  "Left the exam twice (1 allowed)", `OTHER_DEVICE` "Tried to open the exam on another device", `WARNINGS` "Submitted after 3 warnings".
- **Review**: `NONE` (not flagged), `PENDING` (flagged, to review), `CLEARED`, `REFERRED` (to the exam misconduct panel). A referred sitting
  gets the panel's **outcome**: `CLEARED` or `MARK_ZERO`.
- **Held score**: while a sitting is `PENDING`, or `REFERRED` without an outcome, exam-service sends its result to results-service as
  status `HELD` with no score; the score sheet shows "Exam held for a proctoring review" and it cannot be counted. Cleared → the score;
  `MARK_ZERO` → 0.
- **Transcript request**: `OFFICIAL` (delivery `EMAIL` sealed PDF, `COURIER` printed and sealed, or `COLLECT` at the Registry) or
  `STUDENT_COPY` (not official, watermarked, no receiver). Numbered `TRN-0312` per university. Status `TO_CHECK` → `SIGNED`, or
  `ON_HOLD` (with the Registry's reason and message) / `REJECTED` (with a reason). Signing creates the **verification code**
  `TRN-7K2M-X9QP` (8 characters, no look-alikes), checked on the same public page as statements.
- **Room booking**: a room used for something that is not a course session: `CLASS_VIEWING`, `MOCK_CBT`, `MEETING`, `REVISION`, `OTHER`.
  Tutorials and paper exams stay **sessions** (B7). Both are checked against each other for clashes; 10–12 and 12–2 do not clash.
- **Centre issue**: `POWER`, `INTERNET`, `EQUIPMENT`, `SECURITY`, `OTHER`; status `OPEN` → `ASSIGNED` (to someone named) → `RESOLVED`
  (and may be reopened); every update is kept in its history.
- **Feature switch**: per university, set by the provider: `PROCTORED_EXAMS`, `ASSESSMENTS`, `FORUMS`, `TRANSCRIPTS` (on until switched
  off), `OWN_CLASSROOM` (not available yet, locked). A switched-off feature answers `403 feature_off` "Online proctored exams are switched
  off for your university. Ask the ODeL office if you need them."
- **Support view**: the provider looks at one account (details, roles, recent activity), read-only, for at most 30 minutes, with a
  reason and a ticket; every start, read and end is audited under the account's university.

## Who may call

| Who | What |
|---|---|
| `EXAM_OFFICER` (of the course on Staffing) and `ODEL_ADMIN` | online rules; the review queue; decisions and panel outcomes |
| `LECTURER` (of the course) | reads the rules and the queue; deciding → `403 not_exam_officer` "Only the exam officer of MTH 202 (or the ODeL admin) decides on a flagged sitting." |
| `ODEL_DIRECTOR`, `MANAGEMENT` | read the rules and the queue (`403 read_only` on decisions) |
| `STUDENT` | her online exams and sitting (`/exam/online/**`), her transcripts (`/results/me/transcripts/**`) |
| `REGISTRY`, `ODEL_ADMIN` | transcripts: list, check, hold, release, reject, sign, PDF |
| `ODEL_DIRECTOR`, `MANAGEMENT` | transcripts read-only (`403 read_only` on any action); others `403 forbidden` |
| Broadsheet | as B6: HOD of the department, dean of its faculty, director, admin, registry, management |
| Reports, NUC pack | director, ODeL admin, management (management builds and downloads: reading); a coordinator → `403 not_your_centre` |
| `CENTRE_COORDINATOR` | her centres: timetable, bookings, rooms out of use, log and update issues |
| `ODEL_ADMIN` | every centre as a coordinator; replies to any issue |
| `ODEL_DIRECTOR`, `EXAM_OFFICER` | every centre's timetable read-only; every centre's issues, and reply |
| `SUPER_ADMIN` (console host) | universities, feature switches, platform health, support views (`/api/v1/platform/**`) |

---

## 1. Online proctored exams (exam-service)

### Rules (PR-03) — exam officer, ODeL admin
- `GET /exam/exams/{id}/online-rules` → Rules (any staff who sees the exam).
- `PUT /exam/exams/{id}/online-rules` `{"online":true,"opensAt":"2027-04-13T12:00:00Z","closesAt":"2027-04-13T15:00:00Z","snapshotIntervalSeconds":30,
  "snapshotGapMinutes":2,"snapshotMaxKb":300,"maxWarnings":3,"allowedTabSwitches":1,"keepSnapshotsDays":90}` (every field optional;
  unset keeps the current value or the default) → Rules with `message` "Online exam rules saved". Audited `EXAM_ONLINE_RULES_CHANGED`.
  - `400 invalid` with `fields`: `opensAt`/`closesAt` missing, closes before it opens, "The window is shorter than the exam (1 hour).";
    interval 10–300 s; gap 1–30 min and longer than the interval; 50–1,000 KB; 1–10 warnings; 0–20 tab switches; 7–365 days.
  - `409 not_cbt` (a paper exam), `409 in_use` "Students have started this exam online. Its rules cannot change now.",
    `403 feature_off` (switching online on while the provider has it off), `403 read_only` (lecturer, director, management).
```json
{"examId","course":{"id","code":"MTH 202","title":"Linear Algebra II"},"status":"PUBLISHED","online":true,"opensAt","closesAt",
 "windowLabel":"Tue 13 Apr · 1:00 pm – 4:00 pm","durationMinutes":60,"snapshotIntervalSeconds":30,"snapshotGapMinutes":2,"snapshotMaxKb":300,
 "maxWarnings":3,"allowedTabSwitches":1,"keepSnapshotsDays":90,"sittingsStarted":0,"canEdit":true,"message":null}
```
The exam is published as in B5 (`POST /exam/exams/{id}/publish`); students can start only once it is published and inside the window.

### The student (PX-01 … PX-07)
- `GET /exam/online/exams` → `{"items":[MyExam]}`: her online exams this semester (the courses she registered for).
- `GET /exam/online/exams/{examId}` → MyExam. Not on the class list → `403 not_registered`; a draft or centre exam → `404`.
```json
{"examId","course":{…},"title","opensAt","closesAt","windowLabel","durationMinutes":60,"snapshotIntervalSeconds":30,"maxWarnings":3,
 "step":"CHECK|CONSENT|WAIT|START|CONTINUE|CLOSED|DONE","stepLabel":"Check your camera and browser",
 "sitting":null|{"id","status":"CHECKING|IN_PROGRESS|SUBMITTED","checked":true,"consented":true,"startedAt","endsAt","secondsLeft":2759,
                 "warnings":2,"warningsLeft":1,"submittedAt","receipt":"MTH-ONL-0153",
                 "result":"PENDING|CLEARED|REFERRED|PANEL_CLEARED|PANEL_MARK_ZERO|NONE","resultLabel":"Reviewed · released for marking","resultNote":"…"}}
```
- `POST /exam/online/exams/{examId}/check` `{"cameraAllowed":true,"browser":"Chrome 131","browserSupported":true,"screenWidth":1366,"screenHeight":768}`
  → MyExam (PX-01; recorded every time, also when it fails). Camera blocked → `409 camera_blocked` "This exam needs your camera, and your
  browser blocked it. Click the camera icon in the address bar, choose Allow, then check again. If you cannot use a camera, ask the ODeL
  office for a seat at your centre." Old browser (`browserSupported:false`) → `409 browser_not_supported`. The screen size is recorded only.
- `POST /exam/online/exams/{examId}/consent` `{"agreed":true}` → MyExam (PX-02; the time is recorded). Not agreed → `400 consent_required`
  "…If you do not agree, ask the ODeL office for a seat at your centre." Before a passing check → `409 check_first`.
- `POST /exam/online/exams/{examId}/start` `{"deviceId":"a stable id the web app keeps per browser"}` → Started (PX-04).
  `403 feature_off`; `409 check_first`, `consent_required`, `not_open` "The MTH 202 exam opens Tue 13 Apr · 1:00 pm.", `closed`,
  `already_submitted`. Started again on the **same** device → the same sitting, `resumed:true` (her saved answers come back). Another device
  while in progress → `409 other_device` "This exam is already open on another device. Carry on there: you can sit it on one device only.
  This has been noted for the exam officer." (recorded; flags the sitting). The time ends at start + duration, or at the window's close.
```json
{"sitting":{…MySitting},"paperId","durationMinutes":60,"totalMarks":4,"sections":[…],"questions":[{"questionId","number":1,"section":"A","type":"SINGLE",
 "marks":1,"text":"…","options":[{"id":"o2","label":"A","text":"…"}],"choose":1}],"answers":[{"questionId","optionIds":["o2"],"text":null}],
 "snapshotIntervalSeconds":30,"snapshotMaxKb":300,"resumed":false}
```
  The paper is the same as a CBT candidate's (no answers, no topics), drawn once per student.
- `PUT /exam/online/sittings/{id}/answers` `{"answers":[{"questionId","optionIds":["o2"],"text":null}]}` → `{"answers":40,"savedAt","secondsLeft"}`
  (autosave: the whole set each time). After the end + 30 seconds' grace the sitting is submitted with what was saved and the call answers
  `409 time_up` "Time is up. Your exam was submitted with the answers you had saved."
- Photos (stored like content documents: the browser PUTs to storage, never through the API):
  - `POST /exam/online/sittings/{id}/snapshots/upload-link` `{"contentType":"image/jpeg|image/webp|image/png","size":24310}` →
    `{"key","url","method":"PUT","headers":{"Content-Type"},"expiresAt","maxKb":300}`. Over the cap → `400 too_large` "A camera photo can be at
    most 300 KB. Reload the exam page: the photos it takes are smaller."
  - `PUT url` with the bytes, then `POST /exam/online/sittings/{id}/snapshots` `{"key","takenAt"}` → MySitting. A stored file over the cap is
    deleted and refused (`400 too_large`); a key not of this sitting or not uploaded → `400 upload_missing`; the same key twice is ignored.
- `POST /exam/online/sittings/{id}/events` `{"type":"TAB_SWITCH|BLUR|COPY|PASTE|FULLSCREEN_EXIT|OFFLINE|ONLINE","at":null,"detail":null}` →
  `{"warnings":1,"maxWarnings":3,"warningsLeft":2,"submitted":false,"message":"Warning 1 of 3: stay on the exam page. After 3 warnings your exam
  is submitted for review."}`. The last warning submits the exam for review: `submitted:true`, "You left the exam page 3 times, so your
  exam was submitted for review. The exam officer will look at it and you will be told the outcome."
- `POST /exam/online/sittings/{id}/submit` `{"answers":[…]}` (optional last answers) → MySitting (PX-06; `receipt` "MTH-ONL-0153"). Again →
  the same. Answers then go to marking exactly as a CBT script (B5), keyed by the sitting.
- `GET /exam/online/sittings/{id}` → MySitting (PX-05 back after leaving, PX-07 the review result). Another student's sitting → `404`.

### Review (PR-01, PR-02, PR-02b, PR-04) — read: exam officer, admin, lecturer, director, management
- `GET /exam/proctoring/exams?semesterId=` (exam picker, backlog B11) → `{"semester":{…},"items":[{"examId","course","title","opensAt","windowLabel",
  "sittings":214,"submitted":213,"toReview":9,"cleared":10,"referred":2,"reviewedLabel":"12 sittings reviewed · 9 to review"}]}`.
- `GET /exam/proctoring/exams/{examId}/sittings?filter=TO_REVIEW|FLAGGED|REVIEWED|REFERRED|ALL&q=&page=0&size=25` → `{"exam":{…row},"items":[{"sittingId",
  "student":{"id","matricNumber","fullName","centre"},"startedAt","submittedAt","submitReason":"SUBMITTED|TIME_UP|WARNINGS","warnings","tabSwitches",
  "snapshots","flags":[{"code","label"}],"review":"PENDING","reviewLabel":"To review"}],"page","size","total","showingLabel":"Showing 4 of 9"}`
  (most flags first; `q` = name or matric number).
- `GET /exam/proctoring/sittings/{id}` → `{"id","examId","course","student","status","check":{"cameraOk","browser","browserOk","screenWidth","screenHeight","checkedAt"},
  "consentAt","startedAt","endsAt","submittedAt","submitReason","warnings","tabSwitches","otherDevices","snapshotCount","flags":[…],
  "review":{"status","label","note","by","at"},"outcome":null|{…},"timeline":[{"at","kind","label":"Switched tab","detail"}],
  "photos":[{"id","takenAt","sizeBytes","url"|null}],"canDecide":true,"canRecordOutcome":false}` (photo links last 10 minutes; a deleted photo has no url).
- `POST /exam/proctoring/sittings/{id}/decision` `{"decision":"CLEARED|REFERRED","note":"…"}` → the sitting. Note 5–1,000 characters
  (`400 invalid fields.note`). Not waiting → `409 already_decided`. Audited `PROCTORING_REVIEWED`; the student gets `exam.review_decided`.
- `POST /exam/proctoring/sittings/{id}/outcome` `{"outcome":"CLEARED|MARK_ZERO","note":"…"}` (PR-04b) → the sitting. Only a referred sitting
  without an outcome (`409 not_referred`). Audited `PROCTORING_PANEL_OUTCOME`; the student is told.
- Every review call answers `403 feature_off` first when the provider switched online exams off.

### Jobs, internal and dev
- Every minute: sittings past their end + 30 s are submitted (`TIME_UP`, 200 at a time); photos past their keep period are deleted from
  storage (500 at a time; the record stays, marked deleted). `POST /api/v1/dev/exam/proctoring/jobs/run` runs both now.
- `/internal/exam/exams` items carry `"online":true|false`; `?mode=ONLINE` lists online exams; `?mode=CBT` leaves them out.
- `/internal/exam/results…` items: `status` may be `HELD` (score `null`).

---

## 2. Transcripts and broadsheets (results-service)

### The student (TR-00 … TR-03)
- `POST /results/me/transcripts` `{"type":"OFFICIAL|STUDENT_COPY","delivery":"EMAIL|COURIER|COLLECT","receiverName":"MTN Foundation Scholarships",
  "receiverEmail":"scholarships@mtnfoundation.org","address":null,"purpose":"Scholarship application"}` → `201` Request.
  `400 invalid` with `fields` (`receiverName`/`receiverEmail` for email, `receiverName`/`address` for courier). Any of her results held
  (conduct case or the university's request, any semester) → `409 on_hold` "Results are on hold (a conduct case), so a transcript cannot be
  issued yet. Contact the Registry." Nothing published or imported yet → `409 no_results`. Switched off → `403 feature_off`.
- `GET /results/me/transcripts` → `{"items":[Request]}` newest first · `GET /results/me/transcripts/{id}` → Request.
- `GET /results/me/transcripts/{id}/transcript.pdf` → her watermarked copy once signed (`409 not_signed` before).
```json
{"id","number":"TRN-0312","type":"OFFICIAL","typeLabel":"Official transcript","delivery":"EMAIL","deliveryLabel":"Email (sealed PDF)",
 "receiverName","receiverEmail","address","purpose","fee":5000,"feeLabel":"₦5,000","status":"TO_CHECK|ON_HOLD|SIGNED|REJECTED",
 "statusLabel":"Being checked by the Registry|On hold|Signed and sent|Signed · being dispatched|Signed · ready to collect|Ready to download|Not issued",
 "holdReason","holdMessage","rejectedReason","code":"TRN-7K2M-X9QP"|null,"checkAt":"https://…/verify-results"|null,"signedAt","signedBy",
 "createdAt","steps":[{"key":"REQUESTED|ON_HOLD|CHECKED|SIGNED|REJECTED","label","done","at"}],"canDownload":true}
```
Fees (until RX-04 settings exist): official ₦5,000, courier + ₦3,500, student copy ₦2,000.

### The Registry (RX-01, RX-02, RX-02b, RX-02d)
- `GET /results/transcripts?status=TO_CHECK|ON_HOLD|SIGNED|REJECTED|ALL&q=&page=0&size=25` → `{"items":[{"id","number","student":{"id","matricNumber",
  "fullName","programme"},"typeLabel","deliveryLabel","sendTo":"MTN Foundation Scholarships|The student (copy)|Collect at the Registry","status",
  "statusLabel","createdAt"}],"page","size","total","counts":{"TO_CHECK":6,"ON_HOLD":1,"SIGNED":40,"REJECTED":0}}`.
- `GET /results/transcripts/{id}` → `{"request":Request,"student":{…},"semesters":[{"label":"2025/2026 · 1st semester","level":100,
  "courses":[{"code","title","units","total","grade","point"}],"gpa":3.78,"cgpa":3.78,"source":"EARLIER|PLATFORM"}],"cgpa":3.56,
  "covers":"covers 2025/2026 · 1st semester to 2026/2027 · 1st semester","checks":[{"label":"Holds","ok":true,"note":"None"},…],
  "canSign","canHold","canRelease","canReject"}` (the full transcript: earlier imported semesters and every released one).
- `POST /results/transcripts/{id}/hold` `{"reason":"The receiver's details need confirming","message":"…"}` → Detail (student told).
- `POST /results/transcripts/{id}/release` → Detail (back to `TO_CHECK`).
- `POST /results/transcripts/{id}/sign` → Detail with the code. `409 on_hold` "Release the hold first, then sign.", `409 already_decided`,
  a results hold placed since → `409 on_hold`. Email delivery: the receiver is emailed a link to the signed PDF and the code; the student
  is told (`results.transcript_signed`).
- `POST /results/transcripts/{id}/reject` `{"reason":"…"}` → Detail (student told; a refund, if paid, is arranged by the Registry).
- `GET /results/transcripts/{id}/transcript.pdf` → the signed PDF (official; watermarked for a student copy) for printing and checking.
- Audited `TRANSCRIPT_REQUESTED`, `TRANSCRIPT_HELD`, `TRANSCRIPT_RELEASED`, `TRANSCRIPT_SIGNED`, `TRANSCRIPT_REJECTED`.

### Public (TR-04, no session, on the university's host)
- `GET /public/results/verify/{code}` now also checks transcripts (`TRN-…`): `{"valid":true,"current":true,"student":{"fullName","matricNumber"},
  "university","semester":"Official transcript · covers …","gpa":null,"cgpa":3.56,"issuedAt","message":"This official transcript is genuine.
  Signed for the Registrar by Mr Femi Adewale on 9 Jul 2027.","document":"TRANSCRIPT"}`. Statements answer `"document":"STATEMENT"`.
  Unknown → `404 not_found` "We could not find a document with this code. Check the code on the document."
- `GET /public/results/verify/{code}/transcript.pdf` → the signed official PDF (email delivery only; the receiver's link).

### Broadsheet per programme (RS-09, D6-B8)
- `GET /results/broadsheet?semesterId=&programmeId=&level=200` (or `departmentId=` as in B6) → the B6 Broadsheet, only that programme's students.
- `GET /results/broadsheet.xlsx?…` and `GET /results/broadsheet.pdf?…` (same parameters) → one row per student: matric number, name, centre,
  programme, a column per course ("72 A", "missing"), units, GPA, CGPA, standing, notes. PDF is A4 landscape with the title
  "Broadsheet · B.Sc. Mathematics · 200 level · 2026/2027 · 1st semester".

### Portal sync (RS-16)
Confirmed as built in B6 (log per record, retry per batch and per record, CSV for the ICT unit); nothing added.

---

## 3. Reports and the NUC pack (reporting-service)

- `GET /reporting/reports` now lists `ASSESSMENT_COMPLETION` ("Assessment completion", group by centre / programme / level, filters
  `centreId`, `programmeId`, `level`). Columns: group, Students, With coursework set, Completed %, Not started. **Hook**: the numbers come
  from assessment-service (B8) `GET /internal/assessments/completion?semesterId=` → `{"items":[{"studentId","set":4,"done":3}]}`
  (`ODEL_ASSESSMENT_URL`, default `http://127.0.0.1:9316`). Until it answers, the three columns show "–" and the title ends
  "· waiting for quizzes and assignments".
- `RESULTS` now takes `centreId` and `programmeId` (one row then). Enrolment, engagement and attendance already filter by programme,
  centre and level (B7). Preview `GET /reporting/reports/{type}?…`; download `GET /reporting/reports/{type}/download?format=xlsx|pdf&…`.
- `POST /reporting/nuc-packs` → the pack as a zip download (`nuc-pack-2026-2027.zip`): `00-contents.txt` and, as PDF and Excel each,
  enrolment, engagement, attendance, assessment completion and results by centre and by programme, and course readiness (23 files).
  Kept, audited `NUC_PACK_BUILT`. `409 no_data` before the first refresh.
- `GET /reporting/nuc-packs?page=&size=` (RP-06 Past packs) → `{"items":[{"id","sessionLabel","semesterLabel","files":23,"sizeBytes","builtBy",
  "builtAt","fileName"}],…}` · `GET /reporting/nuc-packs/{id}/download` → exactly the zip that was built.

---

## 4. Centre tools (centre-service)

### Room timetable (CT-01, CT-01b, CT-02, CT-02b)
- `GET /centre/centres/{id}/timetable?weekOf=2027-02-08` → `{"centre":{"id","name"},"weekStart","weekEnd","weekLabel":"Mon 8 Feb – Sun 14 Feb",
  "previousWeek","nextWeek","rooms":[{"id","name":"Room 1","seats":30,"outOfUse":null|{"reason","since","by"},"entries":[{"id",
  "kind":"SESSION|BOOKING","type":"TUTORIAL|PAPER_EXAM|CLASS_VIEWING|MOCK_CBT|MEETING|REVISION|OTHER","title","courseCode","startsAt","endsAt",
  "label":"Sat 13 Feb · 10:00 am – 12:00 pm","seriesId"}]}],"canBook":true}` (Monday to Sunday; cancelled ones left out).
- `POST /centre/centres/{id}/bookings` `{"roomId","type":"MEETING","courseId":null,"title":"Tutors' meeting","date":"2027-02-13","startTime":"11:00",
  "endTime":"13:00","repeatWeeks":3}` → `201 {"bookings":[Booking],"message":"Hall booked for 3 weeks"}`. Weekly up to 12 weeks, all or
  nothing. `400 invalid` with `fields`; a clash with a session or another booking →
  `409 room_busy` "Room 1 has MTH 202 revision at that time (Sat 13 Feb · 10:00 am – 12:00 pm). Free instead: Hall." with
  `"freeRooms":[{"id","name"}]` and `"clashStartsAt"` beside the error (no free room → "No other room is free then: choose another time.");
  a room out of use → `409 room_out_of_use` "Room 1 is out of use (The roof is leaking). Choose another room."
- `PUT /centre/bookings/{id}` (Move, same body without `repeatWeeks`) → Booking. `POST /centre/bookings/{id}/cancel` `{"reason","series":true}` →
  `{"cancelled":3,"message":"3 bookings cancelled"}` (`series`: this one and every later one of the series).
- `POST /centre/centres/{id}/rooms/{roomId}/out-of-use` `{"reason":"The roof is leaking"}` · `POST …/back-in-use` → `{"room","outOfUse","message"}`.
- In-person sessions (B7 `POST/PUT /centre/…/sessions`) are now checked against bookings and rooms out of use too (same `room_busy` with free rooms).
- Booking: `{"id","centre","room":{"id","name"},"type","typeLabel":"Meeting","courseId","courseCode","title","startsAt","endsAt","label","seriesId",
  "status":"SCHEDULED|CANCELLED","cancelReason"}`. Audited `CENTRE_ROOM_BOOKED`, `…_BOOKING_MOVED`, `…_BOOKING_CANCELLED`, `CENTRE_ROOM_OUT_OF_USE`, `…_BACK_IN_USE`.

### Centre issues (CT-03, CT-03b, CT-03c, CT-04, CT-05, CT-05b)
- `GET /centre/centres/{id}/issues?status=ACTIVE|OPEN|ASSIGNED|RESOLVED|ALL&q=&page=&size=` (CT-03) and `GET /centre/issues?centreId=&status=&affectsExams=true&q=`
  (CT-05, every centre the caller sees) → `{"items":[{"id","centre":{"id","name"},"type","typeLabel":"Power","title","room","affectsExams",
  "status","statusLabel","assignedTo","loggedBy","createdAt","updatedAt"}],"page","size","total","counts":{"OPEN":2,"ASSIGNED":1,"RESOLVED":7}}`
  (default `ACTIVE` = open or assigned).
- `POST /centre/centres/{id}/issues` `{"type":"POWER","title":"Generator down since morning","description":"…","roomId":null,"affectsExams":true}` → `201` Detail.
  With `affectsExams` the ODeL admins and exam officers get `centre.issue_logged` ("The exams unit is told when an issue affects an exam room").
- `GET /centre/issues/{id}` → `{"issue":{…row},"description","history":[{"at","by","byRole","statusFrom","statusTo","assignedTo","note"}],"canUpdate"}`.
- `POST /centre/issues/{id}/updates` `{"note":"Electrician booked","status":"ASSIGNED","assignedTo":"Mr Tunde (electrician)"}` → Detail. `ASSIGNED`
  needs `assignedTo`; a resolved issue can be reopened (`OPEN`) but not assigned (`409 resolved`). When the office or an exam officer
  writes, the centre's coordinator gets `centre.issue_updated`. Audited `CENTRE_ISSUE_LOGGED`, `CENTRE_ISSUE_UPDATED`.
- Another centre's issue for a coordinator → `403 not_your_centre`.

---

## 5. Provider console (tenant-service, identity-service) — `SUPER_ADMIN` on the console host

### Universities (SA-01)
- `GET /platform/tenants?q=&status=SETTING_UP|LIVE|SUSPENDED|ALL&page=0&size=25` → `{"items":[…B0 rows],"page","size","total",
  "counts":{"SETTING_UP":3,"LIVE":2,"SUSPENDED":0}}` (search on name, short name or slug; newest first). Bad status → `400 invalid`.
- New university with branding: unchanged from B0 (`POST /platform/tenants`); the journey proves the gate: created from the console alone,
  its first admin signs in and the public context carries its colours.

### Feature switches (SA-07, SA-07b)
- `GET /platform/tenants/{id}/features` → `{"tenantId","university","items":[{"key":"PROCTORED_EXAMS","label":"Online proctored exams",
  "description","available":true,"enabled":true,"availabilityLabel":null|"Not available yet","reason","changedBy","changedAt"}]}`.
- `PUT /platform/tenants/{id}/features/{key}` `{"enabled":false,"reason":"…"}` (reason 5–500) → the feature. `409 not_available` for a locked one.
  Audited `FEATURE_SWITCHED` (old and new value, reason) on the university's trail.
- Services read `GET /internal/tenants/{id}/features` → `{"features":{"PROCTORED_EXAMS":true,…}}` through common `FeatureSwitches`
  (kept 30 seconds per university, at most 1,000 universities; when tenant-service cannot answer the feature counts as on).

### Platform health (SA-06)
- `GET /platform/health` → `{"overall":"OK|DEGRADED|UNKNOWN","overallLabel":"All systems working","checkedAt","services":[{"name":"exam-service",
  "label":"Exams","up":true,"uptime24h":99.9,"uptime30d":99.7,"responseMs":12,"lastCheckedAt"}],
  "video":{"mode":"bunny|fake","reachable":true,"message"},"payments":{"mode":"paystack|fake","reachable":true,"lastWebhookAt","lastWebhookLabel",
  "message"},"email":{"mode":"smtp|log","lastSentAt","lastSentLabel","sentLast24h":1204,"failedLast24h":3,"message":"3 emails failed in the last 24 hours."}}`.
  No SMS (the platform sends none).
- `POST /platform/health/check` → the same after asking every service now. tenant-service asks each service's `/actuator/health` every
  minute (2 s timeout) and keeps one row per service per hour (35 days); uptime = checks up ÷ checks.

### Support view (SA-08 … SA-08d, SA-09) — identity-service
- `GET /platform/support-views/accounts?q=` (at least 2 letters: name, email or matric number, every university, 20 at most) →
  `{"items":[{"id","fullName","email","matricNumber","kind":"STUDENT|STAFF","status","university":{"id","name"}}]}`.
- `POST /platform/support-views` `{"userId","reason":"Adeola cannot see her MTH 202 review result","ticket":"TK-2047","minutes":30}` → `201` View.
  No reason (10+ characters) or no ticket → `400 reason_required` with `fields.reason` / `fields.ticket`. 5–30 minutes (default 30).
- `GET /platform/support-views/{id}` → View (each read audited). After the time limit or after End → `410 view_ended` "This support view
  ended at 3:44 pm. Start a new one with a reason if you still need to look." (SA-08d).
- `POST /platform/support-views/{id}/end` → the row (`status:"ENDED"`). `GET /platform/support-views?userId=&page=` → past and open views.
```json
{"id","status":"ACTIVE|EXPIRED|ENDED","reason","ticket","startedBy":"Chuka Obi","startedAt","expiresAt","endedAt",
 "banner":{"text":"Support view of Adeola Okafor · read-only · ends 3:44 pm · every view is logged","endsAt","endsAtLabel":"3:44 pm","minutesLeft":30},
 "account":{"id","fullName","email","matricNumber","kind","status","university":{"id","name"},"roles":[{"role":"STUDENT","label":"Student","scope"}],
            "lastSignInAt","twoStepSetUp":false,"lockedNow":false,"consentAt","createdAt"},
 "activity":[{"at","action":"STUDENT_SIGNED_IN","summary"}]}
```
  Read-only by design: the view shows the account, never acts as it. Audited `SUPPORT_VIEW_STARTED`, `SUPPORT_VIEW_READ`, `SUPPORT_VIEW_ENDED`
  under the account's university (it appears on `GET /platform/audit?tenantId=` and on the university's own trail).
- Dev only: `POST /api/v1/dev/support-views/{id}/expire` (super admin) ends a view's time now.

---

## Messages (notification changelog `018-operations-templates.sql`; email + bell)

| Key | To | When |
|---|---|---|
| `exam.review_decided` | the student | the exam officer decides, or the panel records its outcome |
| `results.transcript_signed` | the student | signed (with the code) |
| `results.transcript_held` | the student | put on hold (reason and message) |
| `results.transcript_rejected` | the student | not issued (reason) |
| `results.transcript_sent` | the receiver (email only) | an official transcript by email is signed: link to the PDF and the code |
| `centre.issue_logged` | ODeL admins and exam officers | an issue that affects exams is logged |
| `centre.issue_updated` | the centre's coordinator | the office or an exam officer updates an issue |

## Audit actions
`EXAM_ONLINE_RULES_CHANGED`, `PROCTORING_REVIEWED`, `PROCTORING_PANEL_OUTCOME`, `TRANSCRIPT_REQUESTED|HELD|RELEASED|SIGNED|REJECTED`,
`NUC_PACK_BUILT`, `REPORT_DOWNLOADED` (as B7), `CENTRE_ROOM_BOOKED`, `CENTRE_ROOM_BOOKING_MOVED`, `CENTRE_ROOM_BOOKING_CANCELLED`,
`CENTRE_ROOM_OUT_OF_USE`, `CENTRE_ROOM_BACK_IN_USE`, `CENTRE_ISSUE_LOGGED`, `CENTRE_ISSUE_UPDATED`, `FEATURE_SWITCHED`,
`SUPPORT_VIEW_STARTED`, `SUPPORT_VIEW_READ`, `SUPPORT_VIEW_ENDED`.

## Environment
| Variable | Default | What |
|---|---|---|
| `ODEL_HEALTH_JOBS` | true | tenant-service's minute health check |
| `ODEL_CONTENT_URL` | `http://127.0.0.1:9308` | tenant-service asks content-service about video |
| `ODEL_ASSESSMENT_URL` | `http://127.0.0.1:9316` | reporting-service's assessment-completion hook (B8) |
| `ODEL_EXAM_JOBS` | true | also runs the proctoring jobs |

---

## What the web needs (screens → endpoints)

| Screen | Calls |
|---|---|
| PR-03 Online exam rules | `GET|PUT /exam/exams/{id}/online-rules` (from the exam set-up page when it is online) |
| PR-01 queue with exam picker | `GET /exam/proctoring/exams`, `GET /exam/proctoring/exams/{examId}/sittings?filter=` (chips To review, Flagged, Reviewed, Panel cases = `REFERRED`) |
| PR-02 / PR-02d sitting, photo viewer | `GET /exam/proctoring/sittings/{id}` (timeline, photos with links valid 10 minutes: refetch to refresh) |
| PR-02b / PR-02c decide · PR-04 / PR-04b panel | `POST …/decision`, `POST …/outcome`; the referred list is `filter=REFERRED` |
| PX-01 / PX-01b check · PX-02 consent | `GET /exam/online/exams[/{id}]`, `POST …/check` (show `message` on `camera_blocked`), `POST …/consent` |
| PX-04 / PX-04c / PX-04d exam · PX-05 back | `POST …/start` (keep `deviceId` in local storage), `PUT …/answers` every few seconds, photos every `snapshotIntervalSeconds` (upload-link → PUT → confirm), one `events` call each time she leaves the page (show `message`), the timer from `secondsLeft` |
| PX-06 / E-59 submitted · PX-07 result | `POST …/submit`, `GET /exam/online/sittings/{id}` (`resultLabel`, `resultNote`); the bell item links to `/exams/online/{examId}` |
| TR-00 / TR-01 / TR-01b / TR-02 / TR-03 | `GET|POST /results/me/transcripts`, `GET /results/me/transcripts/{id}`, `…/transcript.pdf` |
| TR-04 Verify a document (public) | `GET /public/results/verify/{code}` (`document` says statement or transcript) |
| RX-01 / RX-02 / RX-02b / RX-02d | `GET /results/transcripts`, `GET /results/transcripts/{id}`, `POST …/hold|release|sign|reject`, `…/transcript.pdf` |
| RS-09d broadsheets (per programme), exports | `GET /results/broadsheet?programmeId=&level=`, `/results/broadsheet.xlsx`, `/results/broadsheet.pdf` |
| RP-01 / RP-02 … RP-02e reports · RP-03 export | `GET /reporting/reports`, `GET /reporting/reports/{type}?groupBy=&centreId=&programmeId=&level=`, `…/download?format=` |
| RP-04 / RP-04b NUC pack · RP-06 Past packs | `POST /reporting/nuc-packs` (a download), `GET /reporting/nuc-packs`, `GET /reporting/nuc-packs/{id}/download` |
| CT-01 / CT-01b / CT-01c timetable · CT-02 / CT-02b book | `GET /centre/centres/{id}/timetable?weekOf=`, `POST /centre/centres/{id}/bookings` (offer `freeRooms` on `room_busy`), `PUT /centre/bookings/{id}`, `POST /centre/bookings/{id}/cancel`, `POST …/rooms/{roomId}/out-of-use|back-in-use` |
| CT-03 / CT-03b / CT-03c / CT-04 issues · CT-05 / CT-05b all centres | `GET /centre/centres/{id}/issues`, `GET /centre/issues`, `POST /centre/centres/{id}/issues`, `GET /centre/issues/{id}`, `POST /centre/issues/{id}/updates` |
| SA-01 universities | `GET /platform/tenants?q=&status=&page=` (chips from `counts`) |
| SA-06 platform health | `GET /platform/health`, `POST /platform/health/check` |
| SA-07 / SA-07b feature switches | `GET /platform/tenants/{id}/features`, `PUT /platform/tenants/{id}/features/{key}` (confirm dialog asks the reason) |
| SA-08 / SA-08b / SA-08c / SA-08d support view | `GET /platform/support-views/accounts?q=`, `POST /platform/support-views`, `GET /platform/support-views/{id}` (on `410 view_ended` show SA-08d), `POST …/end` |
| SA-09 audit trail | `GET /platform/audit?tenantId=` (B0) now carries the support-view and feature-switch entries |

## Decisions against the design

- **Proctoring without face matching** (owner: out of scope). The ID and face check of PX-03 is not built; the flags use only what the
  browser reports. The design's "photo every 30 s, 3 warnings, kept 90 days" are the defaults of PR-03.
- **Flagged sittings hold their score until reviewed**, not only referred ones: a score the exam officer has not looked at should not
  reach the score sheet. The sheet says "Exam held for a proctoring review".
- **Another device is refused, not allowed**: one sitting runs on one device; the attempt is recorded and flags the sitting.
- **A late start ends at the window's close** rather than giving a full hour after the close.
- **Transcripts include earlier results** imported in B6 (before the platform), so a student who entered before the platform gets a full
  transcript; holds of any semester block a request.
- **Support view shows account details and recent activity**, read-only (design fixed SA-08 to that); the ticket is required (B31).
- **Uptime comes from tenant-service's own minute checks** of every service's health endpoint, not from the gateway (the gateway has no
  health checks of its own).
- **Room bookings sit beside sessions**: tutorials and paper exams stay B7 sessions (students are told, registers kept); bookings cover
  the other uses (C37 split into Type, Course and Title).

## Gaps (not built in B10)

- Payment for transcripts (TR-01 pay step, TR-01c failed payment, refunds on reject): the fee is shown; the Registry confirms payment.
- Courier dispatch with a waybill (RX-02 "Mark dispatched"), transcript settings page (RX-04: fees, signatory, signature and seal upload).
- Centre-seat requests for students who do not consent (PX-02b / PX-02c), appeals (PX-08), re-sit booking (PR-02c), photo of the
  student's ID (PX-03).
- Scheduled reports (RP-05) and the Support report card (RP-02f, B9 data); assessment completion waits for B8's endpoint (hook above).
- Exam-week locked view of the timetable (CT-01c) and links from a room to its open issues; issue "Switch Saturday's mock CBT to offline mode".
- Provider: suspend / reactivate a university (SA-01c), incidents (SA-06b … SA-06e), releases page (SA-10), audit filters and entry detail
  (SA-09b), payment keys and settlement account in the setup wizard (B27), the impact count when switching a feature off (SA-07b).
