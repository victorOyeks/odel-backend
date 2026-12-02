# API contract · B4 Live classes (live-service)

The lecturer connects her Google account once, schedules a class (one, or weekly until a date) and the platform creates the Google
Meet link; or she pastes any meeting link (Teams, Zoom, other) when her university does not use Google or she prefers. Students are
told, reminded 24 hours and 30 minutes before, and Join opens 10 minutes before the start. Moves and cancellations are sent at once.
After the class, attendance comes from Meet's participant report (or the meeting's participant CSV), names are matched to students by
the matric number in their Meet name ("Adeola Okafor 24/0153"), and the Meet recording is copied from the lecturer's Drive to Bunny
Stream and published as a video in the course week. Design: staff LC-01 … LC-07 (M, M2, O), student C-01 … C-07 and E-17 … E-21
(N, N2, O). The in-person check-in (CI) is B7, not here.

Same conventions as `docs/api-b0.md`: paths start with `/api/v1`, `X-Odel-Host` on every call, CSRF header on every non-GET,
errors `{"error","message","fields"}`, lists `{"items",…}`, dates `YYYY-MM-DD` and clock times `HH:mm` in **Africa/Lagos**, instants
ISO-8601 UTC, every instant shown to people also comes with a ready-made label ("Thu 11 Feb · 6:00 pm"). Ids from another university → `404`.

## Service and routes

| Service | Port | Schema | Gateway prefixes |
|---|---|---|---|
| `live-service` (new) | 9309 | `live` | `/api/v1/live/**`, `/api/v1/dev/live/**` (dev profile only), `/api-docs/live` |
| `content-service` | 9308 | `content` | no new public route; new internal `/internal/content/recordings/**` (section 9); changelog `002-content-recording-source.sql` |
| `notification-service` | 9303 | `notification` | changelog `011-live-templates.sql` |

`GET /api/v1/live/google/callback` is public (no session): Google sends the browser there after consent. It is the redirect URI
registered in the Google Cloud OAuth client, on the API host: **`https://odel-api-dev.oyeksglobal.com/api/v1/live/google/callback`** on dev.

## Words

- **Class**: one live class on one date (CSC 201 · Linked lists Q&A · Thu 11 Feb 6:00–7:00 pm). Every class belongs to a **series**:
  a weekly series has one class per week until its last date; a one-off class is a series of one.
