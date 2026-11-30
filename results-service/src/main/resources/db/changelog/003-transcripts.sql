--liquibase formatted sql

--changeset odel:003-transcripts
-- B10 transcripts: a student asks (official by email, courier or collection, or a student copy), the Registry checks, holds with a
-- message, rejects with a reason or signs. Signing creates the verification code (checked on the same public page as statements).
create table transcript_requests (
    id               uuid primary key,
    tenant_id        uuid           not null,
    seq              int            not null,
    number           varchar(20)    not null,
    student_id       uuid           not null,
    user_id          uuid,
    matric_number    varchar(40)    not null,
    full_name        varchar(200)   not null,
    programme        varchar(200),
    type             varchar(20)    not null check (type in ('OFFICIAL', 'STUDENT_COPY')),
    delivery         varchar(20)    check (delivery in ('EMAIL', 'COURIER', 'COLLECT')),
    receiver_name    varchar(200),
    receiver_email   varchar(320),
    address          varchar(500),
    purpose          varchar(300),
    fee              int            not null,
    status           varchar(20)    not null check (status in ('TO_CHECK', 'ON_HOLD', 'SIGNED', 'REJECTED')),
    hold_reason      varchar(300),
    hold_message     varchar(1000),
    held_at          timestamptz,
    held_by_name     varchar(200),
    code             varchar(20)    unique,
    cgpa             numeric(4, 2),
    covers           varchar(300),
    signed_at        timestamptz,
    signed_by_name   varchar(200),
    rejected_reason  varchar(1000),
    rejected_at      timestamptz,
    rejected_by_name varchar(200),
    created_at       timestamptz    not null,
    updated_at       timestamptz    not null,
    unique (tenant_id, seq)
);
create index transcript_requests_status on transcript_requests (tenant_id, status, created_at desc);
create index transcript_requests_student on transcript_requests (tenant_id, student_id, created_at desc);

-- A transcript needs every hold of the student, whatever the semester.
create index if not exists holds_student_status on holds (student_id, status);
