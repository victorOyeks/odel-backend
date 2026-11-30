--liquibase formatted sql

--changeset odel:003-semester-close
-- B11 close the semester, start the next. A semester is OPEN until the ODeL director closes it (registrations frozen, content
-- archived, carry-overs, probation and graduation worked out); the 2nd semester is opened with its dates and fee; the next session
-- is started from the previous one (staffing copied, students promoted, reversible for 24 hours).
alter table semesters add column status varchar(10) not null default 'OPEN' check (status in ('OPEN', 'CLOSED'));
alter table semesters add column closed_at timestamptz;
alter table semesters add column closed_by uuid;
alter table semesters add column closed_by_name varchar(200);
alter table semesters add column close_summary text;  -- JSON: what the close did (counts)
alter table semesters add column opened_at timestamptz;
alter table semesters add column opened_by_name varchar(200);

alter table sessions add column started_from_session_id uuid references sessions (id);
alter table sessions add column copy_summary text;    -- JSON: the staffing copy (copied, skipped)
create index sessions_started_from_idx on sessions (tenant_id, started_from_session_id);

-- One row per promotion applied when a session starts; changes holds each student's level and status before and after, for undo.
create table promotions (
    id              uuid primary key,
    tenant_id       uuid         not null,
    session_id      uuid         not null references sessions (id),
    from_session_id uuid         not null references sessions (id),
    status          varchar(10)  not null check (status in ('APPLIED', 'UNDONE')),
    applied_at      timestamptz  not null,
    applied_by      uuid,
    applied_by_name varchar(200),
    undo_until      timestamptz  not null,
    undone_at       timestamptz,
    undone_by_name  varchar(200),
    counts          text         not null,  -- JSON {"promoted","stayed","graduated"}
    changes         text         not null   -- JSON [{"studentId","fromLevel","toLevel","fromStatus","toStatus"}]
);
create index promotions_session_idx on promotions (tenant_id, session_id, applied_at desc);
