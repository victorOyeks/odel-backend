# API contract · B5 Exams and CBT · timetable, seats, exam hall (cbt-service)

The exam officer puts an exam (built in exam-service) on the timetable at a time and at the study centres that run CBT; the platform
books every registered student of the course at their centre, checks the rooms' working computers, finds students with two exams at
once (carry-overs) and offers a second slot when a centre has more students than computers. The centre coordinator seats the
candidates (A-01 …) and confirms; each eligible candidate gets an exam slip with a seat and a slip code (K7Q-2MX). On exam day the
candidate signs in at a computer with her matric number and slip code, the paper is downloaded once and kept in the browser, every
answer is saved in the browser and synced with a sequence number, and the server's clock rules. The invigilator (or coordinator)
runs the room from the exam-day console. Marking happens in exam-service: cbt-service hands each finished attempt over.

Design: staff Q (XO-07 … XO-08c, XO-10, XO-10b), R/T (CO-01 … CO-07), student S, T2 (X-01 … X-16b, E-22 … E-31). Backlog D5
B8 (partly), B9, B10, B14, B16, B17, B24. Owner decisions of 29 Nov 2026 apply (browser-only offline, `INVIGILATOR` role, "Runs CBT"
switch, CBT and paper modes only, email + bell + push).

Same conventions as `docs/api-b0.md`: paths start with `/api/v1`, `X-Odel-Host` on every call, CSRF header on every non-GET (except
the exam hall, below), errors `{"error","message","fields"}`, lists `{"items",…}`, dates `YYYY-MM-DD` and clock times `HH:mm` in
**Africa/Lagos**, instants ISO-8601 UTC, every instant shown to people also comes with a label ("Mon 12 Apr · 9:00 am").
Ids from another university → `404`.

## Service and routes

| Service | Port | Schema | Gateway prefixes |
|---|---|---|---|
| `cbt-service` (new) | 9311 | `cbt` | `/api/v1/cbt/**`, `/api/v1/dev/cbt/**` (dev profile only), `/api-docs/cbt`; changelogs `003-hall-computers.sql` (hall computers and setup codes), `004-removed-computer-changes.sql` (changes from a removed computer) |
| `academic-service` | 9304 | `academic` | centre `runsCbt` switch (changelog `002-centre-runs-cbt.sql`), new internal `GET /internal/academic/cbt/centres` |
| `identity-service` | 9301 | `identity` | new role `INVIGILATOR` (scope `CENTRE`), givable on People & roles and invitations |
| `notification-service` | 9303 | `notification` | changelog `013-cbt-templates.sql` |
| common | | | `Role.INVIGILATOR`; `/api/v1/cbt/hall/**` public and CSRF-exempt (computer and token headers) |

## Words

- **Exam**: built in exam-service (course, semester, mode `CBT` or `PAPER`, duration, questions). cbt-service reads it.
- **Slot** (a timetable entry): one exam at one start time (CSC 201 · Mon 12 Apr · 9:00 – 10:30 am). Kinds: `REGULAR`, `SPECIAL`
  (students moved out of a clash or out of a full centre), `MAKEUP` (absentees booked again). Status `DRAFT → PUBLISHED`, or `CANCELLED`.
- **Sitting**: one room at one centre for one slot (Akure Study Centre · Room 1). The console runs one sitting.
  Status `SCHEDULED → RUNNING ⇄ PAUSED → ENDED`.
- **Candidate**: a student booked for a slot at a centre, with a seat once the coordinator seats her.
- **Working seats**: a room's computers (from academic-service) minus the seats marked out of order here (A-27). Seat labels are
  the room's letter (rooms of a centre in name order: A, B, C…) and a number: `A-01 … A-40`. Paper sittings use the room's seats.
- **Runs CBT**: a centre switch in academic-service; only those centres' rooms take CBT sittings.
- **Eligible**: registered for the course in that semester (registration-service) **and** the semester fee `PAID`
  (payment-service). `NOT_PAID` and `NOT_REGISTERED` candidates are never seated, get no slip and cannot sign in (E-22).
- **Slip code**: 6 characters from `23456789ABCDEFGHJKMNPQRSTUVWXYZ` (no 0/O, 1/I/L), shown `K7Q-2MX`; one per candidate per
  slot, unique in the slot. The server keeps only a keyed hash (HMAC-SHA256); the code itself is derived again from a server key
  when the student's slip is printed, so nothing in the database reveals it. Not covered by the dev master code.
- **Attempt**: a candidate's CBT exam from her first sign-in to submission. Its **receipt code** (`CBT-8Q4K-2219`) is made at the
  first sign-in and kept in the browser with the paper, so it can be shown even when the exam is submitted offline (X-16b).
- **Hall computer** (owner decision of 30 Nov 2026): a computer set up for one room with a **setup code** from the console. Sign-in,
  the paper and the sync work only on a set-up computer of the candidate's room; the hall link (a bearer link anyone could copy) is not
  enough on its own. Set-up belongs to the **room** (`room_setups`), not to a sitting, so every slot and make-up in the room reuses it.
- **Clock**: the server's. A candidate's exam ends at `room started + duration + room pauses + her extra time + her own pauses`
  ("your time ends with the room": a late sign-in does not get more time).

## Who may call

| Who | What |
|---|---|
| `EXAM_OFFICER`, `ODEL_ADMIN` | the timetable (every exam of the university: rooms and clashes cross departments), make-ups, moving a booking to another centre, exam day at all centres (XO-10), every console read-only plus "move a candidate here" |
| `CENTRE_COORDINATOR` | the centres she coordinates this session (academic staffing): seats, invigilators, out-of-order seats, attendance sheet, the console |
| `INVIGILATOR` | the centres of her `INVIGILATOR` roles: the console (start, pause, resume, incidents, extra time, move, end) and the seat list |
| `ODEL_DIRECTOR`, `MANAGEMENT` | read only: timetable and exam day |
| `STUDENT` | `/cbt/me/**`: her own timetable and slip |
| the exam hall (no session) | `/cbt/hall/**`: a set-up computer (`X-Cbt-Computer`), then matric number + slip code, then the attempt token in `X-Cbt-Token` |

A coordinator or invigilator on another centre → `403 not_your_centre` "This sitting is at Lagos (Ikeja) Study Centre. You can only
run sittings at your own centre." Read-only staff asking for a change → `403 read_only`.

---

## 1. Centres that run CBT (academic-service)

- `GET /academic/centres` and `/academic/centres/{id}` add `"runsCbt":true`.
- `PUT /academic/centres/{id}` takes `"runsCbt":true|false` (omitted = unchanged). Audited `CENTRE_UPDATED` ("… · Runs CBT: on").
- Changelog `002-centre-runs-cbt.sql` adds the column and turns it on for centres that already have computers (so Akure and Lagos
  (Ikeja) on dev are on without a manual step); the ODeL admin switches it per centre.
