# API contract · B8 Assessments (assessment-service, and small changes in academic- and results-service)

Coursework from setting to score. The lecturer of a course keeps a question bank, builds quizzes (multiple choice, true/false, fill in
the blank, short answer) with a time limit, an attempt limit and open and close dates, and assignments with a brief, a rubric, a due
date and a late rule. Students take quizzes in the browser (the server keeps the clock, every answer is saved as it is given, a dropped
connection resumes where it stopped) and upload assignments. Each upload is checked for similarity against the other submissions of the
assignment and the course's earlier sessions, in the background. Facilitators mark the work of their centre online with the rubric and
feedback; short quiz answers are marked by hand, everything else at once. The lecturer releases marks, grants extensions, sets how much
each assessment counts, and sends the coursework roll-up to the B6 score sheet, where it shows as "From assessments".

Design: D8 staff AB-01 … AB-07b, MK-00 … MK-08b; student AS-00 … AS-18b, E-35 … E-48 (screen-read D8.md and D8-fixed.md). Backlog D8
B10, B11, B13, B17, B19, B20, C21, C26. Spec M7 (FR-7.1 … FR-7.3). Owner decisions apply: email and the in-app bell only (the design's
"SMS" and "Push + SMS" are email + bell); web only; `MANAGEMENT` is read-only (`403 read_only` on every write); lists paginated with live
search; the fee split is never shown; plagiarism is our own check (no outside provider).

Same conventions as `docs/api-b0.md`: paths start with `/api/v1`, `X-Odel-Host` on every call, CSRF header on every non-GET, errors
`{"error","message","fields"}`, lists `{"items","page","size","total"}` (`size` at most 100), dates `YYYY-MM-DD` in **Africa/Lagos**,
instants ISO-8601 UTC with a label next to the ones people see (`"closesAtLabel":"Mon 22 Feb · 11:59 pm"`). Ids from another university
→ `404`. Null fields are left out of responses (shown below as `|null`).

## Service and routes

