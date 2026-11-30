--liquibase formatted sql

--changeset odel:001-reporting
-- Reporting (B7): the store behind every dashboard, rebuilt for a university by each refresh (every 15 minutes) from the other
-- services' internal APIs. A row per student (activity, inactivity, attendance), per centre, programme and course (JSON kept in text
-- columns, read and written by the service), the university's totals, one weekly-active point per semester week (for the university
-- and each centre), totals per semester (for "on last semester / session"), the refresh runs, and each university's settings.
-- Every row carries the university.

create table settings (
    tenant_id            uuid primary key,
    inactive_days        int           not null default 14,
    weekly_active_target int           not null default 65,
    updated_at           timestamptz   not null,
    updated_by_name      varchar(200)
);

create table refresh_runs (
    id           uuid primary key,
    tenant_id    uuid          not null,
    trigger      varchar(20)   not null,
    status       varchar(20)   not null,
    started_at   timestamptz   not null,
    finished_at  timestamptz,
    duration_ms  bigint,
    students     int,
    message      varchar(500),
    by_name      varchar(200)
);
create index refresh_runs_tenant on refresh_runs (tenant_id, started_at desc);

create table university_snapshot (
    tenant_id    uuid primary key,
    semester_id  uuid,
    computed_at  timestamptz   not null,
    nightly_at   timestamptz,
    data         text          not null
);

create table student_snapshot (
    tenant_id           uuid          not null,
    student_id          uuid          not null,
    user_id             uuid,
    matric_number       varchar(40),
    full_name           varchar(200),
    programme_id        uuid,
    programme_code      varchar(40),
    programme_name      varchar(200),
    level               int,
    centre_id           uuid,
    centre_name         varchar(200),
    status              varchar(20),
    registered          boolean       not null,
    course_count        int           not null,
    total_units         int           not null,
    fee_paid            boolean       not null,
    last_active_at      timestamptz,
    active_week         boolean       not null,
    inactive            boolean       not null,
    days_inactive       int           not null,
    attendance_percent  int,
    primary key (tenant_id, student_id)
);
create index student_snapshot_centre on student_snapshot (tenant_id, centre_id);

create table centre_snapshot (
    tenant_id  uuid not null,
    centre_id  uuid not null,
    data       text not null,
    primary key (tenant_id, centre_id)
);

create table programme_snapshot (
    tenant_id     uuid not null,
    programme_id  uuid not null,
    data          text not null,
    primary key (tenant_id, programme_id)
);

create table course_snapshot (
    tenant_id  uuid not null,
    course_id  uuid not null,
    data       text not null,
    primary key (tenant_id, course_id)
);

-- scope_id: a centre, or 00000000-0000-0000-0000-000000000000 for the whole university.
create table weekly_active (
    tenant_id    uuid          not null,
    semester_id  uuid          not null,
    week         int           not null,
    scope_id     uuid          not null,
    percent      int,
    updated_at   timestamptz   not null,
    primary key (tenant_id, semester_id, week, scope_id)
);

create table term_totals (
    tenant_id             uuid          not null,
    semester_id           uuid          not null,
    scope_id              uuid          not null,
    session_id            uuid,
    students              int           not null,
    lecturers             int,
    full_content_percent  int,
    pass_rate             int,
    results_published     int,
    results_total         int,
    updated_at            timestamptz   not null,
    primary key (tenant_id, semester_id, scope_id)
);
