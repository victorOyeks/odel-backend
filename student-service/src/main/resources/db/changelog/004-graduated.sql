--liquibase formatted sql

--changeset odel:004-graduated
-- B11: a student who has met the programme's requirements becomes GRADUATED when the next session starts. She keeps her
-- results and statements, cannot register, and her home page says so.
alter table students drop constraint if exists students_status_check;
alter table students add constraint students_status_check check (status in ('IMPORTED', 'INVITED', 'ACTIVE', 'SUSPENDED', 'GRADUATED'));