- `GET /cbt/centres?semesterId=` (cbt-service, staff) → `{"items":[{"id","name","code","runsCbt":true,"rooms":[{"id","name","letter":"A",
  "seats":40,"computers":40,"outOfOrder":["A-27"],"workingSeats":39}],"workingSeats":69,"students":34}]}`.
- `PUT /cbt/rooms/{roomId}/out-of-order` `{"seats":["A-27"],"note":"Monitor broken"}` (coordinator of the room's centre, ODeL admin)
  → the room. Seats must exist (`400` "A-41 is not a seat in Room 1 (A-01 to A-40)."). A seat already given to a candidate in a sitting
  not yet ended → `409 seat_in_use` "A-27 is given to Adeola Okafor for CSC 201. Move her first."
- B7 (docs/api-b7-centres.md section 11): the PUT also takes `"backBy"` and keeps a fault per seat; `POST /cbt/rooms/{roomId}/seats/{seat}/back-in-service`
  (CD-04d), `POST/GET /cbt/rooms/{roomId}/checks` (CD-04g), `GET /cbt/rooms/{roomId}/faults`, internal `GET /internal/cbt/centres/{centreId}/rooms`.

## 2. Timetable (exam officer · XO-07, XO-07b, XO-07c, XO-08, XO-08b, XO-08c, B24)

### `GET /cbt/exams?semesterId=` (the Exam select)
`{"items":[{"id","course":{"id","code","title"},"semesterId","mode":"CBT|PAPER","durationMinutes":90,"title","status":"PUBLISHED",
"slots":[{"id","label":"Mon 12 Apr · 9:00 am","kind","status"}],"candidates":168}]}` — exams from exam-service (`status` as it says).

### `POST /cbt/slots/check` (the drawer, as she picks) → the plan, nothing saved
```json
{"examId":"…","date":"2027-04-12","startTime":"09:00","centreIds":null,"centreMoves":[{"fromCentreId","toCentreId"}],"kind":"REGULAR"}
```
`centreIds` null = every centre with students of the course (CBT: only centres that run CBT). → 
```json
{"exam":{"id","course","mode","durationMinutes"},"startsAt","endsAt","label":"Mon 12 Apr · 9:00 – 10:30 am",
 "candidates":168,"eligible":160,"notPaid":8,
 "centres":[{"centre":{"id","name","code"},"candidates":34,"workingSeats":30,"shortBy":4,
            "rooms":[{"id","name","workingSeats":30,"busyWith":null}],
            "suggestion":{"date":"2027-04-12","startTime":"11:00","label":"Mon 12 Apr · 11:00 am","workingSeats":30}}],
 "withoutCbtCentre":[{"centre":{"id","name"},"students":12,"message":"12 students at Ondo Study Centre: their centre does not run CBT. Send them to a centre that does."}],
 "clashes":[{"student":{"id","matricNumber","fullName"},"centre","with":{"slotId","course":"CSC 103","label":"Mon 12 Apr · 9:00 am"}}],
 "clashCount":18,"problems":["4 more students than working computers at Akure Study Centre","18 students have another exam at this time"],
 "ok":false}
```
A room is busy when another slot's sitting uses it at an overlapping time (`busyWith` "CSC 103 · 9:00 – 10:30 am"). Capacity per
centre = working seats of its free rooms (CBT: computers; paper: seats).

### `POST /cbt/slots` (XO-08 "Save sitting")
The check's body plus:
- `"overflow":{"date","startTime"}` — when a centre is short, the last candidates by matric order go to a `SPECIAL` slot at that time
  (same exam, same centres). Without it and short → `409 over_capacity` with the plan.
- `"clashSlot":{"date","startTime"}` — students with another exam at this time go to a `SPECIAL` slot (XO-08b). Without it and
  clashes → `409 clash` with the plan ("18 students have another exam at this time. Move them to a special slot.").
- `"candidateIds":[…]` with `"kind":"MAKEUP"`: the absent candidates to book again (section 6).
→ `201` `{"slot":Slot,"created":[Slot…],"message":"CSC 201 timetabled at 3 centres · 168 candidates · 18 in a special slot"}`.
Not a CBT/PAPER exam, a time in the past, a date outside the semester (warning only), `400 invalid` with `fields`.

### Slot
```json
{"id","exam":{"id","title","mode"},"course":{"id","code","title"},"semesterId","kind":"REGULAR|SPECIAL|MAKEUP","parentSlotId",
 "status":"DRAFT|PUBLISHED|CANCELLED","startsAt","endsAt","durationMinutes","date","startTime","label":"Mon 12 Apr · 9:00 – 10:30 am",
 "lateUntilLabel":"9:30 am","candidates":168,"seated":150,"notEligible":8,"absent":0,"submitted":0,
 "centres":[{"centre":{"id","name","code"},"candidates":34,"seated":34,"seatsConfirmed":true,"sittings":[{"id","room","status"}]}],
 "publishedAt","publishedByName","clash":false}
```

### `GET /cbt/slots?semesterId=&from=&to=&examId=` (XO-07 calendar) → `{"items":[Slot…]}` (no per-centre detail).
### `GET /cbt/slots/{id}` → Slot with centres.
### `PATCH /cbt/slots/{id}` `{"date","startTime","message"}` (B24 "Edit a sitting") → the Slot, `message` "Moved · 168 students told".
Refused once a sitting has started (`409 started`). Rooms are checked again (`409 room_busy`).
### `DELETE /cbt/slots/{id}` `{"message"}` → `204`; `CANCELLED`, students told if it was published. Refused once started.
### `POST /cbt/slots/{id}/publish` → the Slot, `message` "Published · 160 students told · 8 not eligible told to pay".
Re-reads the class list (new registrations booked, dropped courses withdrawn) and eligibility. Students get **cbt.timetable_published**
("seat to follow"); not-paid students **cbt.not_eligible**; each centre's coordinator **cbt.allocate_seats**.

## 3. Seats (coordinator · CO-01, CO-02, CO-02b, CO-02c, CO-03, B9, B14)

### `GET /cbt/centre/slots?centreId=&semesterId=` (CO-01) → `{"items":[{"slot":Slot (no centres),"centre","candidates":34,
"seated":0,"notEligible":2,"state":"NEEDS_SEATS|SEATS_GIVEN|RUNNING|ENDED","label":"Needs allocating"}]}`. Default centre: hers
(the first when she has several; `centreId` picks).

### `GET /cbt/slots/{slotId}/centres/{centreId}` (CO-02) → `{"slot","centre","candidates":34,"eligible":32,"notEligible":[…],
"rooms":[{"room","sitting":{"id"}|null,"workingSeats":30,"seated":30,"invigilators":[{"id","fullName"}]}],"unseated":[Candidate…],
"seatsConfirmed":false,"shortBy":4,"message":"4 more candidates than working computers. Ask the exams unit for a second slot."}`

### `POST /cbt/slots/{slotId}/centres/{centreId}/seat` `{"roomIds":null}` (CO-02 "Allocate seats")
Seats every eligible, not yet seated candidate by matric order into the rooms' working seats (free rooms only; `roomIds` limits and
orders the rooms; a room not yet used gets a sitting). Candidates already seated keep their seat. → the CO-02 view, `message`
"32 seated in Room 1 · 2 not eligible". More than fit → the rest stay in `unseated` with the CO-02b message (still `200`).

### `GET /cbt/sittings/{id}/seats` (CO-02c seat list) → `{"sitting","items":[{"seat":"A-14","candidate":Candidate|null,"outOfOrder":false}]}`
### `PUT /cbt/candidates/{id}/seat` `{"sittingId","seat":"A-36"}` → Candidate. Before the sitting starts (on the day use the console's move).
Seat taken → `409 seat_taken`; out of order → `409 seat_out_of_order`; not eligible → `409 not_eligible`.
### `POST /cbt/slots/{slotId}/centres/{centreId}/confirm` (CO-02 "Confirm seats")
Issues slips to every seated eligible candidate (a slip code each) and sends **cbt.seats_ready** with the slip PDF attached →
`{"slipsIssued":32,"message":"Seats confirmed · 32 slips sent"}`. Seats changed later send that candidate a new slip (same code).
### `PUT /cbt/sittings/{id}/invigilators` `{"userIds":[…]}` (B9) → the sitting. People must hold `INVIGILATOR` (or `CENTRE_COORDINATOR`)
for the centre (`400` "Mr Dele Ojo is not an invigilator at Akure Study Centre. Give him the role on People & roles first.").
`GET /cbt/centres/{centreId}/invigilators` → `{"items":[{"id","fullName","email"}]}` (the picker).
### `GET /cbt/sittings/{id}/attendance-sheet.pdf` (CO-03) — seat, matric, name, signature column, two invigilator lines.
### `PUT /cbt/sittings/{id}/attendance` `{"present":["candidateId"…],"scriptsTo":"Dr Grace Ige"}` (paper sittings, CO-07) → the sitting's
candidates `PRESENT`/`ABSENT`; the sitting is `ENDED`.

### Candidate
```json
{"id","student":{"id","matricNumber","fullName"},"centre":{"id","name","code"},"sittingId","room":"Room 1","seat":"A-14",
 "eligibility":"ELIGIBLE|NOT_PAID|NOT_REGISTERED","eligibilityLabel":"Fee not paid",
 "state":"NOT_ELIGIBLE|SEAT_TO_FOLLOW|SEATED|SIGNED_IN|WRITING|OFFLINE|PAUSED|SUBMITTED|AWAITING_SYNC|ABSENT|MOVED",
 "slipIssued":true,"extraMinutes":0,"absenceReason":null,"makeupSlotId":null}
