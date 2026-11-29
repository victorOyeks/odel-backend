# API contract · B5 Exams (exam-service)

Question banks per course, exams set from them, a different paper per student, and marking. Mr Kayode Ojo (exam officer) builds the
CSC 201 bank (topics, difficulty, four question types, review, file import with a row report, lock before the exam), sets the CSC 201
exam (40 objective questions drawn per student by topic and difficulty, 3 theory questions of which each student answers 2, 90 minutes),
previews two papers and publishes it. cbt-service (B5, Agent C) runs the timetable, the slips, the exam hall and the answer sync; it
fetches each candidate's paper from here and hands the final answers back. Objective answers are marked on submission; Dr Bello marks
the theory question by question without names (LX-02); Dr Grace Ige uploads the GST 201 paper scores (LX-03) with a row report. The
results per student per course wait here for B6. Design: staff P, P2, U, U2, XO-01 … XO-06, XO-09 (backlog D5 B13, B20, B22, C28).
The timetable, seats, slips, the hall, sync, the console, invigilators and make-up sittings are **cbt-service** (`docs/api-b5-cbt.md`).

Same conventions as `docs/api-b0.md`: paths start with `/api/v1`, `X-Odel-Host` on every call, CSRF header on every non-GET,
errors `{"error","message","fields"}`, lists `{"items",…}`, dates `YYYY-MM-DD` in **Africa/Lagos**, instants ISO-8601 UTC with a
ready-made label next to every instant people see. Ids from another university → `404`.

## Service and routes

