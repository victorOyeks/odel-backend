--liquibase formatted sql

--changeset odel:006-semester-close
-- B11: before a semester closes, academic-service asks which exams still have answers not yet with exam-service.
create index if not exists attempts_not_handed_over on attempts (tenant_id, exam_id) where status <> 'SUBMITTED' or handover_status <> 'DONE';