```

## 4. Student (X-01, X-01b, X-01c, X-01d, X-03, E-22)

### `GET /cbt/me/timetable?semesterId=`
```json
{"semester":{"id","label":"2026/2027 · 1st semester"},"eligible":true,
 "notice":null | "Pay your 2026/2027 · 1st semester fee to get your exam slip and a seat.",
 "items":[{"slotId","candidateId","course":{"code","title"},"mode":"CBT","kind","date","label":"Mon 12 Apr · 9:00 – 10:30 am",
   "centre":"Akure Study Centre","room":"Room 1","seat":"A-14","seatLabel":"Seat A-14" | "Seat to follow",
   "state":"SEAT_TO_FOLLOW|SEATED|WRITING|SAT|SUBMITTED|ABSENT|NOT_ELIGIBLE|MOVED|UPCOMING_MAKEUP",
   "receiptCode":"CBT-8Q4K-2219","submittedLabel":"Submitted Mon 10:22 am","makeup":{"label":"Sat 24 Apr · 9:00 am"}|null,
   "next":true}],
 "slip":{"available":true,"reason":null}}
```
Only published slots. A `MOVED` row points at its new slot (special, make-up or another centre).

### `GET /cbt/me/slip?semesterId=` → `{"student","semesterLabel","rows":[{"course","label","centre","room","seat","slipCode":"K7Q-2MX"}],"notes":[…]}`
### `GET /cbt/me/slip.pdf?semesterId=` (X-03) → the slip, every exam in the semester (paper rows have no code).
Not eligible for any exam → `409 not_eligible` "Pay your 2026/2027 · 1st semester fee first. Your slip and seat follow within a day."
No seats given yet → the slip shows "Seat to follow · by Fri 9 Apr" (still downloadable, no code until seats are confirmed).

## 5. Exam hall (X-10 … X-16b, E-25 … E-31) — no session

The hall computers open the room's **hall link** `https://<university>/exam-hall?room=<hallKey>` (on the console; the invigilator opens
it on every computer before the exam, optionally `&seat=A-14`). Calls carry `X-Odel-Host`; every call except `POST /cbt/hall/computers`
also carries the computer's secret in `X-Cbt-Computer`; after sign-in, `X-Cbt-Token: <token>`. No CSRF header is needed (no cookie is
used). Times are the server's: every answer carries `serverTime` so the browser keeps an offset.

### Hall computers (owner decision of 30 Nov 2026)
The hall link is visible in the address bar of every hall computer, so it is not a secret. **Sign-in works only on a computer set up for
that room.** An IP or network check is not used: the hall must keep working offline.

