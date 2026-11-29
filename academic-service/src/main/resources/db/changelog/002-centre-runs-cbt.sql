--liquibase formatted sql

--changeset odel:002-centre-runs-cbt
-- B5 Exams and CBT: a per-centre "Runs CBT" switch. Centres that already have computers start with it on (on dev: Akure and
-- Lagos (Ikeja)); the ODeL admin turns it on or off per centre. Only those centres' rooms take CBT sittings.
alter table centres add column runs_cbt boolean not null default false;
update centres c set runs_cbt = true where exists (select 1 from rooms r where r.centre_id = c.id and r.computers > 0);
