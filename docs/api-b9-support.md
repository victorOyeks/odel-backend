# API contract · B9 Support and community (support-service, and small changes in notification-, centre- and academic-service)

Nobody gets stuck alone. A student (or a staff member) searches the help centre, and when the answer is not there raises a **ticket**
that goes to her centre coordinator first, then the ODeL office, then the platform team (the provider). Each level has **48 hours**;
when they run out the ticket moves up on its own and everyone involved is told. The answer comes back down to her; she confirms it is
fixed and closes it, or reopens it within 7 days. Every course offering has a **forum** (threads, replies, pinned and locked threads,
reports and a moderation queue run by the lecturer and the facilitators). A **facilitator** sees his group's inactive students and
messages them in one click (centre-service sends the message; reporting-service says who is inactive). Everyone chooses which
**emails** they get (the bell always works; security and payment emails always go out), and the ODeL admin edits the **message
templates** with a preview.

Design: phase D9 (staff TQ-01 … TQ-07, SH-01 … SH-03, FQ-01, FQ-02, FM-00 … FM-04, FG-01 … FG-03, NT-01, NT-02; student H-01 … H-08b,
E-49 … E-57, F-01 … F-04, N-01). Backlog D9 B4, B7, B9, B11, B13, B14, B19, C26 (see "Decisions" for each). Spec M11 (FR-11.1 … FR-11.4),
US-13, US-22. Owner decisions apply: email and the in-app bell only (no SMS, no WhatsApp: the design's SMS and WhatsApp channels,
quiet hours and the WhatsApp opt-in are not built); web only; university management (`MANAGEMENT`) is read-only everywhere
(`403 read_only`); lists are paginated with live search.

Same conventions as `docs/api-b0.md`: paths start with `/api/v1`, `X-Odel-Host` on every call, CSRF header on every non-GET, errors
`{"error","message","fields"}`, lists `{"items","page","size","total"}` (page size at most 100), instants ISO-8601 UTC with a label
beside every instant people see ("Mon 15 Feb · 10:12 am", Africa/Lagos). Ids from another university → `404`. Null fields are left out.

## Service and routes

| Service | Port | Schema | Gateway prefixes / what changes |
|---|---|---|---|
| `support-service` (new) | 9317 | `support` | `/api/v1/support/**`, `/api/v1/dev/support/**` (dev profile only), `/api-docs/support` |
| `notification-service` | 9303 | `notification` | new `/api/v1/notifications/preferences`, `/api/v1/notifications/templates/**` (already routed by `/api/v1/notifications/**`); changelogs `017-support-templates.sql`, `018-preferences.sql`; the preference check before every email |
| `centre-service` | 9313 | `centre` | new internal `POST /internal/centre/centres/{centreId}/messages`, `GET /internal/centre/messages/{id}` (the facilitator's message, sent exactly as a coordinator's) |
| `academic-service` | 9304 | `academic` | `/internal/academic/teaching` also lists `facilitators:[{"userId","centreId"}]` (which centre each facilitator has) |

## Words