- **Mode** of a series: `GOOGLE_MEET` (the platform creates the Meet link in the host lecturer's Google Calendar) or `LINK` (a meeting link
  the lecturer pasted: Teams, Zoom, Meet or other; `linkProvider` says which). Shown on every class (`modeLabel`: "Google Meet ·
  created for you", "Zoom link pasted by Dr Bello").
- **Host**: the lecturer whose Google account holds the Meet event (the course's lecturer). The ODeL admin may schedule for a course; a
  Meet class still uses the course lecturer's connected Google account.
- **Join window**: Join is on from 10 minutes before the start until the end. Before: `not_open_yet`; after: `class_ended` (E-19).
- **Present**: 30 minutes or more in the class in total (several joins add up, overlaps counted once). Under 30 minutes is **absent**
  ("Absent · 20 min in class"). Joined more than 10 minutes after the start is **late** (still present at 30 minutes). Rules set by the
  ODeL office (config `ODEL_LIVE_PRESENT_MINUTES`, default 30).
- **Meet name**: students join as "Full name YY/NNNN", the last two parts of the matric number (WU/ODL/24/0153 → "24/0153").

## Who may call

| Who | What |
|---|---|
| `LECTURER` | the courses she lectures this session (academic Staffing): schedule, edit, move, cancel, attendance, recordings |
| `ODEL_ADMIN` | every course, the same as the lecturer |
| `FACILITATOR` | read only, the courses they facilitate |
| `ODEL_DIRECTOR`, `MANAGEMENT` | read only, every course |
| `CENTRE_COORDINATOR` | read only; attendance lists only the students of the centres they coordinate this session (backlog B11) |
| `STUDENT` | `/live/me/**`: only classes of courses she is **registered** for that semester → else `403 not_registered` |

Read-only staff asking for a change → `403 read_only` "You can view this class but not change it. Ask the course lecturer or the ODeL office."
A lecturer on another lecturer's course → `403 not_your_course` "You do not teach CSC 203 this session. Ask the ODeL office if that is wrong."

---

## 1. Google account (LC-02b; once per lecturer)

### `GET /live/google`
```json
{"mode":"google|fake","status":"NOT_CONNECTED|CONNECTED|NEEDS_RECONNECT","email":"funmi.bello@gmail.com","connectedAt":"…",
 "message":"Connect your Google account so we can create Meet links for your classes.",
 "defaultMode":"GOOGLE_MEET|LINK","staffSignIn":"GOOGLE|MICROSOFT|EMAIL_CODE",
 "canRecord":false,"recordingNote":"Meet records only on Google Workspace accounts. On a personal Gmail account, upload the recording by hand."}
```
`defaultMode` is `GOOGLE_MEET` for a university whose staff sign in with Google, else `LINK` (any lecturer may still connect Google).
`NEEDS_RECONNECT` (Google refused the stored refresh token: revoked, password changed, or the 7-day limit of an OAuth app still in
Testing): message "Your Google connection has expired. Reconnect your Google account to keep creating Meet links." Every Meet call that
meets this answers `409 google_reconnect` with the same message, and the lecturer gets one bell item and email.

### `GET /live/google/connect?returnTo=/staff/live-classes` (browser navigation on the university host, signed in)
`302` to Google's consent page (`access_type=offline`, `prompt=consent`, `include_granted_scopes=true`, `login_hint` = her staff email),
scopes `openid email profile https://www.googleapis.com/auth/calendar.events https://www.googleapis.com/auth/meetings.space.readonly
https://www.googleapis.com/auth/drive.meet.readonly`. Fake mode: `302 /api/v1/dev/live/google/consent?state=…` (a typed-email stand-in).
Not a staff member who can schedule → `302 {returnTo}?google=error&reason=forbidden`.

### `GET /live/google/callback?state&code&error` (public, the API host; Google's redirect URI)
Exchanges the code (server-side), then `302 https://<her university host>/api/v1/live/google/handoff?code=<one-time, 60 s>`. The tokens
wait in Redis, encrypted, until the handoff. Consent refused → `302 https://<host>{returnTo}?google=error&reason=cancelled`. No refresh
token or a missing scope → `reason=missing_access` ("Tick every box Google shows: we need your calendar, Meet and Meet recordings.").
Unknown or expired state → a plain page "This link has expired. Go back to Live classes and press Connect Google again."

### `GET /live/google/handoff?code=` (university host, signed in)
Only the same signed-in staff member who started can finish: the refresh token is stored **encrypted** (AES-GCM, `ODEL_LIVE_TOKEN_KEY`,
else the MFA key) against her; `302 {returnTo}?google=connected`. Someone else, or after 60 s → `302 {returnTo}?google=error&reason=expired`.
Audited `LIVE_GOOGLE_CONNECTED`.

### `DELETE /live/google` → `204`. Revokes the token at Google and forgets it. Classes already scheduled keep their Meet links. Audited.

---

## 2. Scheduling (LC-02, LC-02b, LC-02c, LC-03, LC-03b)

### `GET /live/courses?semesterId=` (the Course select)
```json
{"semester":{"id","label":"2026/2027 · 1st semester","startsOn","endsOn"},
 "items":[{"courseId","code":"CSC 201","title":"Data Structures","students":168,"label":"CSC 201 · 168 students","canSchedule":true,
           "lecturer":{"id","fullName":"Dr Funmi Bello"}}]}
```

### `POST /live/classes/preview` (the drawer, as she types) → dates and clashes, nothing saved
Body as `POST /live/classes`. Answers
```json
{"dates":["2027-02-11","2027-02-18",…],"count":9,"untilLabel":"8 Apr · 9 classes","buttonLabel":"Schedule 9 classes",
 "clashes":[{"date":"2027-02-12","label":"Fri 12 Feb · 4:00 pm","with":"CSC 305 · Graph algorithms","kind":"OWN_CLASS|COURSE_CLASS|CALENDAR"}],
 "suggestion":{"startTime":"18:30","label":"6:30 pm is free on every date"}|null,
 "problems":{}}
```
Always `200` while the drawer is half filled: the checks of `POST /live/classes` (title, date, time, `until`, link…) come back in
`problems` (field → message, the same wording) with no dates, no clashes and `buttonLabel` "Schedule class", so nothing turns red as she types; Schedule shows them.
Only access (`403`) and an unknown semester stay errors.

### `POST /live/classes` (LC-02 "Schedule 9 classes")
```json
{"courseId","semesterId":null,"title":"Linked lists Q&A","date":"2027-02-11","startTime":"18:00","durationMinutes":60,
 "repeatWeekly":true,"until":"2027-04-08","note":"Watch Lecture 5 first…","mode":"GOOGLE_MEET|LINK","meetingUrl":null,
 "notifyStudents":true,"allowClash":false}
```
Checks (`400 invalid` with `fields`): title 1–120; note ≤ 500; date not in the past and inside the semester; length 15–240 minutes;
`until` on or after `date`, inside the semester, at most 30 classes; `LINK` needs an `https://` link (Teams, Zoom, Meet or other).
- `GOOGLE_MEET` and the host lecturer has not connected Google → `409 google_not_connected` "Connect your Google account to create Meet
  links, or paste a meeting link instead." (LC-02b); expired → `409 google_reconnect`.
- Clash with her own classes, the course's other classes, or busy events in her Google Calendar → `409 clash` with
  `clashes` and `suggestion` (top-level fields of the error body) as in preview, message "Thu 11 Feb · 6:00 pm clashes with your CSC 305 class. Pick another
  time, or schedule anyway." (LC-02c). `allowClash:true` schedules anyway.

`201`:
```json
{"series":{"id","mode":"GOOGLE_MEET","modeLabel":"Google Meet · created for you","linkStatus":"READY|FAILED","joinUrl":"https://meet.google.com/abc-defg-hij",
           "count":9,"until":"2027-04-08"},
 "classes":[Class…],"message":"9 classes scheduled · 168 students told"}
```
Google Meet (from 29 Nov 2026): the room is made first with the Meet REST API, `POST https://meet.googleapis.com/v2/spaces`
`{"config":{"accessType":"OPEN","entryPointAccess":"ALL"}}` (scope `meetings.space.created`); if Google refuses OPEN (personal Gmail,
a Workspace policy) it is made again with no config (Google's default: the host lets guests in). Then one Calendar event (weekly:
`RRULE:FREQ=WEEKLY;COUNT=n`) in her primary calendar, with no `conferenceData`, carries the room's link in `location` and the description.
Every class of the series uses the same room; move, cancel and put back change only the event. The series keeps the room's name
(`spaces/…`) and the access Google gave (`access`). Classes made before keep their Calendar-made room and work as before. If Google fails, the classes are saved with
`linkStatus:"FAILED"` and message "The classes are saved but Google did not create the Meet link. Try again, or paste a meeting link."
(LC-03b); students are told only once a link exists.

### Class (staff view)
```json
{"id","seriesId","number":1,"ofCount":9,"course":{"id","code":"CSC 201","title":"Data Structures"},"title":"Linked lists Q&A",
 "note":"…","date":"2027-02-11","startTime":"18:00","endTime":"19:00","startsAt","endsAt","durationMinutes":60,
 "whenLabel":"Thu 11 Feb · 6:00–7:00 pm","mode":"GOOGLE_MEET","modeLabel":"Google Meet · created for you","linkProvider":"GOOGLE_MEET|ZOOM|TEAMS|OTHER",
 "joinUrl":"https://meet.google.com/abc-defg-hij","linkStatus":"READY|FAILED","linkError":null,
 "access":"OPEN|TRUSTED|RESTRICTED|DEFAULT"|null,"accessLabel":"Open access: students join straight away, no \"Ask to join\"." | "Students without a Google account wait for you to let them in (Google's setting for this account).",
 "status":"SCHEDULED|CANCELLED","state":"UPCOMING|STARTING_SOON|LIVE|ENDED|CANCELLED","stateLabel":"Starts in 8 min",
 "canStart":true,"canEdit":true,"students":168,
 "told":{"count":168,"at":"…","label":"Told Tue 9 Feb 10:42 am · push and email"},
 "reminders":{"dayBefore":"SENT|DUE|SKIPPED|STOPPED","dayBeforeAt","dayBeforeNote":"Skipped: the class was scheduled less than 24 hours ahead"|null,
              "soon":"…","soonAt","soonNote":"Skipped: the class was scheduled less than 30 minutes ahead"|null,"label":"1 day before by push and email · 30 minutes before by push and email"},
 "moved":{"from":"…","fromLabel":"Thu 11 Feb · 6:00 pm","at":"…","message":"…"}|null,
 "cancelled":{"at","by":"Dr Funmi Bello","message":"…","told":168}|null,
 "attendance":{"status":"NONE|COLLECTING|READY|NOT_AVAILABLE","source":"MEET|CSV","present":142,"absent":26,"namesToCheck":2,"total":168,
               "label":"Present (30 minutes or more) 142 of 168, 85%"},
 "recording":{"status":"NONE|WAITING|COPYING|PREPARING|PUBLISHED|HIDDEN|NOT_FOUND|NOT_RECORDED|FAILED|MANUAL","statusLabel":"Being prepared",
              "itemId","offeringId","weekNumber":5,"durationSeconds","sizeBytes","checksLeft":40,"message":"…"}}
```
`state`: `STARTING_SOON` within 10 minutes of the start (LC-01c "Start"), `LIVE` between start and end (LC-03e).

### `GET /live/classes?tab=upcoming|past&courseId=&semesterId=` (LC-01, LC-01b)
`{"items":[Class…],"counts":{"upcoming":5,"past":14},"subtitle":"2026/2027 · first semester · classes run on Google Meet; links are created for you"}`.
Upcoming = not ended (cancelled ones included, soonest first); past = ended (newest first). Lecturers see their courses; read-only roles see all.

### `GET /live/classes/{id}` → Class (LC-03, LC-03b … LC-03e, LC-05 … LC-05f).

### `POST /live/classes/{id}/start` (LC-03 "Start class in Meet") → `{"url"}`; refused when cancelled or the link failed.

### `POST /live/classes/{id}/link/retry` (LC-03b "Try again") → the Class; Google again for the whole series. On success the students are told.
### `PUT /live/classes/{id}/link` `{"meetingUrl":"https://…"}` (LC-03b "Paste a link instead") → the series switches to `LINK`; students told.

### `PATCH /live/classes/{id}` (LC-02d) `{"scope":"THIS|THIS_AND_LATER","title","note","notifyStudents":false}` → the Class, `message` "Saved".

---

## 3. Move and cancel (LC-04, LC-04b, LC-04c, LC-04d, LC-03c, LC-03d)

### `POST /live/classes/{id}/move`
```json
{"scope":"THIS|THIS_AND_LATER","date":"2027-02-13","weekday":null,"startTime":"10:00","durationMinutes":60,
 "message":"The faculty board meets on Friday afternoon, so this week's class moves to Saturday. Same Meet link.","allowClash":false}
```
`THIS` takes `date`; `THIS_AND_LATER` takes `weekday` (`MONDAY` … `SUNDAY`): every class from this one on moves to that day of its
week. A clash → `409 clash` as when scheduling (LC-04d). The Meet event (or each instance of it) is moved in Google Calendar; same link.
Students are told **at once** (push, bell, email: "CSC 201 class moved to Sat 13 Feb · 10:00 am"); reminders are re-timed.
→ `{"classes":[Class…],"message":"Class moved · 168 students told"}` (LC-03c shows `moved`).

### `POST /live/classes/{id}/cancel` `{"scope":"THIS|THIS_AND_LATER","message":"…"}` (`message` required, ≤ 500)
Classes become `CANCELLED`, reminders stop, students told at once with her message (E-17), even after reminders went out.
→ `{"classes":[…],"message":"Class cancelled · 168 students told"}`.

### `POST /live/classes/{id}/restore` (LC-03d "Put the class back on") → the Class; students told it is back on. Only before it would have ended.

---

## 4. Students (C-01 … C-07, E-17 … E-21)

### `GET /live/me/classes?from=2027-02-08&to=2027-02-14&courseId=` (C-01 week, C-01b list; default this week Mon–Sun)
`{"from","to","weekLabel":"This week · 8 – 14 Feb","items":[StudentClass…]}`.

### StudentClass
```json
{"id","course":{"id","code","title"},"title","note","lecturer":"Dr Funmi Bello","date","startTime","endTime","startsAt","endsAt",
 "whenLabel":"Thu 11 Feb · 6:00–7:00 pm","status":"SCHEDULED|CANCELLED","state":"UPCOMING|JOIN_OPEN|LIVE|ENDED|CANCELLED",
 "modeLabel":"Google Meet","joinOpensAt":"…","joinOpen":false,"joinLabel":"Join opens at 5:50 pm",
 "joinAs":"Adeola Okafor 24/0153","joinAdvice":"Join as \"Adeola Okafor 24/0153\" so your attendance is counted. Stay 30 minutes or more to be marked present.",
 "moved":{…}|null,"cancelled":{"at","by","message"}|null,
 "attendance":{"status":"PRESENT|ABSENT","minutes":45,"label":"You attended for 45 minutes"}|null,
 "recording":{"status":"PUBLISHED|PREPARING|NOT_RECORDED|NOT_FOUND|WAITING","itemId","offeringId","weekNumber","label":"Recording on Week 5"}|null,
 "reminders":"1 day before by push and email · 30 minutes before by push and email · if it moves or is cancelled: push and email at once"}
```
No meeting link is ever in a student list or detail: only `join` gives it, inside the window.

### `GET /live/me/classes/{id}` (C-02, C-03, E-17, E-18, E-19, E-20) → StudentClass.

### `POST /live/me/classes/{id}/join` (C-03, C-04) → `{"url","joinAs":"Adeola Okafor 24/0153","advice","fallback":"If Meet does not open, copy the link into Chrome, or install the Google Meet app."}`
Before the window `409 not_open_yet` "Join opens at 5:50 pm, 10 minutes before the class." (with `opensAt` in the error body); after the end
`409 class_ended` "This class ended at 7:00 pm. The recording will be on the course page within a day." (E-19); cancelled
`409 cancelled`; the link failed `409 no_link` "Dr Bello's meeting link is not ready yet. Try again in a few minutes."

### `GET /live/me/recordings?courseId=` (C-05) → `{"items":[{"classId","course","title","date","label":"CSC 201 · Thu 11 Feb · 62 min",
"status":"PUBLISHED|PREPARING|NOT_RECORDED|NOT_FOUND","itemId","offeringId","weekNumber","durationSeconds","sizeBytes","sizeLabel"}]}`.
A published recording opens the content-service player (`/content/me/items/{itemId}`, D3). Not recorded / not found are greyed (E-20).

### `GET /live/me/summary` (Home C-07, backlog B15) → `{"liveNow":StudentClass|null,"next":StudentClass|null,"missed":StudentClass|null}`.
`missed`: her most recent class in the last 7 days where she was absent, with its recording when ready ("Watch the recording").

---

## 5. Reminders and messages (FR-6.2; owner: email, bell and push only)

| When | Template | Channels |
|---|---|---|
| Scheduled (if `notifyStudents`) | `live.class_new` | email, bell, push |
| 24 hours before | `live.reminder_day` | email, bell, push |
| 30 minutes before | `live.reminder_soon` | bell, push, email |
| Moved | `live.class_moved` | email, bell, push (at once) |
| Title or note edited with `notifyStudents` | `live.class_updated` | bell, push |
| Cancelled | `live.class_cancelled` | email, bell, push (at once) |
| Back on | `live.class_restored` | email, bell, push |
| Recording published | `live.recording_ready` | bell, push, email |
| Lecturer: Google expired | `live.google_reconnect` | email, bell |
| Lecturer: no recording after 24 h, or the copy failed 3 times | `live.recording_missing` | bell, email |

A failed Meet link is answered on the spot (LC-03b), so it has no message. Links in messages open the web app: students
`/live-classes/{classId}`, staff `/staff/live-classes/{classId}` (the web routes these to C-02 and LC-03).

A job every minute sends what is due: the 24-hour reminder from 24 h before until 30 min before (skipped when the class was scheduled
or moved less than 24 h ahead: the new-class or moved message stands in), the 30-minute one from 30 min before until the start.
Each is sent once per class (`reminder_day_at`, `reminder_soon_at`); a move re-times them; a cancelled class gets none. A reminder
whose time has already passed when the class is scheduled, moved or put back on is `SKIPPED` (never sent late), with the reason in
`dayBeforeNote` / `soonNote` ("…was scheduled|moved less than 30 minutes ahead").

---

## 6. Attendance (LC-05, LC-06, LC-06b … LC-06e, LC-07; FR-6.4)

After the end (+10 min) a job asks the provider every 10 minutes, for up to 24 hours: Meet REST v2 `conferenceRecords` (filter
`space.name` of the room, or `space.meeting_code` for rooms made before 29 Nov, and the class's time) → `participants` → `participantSessions`. Each participant's sessions are merged (overlaps
once). Names are matched: the trailing `YY/NNNN` (also `YY-NNNN`, `YY NNNN`) is looked up among the class's registered students by the
end of their matric number; exactly one → matched. No number, a number nobody has, or the lecturer's own name → **name to check**
(the lecturer's own name is set aside as host). Two names matched to one student add up. Personal Gmail gives no participant report:
after 24 hours the status is `NOT_AVAILABLE` "Meet gave no attendance for this class. Upload the participant list from Meet, Teams or Zoom."
A pasted link (Zoom, Teams) is `NOT_AVAILABLE` from the first check after the class, with the label "This class used a pasted link. Upload the
participant list (CSV) from the meeting; then change any student by hand if you need to." (never a Meet message).

### `GET /live/classes/{id}/attendance?status=ALL|PRESENT|ABSENT|CHANGED|LATE&centreId=&q=` (LC-06)
```json
{"status":"READY","source":"MEET","rule":"Present = 30 minutes or more, a rule set by the ODeL office.",
 "counts":{"all":168,"present":142,"absent":26,"namesToCheck":2,"late":3,"changed":1},
 "items":[{"studentId","fullName":"Adeola Okafor","matricNumber":"WU/ODL/24/0153","centre":"Akure","joinedAt","leftAt","joinedLabel":"5:58 pm",
           "leftLabel":"7:02 pm","minutes":62,"status":"PRESENT","statusLabel":"Present","late":false,
           "changed":{"by":"Dr Funmi Bello","reason":"…","at","fromStatus":"ABSENT"}|null}]}