**Setting up a computer.** On the console the invigilator (or the centre's coordinator, or the ODeL admin) presses "Set up a computer"
(section 6): a **setup code** of 6 characters from the slip-code alphabet (`23456789ABCDEFGHJKMNPQRSTUVWXYZ`: no 0/O, 1/I/L), shown
`K7Q 2MX` (a space, where a slip code has a dash, so the two are not mixed up), large enough to read from the back of the room. It
**works for 10 minutes** (`ODEL_CBT_SETUP_CODE_MINUTES`) on **any number of computers**; each press gives a new code (earlier ones keep
working until they run out). Only a keyed hash (HMAC-SHA256 with the slip key, its own purpose prefix) is stored. On a hall computer
with no set-up the hall link shows "This computer is not set up for this room. Ask the invigilator to set it up." and a box for the
setup code (and, optionally, the seat on that computer). Setting up needs the internet (the screen says so); no staff sign-in is needed
on the hall computer. The server gives the computer a **long random secret** (32 random bytes, base64url) that the browser keeps
(localStorage) and sends as `X-Cbt-Computer`; the server keeps only its SHA-256.

**How long.** A set-up computer stays set up for **30 days** (`ODEL_CBT_COMPUTER_DAYS`) from the time it was set up: long enough for a
semester's exam period and its make-ups, short enough that a copied secret does not last. Typing a new setup code on the same computer
renews it (same computer, new secret, 30 days again; the old secret stops). A run-out set-up refuses **new sign-ins** only
(`computer_expired`); a candidate already writing on that computer carries on (paper and sync do not check the 30 days), so it can never
cut an exam short. The console shows "Runs out Sat 30 Dec" and flags computers that run out within 3 days.

**Removing.** The invigilator can remove a computer on the console: its secret stops at once (sign-in, paper and sync refuse it). A
candidate writing on it is stopped like a move: her token stops (`401 computer_removed` on her next sync), her clock pauses until she signs
in on another set-up computer, and an incident is logged. What reached the server comes back at her next sign-in.

**Changes the removed computer had not sent yet (owner decision of 30 Nov 2026).** Removal is usually a fault (a frozen computer, a
candidate moved to another seat), so refusing everything still waiting there loses real work. Changes made on the removed computer
**before the removal time are kept**; anything typed there **after it is refused** (`changes_after_removal`, counted). Only that
computer, for the attempt it was stopped on, in that attempt's own room: it sends them through `POST /cbt/hall/sync` with the token
and the secret it already holds, and the answer is still `401 computer_removed` (so the hall stops there), now carrying what became of
the batch (below). A secret the server does not know (`403 computer_not_set_up`) and a computer of another room
(`403 computer_other_room`) keep their refusals; another set-up computer holding that token gets a bare `401 computer_removed` and
nothing is taken. Run-out (`computer_expired`) is never checked on the sync.
- **Before or after the removal** is the event's `at` (the browser's server-adjusted time, as for every event). It is not trusted
  blindly: no `at`, or an `at` after the removal time (every future time is after it), is refused as `changes_after_removal`; an `at`
  before the exam started is counted at the start. The counted time (`at` clamped to the start and the removal) is what is handed over
  as `answeredAt`. A browser clock a few seconds slow could let a change typed in the seconds after the removal through; the hall stops
  answering as soon as it hears it was removed (its next sync, at most 10 s).
- **Which change is later** when she answered the same question on her new computer: decided by the server's own facts, not by the
  order the server receives them (the removed computer's changes arrive late by design) and not by client clocks (a frozen
  computer's clock is the least trustworthy in the room). At the removal the server keeps the attempt's highest stored seq
  (`seqAtRemoval`). The removed computer's token stopped then, so every change stored through the normal sync after it came from
  another computer, which numbered its changes above `seqAtRemoval` (sign-in's `nextSeq`). So: a stored answer with a seq above
  `seqAtRemoval` was made on the new computer after the removal and **wins**; a stored answer at or below it was made before the
  removal, and the removed computer's own seq order decides (its numbering continued above every earlier computer's); between two
  removed computers, the one removed later wins. A kept change that loses is still logged (`LATER_ANSWER`) and acknowledged.
- **Seqs.** The removed computer's seqs may be the same numbers her new computer has used since: its changes are therefore logged on
  their own, once per `(attempt, computer, seq)` (a replay is answered exactly as the first time and never counted twice), and never
  enter the attempt's seq run (`ackedThrough`, `missing` and the final batch are the new computer's alone). A seq that reached the
  server through the normal sync before the removal (only the reply was lost) is acknowledged as a replay. A kept answer is stored
  with the seq `seqAtRemoval`, so any change she makes on her new computer afterwards (always numbered above it) replaces it.
  Flags follow the same rules (they never count towards marking).
- The other sync refusals apply as usual (`not_on_paper`, `answer_too_long`, `not_started`, `after_time`, `bad_question`, `bad_seq`);
  once her exam is handed in (`SUBMITTED`) every new change is refused as `submitted`. Kept answers update `answered` (questions, not
  changes).

`401 computer_removed` from a removed computer's sync:
```json
{"error":"computer_removed","message":"The invigilator removed this computer from the room. Ask the invigilator which computer to use and sign in there: your saved answers carry on.",
 "room":{"centre","room"},"removedAt":"…","removedLabel":"9:42 am","acked":[21,22],"rejected":[{"seq":23,"reason":"changes_after_removal"}],
 "kept":2,"afterRemoval":1,"submitted":false,"serverTime":"…"}
```
`acked` and `rejected` work as in a normal sync: the browser deletes both from its outbox and sends the rest (at most 200 a batch)
until nothing is left; `kept` and `afterRemoval` count this batch's new changes. A removal recorded before this change (no
`computer_removals` row) gives the bare `401 computer_removed` as before.

**Offline.** A computer set up earlier keeps working with no internet: the secret is in the browser, and the hall's offline rules below
are unchanged (sign-in again on this computer offline, answers kept in the outbox and sent when back with the header).

**Moves.** Moving a candidate to another seat or room still works (section 6); she signs in at the new seat, which must be a set-up
computer of that room.

**Dev.** The dev master code `159753` is **not** a setup code (exam credentials are excluded from it, like slip codes): it contains a 1,
which no setup code has, and setup codes are never checked against it. `POST /dev/cbt/rooms/{hallKey}/setup-code` and the load-test
setup (section 8) give codes without a staff session; the computers still set themselves up through `POST /cbt/hall/computers`.

### `POST /cbt/hall/computers` `{"hallKey","setupCode":"K7Q 2MX","label":"A-14"}` (no `X-Cbt-Computer` needed; send it to renew)
→ `201`
```json
{"computerSecret":"…43 characters…","computer":Computer,"centre":"Akure Study Centre","room":"Room 1","renewed":false,
 "message":"This computer is set up for Akure Study Centre · Room 1 (A-14) until Wed 12 May. It keeps working when the internet drops."}
```
`setupCode`: case, spaces and dashes are ignored. `label` (optional): the seat on this computer (`a14` → `A-14`) or a short name (at
most 20 letters, digits, spaces, `.`, `-`, `/`); sign-in uses it as the seat when the hall link has no `&seat=`. With a valid
`X-Cbt-Computer` of the same room the computer is renewed (same id; the label is kept unless a new one is given). The secret is in this
answer only. Errors:
- `404 not_set_up` (unknown hall key) "This computer is not set up for an exam room. Ask the invigilator."
- `400 invalid` with `fields.setupCode` "Type the 6-character setup code on the invigilator's screen." / `fields.label`.
- `401 wrong_setup_code` "That setup code is not right. Check it on the invigilator's screen and type it again."
- `401 setup_code_expired` "That setup code has run out (a code works for 10 minutes). Ask the invigilator for a new code."
- `429 too_many_tries` (10 wrong codes for the room in 10 minutes) "Too many wrong setup codes for this room. Wait 10 minutes, then type a new code from the invigilator's screen."

**Computer** `{"id","label":"A-14"|null,"enrolledAt","enrolledLabel":"Mon 12 Apr · 7:41 am","expiresAt","expiresLabel":"Wed 12 May","expired":false,
"expiringSoon":false,"lastSeenAt","lastSeenLabel":"4 s ago"|"Not used yet"}`.