| Service | Port | Schema | Gateway prefixes |
|---|---|---|---|
| `assessment-service` (new) | 9316 | `assessment` | `/api/v1/assessments/**`, `/api/v1/dev/assessments/**` (dev profile only), `/api-docs/assessment` |
| `academic-service` | 9304 | `academic` | `/internal/academic/teaching` items also carry `"facilitators":[{"centreId","userId"}]` (who marks each centre's group) |
| `results-service` | 9312 | `results` | the sheet carries `caSourceLabel`; typing or uploading coursework over `COURSEWORK` is refused (`409 ca_from_assessments`) |
| `notification-service` | 9303 | `notification` | changelog `016-assessment-templates.sql` |

## Words

- **Assessment**: a `QUIZ` or an `ASSIGNMENT` of one course in one semester (the current semester when it is created). Stored status
  `DRAFT`, `PUBLISHED`, `CLOSED` (closed early). Shown `state`: `DRAFT`, `SCHEDULED` (published, opens later), `OPEN`, `CLOSED` (past its
  close or due time, or closed early) with `stateLabel` ("Open · closes Mon 22 Feb, 11:59 pm").
- **Question bank**: per course; questions are `MCQ` (one right option of 2–6), `TRUE_FALSE`, `FILL_IN` (accepted answers; compared
  ignoring case and spaces: "Linked List", "linked list" and "linkedlist" are the same) and `SHORT_ANSWER` (marked by hand, with a model
  answer for the marker). Each has `marks` (0.5 … 20, default 1) and an optional `topic`.
- **Attempt** (quiz): started by the student; the server sets `endsAt` = the earlier of start + time limit and the quiz's close time
  (her own close time if she was given another attempt). `secondsLeft` is always the server's. Every answer is saved on its own
  (`PUT`), so a dropped connection loses nothing; reopening the quiz resumes the same attempt. **One active attempt**: opening the
  quiz in a second tab or on another device moves the attempt there; the old tab's next save is refused (`409 attempt_moved`). When
  time runs out the attempt is submitted with what was saved (by the next call, or by the job within 30 seconds).
- **Auto-marking**: `MCQ`, `TRUE_FALSE`, `FILL_IN` on submit; `SHORT_ANSWER` waits for a marker. Quiz score = sum of marks; the
  gradebook uses the student's **best** submitted attempt.
- **Results shown**: `showResults` `AFTER_SUBMIT` (score and right answers as soon as she submits; short answers once marked) or
  `AFTER_CLOSE` (only after the close time).
- **Submission** (assignment): one per student per assignment; uploading again before the due time replaces it (the receipt shows
  version 2). **Due**: the assignment's due time, or her extension's. **Late**: after due; `lateRule` `ACCEPT` takes late work (flag
  "Late", `latePenaltyPercent` of the total marks taken off when marked) until `lateClosesAt` (default due + 7 days), `CLOSED` takes
  nothing after due (`409 closed`).
- **Extension**: a new due time for one student. Students may ask until 7 days after the due date; the new date can be up to 7 days
  after the day it is approved (D8-fixed B18). The lecturer may also grant one without a request.
- **Originality** (plagiarism): the text of each PDF, DOCX or TXT upload is split into 5-word shingles and compared with every other
  submission of the same course (this session's and earlier sessions'), never with other courses. `similarityPercent` = share of the
  submission's shingles found elsewhere; `sources` the top 3 matching submissions with their own percent; `passages` the matching
  stretches (at least 8 words). At **30 %** or more (setting `odel.assessment.flag-percent`) the submission is **flagged**: its mark
  waits ("on hold") at release until the lecturer clears it. Staff only; the student never sees the report. Images or files with no
  readable text: `status:"NO_TEXT"` ("We could not read text in this file; check it by eye").
- **Marking group**: the students of one centre registered for the course; its facilitator is the one academic Staffing names for that
  course and centre. **Release**: the lecturer releases marked work; students are told (email + bell); flagged work not cleared waits.
- **Coursework (CA)**: each published assessment `weight` ("counts for"); the weights must add up to the course's CA total (the CA
  weight of the course's grading rules, 30 by default). A student's CA = Σ (mark ÷ total marks × weight), 2 decimals; missing work counts
  0 once the assessment has closed ("Not submitted" / "Not attempted"); unmarked work counts 0 and is tagged "Not marked yet".

## Who may call

| Who | What |
|---|---|
| `LECTURER` | the courses Staffing gives him this session: bank, quizzes, assignments, publish, close, results, marking, release, originality decisions, extensions, extra attempts, weights, gradebook, send to the score sheet |
| `FACILITATOR` | the courses he facilitates: read the course's assessments; mark the submissions and short answers of **his centres' students** only; nothing else (`403 lecturer_only`) |
| `HOD` | courses of her department: read everything (results, submissions, originality, gradebook); no changes (`403 read_only`) |
| `ODEL_DIRECTOR`, `ODEL_ADMIN`, `MANAGEMENT` | read every course; no changes (`403 read_only`) |
| `STUDENT` | her own work in the courses she is registered for this semester (`403 not_registered` for another course) |

Another lecturer's course → `403 not_your_course` "You do not teach CSC 201 this session. Ask the ODeL office to name you on Staffing.";
a facilitator marking another centre's student → `403 not_your_group` "Bola Ojo is in the Lagos group. Only its facilitator or the
lecturer marks it."

---

## 1. Courses (AB-01 header, course switch)

### `GET /assessments/courses` → `{"semester":{"id","label"},"items":[{"id","code","title","myRole":"LECTURER|FACILITATOR|VIEWER","assessments":4,"toMark":12,"onHold":2}]}`
The courses the caller teaches (lecturer, facilitator), her department's (HOD), or all (director, admin, management).

### `GET /assessments/courses/{courseId}` (AB-01) → 
`{"course":{"id","code","title"},"semester":{"id","label"},"myRole","caTotal":30,"weightsTotal":30,"weightsOk":true,"onHold":2,
"items":[{"id","kind":"QUIZ|ASSIGNMENT","title","state","stateLabel","opensAt","closesAt","closesAtLabel","weight":5|null,"totalMarks":10,
"progress":"23 of 168 attempted"|"38 submitted · 30 marked · 2 on hold"}]}` (newest close first).

## 2. Question bank (AB-03b … AB-03i)

- `GET /assessments/courses/{courseId}/questions?q=&type=&topic=&page=&size=` → page of
  `{"id","type","text","options":["…"]|null,"answer":"2"|"true"|null,"acceptedAnswers":["…"]|null,"modelAnswer"|null,"marks":1,"topic"|null,"usedIn":["Quiz 1"]}`.
  Empty bank → `items:[]` (AB-03i "No questions in the bank yet").
- `POST /assessments/courses/{courseId}/questions` (lecturer) `{"type","text","options"?,"answer"?,"acceptedAnswers"?,"modelAnswer"?,"marks"?,"topic"?}` → `201` the question.
  Checks: text; `MCQ` 2–6 options and `answer` the right option's index ("0" = first); `TRUE_FALSE` `answer` "true"|"false"; `FILL_IN` at
  least one accepted answer; marks 0.5–20 in halves (`400 invalid` with `fields`).
- `PUT /assessments/questions/{id}` same body → the question. A question used by a published quiz that students have started →
  `409 in_use` "Quiz 1 has started: students have answered this question. Close the quiz or add a new question instead." except the
  answer key (`answer`, `acceptedAnswers`): the change re-marks every submitted attempt and is audited (AB-02b).
- `DELETE /assessments/questions/{id}` → `204` (removed from the bank; quizzes that use it keep it).

## 3. Quizzes (AB-02, AB-03, AB-04, AB-04b) and assignments (AB-05, AB-05b, AB-05c)

### `POST /assessments/courses/{courseId}/quizzes` (lecturer)
`{"title":"Quiz 1 · Arrays","instructions"?,"opensAt","closesAt","timeLimitMinutes":20|null,"attemptLimit":2,"showResults":"AFTER_SUBMIT|AFTER_CLOSE"}` → `201` Assessment.
### `POST /assessments/courses/{courseId}/assignments` (lecturer)
`{"title","instructions","opensAt","closesAt" (the due time),"lateRule":"ACCEPT|CLOSED","latePenaltyPercent":10,"lateClosesAt"?,
"maxFileMb":10,"allowedTypes":["pdf","docx","txt"],"markingDueOn"?,"rubric":[{"title":"Correct insertion","levels":[{"label":"Full","marks":4},{"label":"Partly","marks":2},{"label":"Missing","marks":0}]}]}`
→ `201` Assessment. `allowedTypes` ⊂ `pdf, docx, txt, jpg, png`; `maxFileMb` 1–50 (default 20); `markingDueOn` default due + 7 days.

### `GET /assessments/{id}` → Assessment
`{"id","kind","course":{"id","code","title"},"semester":{"id","label"},"title","instructions","state","stateLabel","status",
"opensAt","opensAtLabel","closesAt","closesAtLabel","weight"|null,"totalMarks",
 "quiz":{"timeLimitMinutes"|null,"attemptLimit","showResults","questions":[Question + "position"]}|null,
 "assignment":{"lateRule","latePenaltyPercent","lateClosesAt","maxFileMb","allowedTypes","markingDueOn","brief":{"fileName","url"}|null,
               "rubric":[{"id","title","maxMarks","levels":[{"id","label","marks"}]}],"rubricTotal":10,
               "groups":[{"centreId","centreName","facilitator":{"id","name"}|null,"students":38}],"groupsWithoutFacilitator":["Ondo"]}|null,
 "can":{"edit","publish","close","delete","mark","release"}}`
Staff only (a student reads `GET /assessments/me/{id}`).

### `PUT /assessments/{id}` (lecturer) — same fields as create; on a draft anything; once published: title, instructions, closes/due
time, late rule, marking due (moving a time for everyone, AB-01d "Edit settings"); a quiz's questions and limits are fixed once a student
has started (`409 started`).
### `PUT /assessments/{id}/questions` (lecturer, draft quiz) `{"questionIds":[…in order]}` → Assessment (AB-03 reorder, AB-03h "Add 3 questions", AB-03g remove).
### Brief file · `POST /assessments/{id}/brief/upload-link` `{"fileName","size"}` → `{"key","url","method":"PUT","headers","expiresAt"}` (PDF, 20 MB); then `PUT /assessments/{id}/brief` `{"key","fileName"}` → Assessment.
### `POST /assessments/{id}/publish` (AB-04 / AB-05b) → Assessment. Checks (`409 cannot_publish` with `"problems":["Question 7 has no right answer marked", …]`, AB-04b):
at least one question; every MCQ/true-false has its answer; a fill-in has an accepted answer; closes after it opens; an assignment has a
rubric whose levels give a total above 0. Students registered for the course are told (email + bell) "Quiz 1 opens Mon 1 Mar".
`groupsWithoutFacilitator` does not block publishing; the AB-05b confirm shows it.
### `POST /assessments/{id}/close` (close early) → Assessment. `DELETE /assessments/{id}` (draft only, else `409 not_draft`) → `204`.
### `POST /assessments/{id}/duplicate` → `201` a new draft "Quiz 1 · Arrays (copy)" with the same settings, dates, questions or rubric (change the dates before publishing; publishing refuses a close date in the past).

## 4. Quiz results and short answers (AB-07, AB-07a, AB-07b, MK-05, MK-05b)

- `GET /assessments/{id}/attempts?q=&centreId=&status=SUBMITTED|IN_PROGRESS|NOT_ATTEMPTED|TO_MARK&page=&size=` (AB-07 by student) →
  `{"items":[{"student":{"id","matricNumber","fullName","centreName"},"attemptsUsed":1,"attemptLimit":2,"bestScore":7.5|null,"status","statusLabel"}],"page","size","total","summary":{"attempted":140,"notAttempted":28,"toMark":64}}`.
  Facilitators see their centres' students only.
- `GET /assessments/{id}/questions/stats` (AB-07a) → `{"items":[{"position","questionId","text","type","percentRight":82|null,"mostChosenWrong":"Option C"|null,"answered":140}]}`.
- `POST /assessments/{id}/extra-attempts` (AB-07b, lecturer) `{"studentId","reason","closesAt"}` → `201` `{"studentId","attemptLimit":3,"closesAt"}`; she is told (email + bell).
- `GET /assessments/{id}/short-answers?questionId=&marked=false&page=&size=` (MK-05) →
  `{"items":[{"attemptId","questionId","position","question","modelAnswer","marks","student":{"id","fullName","centreName"},"answer","awarded"|null,"feedback"|null}],"page","size","total","marked":96,"toMark":64}`.
- `PUT /assessments/attempts/{attemptId}/answers/{questionId}/mark` (lecturer, or the student's facilitator) `{"marks":1,"feedback"?}` → the item; the attempt's score is worked out again.
- `POST /assessments/{id}/short-answers/complete` (MK-05b) → `{"marked":160,"toldStudents":140}`; refused while any is unmarked
  (`409 still_to_mark` "12 short answers are still to mark."). Students whose attempts are now fully marked are told (email + bell).

## 5. Assignment marking (MK-00, MK-01, MK-01b, MK-01c, MK-02, MK-02b, MK-08, MK-08a, MK-08b)

- `GET /assessments/marking` (MK-00, MK-00b) → `{"items":[{"assessmentId","title","course":{"code","title"},"centreId","centreName","submitted","marked","toMark","onHold","late","markingDueOn","status":"TO_MARK|DONE"}]}` — per assignment and group the caller marks (lecturer: every group).
- `GET /assessments/{id}/groups` (MK-08, lecturer and viewers) → `{"items":[{"centreId","centreName","facilitator"|null,"students","submitted","marked","onHold","late","averageMark"|null,"markingDueOn","behind":true}]}`.
- `GET /assessments/{id}/submissions?filter=ALL|NOT_MARKED|MARKED|LATE|FLAGGED|RELEASED|NOT_SUBMITTED&centreId=&q=&page=&size=` (MK-01) →
  `{"items":[{"id"|null,"student":{"id","matricNumber","fullName","centreName"},"submittedAt"|null,"submittedAtLabel","late":false,"extensionTo"|null,
  "status":"NOT_SUBMITTED|SUBMITTED|MARKED|RELEASED","statusLabel","mark":8|null,"finalMark":7|null,"similarityPercent":6|null,"flagged":false,"onHold":false}],
  "page","size","total","counts":{"submitted","notMarked","marked","late","flagged","released","notSubmitted"}}` (NOT_SUBMITTED rows come from the class list).
- `GET /assessments/submissions/{id}` (MK-02) → `{"id","assessment":{…title,totalMarks,latePenaltyPercent},"student",…,"file":{"fileName","sizeBytes","url" (10-minute link)},
  "version":1,"receiptCode","rubric":[{"id","title","maxMarks","levels":[…],"chosenLevelId"|null,"comment"|null}],"feedback"|null,"mark"|null,"penalty":1|null,"finalMark"|null,
  "originality":{"status":"PENDING|DONE|NO_TEXT|FAILED","similarityPercent"|null,"flagged","decision":"CLEARED|HELD"|null}}`.
- `PUT /assessments/submissions/{id}/mark` (lecturer, or the group's facilitator) `{"criteria":[{"criterionId","levelId","comment"?}],"feedback":"…","reason"?}` →
  the submission. Every criterion needs a level (`400 invalid`). Late work loses `latePenaltyPercent` of the total (MK-02b "8 − 1 late = 7").
  After release a change needs `reason` (`400 reason_needed`), is audited `ASSESSMENT_REMARKED` with old and new marks, and the student is told.
- `POST /assessments/{id}/release` (MK-01c, lecturer) `{"confirm":false}` → preview `{"willRelease":31,"onHold":2,"notMarked":5}`; with
  `"confirm":true` → `{"released":31,"onHold":2}`. Releasing again later sends only what was marked or cleared since. Students told (email + bell); audited `ASSESSMENT_MARKS_RELEASED`.

## 6. Originality (MK-03, MK-03b)

- `GET /assessments/submissions/{id}/originality` (staff) → `{"status","similarityPercent":41,"flagged":true,"checkedAt",
  "sources":[{"label":"Grace Eze · Akure · this assignment","percent":38,"sessionName":"2026/2027"}],
  "passages":[{"text":"…the tail pointer is not moved when the last node is deleted…","source":"Grace Eze · Akure · this assignment"}],
  "decision":"CLEARED|HELD"|null,"decisionNote"|null}`.
- `PUT /assessments/submissions/{id}/originality` (lecturer) `{"decision":"CLEAR|HOLD","note"}` → the report. Audited.
- `GET /assessments/courses/{courseId}/on-hold` (MK-03b) → `{"items":[{"submissionId","assessmentTitle","student","centreName","similarityPercent","topSource","status":"To review"}]}`.

## 7. Extensions (MK-04, MK-04b; student AS-14, AS-15, E-45, E-46)

- `GET /assessments/{id}/extensions` (staff) → `{"items":[{"id","student","reason","askedFor","askedAt","status":"REQUESTED|APPROVED|DECLINED","newDueAt"|null,"decidedBy"|null,"note"|null}]}`.
- `POST /assessments/{id}/extensions` (lecturer grants directly) `{"studentId","newDueAt","reason"}` → `201` the extension (APPROVED).
- `PUT /assessments/extensions/{id}` (lecturer) `{"decision":"APPROVE|APPROVE_OTHER_DATE|DECLINE","newDueAt"?,"note"?}` → the extension.
  The new date may be at most 7 days after today (`400 too_late` "Choose a date up to Mon 29 Mar."). The student is told.

## 8. Weights and gradebook (AB-06, AB-06b, MK-06, MK-06b, MK-06c, MK-06d, MK-07)

- `PUT /assessments/courses/{courseId}/weights` (lecturer) `{"items":[{"assessmentId","weight":5}]}` → the course (section 1). Weights are
  0 … CA total in halves; the total must equal the CA total: `400 weights_do_not_add_up` "The weights add up to 35, but coursework is out of
  30. Lower one of them by 5." with `fields` per assessment id that pushed it over.
- `GET /assessments/courses/{courseId}/gradebook?q=&centreId=&page=&size=` (MK-06) →
  `{"course","caTotal":30,"weightsOk":true,"columns":[{"assessmentId","title","weight","totalMarks"}],
  "items":[{"student":{"id","matricNumber","fullName","centreName"},"cells":[{"assessmentId","mark":4.5|null,"counts":4.5,"tag":null|"Not submitted"|"Not attempted"|"Late"|"More time"|"Not marked yet"|"On hold"}],"ca":24,"sentCa":24|null,"changedSinceSending":false}],
  "page","size","total","sent":{"at","atLabel","count":166}|null,"changesSinceSending":1}`.
- `GET /assessments/courses/{courseId}/gradebook.xlsx` → Excel (matric, name, centre, each assessment, CA).
- `POST /assessments/courses/{courseId}/gradebook/send` (MK-07, lecturer) → `{"applied":166,"skipped":2,"sentAt"}`; pushes every student's CA
  to the B6 score sheet (`PUT /internal/results/ca`, source `COURSEWORK`); refused while weights do not add up (`409 weights_do_not_add_up`)
  or once the sheet is submitted (`409 sheet_locked` "The CSC 201 score sheet is already submitted. Ask for a change on the score sheet.").
  Audited `ASSESSMENT_CA_SENT`. A change after sending (a remark) shows `changedSinceSending` and is sent with the next Send.

## 9. Student (`STUDENT`) — AS-00 … AS-18b, E-35 … E-48

- `GET /assessments/me?filter=ALL|TODO|DONE` (AS-01) → `{"items":[{"id","kind","course":{"code","title"},"title","state","closesAt","closesAtLabel",
  "myStatus":"NOT_STARTED|IN_PROGRESS|SUBMITTED|LATE|MARKED|CLOSED_MISSED","myStatusLabel","score":"7 of 8"|null}],"counts":{"all":6,"todo":4,"done":2}}` by due date.
- `GET /assessments/me/{id}` (AS-02, AS-02b, AS-08, E-36b, E-44) → `{"id","kind","course","title","instructions","state","opensAt","closesAt","closesAtLabel","totalMarks",
  "quiz":{"timeLimitMinutes","attemptLimit","attemptsUsed","activeAttemptId"|null,"canStart":true,"cannotStartReason"|null,"attempts":[{"id","number","score"|null,"submittedAt","toMark":0}]}|null,
  "assignment":{"dueAt" (hers, with any extension),"dueAtLabel","lateRule","latePenaltyPercent","lateClosesAt","maxFileMb","allowedTypes","brief"|null,"rubric":[{"title","maxMarks"}],
  "submission":{"id","fileName","sizeBytes","submittedAt","late","version","receiptCode","status","finalMark"|null,"mark"|null,"penalty"|null,"feedback"|null,"criteria":[…]|null}|null,
  "extension":{"status","newDueAt"|null}|null,"canSubmit":true,"cannotSubmitReason"|null}|null}`.
  Marks and feedback appear only after release.
- **Quiz player**:
  - `POST /assessments/me/{id}/attempts` (Start or Resume) → `201` (new) or `200` (resumed) `{"attemptId","number","token","endsAt","secondsLeft",
    "questions":[{"id","position","type","text","options"|null,"marks"}],"answers":{"<questionId>":"2"}}` — never the right answers. Refused:
    not open yet / closed (`409 closed`), attempt limit reached (`409 no_attempts_left` "You have used both attempts."), not registered (`403 not_registered`).
  - `PUT /assessments/me/attempts/{attemptId}/answers/{questionId}` `{"token","answer":"2"}` → `{"savedAt","secondsLeft"}` (autosave; `answer` null clears).
    `409 attempt_moved` "This quiz is open in another tab or device. Carry on there, or press Resume here." · `409 time_up` "Time is up. Your saved answers were submitted." (the attempt is submitted).
  - `POST /assessments/me/attempts/{attemptId}/submit` `{"token"}` → the result (below).
  - `GET /assessments/me/attempts/{attemptId}` → `{"attemptId","status":"IN_PROGRESS|SUBMITTED","autoSubmitted","secondsLeft"|null,"score"|null,"totalMarks","toMark",
    "resultsShown":true,"questions":[{"id","text","type","options","yourAnswer","right":true|null,"rightAnswer"|null,"awarded"|null,"feedback"|null}]|null,"resultsFrom"|null}` (AS-07, AS-07b).
- **Upload**:
  - `POST /assessments/me/{id}/upload-link` `{"fileName","size"}` → `{"key","url","method":"PUT","headers","expiresAt"}`. Refused: `400 file_too_large`
    "Your file is 14 MB; the limit is 10 MB. Save it smaller (for example as PDF) and try again.", `400 wrong_type` "Upload a PDF, DOCX or TXT file.", `409 closed`.
  - `POST /assessments/me/{id}/submission` `{"key","fileName"}` → `201` `{"receiptCode":"A1-7KQ2M","submittedAt","submittedAtLabel","late","version","fileName","sizeBytes"}` (AS-12 receipt;
    emailed). Uploading again before the due time replaces it (version 2); after due → `409 closed`.
- `POST /assessments/me/{id}/extension-request` (AS-14) `{"reason","askedFor":"YYYY-MM-DD"}` → `201` (AS-15). Refused more than 7 days after due (`409 too_late`), or one already waiting (`409 already_asked`).
- `GET /assessments/me/coursework?courseId=` (AS-17, AS-17b) → `{"items":[{"course":{"id","code","title"},"caTotal":30,"ca":24|null,"complete":false,"lines":[{"title","weight","mark","totalMarks","counts"}],"sentToResults":true}]}`.

Students of another course get `403 not_registered` "You are not registered for CSC 201 this semester."

## 10. Internal (`/internal/**`, `X-Internal-Key`, university in `X-Odel-Tenant-Id`)

assessment-service reads: academic `/internal/academic/semesters`, `/teaching?sessionId=` (lecturer, facilitators with centres),
`/grading?sessionId=` (CA weight of the course's first programme, departments for HODs), `/reference` (centre names); registration
`/internal/registration/courses/{courseId}/students?semesterId=` (the class list with centres), `/internal/registration/students/{id}/courses?semesterId=`;
student `/internal/students/by-user/{userId}`, `/internal/students/roster` (emails); identity `/internal/users/{id}`, `/internal/staff?role=HOD`;
tenant `/internal/tenants/{id}`; notification `/internal/messages/bulk`; results `PUT /internal/results/ca`.

## 11. Dev only (profile `dev`)

- `POST /dev/assessments/{id}/shift` `{"minutes":-120}` — moves opens/close times (journeys make a quiz open now or an assignment past due).
- `POST /dev/assessments/attempts/{attemptId}/shift` `{"minutes":-30}` — moves an attempt's start and end back (time runs out).
- `POST /dev/assessments/jobs/run` → `{"autoSubmitted":1,"checked":3}` — runs the timer and the originality jobs now.

## Messages (notification changelog `016-assessment-templates.sql`; email + bell)

`assessment.published` (students: a quiz or assignment opens), `assessment.submitted` (her receipt), `assessment.marks_released`,
`assessment.mark_changed` (remark after release), `assessment.quiz_marked` (short answers marked), `assessment.extra_attempt`,
`assessment.extension_requested` (to the lecturer), `assessment.extension_decided`.

## Audit actions

`ASSESSMENT_PUBLISHED`, `ASSESSMENT_CLOSED`, `ASSESSMENT_DELETED`, `ASSESSMENT_ANSWER_KEY_CHANGED`, `ASSESSMENT_EXTRA_ATTEMPT`, `ASSESSMENT_MARKED`,
`ASSESSMENT_REMARKED`, `ASSESSMENT_MARKS_RELEASED`, `ASSESSMENT_ORIGINALITY_DECIDED`, `ASSESSMENT_EXTENSION_DECIDED`, `ASSESSMENT_WEIGHTS_SET`, `ASSESSMENT_CA_SENT`.

## Environment

`ASSESSMENT_PORT` (9316), `ODEL_REGISTRATION_URL`, `ODEL_RESULTS_URL` (default `http://127.0.0.1:9312`), `ODEL_ASSESSMENT_FLAG_PERCENT` (30),
storage as every service (R2 in production, `.local-storage` in dev).

## What the web needs (screens → endpoints)

| Screen | Endpoints |
|---|---|
| AB-01 Course assessments, AB-01d row menu, course switch | `GET /assessments/courses`, `GET /assessments/courses/{id}`; row menu: `PUT /assessments/{id}`, `POST …/duplicate`, `POST …/close`, `DELETE /assessments/{id}` |
| AB-02 / AB-02b quiz settings | `POST /assessments/courses/{id}/quizzes`, `PUT /assessments/{id}`, `GET /assessments/{id}` |
| AB-03, AB-03b–i questions and bank picker | `GET/POST /assessments/courses/{id}/questions`, `PUT/DELETE /assessments/questions/{id}`, `PUT /assessments/{id}/questions` |
| AB-04 / AB-04b publish quiz | `POST /assessments/{id}/publish` (`409 cannot_publish` lists problems) |
| AB-05, AB-05b, AB-05c assignment builder, publish, who marks | `POST /assessments/courses/{id}/assignments`, brief upload, `GET /assessments/{id}` (`groups`, `groupsWithoutFacilitator`), `POST …/publish` |
| AB-06 / AB-06b weighting | `GET /assessments/courses/{id}` (weights), `PUT /assessments/courses/{id}/weights` |
| AB-07, AB-07a, AB-07b quiz results | `GET /assessments/{id}/attempts`, `GET /assessments/{id}/questions/stats`, `POST /assessments/{id}/extra-attempts` |
| MK-00 / MK-00b Marking | `GET /assessments/marking` |
| MK-01, MK-01b, MK-01c submissions, release | `GET /assessments/{id}/submissions`, `POST /assessments/{id}/release` |
| MK-02, MK-02b mark a submission | `GET /assessments/submissions/{id}`, `PUT /assessments/submissions/{id}/mark` (file preview: `file.url`) |
| MK-03, MK-03b originality | `GET/PUT /assessments/submissions/{id}/originality`, `GET /assessments/courses/{id}/on-hold` |
| MK-04, MK-04b extensions | `GET/POST /assessments/{id}/extensions`, `PUT /assessments/extensions/{id}` |
| MK-05, MK-05b short answers | `GET /assessments/{id}/short-answers`, `PUT /assessments/attempts/{a}/answers/{q}/mark`, `POST /assessments/{id}/short-answers/complete` |
| MK-06, MK-06b–d, MK-07 gradebook | `GET /assessments/courses/{id}/gradebook`, `…/gradebook.xlsx`, `POST …/gradebook/send`; a remark is `PUT /assessments/submissions/{id}/mark` with `reason` |
| MK-08, MK-08a, MK-08b by centre | `GET /assessments/{id}/groups`, `GET /assessments/{id}/submissions?centreId=`, `PUT /assessments/submissions/{id}/mark` with `reason` |
| AS-00/AS-01 list | `GET /assessments/me` |
| AS-02/AS-02b, E-36b quiz intro | `GET /assessments/me/{id}` |
| AS-03…AS-06, E-35, E-37, E-38, E-39 player, timer, autosave, resume, time up | `POST /assessments/me/{id}/attempts`, `PUT /assessments/me/attempts/{a}/answers/{q}`, `POST …/submit`, `GET /assessments/me/attempts/{a}` |
| AS-07/AS-07b result | `GET /assessments/me/attempts/{a}` |
| AS-08…AS-13, E-40…E-44 brief, upload, receipt, late, closed | `GET /assessments/me/{id}`, `POST …/upload-link`, `POST …/submission` |
| AS-14, AS-15, E-45, E-46 more time | `POST /assessments/me/{id}/extension-request`, `GET /assessments/me/{id}` (`extension`) |
| AS-16, AS-16c feedback | `GET /assessments/me/{id}` (`submission` after release) |
| AS-17/AS-17b my coursework | `GET /assessments/me/coursework` |
| RS-02 (B6) "From assessments" | results-service sheet `caSource`/`caSourceLabel` |

Not built (gaps, see the B8 report): student mark queries (AS-18, MK-02d), "ask for a new file" (MK-02c, E-44b), misconduct referral to the
HOD (MK-03c/d, E-47b/c: the lecturer clears or holds only), pinned comments on the file, reminders to facilitators behind (MK-08 button),
ZIP download of all files.
