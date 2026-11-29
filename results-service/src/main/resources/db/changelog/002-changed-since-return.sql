--liquibase formatted sql

--changeset odel:002-changed-since-return
-- A row's values when its sheet was last returned to the lecturer (HOD, faculty board, director or Senate). The sheet then shows which
-- rows she changed since the return, old → new, to her and to every approver after she resubmits. Taken again at each return.
alter table sheet_rows add column was_at        timestamptz;
alter table sheet_rows add column was_ca        numeric(6, 2);
alter table sheet_rows add column was_exam      numeric(6, 2);
alter table sheet_rows add column was_exam_max  numeric(6, 2);
alter table sheet_rows add column was_decision  varchar(12);
alter table sheet_rows add column was_total     int;
alter table sheet_rows add column was_grade     varchar(4);