- **Level**: `COORDINATOR` (the student's centre coordinator, "Centre"), `ODEL_OFFICE` (the ODeL admins, "ODeL office"), `PROVIDER`
  (the platform team on the provider console, "Platform team").
- **Routing**: a student's ticket starts at her centre's coordinator (academic-service staffing, this session). A centre with no
  coordinator → straight to the ODeL office (the history says why). A staff member's ticket starts at the ODeL office; an ODeL admin's
  at the platform team.
- **Status**: `OPEN` (with someone at its level), `WAITING` (staff asked the person a question: the clock is paused), `RESOLVED`
  (staff marked it fixed: the person confirms or reopens), `CLOSED`.
- **Clock**: each level has 48 hours from the moment the ticket reaches it (`dueAt`). Paused while `WAITING` (the paused time is added
  back when the person answers). A job every 5 minutes reads the overdue tickets in one query per run and moves each one up a level
  (`ESCALATED_AUTOMATICALLY`), telling the person, the level it left and the level it reached. Six hours before the end the current
  level is reminded once. At the platform team there is no higher level: the ticket stays, shown overdue. A `RESOLVED` ticket nobody
  confirms closes on its own after 7 days, and so does a `WAITING` one nobody answers.
- **Reopen**: the person may reopen a `RESOLVED` ticket, or a `CLOSED` one up to 7 days after it closed. It goes back to the level
  that marked it fixed, with a new 48-hour clock. After 7 days → `409 reopen_too_late`.
- **Internal note**: a staff-only message (coordinator, ODeL office, platform team). The person who raised the ticket never sees notes.
- **Ticket number**: `TK-1001`, `TK-1002` … per university, in the order raised.
- **Categories** (a fixed list; FQ-03 "Ticket categories" is not built): `ACCOUNT` Signing in and my account · `PAYMENTS` Fees and
  payments · `REGISTRATION` Course registration · `CONTENT` Videos and course materials · `LIVE_CLASSES` Live classes · `EXAMS` Exams
  and CBT · `RESULTS` Results · `TECHNICAL` The app is not working · `OTHER` Something else.
- **Forum**: one per course offering (a course in a semester), made the first time anyone opens it. **Members**: students registered
  for the course that semester (registration-service). **Moderators**: the course's lecturer and its facilitators this session
  (academic-service staffing), and the ODeL admin. The ODeL director and management read. Anyone else → `403 not_in_course`.
- **Facilitator group**: a course × a centre, from academic staffing (one facilitator per course per centre). Its students: those
  registered for the course this semester whose centre is that centre. **Inactive**: no activity in 14 days (reporting-service's
  nightly rule, the same one the coordinator sees).
- **Notification categories** (what a person can switch): see section 6.

## Who may call

| Who | What |
|---|---|
| `STUDENT` | the help centre; her tickets; forums of courses she is registered for; her notification settings |
| any staff role | the help centre (staff articles); raise and follow their own tickets (SH-01 … SH-03); their notification settings |
| `CENTRE_COORDINATOR` | tickets of her centres: acts at `COORDINATOR` level (reply, note, ask, escalate, resolve, assign); at higher levels reads and adds notes ("Add what you know", TQ-02c) |
| `ODEL_ADMIN` | every ticket of the university; acts at `COORDINATOR` and `ODEL_OFFICE`; help articles of the university; forum moderation everywhere; conduct reports (FM-04); message templates |
| `ODEL_DIRECTOR`, `MANAGEMENT` | read every ticket, forum and template; any write → `403 read_only` |
| `LECTURER`, `FACILITATOR` | moderate the forums of courses they teach or facilitate |
| `FACILITATOR` | their groups (FG-01 … FG-03) |
| `SUPER_ADMIN`, `PLATFORM_SUPPORT` (console) | tickets at `PROVIDER` level of every university; platform-wide help articles |

---

## 1. Help centre (H-01 … H-03, FQ-01, FQ-02, SH-01)

### `GET /support/help/articles?q=&category=&record=false&page=0&size=20` (anyone signed in)
Published articles for the caller (students: `STUDENTS` and `EVERYONE`; staff: `STAFF` and `EVERYONE`), the university's and the
platform-wide ones. `q` searches title, text and search words with Postgres full-text search (English stemming), best match first;
without `q`, newest first.
```json
{"items":[{"id","title":"Videos will not play","summary":"First 160 characters…","category":"CONTENT","categoryLabel":"Videos and course materials",
  "scope":"UNIVERSITY|PLATFORM","updatedAt","updatedLabel":"Mon 8 Feb"}],
 "page":0,"size":20,"total":1,"noAnswer":false}
```
`noAnswer:true` means the search found nothing; the screen offers "Raise a ticket" (H-04). Live search calls this as she types; the web
sends `record=true` once, when she presses Enter or leaves the box, so only finished searches with no result are counted for the editors
("Searches with no answer"), not every prefix she typed.

### `GET /support/help/articles/{id}` → `{"id","title","body","category","categoryLabel","audience","scope","updatedAt","updatedLabel","helpful":{"yes":12,"no":1},"myVote":true|false|null}`
### `POST /support/help/articles/{id}/helpful` `{"helpful":true}` → `{"helpful":{"yes","no"},"myVote":true,"message":"Thanks for telling us."}` (one vote per person; voting again changes it)

### Editors (FQ-01, FQ-02, FQ-02b; backlog B9): the ODeL admin for the university's articles, the platform team (console) for platform-wide ones
- `GET /support/help/manage/articles?status=DRAFT|PUBLISHED|UNPUBLISHED&q=&page=&size=` → items as above plus `"status"`, `"audience"`,
  `"helpful":{"yes","no"}`, `"updatedBy"`. The director and management read (`403 read_only` on writes).
- `POST /support/help/manage/articles` `{"title","body","category","audience":"STUDENTS|STAFF|EVERYONE","searchWords":"video play buffering","publish":false}`
  → `201` article (`DRAFT`, or `PUBLISHED` with `publish:true`). Title 3–150, body 10–20,000 characters.
- `PUT /support/help/manage/articles/{id}` (same body; `publish` ignored) → article.
- `POST /support/help/manage/articles/{id}/publish` · `…/unpublish` → article. `DELETE /support/help/manage/articles/{id}` → `204`.
- `GET /support/help/manage/no-answer?page=&size=` → `{"items":[{"query":"scholarship form","searches":23,"lastAt"}]}` ("Write an article"
  opens FQ-02b with `searchWords` filled in).
Audited `HELP_ARTICLE_CREATED`, `…_CHANGED`, `…_PUBLISHED`, `…_UNPUBLISHED`, `…_DELETED`.

## 2. Tickets: the person who raised it (H-04 … H-08b, E-49 … E-57, SH-02, SH-03)

### `GET /support/categories` → `{"items":[{"code":"CONTENT","label":"Videos and course materials"}]}`

### `POST /support/attachments/upload-link` `{"fileName":"screen.png","size":120000}` → `{"key","uploadUrl","method":"PUT","headers":{"Content-Type":"image/png"},"expiresAt"}`
PDF, JPG or PNG, at most 5 MB (`400 invalid` with `fields`). The browser PUTs the file to `uploadUrl`, then names `key` in a message.
At most 3 attachments per message: `"attachments":[{"key","fileName"}]` (a key not uploaded → `400 upload_missing`).

### `POST /support/my/tickets` (H-04, SH-02)
`{"category":"CONTENT","subject":"Videos will not play since the update","body":"…","courseId":null,"attachments":[]}` → `201` Ticket
(the person's view), with `"message":"Ticket TK-1001 sent to Mrs Bisi Ade at Akure Study Centre"` (or "…sent to the ODeL office. Akure
Study Centre has no coordinator yet."). Subject 5–150, body 10–5,000 characters; `courseId` must be a course of this university.
The person gets `support.ticket_received`; the level it reached gets `support.ticket_new`.

### `GET /support/my/tickets?status=OPEN|CLOSED&page=&size=` (H-06, SH-01 "My tickets")
`OPEN` = everything not closed. → `{"items":[TicketRow],"page","size","total","counts":{"open":1,"closed":1}}`

### `GET /support/my/tickets/{id}` (H-07, H-06b) → Ticket without internal notes; `history` shows level and status changes only.

### `POST /support/my/tickets/{id}/messages` `{"body","attachments":[]}` → Ticket. An answer to a question (`WAITING`) restarts the clock
(`OPEN`). On a `RESOLVED` ticket use reopen; on a `CLOSED` one → `409 ticket_closed`.

### `POST /support/my/tickets/{id}/close` `{"rating":5,"comment":"Quick and clear"}` (H-08 "Yes, it is fixed", H-08b rating)
Rating optional, 1–5 (`1` Very poor, `2` Poor, `3` OK, `4` Good, `5` Very good). → Ticket `CLOSED`, `"message":"Ticket closed · thank you"`.

### `POST /support/my/tickets/{id}/reopen` `{"body":"Updated to 1.4.3. The video starts but has no sound."}` (E-52)
From `RESOLVED`, or `CLOSED` up to 7 days after closing → Ticket `OPEN` at the level that marked it fixed, a new 48-hour clock; that
level gets `support.ticket_reopened`. Later → `409 reopen_too_late` "This ticket closed more than 7 days ago. Raise a new ticket and
mention TK-1001."

### Shapes
```json
TicketRow {"id","number":"TK-1001","subject","category","categoryLabel","level":"COORDINATOR","levelLabel":"Centre",
  "status":"OPEN","statusLabel":"Open|Waiting for your answer|Waiting for the student|Fixed · waiting for the student|Closed|Sent back|Reopened",
  "raisedBy":{"name":"Adeola Okafor","role":"Student","matricNumber":"WU/ODL/24/0153"},"centre":{"id","name"},"course":{"id","code"},
  "assignedTo":{"id","name"},"university":{"id","name"},
  "clock":{"dueAt","hoursLeft":41,"overdue":false,"paused":false,"label":"41 h left|Overdue 1 h|Paused · waiting for the student"},
  "createdAt","createdLabel","updatedAt","updatedLabel"}
Ticket = TicketRow + {"messages":[{"id","kind":"MESSAGE|NOTE","author":{"name","role":"Centre coordinator · Akure Study Centre"},"mine":false,
    "body","attachments":[{"id","fileName","size"}],"at","atLabel"}],
  "history":[{"action":"RAISED|ESCALATED|ESCALATED_AUTOMATICALLY|SENT_BACK|ASKED|ANSWERED|RESOLVED|CLOSED|CLOSED_AUTOMATICALLY|REOPENED|ASSIGNED|CATEGORY_CHANGED",
    "label":"Moved up to the ODeL office","by":"Mrs Bisi Ade","note"|null,"at","atLabel"}],
  "who":"With Mrs Bisi Ade at Akure Study Centre","rating":5,"ratingLabel":"Very good","ratingComment",
  "reopenUntil","can":{"reply","note","ask","escalate","sendBack","resolve","assign","changeCategory","close","reopen"}}
```

### `GET /support/attachments/{id}` → `{"url","fileName"}` (a 5-minute link; only someone who may read the ticket; notes' files staff only)

## 3. Tickets: staff (TQ-01 … TQ-07; backlog B4, B7)

### `GET /support/tickets?level=&status=&centreId=&category=&q=&mine=false&overdue=false&page=0&size=25` (TQ-01 centre, TQ-03 ODeL office)
`level` defaults to the caller's (a coordinator `COORDINATOR`, the ODeL office `ODEL_OFFICE`); `ALL` for every level. A coordinator only
ever gets her centres' tickets (`centreId` of another centre → `403 not_your_centre`). `status`: `ACTIVE` (default: open, waiting,
resolved), `OPEN`, `WAITING`, `RESOLVED`, `CLOSED`, `ALL`. `q` searches number, subject and the person's name. Oldest clock first.
→ `{"items":[TicketRow],"page","size","total","counts":{"open","waiting","resolved","closed","overdue","mine"}}` (counts for the same
level and centres, whatever the status chip).

### `GET /support/tickets/{id}` (TQ-02, TQ-02c, TQ-04) → Ticket with notes and the full history.

### Actions (each → Ticket)
- `POST /support/tickets/{id}/messages` `{"body","internal":false,"askRaiser":false,"attachments":[]}`: a reply to the person
  (`support.ticket_reply`), an internal note (`internal:true`, no one is told), or a question that pauses the clock (`askRaiser:true`
  → `WAITING`, `support.ticket_question`, "Reply by Tue 23 Feb, or the ticket closes on its own"). A coordinator may add a note at any
  level of her centre's ticket; everything else only at her level.
- `POST /support/tickets/{id}/escalate` `{"note":"…"}` (TQ-02 "Move up", TQ-04b): `COORDINATOR → ODEL_OFFICE → PROVIDER`, a new 48-hour
  clock; the note is kept as an internal note. The person gets `support.ticket_moved`, the next level `support.ticket_new`.
- `POST /support/tickets/{id}/send-back` `{"note":"…","tellRaiser":true}` (TQ-04c): `ODEL_OFFICE → COORDINATOR` (`409 no_coordinator`
  when the centre has none). The coordinator gets `support.ticket_sent_back` with the note.
- `POST /support/tickets/{id}/resolve` `{"body":"Found it: …"}` (TQ-06b): the answer goes to the person as a message, status `RESOLVED`,
  `support.ticket_resolved` ("Is it working now?").
- `PUT /support/tickets/{id}/assignee` `{"userId":"…"|null}` (B4 "Assigned to"; `null` clears).
- `PUT /support/tickets/{id}/category` `{"category":"PAYMENTS"}` (B4).
Wrong level → `409 not_your_level` "This ticket is with the ODeL office now. You can still add a note." Closed → `409 ticket_closed`.
Director / management → `403 read_only`.

### Platform team (TQ-05, TQ-06, TQ-06b, TQ-06c, TQ-07) — `SUPER_ADMIN`, `PLATFORM_SUPPORT` on the console
- `GET /support/platform/tickets?status=&q=&page=&size=` → tickets at `PROVIDER` level of every university (TicketRow with `university`);
  `counts` as above.
- `GET /support/platform/tickets/{id}`; `POST /support/platform/tickets/{id}/messages`, `…/send-back` (`PROVIDER → ODEL_OFFICE`, TQ-06c),
  `…/resolve`, `PUT …/assignee`; `GET /support/platform/attachments/{id}`. A ticket not at the platform team → `409 not_your_level`.
  Linking tickets (TQ-06 "Linked tickets") is not built.

Audited (`app.audit_log`, in the ticket's university): `TICKET_RAISED`, `TICKET_ESCALATED`, `TICKET_ESCALATED_AUTOMATICALLY`,
`TICKET_SENT_BACK`, `TICKET_RESOLVED`, `TICKET_CLOSED`, `TICKET_REOPENED`, `TICKET_ASSIGNED`, `TICKET_CATEGORY_CHANGED`.

## 4. Forums (F-01 … F-04, E-54, E-55, FM-00 … FM-04; backlog B13, B14)

### `GET /support/forums?q=&page=&size=` (F-01 course switcher, FM-00 "Switch course")
Students: forums of the courses she is registered for this semester. Lecturers and facilitators: the courses they teach this session.
ODeL admin, director, management: every course of the current semester. → `{"items":[Forum]}`
`Forum {"id","course":{"id","code","title"},"semester":{"id","label"},"myRole":"MEMBER|MODERATOR|READER","counts":{"threads","unanswered","reported","pinned"}}`
(`reported` only for moderators).

### `GET /support/forums/courses/{courseId}?semesterId=` → Forum (made on first open; default semester: the current one with the course's semester number). `GET /support/forums/{id}` → Forum.

### Threads
- `GET /support/forums/{id}/threads?filter=ALL|UNANSWERED|PINNED|MINE|REPORTED&q=&page=&size=` → pinned first, then newest activity:
  `{"items":[{"id","title","author":{"name","role":"Student|Lecturer|Facilitator|ODeL office"},"week":5|null,"replies":2,"pinned","locked",
  "hidden"(moderators only),"lastReplyAt","lastReplyLabel","createdAt"}]}`. `REPORTED` is for moderators.
- `POST /support/forums/{id}/threads` `{"title","body","week":null,"pinned":false,"locked":false}` → `201` Thread. Title 5–200, body
  1–10,000. `pinned`/`locked` only for moderators ("Pin as the forum rules", FM-00b). The author follows the thread.
- `GET /support/forums/threads/{threadId}?page=&size=` → `{"thread":{…as above, "following":true},"posts":[{"id","body","author":{…},
  "mine","opening":true,"hidden"(moderators only),"reportedByMe","at","atLabel"}],"page","size","total"}`. Hidden posts are left out for
  students (a hidden opening post hides the thread: `404`).
- `POST /support/forums/threads/{threadId}/posts` `{"body"}` → `201` Post; followers (not the writer) get `forum.reply` (the bell and
  email link is `/forum/threads/{threadId}` on the person's portal). Locked → `409 thread_locked` "This thread is locked. Start a new
  thread to ask something else." (moderators may still post).
- `POST /support/forums/threads/{threadId}/follow` → `{"following":true,"message":"Following · we will tell you about new replies"}`;
  `DELETE …/follow` → `{"following":false}`.
- `PUT /support/forums/threads/{threadId}` `{"pinned":true,"locked":false}` (moderators) → Thread.

### Reports and moderation
- `POST /support/forums/posts/{postId}/report` `{"reason":"Shares assignment answers"}` (F-04) → `{"message":"Thanks. A moderator will look
  at it."}` (again by the same person: the same answer; one's own post → `409 own_post`). The forum's lecturer and facilitators get
  `forum.post_reported` (bell).
- `GET /support/forums/{id}/reports?status=OPEN|DONE&page=&size=` (FM-01) → `{"items":[{"post":{…},"thread":{"id","title"},"reports":2,
  "reasons":["…"],"firstReportedAt","status":"OPEN|HIDDEN|DISMISSED|WARNED"}]}`.
- `POST /support/forums/posts/{postId}/hide` `{"reason":"Shares assignment answers"}` (FM-02) → Post (`hidden:true`); the author gets
  `forum.post_hidden` (bell); open reports on it are closed.
- `POST /support/forums/posts/{postId}/restore` → Post. `POST …/dismiss` (reports were wrong) → `204`.
- `POST /support/forums/posts/{postId}/warn` `{"message":"…"}` → `204`; the author gets `forum.warning` (email and bell).
- `GET /support/forums/conduct?page=&size=` (FM-04, ODeL admin; director and management read) → hides and warnings of the last 30 days:
  `{"items":[{"student":{"userId","name"},"course":{"code"},"post":{"id","excerpt"},"action":"HIDDEN|WARNED","by","at","timesThisMonth":2}]}`.
A student → `403 forbidden`; staff who do not moderate this forum → `403 not_moderator`.
Audited `FORUM_POST_HIDDEN`, `FORUM_POST_RESTORED`, `FORUM_AUTHOR_WARNED`, `FORUM_THREAD_PINNED`, `FORUM_THREAD_LOCKED`.

## 5. Facilitator groups (FG-01 … FG-03b; US-13; backlog B11)

- `GET /support/groups` (FG-01) → `{"items":[{"course":{"id","code","title"},"centre":{"id","name"},"students":38,"inactive":5,
  "activityAvailable":true}],"computedAt"}`. A facilitator: his groups this session. The ODeL admin, director and management: every group.
- `GET /support/groups/{courseId}/centres/{centreId}/students?activity=INACTIVE|ACTIVE&q=&page=&size=` (FG-01b all, FG-02 inactive, FG-02b
  "Nobody inactive" when `counts.inactive` is 0) → `{"items":[{"studentId","matricNumber","fullName","lastActiveAt","lastActiveLabel":"16 days ago|Never",
  "inactive":true,"daysInactive":16}],"page","size","total","counts":{"all":38,"inactive":5},"activityAvailable":true,"computedAt"}`.
  Not his group → `403 not_your_group`. `emptyMessage` carries FG-02b's line ("Nobody in CSC 201 · Ondo has been inactive for 14 days.")
  or "Activity is being worked out. Try again soon." when reporting-service cannot be read (`activityAvailable:false`).
- `POST /support/groups/{courseId}/centres/{centreId}/messages` (FG-03, one click) `{"to":"INACTIVE|ALL|SELECTED","studentIds":[],"subject","body"}`
  → `201` the message as centre-service returns it (`docs/api-b7-centres.md` section 8: `audience`, `count`, `delivery`,
  `"message":"Message sent to 5 students"`) plus `"groupMessageId"`, email and bell (`centre.message`), signed "Mr Dele Ojo ·
  Facilitator". Nobody inactive → `409 no_recipient`; activity not known yet and `to:"INACTIVE"` → `409 activity_unavailable`; a ticked
  student outside the group → `403 not_your_group`. Management → `403 read_only`. The message also shows in the coordinator's centre messages.
- `GET /support/groups/messages?page=&size=` (FG-04 sent messages) → `{"items":[{"id","course":{"code"},"centre":{"name"},"subject","audience",
  "count","sentAt","sentLabel"}]}`; `GET /support/groups/messages/{id}` (FG-03b) → centre-service's message with each recipient's delivery.

## 6. Notification settings (notification-service · N-01)

### `GET /notifications/preferences` (anyone signed in) →
```json
{"items":[{"category":"FORUM","label":"Forum replies","description":"Replies in threads you follow","inApp":true,"email":true,"canTurnOffEmail":true}],
 "note":"The bell always shows every message. Sign-in, security and payment emails always come."}
```
Categories (template keys they cover): `LIVE_CLASSES` Live classes (`live.*`) · `DEADLINES` Deadlines and assessments (`assessment.*`)
· `ANNOUNCEMENTS` Announcements and centre sessions (`content.*`, `centre.session_*`) · `FORUM` Forum replies (`forum.*`) · `SUPPORT`
Support tickets (`support.*`) · `RESULTS` Results, registration and exams (`results.*`, `registration.*`, `exam.*`, `cbt.*`) ·
`MESSAGES` Messages from your centre and facilitator (`centre.message`, `centre.change_*`) · `PAYMENTS` Payments (`payment.*`, always
on) · `ACCOUNT` Sign-in and security (`student.*`, `staff.*`, `console.*` and anything not listed, always on).

### `PUT /notifications/preferences` `{"category":"FORUM","email":false}` → the list, `"message":"Forum reply emails are off"`.
`PAYMENTS` or `ACCOUNT` → `409 cannot_turn_off` "Payment emails always come: they are your receipts." / "Sign-in and security emails
always come, so you know if someone else tries to use your account." Unknown category → `400 invalid`.

### The check
Before any email, notification-service looks up the person's choice (one query for a whole batch). Turned off → the email is recorded
`SKIPPED` with "Not sent: turned off in notification settings" (the delivery report says so) and the bell item is made as always.
Messages to someone with no account (`userId` null) always go.

## 7. Message templates (notification-service · NT-01, NT-02 …; backlog B16)

Email and bell (`IN_APP`) templates only (push templates exist but are not edited here; no SMS or WhatsApp). The ODeL admin edits
the university's copy; the platform default stays underneath. Director and management read (`403 read_only` on writes).

- `GET /notifications/templates?q=&category=&page=&size=` (NT-01) → `{"items":[{"key":"forum.reply","name":"Forum reply","category":"FORUM",
  "categoryLabel":"Forum replies","channels":["EMAIL","IN_APP"],"customised":false,"updatedAt"}]}` (sorted by key, so each area's
messages sit together; `category` filters to one settings category).
- `GET /notifications/templates/{key}` (NT-02) → `{"key","name","category","channels":[{"channel":"EMAIL","subject","body","defaultSubject",
  "defaultBody","customised":true,"updatedAt"}],"placeholders":["name","ticket","subject","url","universityName"]}`.
- `PUT /notifications/templates/{key}/{channel}` `{"subject","body"}` → the template. A placeholder the default does not have →
  `400 unknown_placeholder` with `fields.body` "{{matric}} is not available in this message. Use one of: {{name}}, {{ticket}} …".
  Subject up to 300 (an email needs one), body 1–10,000. Audited `TEMPLATE_CHANGED`.
- `POST /notifications/templates/{key}/{channel}/preview` `{"subject","body"}` → `{"subject","body"}` filled with sample data (e.g.
  `{{name}}` → "Adeola", `{{ticket}}` → "TK-2047"); same placeholder check.
- `DELETE /notifications/templates/{key}/{channel}` (reset to default) → the template. Audited `TEMPLATE_RESET`.

## 8. Internal (`/internal/**`, `X-Internal-Key`, university in `X-Odel-Tenant-Id`)

### centre-service provides (new; the facilitator's message is a centre message, one place for messages and their delivery)
- `POST /internal/centre/centres/{centreId}/messages` `{"studentIds":["…"],"subject","body","sender":{"userId","name","role":"FACILITATOR"}}`
  → `201` Message (as `POST /centre/centres/{id}/messages`, the same checks: every student must be of that centre).
- `GET /internal/centre/messages/{id}` → Message with `recipients` (as `GET /centre/messages/{id}`).

### academic-service (changed, additive)
- `GET /internal/academic/teaching` items also carry `"facilitators":[{"userId","centreId"}]` next to `facilitatorIds`.

### support-service reads
academic `/internal/academic/semesters`, `/reference`, `/coordinators`, `/teaching`, `/courses?ids=`; student `/internal/students/by-user/{userId}`;
registration `/internal/registration/students/{id}/courses?semesterId=`, `/internal/registration/courses/{courseId}/students?semesterId=`;
reporting `/internal/reporting/activity/students?centreId=`; centre (above); identity `/internal/users/{id}`, `/internal/staff?role=`;
tenant `/internal/tenants/{id}`; notification `/internal/messages/bulk`.

## 9. Dev only (profile `dev`)
- `POST /dev/support/tickets/{id}/age` `{"hours":47}` moves the ticket's clock (and its time at the level) back by that many hours.
- `POST /dev/support/sla/run` → `{"escalated":1,"warned":0,"closed":0}`: the job now, instead of waiting up to 5 minutes.
- `POST /dev/support/tickets/{id}/closed-days-ago` `{"days":8}` moves a closed ticket's closing time back (to try reopening too late).

## Messages (notification changelog `017-support-templates.sql`; email and bell)

| Key | To | When |
|---|---|---|
| `support.ticket_received` | the person | a ticket raised (number, who answers first) |
| `support.ticket_new` | the level it reached | raised, moved up (by hand or by the clock), reopened at another level |
| `support.ticket_reply` | the person | a staff reply |
| `support.ticket_question` | the person | staff asked a question; the clock waits ("Reply by …") |
| `support.ticket_moved` | the person | moved up or sent back (where it is now) |
| `support.ticket_sent_back` | the level below | sent back down, with the note |
| `support.ticket_overdue` | the person, the level it left, the level it reached | the 48 hours ran out and it moved up on its own |
| `support.ticket_due_soon` | the current level | 6 hours left |
| `support.ticket_resolved` | the person | marked fixed: "Is it working now?" |
| `support.ticket_reopened` | the level that marked it fixed | reopened |
| `support.ticket_answered` | the current level | the person replied |
| `forum.reply` | followers of a thread | a new reply |
| `forum.post_hidden` | the author | a moderator hid the post (bell only) |
| `forum.warning` | the author | a moderator's warning |
| `forum.post_reported` | the forum's lecturer and facilitators | a post reported (bell only) |

## Environment

| Variable | Default | Meaning |
|---|---|---|
| `SUPPORT_PORT` | `9317` | |
| `ODEL_SUPPORT_SLA_HOURS` | `48` | hours per level |
| `ODEL_SUPPORT_REMIND_HOURS` | `6` | reminder before the end |
| `ODEL_SUPPORT_REOPEN_DAYS` | `7` | reopen window; also the auto-close of unanswered and unconfirmed tickets |
| `ODEL_SUPPORT_JOB_INTERVAL` | `PT5M` | how often the clock job runs |
| `ODEL_REGISTRATION_URL`, `ODEL_REPORTING_URL`, `ODEL_CENTRE_URL` | `:9307`, `:9314`, `:9313` | |

## What the web needs (screens → endpoints)

| Screen | Endpoints |
|---|---|
| H-01 Help centre, H-02 search, H-03 article, E-49 no answer | `GET /support/help/articles?q=` (search as she types, 300 ms debounce; `noAnswer` → "Raise a ticket"), `GET …/{id}`, `POST …/{id}/helpful`; "My tickets" card `GET /support/my/tickets?status=OPEN&size=3` |
| H-04 Raise a ticket, SH-02 | `GET /support/categories`, course list from registration (`/registration/me`), `POST /support/attachments/upload-link` then PUT, `POST /support/my/tickets` (toast = `message`) |
| H-05 Ticket sent, E-50 | the response of `POST /support/my/tickets` (`who`, `clock`) |
| H-06 My tickets, H-06b closed ticket, SH-01 | `GET /support/my/tickets?status=OPEN|CLOSED`, `GET /support/my/tickets/{id}` |
| H-07 conversation, E-51 question, E-57 past 48 h | `GET /support/my/tickets/{id}` (`statusLabel`, `clock`), `POST …/messages` |
| H-08 Is it fixed?, H-08b rating, E-52 still not working, E-53 | `POST …/close` (rating), `POST …/reopen`; `409 reopen_too_late` → "Raise a new ticket" |
| TQ-01 centre queue, TQ-01b passed 48 h, TQ-01c, TQ-01d sent back | `GET /support/tickets?level=COORDINATOR` (chips = `status`/`overdue`/`mine`, counts from `counts`) |
| TQ-02 ticket (centre), TQ-02b move up, TQ-02c moved up · centre view | `GET /support/tickets/{id}`, `POST …/messages` (reply, note, ask), `POST …/escalate`, `POST …/resolve`; `can` decides the buttons |
| TQ-03 ODeL office queue, TQ-04 ticket, TQ-04b/c, TQ-04d assigned | `GET /support/tickets?level=ODEL_OFFICE` (`centreId`, `category`, `mine`), `POST …/escalate`, `POST …/send-back`, `PUT …/assignee` (staff list: `GET /people?role=ODEL_ADMIN`), `PUT …/category` |
| TQ-05 platform queue, TQ-06, TQ-06b mark fixed, TQ-06c send back, TQ-07 | console: `GET /support/platform/tickets`, `GET …/{id}`, `POST …/messages`, `POST …/resolve`, `POST …/send-back` |
| FQ-01 Help articles, FQ-01b, FQ-02, FQ-02b new | `GET /support/help/manage/articles`, `POST`, `PUT`, `…/publish`, `…/unpublish`, `DELETE`; "Searches with no answer" `GET /support/help/manage/no-answer` |
| F-01 Course forum, F-02 thread, F-02b rules, F-03 new question, F-04 report, E-54, E-55 | `GET /support/forums`, `GET /support/forums/courses/{courseId}` or `/{id}`, `GET …/threads`, `GET /support/forums/threads/{id}`, `POST …/threads`, `POST …/posts`, `POST …/follow`, `POST /support/forums/posts/{id}/report` |
| FM-00 staff forum, FM-00b new post (pin), FM-03 thread | the same, with `filter=UNANSWERED|REPORTED|PINNED`, `PUT /support/forums/threads/{id}` |
| FM-01 reported posts, FM-02 remove a post | `GET /support/forums/{id}/reports`, `POST /support/forums/posts/{id}/hide|restore|dismiss|warn` |
| FM-04 Forum conduct reports | `GET /support/forums/conduct` |
| FG-01 My groups, FG-01b group, FG-02 inactive, FG-02b nobody inactive | `GET /support/groups`, `GET /support/groups/{courseId}/centres/{centreId}/students?activity=INACTIVE` |
| FG-03 message, FG-03b sent, FG-04 sent messages | `POST /support/groups/{courseId}/centres/{centreId}/messages`, `GET /support/groups/messages`, `GET …/{id}` |
| NT-01 Message templates, NT-02 editor (email and bell tabs), preview, reset | `GET /notifications/templates`, `GET …/{key}`, `PUT …/{key}/{channel}`, `POST …/preview`, `DELETE …/{key}/{channel}` |
| N-01 Notification settings, N-01b one row | `GET /notifications/preferences`, `PUT /notifications/preferences` |
| N-02 / N-02b / N-03 / N-01d (WhatsApp, quiet hours) | not built (owner: email and bell only) |
