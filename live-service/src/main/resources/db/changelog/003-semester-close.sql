--liquibase formatted sql

--changeset odel:003-semester-close
-- B11: when a semester closes, its classes after the close are found and cancelled by semester and start time.
create index if not exists classes_semester_start on classes (tenant_id, semester_id, starts_at);
