--liquibase formatted sql

--changeset odel:002-timetable-and-issues
-- B10 centre tools. Room bookings that are not a course session (class viewing, mock CBT, meetings, revision, other), once or weekly
-- (a series), checked against the centre's sessions and other bookings for clashes; rooms taken out of use; and the centre issues log
-- (power, internet, equipment, security) with every update kept.
create table room_bookings (
    id               uuid primary key,
    tenant_id        uuid          not null,
    centre_id        uuid          not null,
    room_id          uuid          not null,
    room_name        varchar(100)  not null,
    type             varchar(20)   not null check (type in ('CLASS_VIEWING', 'MOCK_CBT', 'MEETING', 'REVISION', 'OTHER')),
    course_id        uuid,
    course_code      varchar(20),
    title            varchar(200)  not null,
    starts_at        timestamptz   not null,
    ends_at          timestamptz   not null,
    series_id        uuid,
    status           varchar(12)   not null check (status in ('SCHEDULED', 'CANCELLED')),
    cancel_reason    varchar(300),
    created_by_name  varchar(200),
    created_at       timestamptz   not null,
    updated_at       timestamptz   not null
);
create index room_bookings_room on room_bookings (tenant_id, room_id, starts_at);
create index room_bookings_centre on room_bookings (tenant_id, centre_id, starts_at);
create index room_bookings_series on room_bookings (series_id);
create index sessions_room on sessions (tenant_id, room_id, starts_at);

create table room_status (
    tenant_id   uuid          not null,
    room_id     uuid          not null,
    centre_id   uuid          not null,
    reason      varchar(300)  not null,
    since       timestamptz   not null,
    by_name     varchar(200),
    primary key (tenant_id, room_id)
);

create table centre_issues (
    id              uuid primary key,
    tenant_id       uuid          not null,
    centre_id       uuid          not null,
    centre_name     varchar(200)  not null,
    type            varchar(12)   not null check (type in ('POWER', 'INTERNET', 'EQUIPMENT', 'SECURITY', 'OTHER')),
    title           varchar(200)  not null,
    description     varchar(2000),
    room_id         uuid,
    room_name       varchar(100),
    affects_exams   boolean       not null default false,
    status          varchar(10)   not null check (status in ('OPEN', 'ASSIGNED', 'RESOLVED')),
    assigned_to     varchar(200),
    logged_by_id    uuid,
    logged_by_name  varchar(200)  not null,
    created_at      timestamptz   not null,
    updated_at      timestamptz   not null,
    resolved_at     timestamptz
);
create index centre_issues_centre on centre_issues (tenant_id, centre_id, status, created_at desc);
create index centre_issues_all on centre_issues (tenant_id, status, created_at desc);

create table centre_issue_updates (
    id           uuid primary key,
    tenant_id    uuid          not null,
    issue_id     uuid          not null references centre_issues (id),
    status_from  varchar(10),
    status_to    varchar(10)   not null,
    assigned_to  varchar(200),
    note         varchar(2000) not null,
    by_name      varchar(200)  not null,
    by_role      varchar(40),
    at           timestamptz   not null
);
create index centre_issue_updates_issue on centre_issue_updates (issue_id, at);