**A computer that is not set up** (every call below that needs `X-Cbt-Computer`): `403` with `room` `{"centre","room"}` (so the screen can
name the room) and one of:
- `computer_not_set_up` (no header, or a secret the server does not know) "This computer is not set up for this room. Ask the invigilator to set it up."
- `computer_removed` "The invigilator removed this computer from the room. Ask the invigilator which computer to use: your saved answers carry on there."
- `computer_other_room` "This computer is set up for another exam room. Ask the invigilator to set it up for this room, or open the other room's hall link."
- `computer_expired` (sign-in and the room only) "This computer's set-up ran out on Wed 12 May. Ask the invigilator for a setup code to set it up again (it takes a minute)."

The computer is checked **before** the matric number and slip code, so slip codes cannot be tried from a computer that is not set up, and
those refusals do not count as wrong tries.

### `GET /cbt/hall/rooms/{hallKey}` (`X-Cbt-Computer`) → `{"centre","room","serverTime","computer":Computer,"sitting":{"id","course","label","status","startsAt","lateUntil"}|null,
"next":{…}|null,"message":"CSC 201 starts at 9:00 am. Sign-in opens at 8:00 am."}` (`404` unknown key: "This computer is not set up for an exam room. Ask the invigilator."; `403` as above)

### `POST /cbt/hall/sign-in` (`X-Cbt-Computer`) `{"hallKey","matricNumber":"WU/ODL/24/0153","slipCode":"K7Q-2MX","seat":"A-14","deviceId":"…"}` (X-10)
→ `200`
```json
{"token":"…","attemptId","candidate":{"fullName":"Adeola Okafor","matricNumber","seat":"A-14","photoUrl":null},
 "exam":{"course":"CSC 201 · Data Structures","durationMinutes":90,"label":"Mon 12 Apr · 9:00 – 10:30 am"},
 "receiptCode":"CBT-8Q4K-2219","resumed":false,"pausedSecondsCredited":0,"seatNote":null | "Your seat is A-14. Please move to it.",
 "clock":Clock,"serverTime",
 "lastSeq":17,"ackedThrough":17,"nextSeq":18,"missing":[],
 "answers":[{"questionId":"q-…","answer":{"optionIds":["o3"]},"seq":12,"answeredAt":"…"}],
 "flagged":[{"questionId":"q-…","seq":14}]}
```
**Her answers come back at sign-in (another computer).** Every sign-in (first or again) says where the server's copy of her answers
stands, so a computer with nothing saved (she was moved, or her computer died) carries on where she was:
- `lastSeq`: the highest seq stored for the attempt (answers and refused events both use a seq); `0` before her first answer.
- `ackedThrough`: as in the sync (every seq `1…n` stored). `missing`: the gaps between `ackedThrough` and `lastSeq`, as ranges `"6-7"`
  (seqs a dead computer numbered but never sent; the browser may fill them with an event for a question not on her paper, which is
  refused as `not_on_paper` and so closes the gap, or the final batch waits for them).
- `nextSeq` = `lastSeq + 1`: the seq her next answer change gets. A browser that still has its own copy numbers from
  `max(its own next seq, nextSeq)`; unsent events it holds at or below `lastSeq` that the server already has from another computer
  are renumbered above it (or dropped when a newer answer to the same question is on the server; unsent flag events are renumbered,
  their effect is the same whichever computer's comes last), so nothing is lost or stored twice.
- `answers`: her latest stored answer per question (the highest seq wins, as in the sync), in seq order, `answer` exactly as the browser
  posted it (section 9); cleared answers are left out. Only what she sent: never a correct answer, a mark or the paper's key.
- `flagged`: the questions she has flagged for review ("come back to this one"), answered or not, in seq order, each with the seq of
  the flag event that set it (the newest flag event per question wins, as for answers); unflagged questions are left out. Flags are
  sent through the sync like answers (below), so they follow her to another computer. They never count towards marking: they are not
  answers, not in `answered`, and not handed to exam-service.
Read-only and the same on every sign-in until she answers again; only the matric number and slip code (the sign-in itself) open it,
and the new token is the only one that can sync from then on.
Signing in again on the same attempt (a reload, a power cut on this computer E-30, or another computer after a move) gives a new token
and revokes the old one; `resumed:true`. **Clock after a power cut (owner decision, automatic on return):** when she signs in again,
the time since the server last heard from her is given back (`pausedSecondsCredited`, at most `ODEL_CBT_MAX_AUTO_PAUSE_MINUTES`, 30, per
exam; more needs extra time from the invigilator). A browser that only lost the internet keeps running: she keeps writing and her clock
keeps running, so nothing is credited. A candidate moved by the invigilator is paused from the move until she signs in at the new seat.
Only on a set-up computer of the hall key's room, not run out (`403 computer_…` above; the room key alone is refused). `seat` defaults to
the computer's label. The attempt remembers the computer (a removed computer stops her there).
Errors (all `4xx` with plain words):
- `wrong_details` (`401`) "That matric number and slip code do not match. Check your slip, or ask the invigilator." — 5 tries per
  matric number per 15 minutes, then `429 too_many_tries` "Too many tries. Ask the invigilator to help you sign in."
- `wrong_centre` (`409`, E-29) "You are booked at Lagos (Ikeja) Study Centre · Room 1 for CSC 201, Mon 12 Apr 9:00 am. Ask the invigilator: only the exams unit can move you." with `booked`.
- `wrong_room` (`409`) "Your seat is A-14 in Room 1. Please go to Room 1." (same centre, other room).
- `wrong_slot` (`409`) "Your CSC 201 exam is Mon 12 Apr at 9:00 am. Sign-in opens at 8:00 am." (too early or another day).
- `sign_in_closed` (`409`, X-10b) "Sign-in closed at 9:30 am. Please see the invigilator."
- `not_eligible` (`403`, E-22) "You cannot sit this exam: your 2026/2027 · 1st semester fee is not paid." / "…you are not registered for CSC 201."
- `already_submitted` (`409`) "You have already submitted CSC 201. Your receipt is CBT-8Q4K-2219."
- `session_ended` (`409`) "This exam has ended."

### `GET /cbt/hall/paper` (`X-Cbt-Computer`, `X-Cbt-Token`) → the candidate's paper (once per attempt from exam-service, then the same copy every time)
`{"attemptId","paperId","version","checksum","paper":{…as exam-service gives it, no answers…},"receiptCode","clock":Clock}`.
Allowed from sign-in (before the start, so it is cached first). The browser shows questions only once `clock.status` is `RUNNING`.
exam-service unreachable → `503 paper_unavailable` "The exam paper could not be fetched. Ask the invigilator; try again in a minute."

### `POST /cbt/hall/sync` (`X-Cbt-Computer`, `X-Cbt-Token`; every answer change, and every 10 s as a heartbeat)
```json
{"events":[{"seq":17,"questionId":"q-…","answer":{"optionIds":["o3"]},"at":"…server-adjusted instant…"}],
 "lastSeq":19,"final":false,"finalSeq":null,"offlineSince":null}
