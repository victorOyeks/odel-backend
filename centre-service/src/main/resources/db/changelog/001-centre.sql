--liquibase formatted sql

--changeset odel:001-centre
-- B7 Centres (centre-service): in-person sessions at a study centre (tutorials and paper-exam sittings) with their list of expected
-- students and each one's mark (present, late, absent; by tick, QR, typed code, an offline batch or a correction), corrections with a
-- reason, offline batches (idempotent by the browser's batch id), refused check-ins (not on the list), notes on a student, the parts
-- of a centre's profile kept here (opening hours, power backup, an approved phone), profile change requests, and messages with a row
-- per recipient (the email's id in notification-service for its delivery status). Every row carries the university.

create table sessions (
    id                  uuid primary key,
    tenant_id           uuid          not null,
    centre_id           uuid          not null,
    centre_name         varchar(200)  not null,
    semester_id         uuid,
    kind                varchar(20)   not null,
    course_id           uuid          not null,
    course_code         varchar(20)   not null,
    course_title        varchar(200)  not null,
    title               varchar(200),
    room_id             uuid,
    room_name           varchar(100),
    starts_at           timestamptz   not null,
    ends_at             timestamptz   not null,
    facilitator         varchar(200),
    late_after_minutes  int           not null,
    status              varchar(20)   not null,
    cancel_reason       varchar(300),
    check_in_open       boolean       not null default false,
    check_in_opened_at  timestamptz,
    check_in_closed_at  timestamptz,
    qr_key              varchar(64)   not null,
    saved_at            timestamptz,
    saved_by            varchar(200),
    created_by_id       uuid,
    created_by_name     varchar(200),
    created_at          timestamptz   not null,
    updated_at          timestamptz   not null
);
create index sessions_centre on sessions (tenant_id, centre_id, starts_at);
create index sessions_open on sessions (tenant_id, check_in_open) where check_in_open;

create table session_students (
    id                uuid primary key,
    tenant_id         uuid          not null,
    session_id        uuid          not null references sessions (id),
    student_id        uuid          not null,
    user_id           uuid,
    matric_number     varchar(40)   not null,
    full_name         varchar(200)  not null,
    mark              varchar(10),
    source            varchar(12),
    marked_at         timestamptz,
    marked_by         varchar(200),
    script_collected  boolean       not null default false,
    unique (session_id, student_id)
);
create index session_students_marked on session_students (tenant_id, marked_at);

create table attendance_corrections (
    id          uuid primary key,
    tenant_id   uuid          not null,
    session_id  uuid          not null references sessions (id),
    student_id  uuid          not null,
    full_name   varchar(200)  not null,
    from_mark   varchar(10),
    to_mark     varchar(10),
    reason      varchar(500)  not null,
    by_name     varchar(200),
    at          timestamptz   not null
);
create index attendance_corrections_session on attendance_corrections (session_id, at);

create table offline_batches (
    id           uuid primary key,
    tenant_id    uuid          not null,
    batch_id     uuid          not null,
    session_id   uuid          not null references sessions (id),
    applied      int           not null,
    ignored      int           not null,
    received_at  timestamptz   not null,
    unique (tenant_id, batch_id)
);

create table check_in_refusals (
    id             uuid primary key,
    tenant_id      uuid          not null,
    session_id     uuid          not null references sessions (id),
    student_id     uuid,
    full_name      varchar(200),
    matric_number  varchar(40),
    reason         varchar(20)   not null,
    at             timestamptz   not null
);
create index check_in_refusals_session on check_in_refusals (session_id, at);

create table notes (
    id          uuid primary key,
    tenant_id   uuid          not null,
    centre_id   uuid          not null,
    student_id  uuid          not null,
    body        varchar(2000) not null,
    by_user_id  uuid,
    by_name     varchar(200),
    created_at  timestamptz   not null
);
create index notes_student on notes (tenant_id, student_id, created_at desc);

create table centre_profiles (
    centre_id      uuid primary key,
    tenant_id      uuid          not null,
    opening_hours  varchar(200),
    power_backup   varchar(200),
    phone          varchar(30),
    updated_at     timestamptz   not null
);

create table change_requests (
    id                 uuid primary key,
    tenant_id          uuid          not null,
    centre_id          uuid          not null,
    centre_name        varchar(200)  not null,
    field              varchar(20)   not null,
    current_value      varchar(200),
    proposed           varchar(200)  not null,
    reason             varchar(500),
    status             varchar(12)   not null,
    requested_by_id    uuid,
    requested_by_name  varchar(200),
    requested_at       timestamptz   not null,
    decided_by_name    varchar(200),
    decided_at         timestamptz,
    decline_reason     varchar(500)
);
create index change_requests_centre on change_requests (tenant_id, centre_id, requested_at desc);
-- One open request per field of a centre.
create unique index change_requests_open_uq on change_requests (centre_id, field) where status = 'PENDING';

create table messages (
    id               uuid primary key,
    tenant_id        uuid          not null,
    centre_id        uuid,
    centre_name      varchar(200),
    subject          varchar(150)  not null,
    body             varchar(5000) not null,
    sender_id        uuid,
    sender_name      varchar(200),
    sender_role      varchar(40),
    audience         varchar(300)  not null,
    recipient_count  int           not null,
    created_at       timestamptz   not null
);
create index messages_centre on messages (tenant_id, centre_id, created_at desc);

create table message_recipients (
    id                uuid primary key,
    tenant_id         uuid          not null,
    message_id        uuid          not null references messages (id),
    kind              varchar(10)   not null,
    person_id         uuid,
    user_id           uuid,
    name              varchar(200)  not null,
    matric_number     varchar(40),
    role_label        varchar(40),
    copy              boolean       not null default false,
    email             varchar(320),
    email_message_id  uuid
);
create index message_recipients_message on message_recipients (message_id);
