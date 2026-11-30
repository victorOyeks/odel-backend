--liquibase formatted sql

--changeset odel:002-semester-close
-- B11: when a semester closes, its tutorials after the close are found and cancelled by semester and start time.
create index if not exists sessions_semester_start on sessions (tenant_id, semester_id, starts_at);