```
`seq` starts at 1 per attempt and goes up by one for every saved change (the browser's outbox, kept in IndexedDB); on another computer
it carries on from sign-in's `nextSeq`. **Flags** are changes too: `{"seq":18,"questionId":"q-…","flag":true,"at":"…"}` flags a
question for review and `"flag":false` unflags it. An event with `flag` (true or false) is a flag event: it carries no answer (an
`answer` sent with it is ignored), never changes her answers and follows every rule below (stored once, the highest seq per question
wins among flag events, gaps, refusals such as `not_on_paper` or `after_time`, nothing after `finalSeq`). An event without `flag` (or
with `"flag":null`) is an answer change. Rules:
- **Idempotent**: an event `(attempt, seq)` is stored once (replays are acknowledged and change nothing).
- **Out of order**: each question keeps the answer with the highest `seq`; an older event never overwrites a newer one.
- Every event in a batch is acknowledged once it is stored (`acked`); the browser deletes acknowledged events from its outbox.
- `ackedThrough` is the highest `n` with every seq `1…n` stored; `missing` lists the gaps below `lastSeq` as ranges `"6-7"` or `"9"`
  (strings, at most 50; the browser sends them again).
- `final:true` with `finalSeq`: the exam is submitted once every seq up to `finalSeq` is in (`submitted:true`); until then `missing`
  says what to send. Events after `finalSeq` are refused.
- After time is up the browser submits by itself (online or offline, E-28); offline it keeps the final batch and posts it when back.
→ `{"acked":[17,18,19],"ackedThrough":19,"missing":[],"serverTime","clock":Clock,"state":"WRITING","submitted":false,
"receiptCode","message":null}`. A revoked token (moved, signed in elsewhere) → `401 token_revoked` "You signed in on another computer.
Continue there, or sign in again here." Her computer removed on the console → `401 computer_removed` (with the message above; from that
computer the batch is still taken: changes made before the removal kept, later ones refused, see "Changes the removed computer had not
sent yet" above). A
computer that is not set up for her room → `403 computer_…`. Unknown token → `401 signed_out`. An event the server refuses is listed in `rejected:[{"seq","reason"}]` and the rest are stored:
`not_on_paper`, `answer_too_long` (over 20,000 characters: the browser should stop the typing first), `changes_after_removal` (only
from a removed computer: made after its removal), `not_started` (before the
invigilator starts), `after_time` (time-stamped after her end + 60 s), `submitted` (after the final seq), `bad_question`, `bad_seq`. A
refused seq still counts as received (it is kept with its reason), so the run 1…n is never held up by it; the browser drops refused
events from its outbox like acknowledged ones.

### Clock
`{"status":"WAITING|RUNNING|PAUSED|ENDED","startedAt","endsAt","endsAtLabel":"10:45 am","remainingSeconds":4380,"extraMinutes":15,
"pausedReason":"Power cut · the clock is paused for the whole room","warning":"FIVE_MINUTES"|null}` — `WAITING` before the invigilator
starts; `FIVE_MINUTES` in the last five minutes (E-27); `ENDED` when time is up.

### `GET /cbt/hall/receipt` (`X-Cbt-Token`) → `{"receiptCode","submittedAt","submittedLabel","answered":40,"questions":42,"emailed":true,"syncedLate":false}` (X-16).

**Late syncs (X-16b, CO-06b).** When time is up or the room is ended and a candidate's browser has not been heard from for 60 s (or
has events the server has not received), the attempt waits (`AWAITING_SYNC`) instead of being handed for marking. Her final batch is
accepted for `ODEL_CBT_SYNC_GRACE_HOURS` (48) after the end and flagged `syncedLate`; events time-stamped after her end time (+60 s)
are refused. After the grace window the attempt is handed over with what arrived and flagged `INCOMPLETE_SYNC`.

**Hand-over for marking.** A submitted attempt is posted to exam-service `POST /internal/exam/submissions` (idempotent by attempt id)
from an outbox, retried every 30 s until exam-service accepts it. The receipt email (**cbt.submitted**) goes when the server has the
submission.

## 6. Exam-day console (CO-04 … CO-06b, XO-10, XO-10b)

### `GET /cbt/console/sittings?date=&centreId=` → the sittings of the day at my centres `{"items":[{"id","slot","centre","room","status","expected","signedIn"}]}`.
### `GET /cbt/console/sittings/{id}` (CO-04, CO-05)
```json
{"id","slot":Slot,"centre","room","status","hallLink":"/exam-hall?room=…","computers":{"count":18,"label":"18 computers set up"},"invigilators":[…],"clock":Clock,"lateUntilLabel":"9:30 am",
 "tiles":{"expected":34,"signedIn":31,"writing":28,"offline":2,"paused":0,"submitted":1,"absent":0,"notStarted":3,"awaitingSync":0},
 "seats":[{"seat":"A-14","candidateId","fullName","matricNumber","state":"WRITING","answered":18,"questions":42,"lastSeenLabel":"4 s ago",
           "remainingSeconds":4380,"extraMinutes":0,"note":null}],
 "freeSeats":["A-36","A-37"],"outOfOrder":["A-27"],"incidents":[Incident…],"canEdit":true,
 "startWarning":"3 not here. They can sign in until 9:30 am."}
