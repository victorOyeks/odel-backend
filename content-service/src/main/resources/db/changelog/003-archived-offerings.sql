--liquibase formatted sql

--changeset odel:003-archived-offerings
-- B11: when the ODeL director closes a semester its courses become a read-only archive. Students who took a course keep reading
-- it; nobody can change its content any more.
alter table offerings add column archived_at timestamptz;
