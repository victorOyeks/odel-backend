--liquibase formatted sql

--changeset odel:001-live
-- Live classes (B4): each lecturer's Google connection (refresh token encrypted), class series (Meet or a pasted link), the classes
-- themselves with their reminders, move/cancel, attendance and recording state, the participants Meet or a CSV reported, and each
-- student's attendance per class. Every row carries the university.

create table google_accounts (
    id                uuid primary key,
    tenant_id         uuid          not null,
    user_id           uuid          not null,
    email             varchar(320),
    refresh_token     text          not null,   -- AES-GCM, key from the environment
    access_token      text,                      -- AES-GCM
    access_expires_at timestamptz,
    scopes            varchar(1000),
    status            varchar(20)   not null check (status in ('CONNECTED', 'NEEDS_RECONNECT')),
    connected_at      timestamptz   not null,
    last_error        varchar(300),
    reconnect_told_at timestamptz,
    updated_at        timestamptz   not null,
    unique (tenant_id, user_id)
);

create table series (
    id              uuid primary key,
    tenant_id       uuid          not null,
    course_id       uuid          not null,
    course_code     varchar(20)   not null,
    course_title    varchar(200)  not null,
    semester_id     uuid          not null,
    session_id      uuid          not null,
    host_user_id    uuid          not null,
    host_name       varchar(200)  not null,
    mode            varchar(12)   not null check (mode in ('GOOGLE_MEET', 'LINK')),
    link_provider   varchar(12)   check (link_provider in ('GOOGLE_MEET', 'ZOOM', 'TEAMS', 'OTHER')),
    join_url        varchar(2000),
    event_id        varchar(200),
    meeting_code    varchar(100),
    link_status     varchar(10)   not null check (link_status in ('READY', 'FAILED')),
    link_error      varchar(300),
    recurring       boolean       not null,
    notify_students boolean       not null default true,
    created_by      uuid          not null,
    created_by_name varchar(200)  not null,
    created_at      timestamptz   not null,
    updated_at      timestamptz   not null
);
create index series_course on series (tenant_id, course_id, semester_id);

create table classes (
    id                         uuid primary key,
    tenant_id                  uuid          not null,
    series_id                  uuid          not null references series (id) on delete cascade,
    number                     int           not null,
    course_id                  uuid          not null,
    course_code                varchar(20)   not null,
    course_title               varchar(200)  not null,
    semester_id                uuid          not null,
    host_user_id               uuid          not null,
    title                      varchar(120)  not null,
    note                       varchar(500),
    starts_at                  timestamptz   not null,
    ends_at                    timestamptz   not null,
    duration_minutes           int           not null,
    original_starts_at         timestamptz   not null,   -- the provider's instance id is built from it
    status                     varchar(10)   not null check (status in ('SCHEDULED', 'CANCELLED')),
    cancelled_at               timestamptz,
    cancelled_by_name          varchar(200),
    cancel_message             varchar(500),
    moved_from                 timestamptz,
    moved_at                   timestamptz,
    move_message               varchar(500),
    told_count                 int,
    told_at                    timestamptz,
    reminder_day_at            timestamptz,
    reminder_day_skipped       boolean       not null default false,
    reminder_soon_at           timestamptz,
    attendance_status          varchar(15)   not null default 'NONE' check (attendance_status in ('NONE', 'COLLECTING', 'READY', 'NOT_AVAILABLE')),
    attendance_source          varchar(5)    check (attendance_source in ('MEET', 'CSV')),
    attendance_checked_at      timestamptz,
    attendance_at              timestamptz,
    recording_status           varchar(15)   not null default 'NONE' check (recording_status in ('NONE', 'WAITING', 'COPYING', 'PREPARING',
                                   'PUBLISHED', 'HIDDEN', 'NOT_FOUND', 'NOT_RECORDED', 'FAILED', 'MANUAL')),
    recording_checks           int           not null default 0,
    recording_checked_at       timestamptz,
    recording_attempts         int           not null default 0,
    recording_file_id          varchar(200),
    recording_item_id          uuid,
    recording_offering_id      uuid,
    recording_week_number      int,
    recording_duration_seconds int,
    recording_size_bytes       bigint,
    recording_error            varchar(300),
    recording_published_at     timestamptz,
    recording_changed_by_name  varchar(200),
    recording_changed_at       timestamptz,
    created_at                 timestamptz   not null,
    updated_at                 timestamptz   not null,
    version                    int           not null default 0
);
create index classes_series on classes (series_id, number);
create index classes_course on classes (tenant_id, course_id, semester_id, starts_at);
create index classes_host on classes (tenant_id, host_user_id, starts_at);
create index classes_due on classes (starts_at) where status = 'SCHEDULED';

-- Everyone Meet or a CSV said was in the class, and who they were matched to.
create table participants (
    id               uuid primary key,
    tenant_id        uuid          not null,
    class_id         uuid          not null references classes (id) on delete cascade,
    display_name     varchar(300)  not null,
    email            varchar(320),
    minutes          int           not null,
    first_joined_at  timestamptz,
    last_left_at     timestamptz,
    intervals        text,         -- "start/end,start/end" (epoch seconds), merged
    source           varchar(5)    not null check (source in ('MEET', 'CSV')),
    match_state      varchar(10)   not null check (match_state in ('AUTO', 'MANUAL', 'UNMATCHED', 'DISMISSED', 'HOST')),
    student_id       uuid,
    decided_by_name  varchar(200),
    decided_at       timestamptz
);
create index participants_class on participants (class_id);

-- One row per registered student once attendance is in (absent rows included).
create table attendance (
    id               uuid primary key,
    tenant_id        uuid          not null,
    class_id         uuid          not null references classes (id) on delete cascade,
    student_id       uuid          not null,
    user_id          uuid,
    matric_number    varchar(40)   not null,
    full_name        varchar(200)  not null,
    centre_id        uuid,
    centre_name      varchar(200),
    minutes          int           not null default 0,
    first_joined_at  timestamptz,
    last_left_at     timestamptz,
    late             boolean       not null default false,
    auto_status      varchar(8)    not null check (auto_status in ('PRESENT', 'ABSENT')),
    status           varchar(8)    not null check (status in ('PRESENT', 'ABSENT')),
    changed_by       uuid,
    changed_by_name  varchar(200),
    change_reason    varchar(300),
    changed_at       timestamptz,
    unique (class_id, student_id)
);
create index attendance_student on attendance (tenant_id, student_id);
