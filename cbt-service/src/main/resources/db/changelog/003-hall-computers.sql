--liquibase formatted sql

--changeset odel:003-hall-computers
-- Enrolled hall computers (owner decision of 30 Nov 2026): the hall link alone no longer signs a candidate in. Each computer of a room
-- is set up once with a short setup code from the exam-day console; the server gives it a long random secret (only its SHA-256 is kept
-- here) that it sends as X-Cbt-Computer. Enrolment belongs to the room (room_setups), not to a sitting, so every slot and make-up in
-- that room reuses it; it runs out ODEL_CBT_COMPUTER_DAYS (30) after it was set up, and the invigilator can remove a computer at any time.
create table hall_setup_codes (
    id               uuid primary key,
    tenant_id        uuid          not null,
    room_id          uuid          not null references room_setups (room_id) on delete cascade,
    code_hash        varchar(64)   not null,
    expires_at       timestamptz   not null,
    created_by       uuid,
    created_by_name  varchar(200),
    uses             int           not null default 0,
    created_at       timestamptz   not null
);
create index hall_setup_codes_room on hall_setup_codes (room_id, code_hash);

create table hall_computers (
    id               uuid primary key,
    tenant_id        uuid          not null,
    room_id          uuid          not null references room_setups (room_id) on delete cascade,
    centre_id        uuid          not null,
    secret_hash      varchar(64)   not null unique,
    label            varchar(20),
    setup_code_id    uuid,
    enrolled_at      timestamptz   not null,
    expires_at       timestamptz   not null,
    last_seen_at     timestamptz,
    removed_at       timestamptz,
    removed_by_name  varchar(200),
    removed_reason   varchar(300)
);
create index hall_computers_room on hall_computers (room_id);

-- the computer an attempt last signed in on (a removed computer stops the attempts signed in there)
alter table attempts add column computer_id uuid;
create index attempts_computer on attempts (computer_id);
