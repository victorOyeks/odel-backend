--liquibase formatted sql

--changeset odel:001-cbt
-- CBT and the exam timetable (B5): slots (an exam at a start time), sittings (one room at one centre for a slot), candidates (a student
-- booked for a slot at a centre, with a seat and a slip code kept only as a keyed hash), attempts in the exam hall (the paper as served,
-- the attempt token as a hash, the clock's pauses, the hand-over to exam-service), every answer event once (attempt, seq) and the latest
-- answer per question, incidents, and each room's hall link and out-of-order seats. Every row carries the university.

create table slots (
    id                uuid primary key,
    tenant_id         uuid          not null,
    exam_id           uuid          not null,
    exam_title        varchar(200),
    mode              varchar(6)    not null check (mode in ('CBT', 'PAPER')),
    course_id         uuid          not null,
    course_code       varchar(20)   not null,
    course_title      varchar(200)  not null,
    semester_id       uuid          not null,
    kind              varchar(8)    not null check (kind in ('REGULAR', 'SPECIAL', 'MAKEUP')),
    parent_slot_id    uuid,
    status            varchar(10)   not null check (status in ('DRAFT', 'PUBLISHED', 'CANCELLED')),
    starts_at         timestamptz   not null,
    ends_at           timestamptz   not null,
    duration_minutes  int           not null,
    centre_ids        text,
    published_at      timestamptz,
    published_by_name varchar(200),
    cancelled_at      timestamptz,
    cancel_message    varchar(500),
    created_by        uuid,
    created_by_name   varchar(200),
    created_at        timestamptz   not null,
    updated_at        timestamptz   not null,
    version           int           not null default 0
);
create index slots_semester on slots (tenant_id, semester_id, starts_at);
create index slots_time on slots (tenant_id, starts_at, ends_at) where status <> 'CANCELLED';

create table sittings (
    id                 uuid primary key,
    tenant_id          uuid          not null,
    slot_id            uuid          not null references slots (id) on delete cascade,
    centre_id          uuid          not null,
    centre_code        varchar(10),
    centre_name        varchar(200)  not null,
    room_id            uuid          not null,
    room_name          varchar(100)  not null,
    room_letter        varchar(2)    not null,
    working_seats      int           not null,
    status             varchar(10)   not null check (status in ('SCHEDULED', 'RUNNING', 'PAUSED', 'ENDED')),
    started_at         timestamptz,
    started_by_name    varchar(200),
    paused_at          timestamptz,
    paused_seconds     int           not null default 0,
    pause_reason       varchar(300),
    extra_minutes      int           not null default 0,
    ended_at           timestamptz,
    ended_by_name      varchar(200),
    end_reason         varchar(300),
    auto_ended         boolean       not null default false,
    seats_confirmed_at timestamptz,
    invigilator_ids    text,
    scripts_to         varchar(200),
    report_sent_at     timestamptz,
    created_at         timestamptz   not null,
    updated_at         timestamptz   not null,
    version            int           not null default 0,
    unique (slot_id, room_id)
);
create index sittings_centre on sittings (tenant_id, centre_id);
create index sittings_live on sittings (status) where status in ('RUNNING', 'PAUSED');

create table candidates (
    id                      uuid primary key,
    tenant_id               uuid          not null,
    slot_id                 uuid          not null references slots (id) on delete cascade,
    centre_id               uuid          not null,
    centre_code             varchar(10),
    centre_name             varchar(200)  not null,
    home_centre_id          uuid,
    student_id              uuid          not null,
    user_id                 uuid,
    matric_number           varchar(40)   not null,
    full_name               varchar(200)  not null,
    first_name              varchar(100),
    email                   varchar(320),
    sitting_id              uuid          references sittings (id) on delete set null,
    seat                    varchar(8),
    status                  varchar(10)   not null check (status in ('BOOKED', 'MOVED', 'WITHDRAWN')),
    eligibility             varchar(16)   not null check (eligibility in ('ELIGIBLE', 'NOT_PAID', 'NOT_REGISTERED')),
    eligibility_checked_at  timestamptz,
    slip_hash               varchar(64),
    slip_issue              int           not null default 0,
    slip_issued_at          timestamptz,
    slip_sent_at            timestamptz,
    slip_seat_sent          varchar(80),
    attendance              varchar(8)    not null default 'NONE' check (attendance in ('NONE', 'PRESENT', 'ABSENT')),
    absence_reason          varchar(30),
    absence_note            varchar(300),
    moved_to_candidate_id   uuid,
    moved_from_candidate_id uuid,
    extra_minutes           int           not null default 0,
    note                    varchar(300),
    told_published_at       timestamptz,
    created_at              timestamptz   not null,
    updated_at              timestamptz   not null,
    version                 int           not null default 0,
    unique (slot_id, student_id)
);
create unique index candidates_slip on candidates (slot_id, slip_hash) where slip_hash is not null;
create unique index candidates_seat on candidates (sitting_id, seat) where seat is not null and status = 'BOOKED';
create index candidates_student on candidates (tenant_id, student_id);
create index candidates_matric on candidates (tenant_id, upper(matric_number));

create table attempts (
    id                  uuid primary key,
    tenant_id           uuid          not null,
    candidate_id        uuid          not null unique references candidates (id) on delete cascade,
    slot_id             uuid          not null,
    sitting_id          uuid          not null,
    exam_id             uuid          not null,
    student_id          uuid          not null,
    token_hash          varchar(64)   not null unique,
    token_issued_at     timestamptz   not null,
    device_id           varchar(100),
    paper_id            varchar(100),
    paper_version       varchar(40),
    paper_checksum      varchar(120),
    paper_json          text,
    question_ids        text,
    questions           int           not null default 0,
    receipt_code        varchar(20)   not null,
    status              varchar(14)   not null check (status in ('IN_PROGRESS', 'AWAITING_SYNC', 'SUBMITTED')),
    first_sign_in_at    timestamptz   not null,
    sign_ins            int           not null default 1,
    last_contact_at     timestamptz   not null,
    client_last_seq     int           not null default 0,
    acked_through       int           not null default 0,
    events              int           not null default 0,
    answered            int           not null default 0,
    paused_at           timestamptz,
    paused_seconds      int           not null default 0,
    auto_pause_seconds  int           not null default 0,
    final_seq           int,
    ended_at            timestamptz,
    submitted_at        timestamptz,
    submit_kind         varchar(16)   check (submit_kind in ('ONLINE', 'TIME_UP', 'ENDED_BY_STAFF', 'LATE_SYNC', 'INCOMPLETE_SYNC')),
    synced_late         boolean       not null default false,
    handover_status     varchar(8)    not null default 'NONE' check (handover_status in ('NONE', 'PENDING', 'DONE')),
    handover_tries      int           not null default 0,
    handover_error      varchar(300),
    handed_over_at      timestamptz,
    receipt_sent_at     timestamptz,
    created_at          timestamptz   not null,
    updated_at          timestamptz   not null,
    version             int           not null default 0
);
create index attempts_sitting on attempts (sitting_id);
create index attempts_exam on attempts (tenant_id, exam_id);
create unique index attempts_receipt on attempts (tenant_id, receipt_code);
create index attempts_handover on attempts (handover_status) where handover_status = 'PENDING';
create index attempts_waiting on attempts (status) where status <> 'SUBMITTED';

-- Every change a candidate's browser saved, stored once: (attempt, seq) is the browser's own sequence number.
create table answer_events (
    attempt_id   uuid          not null references attempts (id) on delete cascade,
    seq          int           not null,
    tenant_id    uuid          not null,
    question_id  varchar(100)  not null,
    answer       text,
    client_at    timestamptz,
    received_at  timestamptz   not null,
    rejected     varchar(20),  -- refused (not on her paper, before the start, after her time): kept so the seq counts as received
    primary key (attempt_id, seq)
);

-- The latest answer per question (the highest seq wins, whatever order the events arrive in).
create table answers (
    attempt_id   uuid          not null references attempts (id) on delete cascade,
    question_id  varchar(100)  not null,
    tenant_id    uuid          not null,
    seq          int           not null,
    answer       text,
    answered_at  timestamptz,
    updated_at   timestamptz   not null,
    primary key (attempt_id, question_id)
);

create table incidents (
    id             uuid primary key,
    tenant_id      uuid          not null,
    sitting_id     uuid          not null references sittings (id) on delete cascade,
    kind           varchar(20)   not null,
    seat           varchar(8),
    candidate_id   uuid,
    candidate_name varchar(200),
    note           varchar(500),
    at             timestamptz   not null,
    by_user        uuid,
    by_name        varchar(200)
);
create index incidents_sitting on incidents (sitting_id, at);

-- A room's hall link (the key the hall computers open) and its out-of-order seats.
create table room_setups (
    room_id       uuid primary key,
    tenant_id     uuid          not null,
    centre_id     uuid          not null,
    hall_key      varchar(40)   not null unique,
    out_of_order  text,
    note          varchar(300),
    updated_at    timestamptz   not null
);
