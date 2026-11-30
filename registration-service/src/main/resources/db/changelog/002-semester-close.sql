--liquibase formatted sql

--changeset odel:002-semester-close
-- B11 semester close: academic-service reads a semester's pending requests in one query.
create index if not exists requests_semester_idx on requests (tenant_id, semester_id);
