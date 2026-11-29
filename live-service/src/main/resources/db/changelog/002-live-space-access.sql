--liquibase formatted sql

--changeset odel:002-live-space-access
-- Meet rooms are now made through the Meet REST API (so their access can be set): the room's name ("spaces/…") and the access Google
-- gave it (OPEN, TRUSTED, RESTRICTED or DEFAULT). Null on classes made before (Calendar-created rooms, Google's default access).
-- A 30-minute reminder whose time had passed when the class was scheduled or moved is skipped, as the day-before one already was.
alter table series add column space_name varchar(200);
alter table series add column access_type varchar(20);
alter table classes add column reminder_soon_skipped boolean not null default false;