| Service | Port | Schema | Gateway prefixes |
|---|---|---|---|
| `exam-service` (new) | 9310 | `exam` | `/api/v1/exam/**`, `/api/v1/dev/exam/**` (dev profile only), `/api-docs/exam` |
| `academic-service` | 9304 | `academic` | no new route: `/internal/academic/teaching` items also carry `examOfficerId` (the course's exam officer in Staffing) |
| `notification-service` | 9303 | `notification` | changelog `012-exam-templates.sql` |

## Words

- **Bank**: one per course, kept across sessions. It has **topics** (Bank settings) and **questions**. A question has a **type**:
  `SINGLE` (one correct option, "Single answer"), `MULTIPLE` (two or more correct options, "Several answers"), `TRUE_FALSE`, or
  `THEORY` (written answer with a marking guide and marks); a **difficulty** `EASY|MEDIUM|HARD`; **marks** (objective default 1,
  theory 1–100); a **number** in its bank (Q118). Objective = `SINGLE`, `MULTIPLE`, `TRUE_FALSE`.
- **Review**: a new or changed question is `AWAITING_REVIEW` until the exam officer (or the ODeL admin) approves it, or `RETURNED` with a
  comment to its author. Only `APPROVED` questions are drawn. A bank whose `reviewRequired` is off approves questions as they are saved.
  `RETIRED` questions are kept for the exams that used them and never drawn again.
- **Lock**: a `LOCKED` bank cannot change (no add, edit, import, review or settings) until the exam officer or the ODeL admin unlocks it
  with a reason. Each lock raises the bank's **version**. A CBT exam can only be published from a locked bank.
- **Exam**: one per course per semester, mode `CBT` (at a centre, on the computers) or `PAPER` (written at the centres, scores uploaded).
  Online from home is B10. Status `DRAFT → PUBLISHED → MARKING → MARKED`. `MARKING` starts with the first submission (CBT) or the first
  confirmed scores (paper); `MARKED` is "marking complete" (XO-09).
- **Draw rules** (Section A): per topic, how many `EASY`, `MEDIUM` and `HARD` objective questions each student gets, optionally only one
  objective type per rule (`type`). **Section B**: the theory questions, the same for everyone, and how many each student answers
  ("3 shown, answer 2").
- **Paper**: one candidate's questions in their order with their option order. Drawn **deterministically** from the exam's seed and the
  student's id: asking again gives the same paper, two students get different draws. Published exams draw from a **snapshot** of the
  questions taken at publishing, so a later change in the bank never changes a published exam.
- **Total marks**: CBT = the objective marks of a paper + the best `answerCount` theory marks; paper = typed by the exam officer
  (default 70, the exam weight of the default grading rules). Every student must get the same total, so publishing checks that the
  questions each rule can draw (topic × difficulty × type) all carry the same marks (`409 uneven_marks` otherwise), and that the chosen
  theory questions carry the same marks.

## Who may call

| Who | What |
|---|---|
| `EXAM_OFFICER` | the courses where Staffing names them exam officer this session (`PUT /academic/staffing/courses/{id}` `examOfficerId`): banks (create, settings, questions, import, review, lock), exams (set, preview, publish, question paper), marking progress, remind the lecturer, results |
| `ODEL_ADMIN` | every course, as the exam officer, and may also mark |
| `LECTURER` | the course she lectures this session: add, edit and import questions in its bank (never approve or lock), see her exams (LX-05), mark theory (LX-01, LX-02), upload or type paper scores (LX-03 … LX-04e), complete marking |
| `ODEL_DIRECTOR`, `MANAGEMENT` | read only: banks, exams, marking progress |
| `CENTRE_COORDINATOR`, `INVIGILATOR` | only `GET /exam/exams/{id}/question-paper` (paper exams), from its print time |
| `STUDENT` | nothing here: the timetable, slip and hall are cbt-service; results are B6 |

A staff member on a course that is not theirs → `403 not_your_course` "You are not the exam officer or lecturer for CSC 203 this session.
Ask the ODeL office to name you on Staffing." Read-only staff asking for a change → `403 read_only` "You can view this but not change it."
An `EXAM_OFFICER` whose role is university-, faculty- or department-wide still works only on the courses Staffing gives them (Staffing is
the single source of truth, as for centre coordinators); the list says "No courses yet. Ask the ODeL office to name you as exam officer on
Staffing." when there are none.

---

## 1. Question banks (XO-01, XO-01b, XO-02, XO-02b, XO-02c, XO-02d)

### `GET /exam/banks` (XO-01; the lecturer's own courses for XO-02d)
```json
{"items":[{"course":{"id","code":"CSC 201","title":"Data Structures"},"bankId":"uuid|null","status":"NONE|OPEN|LOCKED",
           "questions":214,"topics":8,"approved":{"easy":86,"medium":92,"hard":36},"awaitingReview":12,"returned":1,
           "lastChange":{"by":"Dr Funmi Bello","at":"…","label":"Dr Funmi Bello · 2 Apr"}|null,
           "lockedUntil":"2027-04-17"|null,"statusLabel":"Locked for exam"|"Open"|"No bank yet",
           "canManage":true,"canAdd":true}],
 "empty":null|"No courses yet. Ask the ODeL office to name you as exam officer on Staffing."}
```
Courses come from the current session's Staffing (exam officer: theirs; lecturer: hers; admin, director, management: all taught courses).

### `POST /exam/banks` (XO-01b) `{"courseId","topics":["Arrays","Linked lists","Stacks and queues","Trees"],"reviewRequired":true}` → `201` Bank
`409 bank_exists` "CSC 201 already has a question bank. Open it from Question banks." Topics: 1–40, each 1–60 characters, unique
(case ignored) → `400 invalid` with `fields.topics`.

### Bank
```json
{"id","course":{"id","code","title"},"status":"OPEN|LOCKED","version":2,"reviewRequired":true,
 "topics":[{"id","name":"Arrays","position":1,"approved":{"easy":24,"medium":26,"hard":10},"total":64}],
 "counts":{"all":214,"approved":198,"awaitingReview":12,"returned":1,"retired":3,"theory":12},
 "lock":{"lockedAt","lockedBy":"Kayode Ojo","until":"2027-04-17","label":"Locked for exam by Kayode Ojo · 10 Apr"}|null,
 "subtitle":"214 questions · 8 topics · 12 awaiting review",
 "can":{"add":true,"review":true,"lock":true,"settings":true}}
```

### `GET /exam/banks/{id}` → Bank.
### `PUT /exam/banks/{id}/settings` (XO-02b) `{"topics":[{"id":"uuid|null","name":"Trees"}],"reviewRequired":true}` → Bank
Topics in the order given; a topic left out is removed only when no question uses it → else `409 topic_in_use` "Trees has 32 questions.
Move them to another topic first." Exam officer or admin.

### `POST /exam/banks/{id}/lock` (XO-02c) `{"until":"2027-04-17"|null}` → Bank (`message` "CSC 201 bank locked for the exam").
Only approved questions are drawn; nothing in the bank can change until it is unlocked. Questions still awaiting review stay as they are
and are not drawn. Audited `EXAM_BANK_LOCKED`.
### `POST /exam/banks/{id}/unlock` `{"reason":"Two questions need a correction before the make-up sitting."}` (reason 5–500) → Bank.
Published exams keep their snapshot. Audited `EXAM_BANK_UNLOCKED`.

A locked bank refuses every change with `409 bank_locked` "The CSC 201 bank is locked for the exam. Ask the exam officer to unlock it."

---

## 2. Questions (XO-02, XO-03, XO-03b, XO-03c, XO-03d)

### `GET /exam/banks/{id}/questions?status=ALL|AWAITING_REVIEW|RETURNED|APPROVED|RETIRED&topicId=&type=&difficulty=&q=&mine=true&page=0&size=50`
```json
{"items":[{"id","number":118,"text":"Which statement about a singly linked list is true?","type":"SINGLE","typeLabel":"Objective"|"Theory · 15",
           "topic":{"id","name":"Linked lists"},"difficulty":"EASY","marks":1,"status":"APPROVED","statusLabel":"Approved",
           "usedInExams":3,"author":"Dr Funmi Bello","updatedAt"}],
 "page":0,"size":50,"total":214,"counts":{"all":214,"awaitingReview":12,"returned":1,"approved":198,"retired":3}}
```
`mine=true` (the lecturer's view, XO-02d): questions she wrote. Lists hide `RETIRED` unless asked for.

### Question (full)
```json
{"id","bankId","number":118,"version":3,"type":"SINGLE|MULTIPLE|TRUE_FALSE|THEORY","text":"…",
 "options":[{"id":"o1","text":"Each node points to the next node","correct":true},…],
 "topic":{"id","name"},"difficulty":"EASY","marks":1,
 "markingGuide":[{"point":"Push opening brackets","marks":3}],"guideNote":"…"|null,
 "status":"AWAITING_REVIEW","reviewComment":"Option C is also true; reword it."|null,"reviewedBy":"Kayode Ojo"|null,"reviewedAt",
 "author":{"id","fullName"},"createdAt","updatedAt","usedInExams":3,"stats":null,
 "can":{"edit":true,"review":true,"retire":true}}
```
Option ids are stable (`o1`, `o2`, …) and never reused in a question: answers and option order refer to them.

### `POST /exam/banks/{id}/questions` (XO-03d) → `201` Question · `PUT /exam/banks/{id}/questions/{qid}` (XO-03, XO-03b) → Question
```json
{"type":"SINGLE","text":"Which statement about a singly linked list is true?",
 "options":[{"id":null,"text":"…","correct":false},{"id":null,"text":"…","correct":true}],
 "topicId","difficulty":"EASY","marks":1,"markingGuide":null,"guideNote":null}
```
Checks (`400 invalid` with `fields`): text 3–4,000 characters; `SINGLE` 2–6 options and exactly one correct ("Mark the correct answer.");
`MULTIPLE` 3–6 options and at least two correct ("Mark at least two correct answers, or make it a single-answer question.");
`TRUE_FALSE` no options sent (they are True and False) and `answer` true/false given as `options:[{"text":"True","correct":true},{"text":"False"}]`
or `"answer":true`; option texts unique; `THEORY` no options, marks 1–100, marking guide points' marks add up to the marks when given
("The marking guide adds up to 12 but the question carries 15."); topic from Bank settings; objective marks 1–10.
Saved as `AWAITING_REVIEW` (or `APPROVED` when the bank's `reviewRequired` is off). Editing an approved question raises its `version`
and sends it back to review; exams already published keep the version they took. A lecturer edits only her own questions; the exam
officer and admin any. → `message` "Question 215 added · awaiting review".

### `DELETE /exam/banks/{id}/questions/{qid}` → `204`: never used → deleted; used by an exam → `RETIRED` (kept, never drawn again).

### Review (XO-03c)
- `POST /exam/banks/{id}/questions/{qid}/approve` → `{"question":Question,"next":{"id","number"}|null}` (the next one awaiting review).
- `POST /exam/banks/{id}/questions/{qid}/return` `{"comment":"Option C is also true; reword it."}` (5–1,000) → the same shape; the author
  gets a bell item and an email (`exam.question_returned`).
- `POST /exam/banks/{id}/questions/approve` `{"ids":["uuid"]}` or `{"all":true}` → `{"approved":118,"message":"118 questions approved"}`.
Exam officer or admin only (a lecturer → `403 read_only`). Audited `EXAM_QUESTION_APPROVED|RETURNED` (bulk: one entry).

---

## 3. Import questions from a file (XO-04, XO-04c)

The browser puts the file straight into storage; the check reads it and reports row by row; nothing is added until confirmed.
CSV (UTF-8) or Excel `.xlsx` (first sheet), up to 5 MB and 2,000 rows.

### `GET /exam/banks/template.csv` → the template with two example rows:
`type,topic,difficulty,marks,question,option_a,option_b,option_c,option_d,option_e,option_f,answer,marking_guide`
- `type`: `single`, `multiple`, `true/false`, `theory` (also `mcq`, `several`, `tf`, `essay`; case ignored).
- `answer`: the correct letter(s) for single/multiple (`B`, `A;C`), `True`/`False` for true/false, empty for theory.
- `marking_guide`: theory only, `Push opening brackets (3); Check the top matches (4)`.
- `marks`: empty = 1 (objective); theory needs marks.

### `POST /exam/banks/{id}/imports/upload-link` `{"fileName":"csc201-questions.xlsx","size":48211}` → `{"key","url","method":"PUT","headers":{"Content-Type"},"expiresAt"}`
`.xls` → `400 invalid` "Save the file as .xlsx or CSV and upload that."

### `POST /exam/banks/{id}/imports` `{"key","fileName"}` → `201` Import
```json
{"id","fileName","status":"CHECKED|ADDED","rowsInFile":60,"ready":54,"needFixing":6,"skipped":0,"added":0,
 "rows":[{"row":15,"status":"READY|NEEDS_FIXING|SKIPPED|ADDED","type":"SINGLE","topic":"Tree","difficulty":"EASY","marks":1,
          "text":"Which traversal visits the root first?","options":["…"],"answer":"B","markingGuide":null,
          "problems":["Topic “Tree” is not in this bank (did you mean “Trees”?)"]}],
 "checkedAt","checkedBy":"Kayode Ojo","message":"54 ready to add · 6 need fixing"}
```
Problems found per row: no question; unknown type; unknown topic (with the closest topic); unknown difficulty; no correct answer; an
answer letter with no option; fewer options than the type needs; single with two answers; theory without marks or with options; marks
out of range; the same question already in the bank ("Same as question 141 already in the bank"; text compared ignoring case, spaces and
punctuation); the same question twice in the file ("Same as row 12"). `GET /exam/banks/{id}/imports/{importId}` → Import
(`?status=NEEDS_FIXING` filters the rows).

### `PUT /exam/banks/{id}/imports/{importId}/rows/{row}` (XO-04c "Fix row 15") body: the row's fields
(`type,topic,difficulty,marks,text,options[],answer,markingGuide`) → Import (the row is checked again: `READY` when it passes).
### `POST /exam/banks/{id}/imports/{importId}/rows/{row}/skip` → Import.
### `POST /exam/banks/{id}/imports/{importId}/confirm` → Import with `status:"ADDED"`, `added`, `message` "54 questions added · awaiting review".
Rows still needing fixing are skipped. A second confirm → `409 already_added`. The check is valid for 24 hours (`410 expired` "Check the file again").
Audited `EXAM_QUESTIONS_IMPORTED`.

---

## 4. Exams (XO-05c, XO-05d, XO-05, XO-05b, XO-05e … XO-05h, XO-06)

### `GET /exam/exams?semesterId=` (XO-05c; the lecturer's LX-05 / LX-05b)
```json
{"semester":{"id","label":"2026/2027 · 1st semester"},
 "items":[{"id","course":{"id","code","title"},"mode":"CBT|PAPER","modeLabel":"CBT at centres"|"Paper at centres",
           "questionsLabel":"40 + 3 theory"|"Paper · 70 marks"|"—","durationMinutes":90,"durationLabel":"1 hr 30 min",
           "candidates":168,"setBy":"Kayode Ojo","lecturer":"Dr Funmi Bello","status":"DRAFT|PUBLISHED|MARKING|MARKED",
           "statusLabel":"Draft"|"Published"|"Marking"|"Marked","scoresDueOn":"2027-04-23","scoresDueLabel":"Fri 23 Apr",
           "marking":{"label":"Theory to mark"|"Scores not in"|"Marked"|null},
           "action":"SET_UP|MARK_THEORY|UPLOAD_SCORES|VIEW"}],
 "courses":[{"id","code","title","hasExam":false,"hasBank":true}]}
```
`courses` = the caller's courses this semester without an exam yet (XO-05d's Course select).

### `POST /exam/exams` (XO-05d) `{"courseId","semesterId":null,"mode":"CBT|PAPER"}` → `201` Exam (DRAFT)
`409 exam_exists` "CSC 201 already has an exam this semester. Open it from Exams." · CBT without a bank → `409 no_bank` "CSC 207 has no
question bank yet. Create it in Question banks first." · the course is not in that semester (its catalogue semester) → `400 invalid`.
Defaults: 90 minutes, shuffle questions and options on, no rules (CBT); 120 minutes and 70 marks (paper).

### Exam
```json
{"id","course":{"id","code","title"},"semester":{"id","label"},"mode":"CBT","status":"DRAFT","title":"First-semester exam",
 "subtitle":"First-semester exam · 2026/2027 · 168 candidates","candidates":168,
 "durationMinutes":90,"shuffleQuestions":true,"shuffleOptions":true,"instructions":"Answer all of Section A and two of Section B.",
 "bank":{"id","status":"LOCKED","version":2,"label":"Locked for exam"},
 "rules":[{"topicId","topic":"Arrays","type":null,"easy":4,"medium":4,"hard":2,
           "inBank":{"easy":24,"medium":26,"hard":10},"short":{"hard":0},"marks":10}],
 "otherTopics":[{"topicId","topic":"Graphs","approved":5}],
 "theory":{"questions":[{"id","number":120,"text":"Explain how you would reverse…","topic":"Linked lists","marks":15}],"answerCount":2,
           "label":"3 shown, answer 2 (15 marks each)"},
 "totals":{"objective":40,"objectiveMarks":40,"theoryShown":3,"theoryAnswered":2,"theoryMarks":30,"totalMarks":70,"label":"40 per student + 2 of 3 theory · 70 marks"},
 "check":{"ok":true,"problems":[{"code":"too_few","topicId","topic":"Trees","difficulty":"HARD","wanted":10,"available":6,
                                 "message":"The bank has only 6 hard Trees questions; lower the count or add questions."}]},
 "paper":null|{"fileName":"GST201-paper.pdf","size":348211,"uploadedAt","uploadedBy","printAt","printLabel":"Mon 12 Apr · 8:30 am"},
 "totalMarks":70,"scoresDueOn":"2027-04-23",
 "paperVersion":1,"publishedAt","publishedBy":"Kayode Ojo","setBy":"Kayode Ojo",
 "papersDrawn":0,"submissions":0,
 "can":{"edit":true,"publish":true,"unpublish":false,"mark":false,"uploadScores":false}}
```

### `PUT /exam/exams/{id}` (XO-05, XO-05f, XO-05g, XO-05e) → Exam (DRAFT only; else `409 published` "Unpublish the exam first.")
```json
{"title":"First-semester exam","durationMinutes":90,"shuffleQuestions":true,"shuffleOptions":true,"instructions":"…",
 "rules":[{"topicId","type":null,"easy":4,"medium":4,"hard":2}],
 "theory":{"questionIds":["uuid","uuid","uuid"],"answerCount":2},
 "totalMarks":70,"printAt":"2027-04-12T07:30:00Z","scoresDueOn":"2027-04-23"}
```
`400 invalid`: duration 10–360; counts 0–200; a topic at most once per type; at most 200 objective questions; theory questions approved
`THEORY` questions of this bank, at most 10, `answerCount` 1…number shown; paper `totalMarks` 1–100. Saving never fails for too few
questions: `check` reports it (XO-05b) and publishing is refused.

### `GET /exam/exams/{id}/preview?sample=1` (XO-06 "sample paper 1 of 168"; "Draw another" = `sample=2`, …) → Paper (staff view)
The same draw the student with that place in the class list (by matric number) would get; with no class list yet, a sample id. Staff view
adds `correct` option ids, the bank's option order (`bankLabel` "B in the bank") and the marking guide. Before publishing the draw uses
the bank's approved questions now; after, the snapshot. Two samples differ (the test checks it).
```json
{"examId","sample":1,"of":168,"studentLabel":"Sample paper 1 of 168","version":1,"checksum":"sha256…","durationMinutes":90,"totalMarks":70,
 "sections":[{"key":"A","title":"Section A · 40 objective questions","answerAll":true},{"key":"B","title":"Section B · theory: answer 2 of 3","answerCount":2}],
 "questions":[{"questionId","number":7,"section":"A","type":"SINGLE","topic":"Linked lists","difficulty":"EASY","marks":1,"text":"…",
               "options":[{"id":"o3","label":"A","text":"…","correct":false,"bankLabel":"C"}],"markingGuide":null}]}
```

### `POST /exam/exams/{id}/publish` → Exam (`message` "CSC 201 exam published. Schedule its sittings on the exam calendar.")
CBT: the check must pass (`409 too_few_questions` with `problems`), Section A must have at least one question (`409 no_questions`), the bank
must be locked (`409 bank_not_locked` "Lock the CSC 201 bank first, so its questions cannot change before the exam."), every rule's
questions carry the same marks (`409 uneven_marks`). Paper: the question paper uploaded and the print time set (`409 paper_missing`).
Publishing snapshots the questions every draw can use, raises `paperVersion`, emails the lecturer for paper exams
(`exam.scores_due`). Audited `EXAM_PUBLISHED`.
### `POST /exam/exams/{id}/unpublish` → Exam (DRAFT). Only while no paper has been drawn and nothing submitted → else `409 in_use`
"Candidates already have this paper. It cannot change now."
### `DELETE /exam/exams/{id}` → `204` (DRAFT only).

### Question paper (paper exams, XO-05e, XO-05h)
- `POST /exam/exams/{id}/question-paper/upload-link` `{"fileName":"GST201.pdf","size":348211}` → link (PDF, up to 20 MB).
- `PUT /exam/exams/{id}/question-paper` `{"key","fileName"}` → Exam.
- `GET /exam/exams/{id}/question-paper` → `{"url","fileName","expiresAt"}`. Exam officer, admin and the lecturer at any time; centre
  coordinators and invigilators only from `printAt` → before: `403 sealed` "The paper is sealed until Mon 12 Apr · 8:30 am."

---

## 5. Marking (XO-09, LX-01, LX-02, LX-05b; backlog B22)

Objective answers are marked as each submission arrives: `SINGLE` and `TRUE_FALSE` right or wrong; `MULTIPLE` all-or-nothing (exactly
the correct options). An answer left blank scores 0. Theory answers wait for the lecturer, without names: each script has a candidate
code (`C-4471`). Of the theory questions a candidate answered, the best `answerCount` count (answering all three of "answer 2" never
helps or hurts beyond the best two).

### `GET /exam/marking?semesterId=` (XO-09)
```json
{"semester":{"id","label"},"cards":{"examsSat":24,"examsScheduled":24,"objectiveMarkedPercent":100,"objectiveScripts":3811,
   "theoryMarkedPercent":61,"theoryMarked":1240,"theoryTotal":2032,"paperIn":5,"paperTotal":8,"paperLecturersToUpload":3},
 "items":[{"examId","course":{…},"mode":"CBT","modeLabel":"CBT","scripts":167,"objectiveLabel":"167 marked",
           "theoryLabel":"102 of 167 scripts","theoryMarked":204,"theoryTotal":334,"paperLabel":null,
           "status":"MARKING","statusLabel":"After marking"|"Done"|"Upload due 23 Apr","lecturer":"Dr Funmi Bello","canRemind":true}]}
```

### `GET /exam/exams/{id}/marking` (LX-01)
```json
{"exam":{…Exam summary…},"scripts":167,"registered":168,"absent":1,"objective":{"status":"MARKED","average":26.4,"max":40},
 "theory":{"marked":204,"total":334,"perScript":2,
           "questions":[{"questionId","number":41,"title":"Reverse a singly linked list","marks":15,"answered":128,"marked":128,"average":9.8,"label":"Q41 · Reverse a singly linked list (15)"}]},
 "due":"2027-04-23","dueLabel":"Fri 23 Apr","canComplete":false,"namesShown":false}
```
Theory question numbers are their numbers on the paper (Section B follows Section A: Q41–Q43).

### `GET /exam/exams/{id}/marking/questions/{questionId}/next?after={submissionId}` (LX-02 "Next script")
→ `{"script":Script|null,"message":"Every answer to Q42 is marked."}` — the next unmarked answer (after the given one, wrapping round).
### `GET /exam/exams/{id}/marking/questions/{questionId}/scripts/{submissionId}` → Script
```json
{"submissionId","candidate":"C-4471","position":77,"of":112,"label":"Q42 · script 77 of 112","question":{"id","number":42,"text","marks":15,
 "markingGuide":[{"point":"Push opening brackets","marks":3}]},"answer":"…","wordCount":286,
 "mark":{"marks":14,"points":[3,4,3,2,2],"comment":"Good worked example.","markedBy":"Dr Funmi Bello","markedAt"}|null}
```
### `PUT /exam/exams/{id}/marking/questions/{questionId}/scripts/{submissionId}` `{"marks":14,"points":[3,4,3,2,2],"comment":"…"}`
→ `{"script":Script,"next":Script|null}`. `400 invalid`: marks 0…question marks, halves allowed (`9.5`); `points` (optional) one per
guide point, each 0…that point's marks, adding up to `marks`; comment ≤ 1,000 (private to markers). Changing a mark is allowed until
marking is complete. The lecturer, or the ODeL admin.

### `POST /exam/exams/{id}/marking/complete` (LX-01 "Submit scores") → Exam (MARKED)
Every theory answer must be marked (`409 theory_unmarked` "12 answers to Q43 are not marked yet."); a paper exam needs its scores
confirmed (`409 no_scores`). Results become final, the exam officer gets a bell item and an email (`exam.marking_done`). Names show from
now on (`namesShown:true`). Audited `EXAM_MARKING_COMPLETED`. The HOD's approval and the result sheet are B6.

### `POST /exam/exams/{id}/remind` (B22 "Remind the lecturer") → `{"message":"Dr Funmi Bello reminded"}`
CBT: `exam.scripts_ready` again ("reminder"); paper: `exam.scores_due`. At most once an hour (`429 too_soon`). Exam officer or admin.

When the theory scripts are ready (a CBT exam with theory has had no new submission for `ODEL_EXAM_SCRIPTS_READY_AFTER_MINUTES`, 60),
the lecturer is told once (`exam.scripts_ready`, LX-01 email "167 scripts (168 registered, 1 absent), objective answers marked. Mark
Q41–Q43 by Fri 23 Apr").

### `GET /exam/exams/{id}/results?q=&status=` (staff; the lecturer after marking is complete, the exam officer and admin always)
`{"items":[{"studentId","matricNumber","fullName","centre":"Akure","status":"SCORED|ABSENT|INCOMPLETE|AWAITING_THEORY",
"objective":31,"theory":24.5,"score":55.5,"maxScore":70,"source":"CBT|PAPER","final":false}],"counts":{…}}`.
### `GET /exam/exams/{id}/results.csv` → `matric_number,full_name,centre,status,objective,theory,score,max_score`.

---

## 6. Paper exam scores (LX-03, LX-03b, LX-04, LX-04b … LX-04e; backlog B20)

### `GET /exam/exams/{id}/score-sheet.csv` (LX-03 "Download the sheet") → `matric_number,full_name,centre,score` for every registered student
(registration-service's class list for the course and semester), score empty.
### `POST /exam/exams/{id}/scores/upload-link` `{"fileName":"gst201-scores.xlsx","size":20411}` → link (CSV or `.xlsx`, up to 5 MB).
### `POST /exam/exams/{id}/scores/check` → `201` Batch. Either a file `{"key","fileName"}` (LX-03) or typed scores (LX-03b "Check and add")
`{"centreId":null,"rows":[{"matricNumber":"WU/ODL/24/0153","score":58,"absent":false}]}`. Nothing is saved as a result until confirmed.
```json
{"id","source":"FILE|TYPED","fileName","status":"CHECKED|CONFIRMED","maxScore":70,
 "rowsInFile":590,"ready":583,"needFixing":7,"skipped":0,"missingCount":7,
 "rows":[{"row":203,"matricNumber":"WU/ODL/24/0215","fullName":"…","centre":"Akure","score":74,"absent":false,
          "status":"READY|NEEDS_FIXING|SKIPPED","problems":["Score is above 70"]}],
 "missing":[{"studentId","matricNumber","fullName","centre":"Ondo","decision":"ABSENT|INCOMPLETE|SCORE|null","score":null,
             "attendance":null}],
 "message":"583 ready · 7 need fixing · 7 registered students have no score"}
```
Row problems: no student with this matric number; not registered for GST 201 this semester; score not a number, below 0 or above the
maximum ("Score is above 70"); the same matric twice ("Appears twice (rows 388 and 412)"); no score and not marked absent. A score
column may hold `ABS`/`absent` (→ absent). Matric numbers compare ignoring case and spaces. `GET /exam/exams/{id}/scores/batches/{batchId}`
→ Batch (`?status=NEEDS_FIXING`).
### `PUT /exam/exams/{id}/scores/batches/{batchId}/rows/{row}` `{"matricNumber","score":68,"absent":false}` (LX-04d) → Batch.
### `POST /exam/exams/{id}/scores/batches/{batchId}/rows/{row}/skip` → Batch.
### `PUT /exam/exams/{id}/scores/batches/{batchId}/missing/{studentId}` `{"decision":"ABSENT|INCOMPLETE|SCORE","score":null}` (LX-04c) → Batch.
### `POST /exam/exams/{id}/scores/batches/{batchId}/confirm` → `{"added":584,"absent":5,"incomplete":1,"skipped":7,"registered":590,
"message":"584 scores added · 5 absent · 1 incomplete"}` (LX-04e). Rows needing fixing are skipped (their students then count as missing).
Every missing student needs a decision first → `409 missing_undecided` "Choose absent, incomplete or a score for 7 students."
Absent counts as 0; incomplete waits for a score through a change request (B6). A later batch replaces the scores of the students in it.
The lecturer of the course, or the ODeL admin. Audited `EXAM_SCORES_ADDED`.

---

## 7. Internal (`/internal/**`, `X-Internal-Key`, university in `X-Odel-Tenant-Id`) — for cbt-service and B6

### `GET /internal/exam/exams/{id}` and `GET /internal/exam/exams?semesterId=&mode=CBT&status=PUBLISHED`
```json
{"id","courseId","courseCode":"CSC 201","courseTitle":"Data Structures","semesterId","sessionId","mode":"CBT|PAPER",
 "status":"DRAFT|PUBLISHED|MARKING|MARKED","durationMinutes":90,"totalMarks":70,"objectiveCount":40,"theoryShown":3,"theoryAnswerCount":2,
 "questionCount":43,"paperVersion":1,"publishedAt","title":"First-semester exam","printAt":null}
```
The list answers `{"items":[…]}`. Eligibility (registered for the course in the semester, fee paid) is checked by cbt-service from
`courseId` + `semesterId` with registration- and payment-service.

### `POST /internal/exam/papers` — the candidate's paper (generate or fetch)
`{"examId","studentId","attemptId":"uuid|null","variant":0}` → `200`
```json
{"paperId","examId","studentId","variant":0,"version":1,"checksum":"sha256 hex of the questions JSON","durationMinutes":90,"totalMarks":70,
 "sections":[{"key":"A","title":"Section A · 40 objective questions","answerAll":true},{"key":"B","title":"Section B · theory: answer 2 of 3","answerCount":2}],
 "questions":[{"questionId","number":1,"section":"A","type":"SINGLE|MULTIPLE|TRUE_FALSE|THEORY","marks":1,"text":"…",
               "options":[{"id":"o3","label":"A","text":"…"}],"choose":1}]}
```
No answers, no topics, no marking guide. Options are in this candidate's order; `label` is the letter shown, `id` is what answers carry.
`choose`: 1 for single and true/false, the number of correct options for multiple ("Choose 2"), null for theory. The same
exam + student + variant always gives the same paper (stored on first draw, unique in the database, safe under concurrent calls).
`variant` (default 0): cbt-service passes 1, 2… for a make-up sitting so the make-up candidate gets a fresh draw. Refused: exam not
published → `409 not_published`; a paper exam → `409 not_cbt`; unknown exam → `404`.

### `POST /internal/exam/submissions` — final answers for marking, idempotent by `attemptId`
```json
{"attemptId","examId","studentId","paperId","submittedAt":"…","late":false,"reason":"SUBMITTED|TIME_UP|ENDED_BY_INVIGILATOR|LATE_SYNC",
 "answers":[{"questionId","optionIds":["o3"],"text":null}]}
```
→ `200 {"submissionId","attemptId","status":"MARKED|AWAITING_THEORY","objectiveScore":31,"objectiveMax":40,"theoryAnswered":2,
"duplicate":false,"revised":false,"answers":42}`.
- The same `attemptId` with the same answers → the stored result, `duplicate:true`, nothing changes.
- The same `attemptId` with different answers (a late batch cbt-service accepted, CO-06b) → answers replaced and marked again,
  `revised:true`; refused once any theory answer of that script is marked (`409 marking_started`).
- Another `attemptId` for a student who already submitted this exam → `409 already_submitted`.
- `paperId` must be this student's paper for this exam (`400 wrong_paper`); answers to questions not on the paper are ignored and
  counted in `ignored`; an option id not in the question → that answer counts as wrong.
- A student booked `ABSENT` (below) who then submits (make-up) gets her result as normal.

### `POST /internal/exam/absences` `{"examId","studentIds":["uuid"]}` → `{"marked":1,"skipped":0}` (optional; cbt-service when a sitting
ends: no-shows). A student with a submission is skipped. Shows as `ABSENT` in results until a submission arrives.

### `GET /internal/exam/results?courseId=&semesterId=` and `GET /internal/exam/students/{studentId}/results?semesterId=` (B6)
`{"items":[{"examId","courseId","courseCode","semesterId","studentId","matricNumber","status":"SCORED|ABSENT|INCOMPLETE|AWAITING_THEORY",
"score":55.5,"maxScore":70,"source":"CBT|PAPER","final":true,"updatedAt"}]}`.

---

## 8. Dev only (profile `dev`) — stand-ins for cbt-service

`POST /api/v1/dev/exam/papers`, `POST /api/v1/dev/exam/submissions`, `POST /api/v1/dev/exam/absences`: the internal calls above, through the
gateway, for the journey test and the load test (no session; the university from the host). `POST /api/v1/dev/exam/jobs/run` runs the
"scripts ready" job now (`{"after":0}` ignores the quiet time).

## Messages (notification changelog `012-exam-templates.sql`; email + bell, push for none: these go to staff)

| Key | To | When |
|---|---|---|
| `exam.question_returned` | the question's author | a reviewer returns a question with a comment |
| `exam.scripts_ready` | the course lecturer | theory scripts ready (job) and on Remind |
| `exam.scores_due` | the course lecturer | a paper exam is published, and on Remind |
| `exam.marking_done` | the course's exam officer (else the ODeL admins) | marking complete |

## Audit actions
`EXAM_BANK_CREATED`, `EXAM_BANK_SETTINGS_CHANGED`, `EXAM_BANK_LOCKED`, `EXAM_BANK_UNLOCKED`, `EXAM_QUESTION_ADDED|CHANGED|RETIRED`,
`EXAM_QUESTION_APPROVED`, `EXAM_QUESTION_RETURNED`, `EXAM_QUESTIONS_APPROVED` (bulk), `EXAM_QUESTIONS_IMPORTED`, `EXAM_CREATED`, `EXAM_CHANGED`,
`EXAM_PUBLISHED`, `EXAM_UNPUBLISHED`, `EXAM_PAPER_UPLOADED`, `EXAM_THEORY_MARKED` (first mark of each script only), `EXAM_SCORES_ADDED`,
`EXAM_MARKING_COMPLETED`, `EXAM_LECTURER_REMINDED`.

## Environment
| Variable | Default | What |
|---|---|---|
| `EXAM_PORT` | 9310 | |
| `ODEL_REGISTRATION_URL` | `http://127.0.0.1:9307` | class lists (candidates, score sheet, paper scores) |
| `ODEL_EXAM_SCRIPTS_READY_AFTER_MINUTES` | 60 | quiet time after the last submission before the lecturer is told |
| `ODEL_EXAM_JOBS` | true | the scripts-ready job |