```
A coordinator sees only their centres' students.

### `GET /live/classes/{id}/attendance/names` (LC-06b) → `{"items":[{"id","name":"Ade O.","minutes":41,"joinedLabel","state":"UNMATCHED|MATCHED|DISMISSED",
"suggestions":[{"studentId","fullName","matricNumber"}]}]}` (suggestions: students sharing a name word).
### `POST /live/classes/{id}/attendance/names/match` `{"matches":[{"nameId","studentId"}]}` → `{"matched":2,"message":"2 students matched","counts":{…}}` (LC-06e). Audited.
### `POST /live/classes/{id}/attendance/names/{nameId}/dismiss` → `204` ("Not a student"). Audited.
### `PUT /live/classes/{id}/attendance/{studentId}` `{"status":"PRESENT|ABSENT","reason":"Joined on her sister's phone."}` (LC-06c)
Reason required (3–300). The row keeps `changed`; later Meet or CSV data never overwrite a changed row. Audited `LIVE_ATTENDANCE_CHANGED`
(old → new, reason).
### `POST /live/classes/{id}/attendance/refresh` → the summary; asks Meet again now.

### Participant CSV (any mode; the only way for `LINK` classes)
`POST /live/classes/{id}/attendance/uploads` `{"fileName":"participants.csv","contentType":"text/csv","size":12345}` →
`{"key","uploadUrl","method":"PUT","headers","expiresAt"}`; the browser PUTs the file to storage, then
`POST /live/classes/{id}/attendance/csv` `{"key","fileName"}` → `{"format":"TEAMS|TEAMS_LOG|ZOOM|MEET|GENERIC","rows":41,"participants":38,
"matched":35,"namesToCheck":3,"summary":{…counts},"message":"38 people read from the Zoom report · 35 matched · 3 names to check"}`.
Replaces the previous Meet or CSV data (changed rows kept). Accepted: UTF-8 or UTF-16 (Teams), comma, tab or semicolon; header row found
anywhere in the first 40 lines:
- **Teams** attendance report: `Name`, `First Join`, `Last Leave`, `In-Meeting Duration` (also its "2. Participants" section); the older
  log `Full Name`, `User Action` (Joined/Left), `Timestamp`.
- **Zoom** participants: `Name (Original Name)`, `Join Time`, `Leave Time`, `Duration (Minutes)` (one row per join; rows add up).
- **Meet** attendance (Workspace): `First name`, `Last name`, `Duration`, `Time joined`, `Time exited`.
Durations like `1h 2m 3s`, `1 hr 2 min`, `62`, `01:02:03`. Not a CSV / no name column → `400 not_csv` "We could not find the names in this
file. Upload the participant list exported from Meet, Teams or Zoom as CSV."

### `GET /live/classes/{id}/attendance.csv` → `student,matric_number,centre,joined,left,minutes,status,late,changed_by,reason`.

### `GET /live/attendance/by-student?courseId=&semesterId=&centreId=&q=` (LC-07)
`{"classesHeld":5,"items":[{"studentId","fullName","matricNumber","centre","attended":4,"held":5,"percent":80,"label":"4 of 5 · 80%","flag":false}]}`
(`flag` under 50%).

---

## 7. Recordings (LC-05 … LC-05f; FR-6.3)

Meet classes: from the end a job checks **every 30 minutes for 24 hours** (Meet API `conferenceRecords/*/recordings` → its Drive file).
When the file is there it is copied **server-side**: the Drive download (`files/{id}?alt=media`, the host's token) is streamed straight
into content-service, which streams it into Bunny Stream's upload; nothing goes through a browser and nothing is kept on disk. content-service
attaches it to the course week as a `VIDEO` item ("Linked lists Q&A · recording"); Bunny prepares it as any upload (D3).

| `recording.status` | Screen | Meaning |
|---|---|---|
| `NONE` | | the class has not ended |
| `WAITING` | LC-05c | checking Meet every 30 min (`checksLeft`) |
| `COPYING` | LC-05f | Drive → Bunny copy running |
| `PREPARING` | LC-05c | Bunny is preparing it |
| `PUBLISHED` | LC-05 | on the course page, week N; students told (`live.recording_ready`) |
| `HIDDEN` | LC-05d | hidden from students by staff |
| `NOT_FOUND` | LC-05b, E-20 | no recording after 24 h; lecturer told; she may upload by hand |
| `NOT_RECORDED` | LC-05e, E-20 | staff said so |
| `FAILED` | LC-05b | the copy failed 3 times; "Try again" |
| `MANUAL` | | a `LINK` class: upload the recording by hand into the week (D3 upload), then attach it |

The week: the latest week of the offering that opens on or before the class date (else week 1; an offering with no weeks gets
"Week 1 · Live class recordings").

### `POST /live/classes/{id}/recording/hide` · `/show` · `/not-recorded` · `/retry` → the Class (`message`).
### `PUT /live/classes/{id}/recording` `{"itemId"}` → attaches a video already uploaded to that course's weeks (hand upload, `LINK` classes,
or Meet when nothing was found). Not a video of this course and semester → `400 not_this_course`.

---

## 8. Dev only (profile `dev`; `ODEL_LIVE_MODE=fake` is the local default)

| Call | Does |
|---|---|
| `GET /dev/live/google/consent?state=` · `POST` (form `state`, `email`, `decision=allow|deny`) | Google's consent page stand-in; goes on to the real callback |
| `POST /dev/live/google/expire` `{"email"}` | the fake refuses that account's refresh token (Testing-mode 7-day expiry) |
| `PUT /dev/live/fake` `{"failLinks":1,"recordingAfterMinutes":5,"busy":[{"email","start","end","title"}]}` | next N links fail; when recordings appear after a class ends (`-1` never); busy calendar events |
| `POST /dev/live/classes/{id}/participants` (on the university's host) `{"participants":[{"name":"Adeola Okafor 24/0153","minutes":45,"joinOffsetMinutes":2}]}` | the Meet participant report the fake answers for that class |
| `POST /dev/live/classes/{id}/recording` `{"afterMinutes":0}` or `{"never":true}` (on the university's host) | when the fake recording appears |
| `GET /dev/live/clock` · `PUT` `{"at":"…"}` or `{"advanceMinutes":1440}` · `DELETE` | live-service's own clock (reminders, Join window, jobs); other services keep real time |
| `POST /dev/live/jobs/run` | runs reminders, attendance and recordings now (the copy too) |
| `GET /dev/live/meet/{code}` | the fake meeting room page the fake links open |

## 9. Internal (`/internal/**`, `X-Internal-Key`)

live-service uses: academic `GET /internal/academic/semesters`, `GET /internal/academic/teaching?sessionId=`, `GET /internal/academic/coordinators?sessionId=`;
registration `GET /internal/registration/students/{id}/courses?semesterId=`, `GET /internal/registration/courses/{courseId}/students?semesterId=`;
student `GET /internal/students/by-user/{userId}`, `GET /internal/students/roster`; identity `GET /internal/users/{id}`; tenant
`GET /internal/tenants/{id}`; notification `POST /internal/messages/bulk`.

content-service provides (new):
- `POST /internal/content/recordings` `{"courseId","semesterId","classDate","title","sourceRef":"live:<classId>","createdBy","createdByName"}`
  → `{"itemId","offeringId","weekId","weekNumber","videoId","status"}` (idempotent on `sourceRef`: the same item again).
- `PUT /internal/content/recordings/{itemId}/file` (body: the video bytes, `application/octet-stream`, `Content-Length` when known) →
  streams into the video host; the item goes `PROCESSING`. → `{"itemId","status","bytes"}`.
- `GET /internal/content/recordings/{itemId}` → `{"itemId","offeringId","weekNumber","kind","courseId","semesterId","status","hidden","durationSeconds","sizeBytes"}`.
- `PUT /internal/content/recordings/{itemId}/hidden` `{"hidden":true}` → the same.

## Audit actions

`LIVE_GOOGLE_CONNECTED`, `LIVE_GOOGLE_DISCONNECTED`, `LIVE_CLASS_SCHEDULED`, `LIVE_CLASS_EDITED`, `LIVE_CLASS_MOVED`, `LIVE_CLASS_CANCELLED`,
`LIVE_CLASS_RESTORED`, `LIVE_LINK_CHANGED`, `LIVE_ATTENDANCE_IMPORTED`, `LIVE_ATTENDANCE_MATCHED`, `LIVE_ATTENDANCE_DISMISSED`,
`LIVE_ATTENDANCE_CHANGED`, `LIVE_RECORDING_PUBLISHED`, `LIVE_RECORDING_HIDDEN`, `LIVE_RECORDING_SHOWN`, `LIVE_RECORDING_NOT_RECORDED`,
`LIVE_RECORDING_ATTACHED` (entity type `LIVE`).

## Environment

| Variable | Default | |
|---|---|---|
| `ODEL_LIVE_MODE` | `fake` | `google` on a server with the OAuth client |
| `ODEL_GOOGLE_LIVE_CLIENT_ID`, `ODEL_GOOGLE_LIVE_CLIENT_SECRET` | | the owner's OAuth client (environment only) |
| `ODEL_GOOGLE_LIVE_REDIRECT_URI` | `http://localhost:9300/api/v1/live/google/callback` | dev: `https://odel-api-dev.oyeksglobal.com/api/v1/live/google/callback` |
| `ODEL_LIVE_TOKEN_KEY` | the MFA key | 32 bytes, base64: encrypts refresh tokens |
| `ODEL_LIVE_PRESENT_MINUTES` | `30` | |
| `ODEL_LIVE_JOBS` | `true` | reminders, attendance, recordings |
| `ODEL_CONTENT_URL`, `ODEL_REGISTRATION_URL` | `http://127.0.0.1:9308`, `…:9307` | |
| `ODEL_FAKE_RECORDING_AFTER_MINUTES` | `5` | fake: recording appears this long after the end |