```
A seat is `OFFLINE` when a writing candidate has not been heard from for 60 s.
`computers.count`: the room's set-up computers that have not run out ("No computers set up yet", "1 computer set up").

### Hall computers on the console (the sitting's room; every sitting in the room shares them)
- `GET /cbt/console/sittings/{id}/computers` (anyone who may read the console) → `{"room":{"id","name"},"centre","count":18,"label":"18 computers set up",
  "items":[Computer + "candidate":{"id","fullName","seat"}|null],"setupCodeMinutes":10,"computerDays":30,"canEdit":true}`. Items by label
  (unlabelled last), run-out ones included (`expired:true`, not counted); `candidate`: who is writing on it now.
- `POST /cbt/console/sittings/{id}/setup-code` (`CONSOLE`: invigilator, the centre's coordinator, ODeL admin; any status of the sitting)
  → `201 {"code":"K7Q2MX","display":"K7Q 2MX","expiresAt","expiresLabel":"9:12 am","validMinutes":10,"serverTime","room":"Room 1","hallLink",
  "message":"Open the hall link on each computer in Room 1 and type this code. It works on any number of computers until 9:12 am."}`.
  The exam officer and other read-only staff → `403 read_only`.
- `POST /cbt/console/sittings/{id}/computers/{computerId}/remove` `{"reason":"Screen flickering"}` (reason optional; `CONSOLE`) → the list
  with `message` "Computer A-15 removed. It can no longer be used for exams in this room." or "Computer A-15 removed. Tunde Ajayi was writing
  there: the clock is paused until Tunde signs in on another set-up computer. Changes saved on it before now are still accepted when it
  sends them; anything typed on it after now is refused." A
  computer of another room → `404 not_found` "That computer is not set up for this room. Refresh the list."; removing twice → the list,
  "… was already removed."

### `POST /cbt/console/sittings/{id}/start` `{"confirm":true}` → the console. Without `confirm` while candidates are missing → `409 confirm_start`
with `startWarning`. From 30 minutes before the start time. Late sign-in closes `ODEL_CBT_LATE_MINUTES` (30) after the start.
### `POST /cbt/console/sittings/{id}/pause` `{"reason":"Power cut"}` · `POST …/resume` → the console (whole room; every clock stops).
### `POST /cbt/console/sittings/{id}/extra-time` `{"minutes":15,"reason":"Power cut 9:47 – 9:56"}` → `message` "15 minutes added · 33 candidates told".
### `POST /cbt/console/candidates/{id}/extra-time` `{"minutes":15,"reason"}` (E-31) → the seat.
### `POST /cbt/console/candidates/{id}/move` `{"seat":"A-36","note":"Computer froze"}` (CO-05e, E-30) → the seat; her clock pauses
until she signs in at A-36 (on a set-up computer of that room); her old token stops; an incident is logged. The seat must be free and working, at the same centre (another
room's sitting of the same slot is fine).
### `POST /cbt/console/candidates/{id}/end` `{"reason"}` → submits her exam as it is.
### `POST /cbt/console/sittings/{id}/incidents` `{"kind":"POWER_CUT|COMPUTER_FAULT|LATE_ARRIVAL|MALPRACTICE|ILLNESS|OTHER","seat","candidateId","note","pauseRoom":false}` → Incident `{"id","kind","label","seat","candidate","note","at","atLabel","byName"}`.
### `POST /cbt/console/sittings/{id}/end` `{"confirm":true,"reason"}` (CO-05g) → the report. Without `confirm` → `409 confirm_end`
"30 still writing; their answers are submitted as they are." A reason is required when time is not up. Candidates never signed in
become `ABSENT`; offline ones `AWAITING_SYNC`. A room whose time is over (+10 min) ends by itself.
### `GET /cbt/console/sittings/{id}/report` (CO-06, CO-06b) → `{"sitting","expected","sat","submitted","absent":[{"candidate","reason"}],
"awaitingSync":[{"seat","fullName","lastSeenLabel"}],"answersOnServer":1419,"incidents":[…],"extraTime":[…],"moves":[…],
"synced":true,"message":"Every answer is on the server."|"86 answers are waiting from 2 seats. They arrive when those computers are back online.",
"removedComputers":{"arrived":12,"kept":9,"laterAnswer":2,"afterRemoval":3,"otherRefused":0,
 "message":"12 changes were sent from a removed computer after it was removed: 9 accepted (made before the removal), 2 of them already changed again later (on the new computer), so the later answer stands; 3 refused because they were made after the removal."}}`
`removedComputers` (owner decision of 30 Nov 2026) counts changes, each once: `arrived` every change a removed computer sent after its
removal, `kept` those accepted (made before it; `laterAnswer` of them lost to a later answer), `afterRemoval` those refused as made
after it, `otherRefused` any other refusal (for example after the exam was handed in). With none: `"No changes came from a removed
computer."` `answersOnServer` and `answered` stay questions answered, not changes.
### `GET /cbt/console/sittings/{id}/report.pdf` · `report.csv` (`seat,matric_number,name,state,answered,signed_in,submitted,receipt,extra_minutes,notes`).
The PDF's summary has a "Removed computers" line (the sentence above); a candidate's `notes` add, when her removed computer sent
anything, "From a removed computer: 5 changes accepted (1 replaced by a later answer), 1 refused (made after removal)".
### `PUT /cbt/candidates/{id}/absence` `{"reason":"NO_SHOW|SICK_EVIDENCE_SEEN|TURNED_AWAY|OTHER","note"}` (CO-06 Absent card) → Candidate.
### `GET /cbt/exam-day?date=&slotStartsAt=` (XO-10, exam officer/admin/director) → `{"tiles":{"centresRunning":"21 of 22","writing","offline","incidents"},
"items":[{"sittingId","centre","room","expected","signedIn","writing","offline","submitted","lastSyncLabel","incidents","status":"NOT_STARTED|RUNNING|PAUSED|ENDED|NOT_SYNCED"}]}`.
The exam officer may open any console read-only (XO-10b).

### Absentees and make-ups (XO-09c, B10)
- `GET /cbt/absentees?semesterId=&examId=` → `{"items":[{"candidate","slot","reason","makeup":Slot|null}]}`.
- A make-up is `POST /cbt/slots` with `"kind":"MAKEUP","candidateIds":[…]` (absent candidates of that exam): it is seated, confirmed
  and slipped like any slot; each student gets **cbt.makeup_booked** when its seats are confirmed. Their old row reads "Missed · make-up Sat 24 Apr".
- `POST /cbt/candidates/{id}/rebook` `{"slotId","centreId"}` (E-29 "Move a candidate here", or another slot): the booking moves (old
  row `MOVED`), a new slip code is issued once seated; the student gets **cbt.rebooked**. Not after she has signed in.

## 7. Messages (notification-service `013-cbt-templates.sql`; email, bell, push)

| Key | To | When |
|---|---|---|
| `cbt.timetable_published` | student | slot published ("seat to follow") |
| `cbt.not_eligible` | student | published while the fee is not paid (E-22) |
| `cbt.allocate_seats` | coordinator | slot published at her centre |
| `cbt.seats_ready` | student | seats confirmed; slip PDF attached, slip code in the text |
| `cbt.slot_moved`, `cbt.slot_cancelled` | student | B24 |
| `cbt.makeup_booked`, `cbt.rebooked` | student | section 6 |
| `cbt.submitted` | student | the server has her submission; receipt code |
| `cbt.session_report` | coordinator, exam officers | a sitting ends |

## 8. Dev only (profile `dev`)

| Call | Does |
|---|---|
| `POST /dev/cbt/exams` `{"courseId","semesterId","title","mode":"CBT","durationMinutes":90,"objective":40,"theory":2}` | a stand-in exam (until exam-service is merged; also used by the journey and the load test). Its papers differ per student (seeded), submissions are kept in memory |
| `GET /dev/cbt/exams/{id}/submissions` | what the stand-in received (attempt, answers, kind, late) |
| `PUT /dev/cbt/fee-status` `{"studentId","semesterId","status":"PAID|NOT_PAID"}` · `DELETE` same body | overrides the fee answer for one student |
| `GET /dev/cbt/clock` · `PUT {"at"}` / `{"advanceMinutes"}` · `DELETE` | cbt-service's own clock |
| `POST /dev/cbt/jobs/run` | time-up, auto-end, late-sync expiry and the hand-over now |
| `POST /dev/cbt/load/setup` `{"candidates":500,"objective":40,"theory":2,"rooms":1}` | a slot with stand-in candidates already seated and started, and a setup code per room; returns `{"hallKeys","setupCodes","slotId","candidates":[{"matricNumber","slipCode","hallKey","setupCode","seat"}]}` (load test only: each simulated computer sets itself up with `POST /cbt/hall/computers`) |
| `POST /dev/cbt/rooms/{hallKey}/setup-code` | `{"code","display","expiresAt"}`: a setup code for the room without a staff session (scripts and walkthroughs); never the dev master code |
| `GET /dev/cbt/load/check?slotId=` | `{"attempts","answers","events","duplicateAnswers":0,"submitted","awaitingSync"}` |

## 9. Internal (`/internal/**`, `X-Internal-Key`)

**cbt-service uses from exam-service (:9310)** — as exam-service's contract defines it (`docs/api-b5-exam.md` section 7):
- `GET /internal/exam/exams/{id}` → `{"id","courseId","courseCode","courseTitle","semesterId","mode":"CBT|PAPER","durationMinutes","totalMarks","status","title",…}`
  (cbt-service reads these fields; the others are passed over).
- `GET /internal/exam/exams?semesterId=` → `{"items":[<same>]}` (the Exam select; when exam-service is down only stand-in exams are listed).
- `POST /internal/exam/papers` `{"examId","studentId","attemptId","variant"}` → the paper `{"paperId","version","checksum","sections",
  "questions":[{"questionId","type","options":[{"id","label","text"}],…}],…}`. cbt-service stores the whole answer with the attempt and serves
  that copy only (`GET /cbt/hall/paper` → `paper`). `variant` is 0, or the number of earlier attempts at this exam (a make-up draws again).
  Question ids are read from `questions[].questionId` (or `id`) at any depth, to refuse answers to questions not on her paper.
- `POST /internal/exam/submissions` `{"attemptId","examId","studentId","paperId","paperVersion","submittedAt","late","reason":"SUBMITTED|TIME_UP|ENDED_BY_INVIGILATOR|LATE_SYNC",
  "kind":"ONLINE|TIME_UP|ENDED_BY_STAFF|LATE_SYNC|INCOMPLETE_SYNC","answers":[{"questionId","optionIds":["o3"],"text":null,"seq","answeredAt"}]}` → `2xx`
  (idempotent by `attemptId`). Answered questions only. From the outbox, retried until accepted.
- `POST /internal/exam/absences` `{"examId","studentIds"}` when a CBT sitting ends with no-shows (best effort).
- Switch: `ODEL_CBT_EXAM_MODE=http` (default) or `fake` (stand-in only). In the dev profile stand-in exams answer first whatever the mode.

**Answer format in the hall** (what the browser puts in `answer`, kept as it is and mapped at hand-over): objective
`{"optionIds":["o3"]}` (the option ids of the paper; several for multiple-answer, `["true"]`-style ids for true/false as the paper gives
them), theory `{"text":"…"}`; `null` clears an answer.

**cbt-service uses**: academic `GET /internal/academic/semesters`, `GET /internal/academic/coordinators?sessionId=`, `GET /internal/academic/courses?ids=`,
(new) `GET /internal/academic/cbt/centres` → `{"items":[{"id","code","name","runsCbt","rooms":[{"id","name","seats","computers"}]}]}`;
registration `GET /internal/registration/courses/{courseId}/students?semesterId=`; student `GET /internal/students/by-user/{userId}`,
`GET /internal/students/roster`; payment `POST /internal/payments/fee-status/bulk`; identity `GET /internal/staff?role=INVIGILATOR`,
`GET /internal/users/{id}`; tenant `GET /internal/tenants/{id}`; notification `POST /internal/messages/bulk`.

**cbt-service provides**:
- `GET /internal/cbt/attempts?examId=` → `{"items":[{"attemptId","studentId","status","submittedAt","handedOver"}]}` (exam-service's marking progress).
- `GET /internal/cbt/candidates?examId=` → `{"items":[{"studentId","centreId","state","absenceReason"}]}` (who sat, who was absent).

## Audit actions (entity type `CBT`)

`CBT_SLOT_CREATED`, `CBT_SLOT_MOVED`, `CBT_SLOT_CANCELLED`, `CBT_SLOT_PUBLISHED`, `CBT_SEATS_ALLOCATED`, `CBT_SEATS_CONFIRMED`, `CBT_SEAT_CHANGED`,
`CBT_SEATS_OUT_OF_ORDER`, `CBT_INVIGILATORS_SET`, `CBT_SESSION_STARTED`, `CBT_SESSION_PAUSED`, `CBT_SESSION_RESUMED`, `CBT_SESSION_ENDED`,
`CBT_EXTRA_TIME`, `CBT_CANDIDATE_MOVED`, `CBT_CANDIDATE_ENDED`, `CBT_INCIDENT`, `CBT_ABSENCE_SET`, `CBT_REBOOKED`, `CBT_ATTENDANCE_SET`,
`CBT_SIGN_IN` (the candidate, at the seat), `CBT_SUBMITTED`, `CBT_COMPUTER_CODE` (a setup code shown on the console),
`CBT_COMPUTER_SET_UP` (a hall computer set up or renewed; the actor is the staff member whose code was used), `CBT_COMPUTER_REMOVED`.

## Environment

| Variable | Default | |
|---|---|---|
| `ODEL_CBT_EXAM_MODE` | `http` | `fake`: stand-in exams only |
| `ODEL_EXAM_URL` | `http://127.0.0.1:9310` | exam-service |
| `ODEL_CBT_SLIP_KEY` | the MFA key | base64, ≥ 32 bytes: derives and hashes slip codes (environment only) |
| `ODEL_CBT_LATE_MINUTES` | `30` | sign-in closes this long after the start |
| `ODEL_CBT_SIGN_IN_OPENS_MINUTES` | `60` | sign-in (and the paper download) opens this long before the start |
| `ODEL_CBT_OFFLINE_SECONDS` | `60` | a writing candidate not heard from this long is offline |
| `ODEL_CBT_MAX_AUTO_PAUSE_MINUTES` | `30` | time given back automatically after power cuts, per exam |
| `ODEL_CBT_SYNC_GRACE_HOURS` | `48` | late final batches accepted |
| `ODEL_CBT_FEE_CHECK` | `http` | `stub`: every student paid |
| `ODEL_CBT_JOBS` | `true` | time-up, auto-end, hand-over |
| `ODEL_CBT_COMPUTER_DAYS` | `30` | a set-up hall computer stays set up this long (a new code renews it) |
| `ODEL_CBT_SETUP_CODE_MINUTES` | `10` | a setup code works this long, on any number of computers |
| `ODEL_REGISTRATION_URL`, `ODEL_PAYMENTS_URL` | `http://127.0.0.1:9307`, `…:9306` | |
