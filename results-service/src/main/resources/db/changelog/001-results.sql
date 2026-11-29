--liquibase formatted sql

--changeset odel:001-results
-- Results (B6): the university's approval chain, a score sheet per course and semester with a row per registered student (coursework,
-- exam, total, grade), the sheet's timeline (submitted, returned, approved, Senate, published), Senate's decisions, changes after
-- submission, publications (now or scheduled), holds (conduct or the university's request, never fees), each student's semester
-- (GPA, CGPA, standing) as published, statements with their verification codes, earlier results imported for CGPA history, the
-- university portal sync (batches and a record per result), and coursework uploads with their row report. Every row carries the
-- university. JSON is kept in text columns (the service reads and writes it).

create table settings (
    id               uuid primary key,
    tenant_id        uuid          not null unique,
    steps            varchar(200)  not null,
    updated_at       timestamptz   not null,
    updated_by_name  varchar(200)
);

create table sheets (
    id                 uuid primary key,
    tenant_id          uuid          not null,
    course_id          uuid          not null,
    course_code        varchar(20)   not null,
    course_title       varchar(200)  not null,
    units              int           not null,
    level              int           not null,
    semester_id        uuid          not null,
    session_id         uuid          not null,
    session_name       varchar(20)   not null,
    semester_number    int           not null,
    department_id      uuid,
    faculty_id         uuid,
    lecturer_id        uuid,
    status             varchar(12)   not null check (status in ('DRAFT', 'SUBMITTED', 'RETURNED', 'APPROVED', 'PUBLISHED')),
    step               int           not null default 0,
    ca_source          varchar(12)   not null default 'TYPED' check (ca_source in ('TYPED', 'UPLOADED', 'COURSEWORK')),
    rules              text,
    submitted_at       timestamptz,
    approved_at        timestamptz,
    published_at       timestamptz,
    publication_id     uuid,
    refreshed_at       timestamptz,
    created_at         timestamptz   not null,
    updated_at         timestamptz   not null,
    unique (tenant_id, course_id, semester_id)
);
create index sheets_semester on sheets (tenant_id, semester_id, status);

create table sheet_rows (
    id              uuid primary key,
    tenant_id       uuid          not null,
    sheet_id        uuid          not null references sheets (id),
    student_id      uuid          not null,
    user_id         uuid,
    matric_number   varchar(40)   not null,
    full_name       varchar(200)  not null,
    centre_id       uuid,
    centre_name     varchar(200),
    programme_id    uuid,
    level           int,
    ca              numeric(6, 2),
    exam            numeric(6, 2),
    exam_max        numeric(6, 2),
    exam_source     varchar(8)    not null default 'NONE' check (exam_source in ('EXAM', 'TYPED', 'CHANGE', 'NONE')),
    exam_status     varchar(20)   not null default 'NONE',
    decision        varchar(12)   check (decision in ('ABSENT', 'INCOMPLETE')),
    total           int,
    grade           varchar(4),
    point           int,
    changed         boolean       not null default false,
    updated_at      timestamptz   not null,
    unique (sheet_id, student_id)
);
create index sheet_rows_student on sheet_rows (tenant_id, student_id);

create table sheet_events (
    id          uuid primary key,
    tenant_id   uuid          not null,
    sheet_id    uuid          not null references sheets (id),
    action      varchar(24)   not null,
    step_kind   varchar(16),
    comment     varchar(1000),
    answer      varchar(1000),
    actor_id    uuid,
    actor_name  varchar(200)  not null,
    actor_role  varchar(30),
    at          timestamptz   not null
);
create index sheet_events_sheet on sheet_events (sheet_id, at);

create table senate_decisions (
    id              uuid primary key,
    tenant_id       uuid          not null,
    semester_id     uuid          not null,
    decision        varchar(14)   not null check (decision in ('APPROVED', 'NOT_APPROVED')),
    minute_ref      varchar(60)   not null,
    meeting_on      date          not null,
    comment         varchar(1000),
    sheets          int           not null,
    recorded_by     uuid,
    recorded_by_name varchar(200) not null,
    at              timestamptz   not null
);

create table change_requests (
    id                 uuid primary key,
    tenant_id          uuid          not null,
    sheet_id           uuid          not null references sheets (id),
    semester_id        uuid          not null,
    student_id         uuid          not null,
    part               varchar(4)    not null check (part in ('CA', 'EXAM')),
    old_score          numeric(6, 2),
    new_score          numeric(6, 2) not null,
    old_total          int,
    new_total          int,
    old_grade          varchar(4),
    new_grade          varchar(4),
    old_point          int,
    new_point          int,
    reason             varchar(1000) not null,
    evidence           varchar(1000) not null,
    evidence_key       varchar(300),
    status             varchar(18)   not null check (status in ('WAITING_HOD', 'WAITING_DIRECTOR', 'APPLIED', 'DECLINED')),
    requested_by       uuid          not null,
    requested_by_name  varchar(200)  not null,
    requested_at       timestamptz   not null,
    hod_by_name        varchar(200),
    hod_at             timestamptz,
    director_by_name   varchar(200),
    director_at        timestamptz,
    declined_by_name   varchar(200),
    declined_at        timestamptz,
    declined_step      varchar(10),
    decline_reason     varchar(1000),
    gpa_before         numeric(4, 2),
    gpa_after          numeric(4, 2),
    cgpa_before        numeric(4, 2),
    cgpa_after         numeric(4, 2),
    senate_noted_at    timestamptz,
    senate_minute_ref  varchar(60)
);
create index change_requests_status on change_requests (tenant_id, status);
create unique index change_requests_open on change_requests (sheet_id, student_id) where status in ('WAITING_HOD', 'WAITING_DIRECTOR');

create table publications (
    id             uuid primary key,
    tenant_id      uuid          not null,
    semester_id    uuid          not null,
    status         varchar(10)   not null check (status in ('SCHEDULED', 'DONE', 'CANCELLED')),
    scheduled_for  timestamptz,
    published_at   timestamptz,
    by_id          uuid,
    by_name        varchar(200)  not null,
    released       int           not null default 0,
    held           int           not null default 0,
    sheets         int           not null default 0,
    created_at     timestamptz   not null
);
create unique index publications_one_schedule on publications (tenant_id, semester_id) where status = 'SCHEDULED';

create table holds (
    id                uuid primary key,
    tenant_id         uuid          not null,
    student_id        uuid          not null,
    semester_id       uuid          not null,
    reason            varchar(12)   not null check (reason in ('CONDUCT', 'UNIVERSITY')),
    note              varchar(500)  not null,
    status            varchar(10)   not null check (status in ('ACTIVE', 'RELEASED')),
    created_by_name   varchar(200)  not null,
    created_at        timestamptz   not null,
    released_by_name  varchar(200),
    released_at       timestamptz
);
create unique index holds_active on holds (tenant_id, student_id, semester_id) where status = 'ACTIVE';

create table terms (
    id                uuid primary key,
    tenant_id         uuid          not null,
    student_id        uuid          not null,
    semester_id       uuid          not null,
    session_name      varchar(20)   not null,
    semester_number   int           not null,
    level             int,
    units             int           not null,
    points            int           not null,
    gpa               numeric(4, 2) not null,
    cum_units         int           not null,
    cum_points        int           not null,
    cgpa              numeric(4, 2) not null,
    units_passed      int           not null,
    cum_units_passed  int           not null,
    pending           int           not null default 0,
    standing          varchar(10)   not null,
    status            varchar(10)   not null check (status in ('RELEASED', 'HELD')),
    published_at      timestamptz   not null,
    amended_at        timestamptz,
    told_at           timestamptz,
    unique (tenant_id, student_id, semester_id)
);

create table statements (
    id            uuid primary key,
    tenant_id     uuid          not null,
    code          varchar(20)   not null unique,
    student_id    uuid          not null,
    semester_id   uuid          not null,
    version       int           not null,
    gpa           numeric(4, 2) not null,
    cgpa          numeric(4, 2) not null,
    issued_at     timestamptz   not null,
    replaced_at   timestamptz
);
create index statements_student on statements (tenant_id, student_id, semester_id);

create table history_results (
    id               uuid primary key,
    tenant_id        uuid          not null,
    student_id       uuid          not null,
    session_name     varchar(20)   not null,
    semester_number  int           not null,
    course_code      varchar(20)   not null,
    course_title     varchar(200),
    units            int           not null,
    grade            varchar(4)    not null,
    point            int           not null,
    total            int,
    imported_at      timestamptz   not null,
    imported_by_name varchar(200)
);
create index history_results_student on history_results (tenant_id, student_id);

create table sync_batches (
    id              uuid primary key,
    tenant_id       uuid          not null,
    semester_id     uuid          not null,
    kind            varchar(12)   not null check (kind in ('PUBLICATION', 'CHANGE', 'RELEASE')),
    mode            varchar(8)    not null,
    label           varchar(200)  not null,
    created_at      timestamptz   not null
);

create table sync_records (
    id               uuid primary key,
    tenant_id        uuid          not null,
    batch_id         uuid          not null references sync_batches (id),
    student_id       uuid          not null,
    sheet_id         uuid          not null,
    matric_number    varchar(40)   not null,
    full_name        varchar(200)  not null,
    course_code      varchar(20)   not null,
    status           varchar(14)   not null check (status in ('PENDING', 'ACCEPTED', 'REJECTED', 'SENT_BY_FILE')),
    reason           varchar(500),
    fix              varchar(500),
    attempts         int           not null default 0,
    log              text          not null default '[]',
    last_attempt_at  timestamptz,
    accepted_at      timestamptz
);
create index sync_records_batch on sync_records (batch_id, status);

create table ca_uploads (
    id          uuid primary key,
    tenant_id   uuid          not null,
    sheet_id    uuid          not null references sheets (id),
    file_name   varchar(200)  not null,
    rows_json   text          not null,
    status      varchar(10)   not null check (status in ('CHECKED', 'CONFIRMED')),
    created_at  timestamptz   not null
);
