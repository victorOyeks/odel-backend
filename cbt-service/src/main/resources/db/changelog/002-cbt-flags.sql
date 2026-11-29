--liquibase formatted sql

--changeset odel:002-cbt-flags
-- "Flag for review" follows the candidate to another computer: a flag or unflag is a sequenced sync event like an answer change
-- (stored once by (attempt, seq); flag is null for an answer event), and the latest flag state per question is kept here (the highest
-- seq wins). Flags never count towards marking and are not handed to exam-service.
alter table answer_events add column flag boolean;

create table flags (
    attempt_id   uuid          not null references attempts (id) on delete cascade,
    question_id  varchar(100)  not null,
    tenant_id    uuid          not null,
    seq          int           not null,
    flagged      boolean       not null,
    updated_at   timestamptz   not null,
    primary key (attempt_id, question_id)
);
