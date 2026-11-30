--liquibase formatted sql

--changeset odel:002-proctoring
-- B10 online proctored exams: an exam may be sat from home with the camera on (PR-03 rules on the exam), one sitting per student
-- (check, consent, start, answers kept as she goes, warnings, the review), the events of a sitting (tab switches, copies, another
-- device…), and the webcam photos (stored like content documents, with a size cap and deleted after the exam's keep period).
alter table exams add column online_proctored          boolean not null default false;
alter table exams add column opens_at                  timestamptz;
alter table exams add column closes_at                 timestamptz;
alter table exams add column snapshot_interval_seconds int     not null default 30;
alter table exams add column snapshot_gap_minutes      int     not null default 2;
alter table exams add column snapshot_max_kb           int     not null default 300;
alter table exams add column max_warnings              int     not null default 3;
alter table exams add column allowed_tab_switches      int     not null default 1;
alter table exams add column keep_snapshots_days       int     not null default 90;
create index exams_online on exams (tenant_id, semester_id) where online_proctored;

create table online_sittings (
    id                 uuid primary key,
    tenant_id          uuid          not null,
    exam_id            uuid          not null references exams (id),
    student_id         uuid          not null,
    user_id            uuid          not null,
    matric_number      varchar(40)   not null,
    full_name          varchar(200)  not null,
    centre_name        varchar(200),
    status             varchar(12)   not null check (status in ('CHECKING', 'IN_PROGRESS', 'SUBMITTED')),
    camera_ok          boolean       not null default false,
    browser            varchar(200),
    browser_ok         boolean       not null default false,
    screen_width       int,
    screen_height      int,
    checked_at         timestamptz,
    consent_at         timestamptz,
    device_id          varchar(100),
    paper_id           uuid,
    started_at         timestamptz,
    ends_at            timestamptz,
    submitted_at       timestamptz,
    submit_reason      varchar(20),
    answers            text,
    answers_saved_at   timestamptz,
    warnings           int           not null default 0,
    tab_switches       int           not null default 0,
    other_devices      int           not null default 0,
    snapshots          int           not null default 0,
    last_snapshot_at   timestamptz,
    flags              text,
    flag_count         int           not null default 0,
    review             varchar(10)   not null default 'NONE' check (review in ('NONE', 'PENDING', 'CLEARED', 'REFERRED')),
    review_note        varchar(1000),
    reviewed_by_name   varchar(200),
    reviewed_at        timestamptz,
    outcome            varchar(10)   check (outcome in ('CLEARED', 'MARK_ZERO')),
    outcome_note       varchar(1000),
    outcome_by_name    varchar(200),
    outcome_at         timestamptz,
    created_at         timestamptz   not null,
    updated_at         timestamptz   not null,
    unique (exam_id, student_id)
);
create index online_sittings_exam on online_sittings (tenant_id, exam_id, review, flag_count desc);
create index online_sittings_running on online_sittings (status, ends_at) where status = 'IN_PROGRESS';

create table proctor_events (
    id          uuid primary key,
    tenant_id   uuid          not null,
    sitting_id  uuid          not null references online_sittings (id),
    kind        varchar(20)   not null,
    detail      varchar(500),
    at          timestamptz   not null
);
create index proctor_events_sitting on proctor_events (sitting_id, at);

create table proctor_snapshots (
    id           uuid primary key,
    tenant_id    uuid          not null,
    sitting_id   uuid          not null references online_sittings (id),
    exam_id      uuid          not null,
    file_key     varchar(300)  not null unique,
    size_bytes   bigint        not null,
    taken_at     timestamptz   not null,
    received_at  timestamptz   not null,
    delete_after timestamptz   not null,
    deleted_at   timestamptz
);
create index proctor_snapshots_sitting on proctor_snapshots (sitting_id, taken_at);
create index proctor_snapshots_due on proctor_snapshots (delete_after) where deleted_at is null;
