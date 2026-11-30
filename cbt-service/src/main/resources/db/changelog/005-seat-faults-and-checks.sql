--liquibase formatted sql

--changeset odel:005-seat-faults-and-checks
-- B7 Centres (CD-04b, CD-04d, CD-04g): a fault per out-of-order seat (when it was reported, by whom, why, when it should be back, and
-- when it was fixed), so a repaired computer can be put back in service and the room's history shown; and the routine computer check
-- ("Last checked 9 Feb by Bisi Ade"). room_setups.out_of_order stays the set the exam capacity is worked out from.
create table seat_faults (
    id            uuid primary key,
    tenant_id     uuid          not null,
    room_id       uuid          not null,
    centre_id     uuid          not null,
    seat          varchar(10)   not null,
    note          varchar(300),
    back_by       date,
    reported_at   timestamptz   not null,
    reported_by   varchar(200),
    fixed_on      date,
    fixed_at      timestamptz,
    fixed_by      varchar(200),
    fix_note      varchar(300)
);
create index seat_faults_room on seat_faults (room_id, reported_at);
-- One open fault per seat.
create unique index seat_faults_open_uq on seat_faults (room_id, seat) where fixed_at is null;

create table room_checks (
    id            uuid primary key,
    tenant_id     uuid          not null,
    room_id       uuid          not null,
    centre_id     uuid          not null,
    checked_on    date          not null,
    all_working   boolean       not null,
    faulty_seats  varchar(1000),
    note          varchar(300),
    by_user_id    uuid,
    by_name       varchar(200),
    created_at    timestamptz   not null
);
create index room_checks_room on room_checks (room_id, checked_on desc, created_at desc);
