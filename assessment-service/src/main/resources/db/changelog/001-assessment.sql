--liquibase formatted sql

--changeset odel:001-assessment
-- B8 Assessments (assessment-service): quizzes and assignments per course and semester, the course's question bank, the questions of
-- each quiz, assignment rubrics (criteria and levels), quiz attempts with each saved answer, assignment submissions with the level
-- chosen per criterion, the originality check (each upload's text, its 5-word shingle hashes, its top matching sources), extensions,
-- extra quiz attempts, and the coursework last sent to the score sheet. Every row carries the university.

create table assessments (
    id                     uuid primary key,
    tenant_id              uuid          not null,
    course_id              uuid          not null,
    course_code            varchar(20)   not null,
    course_title           varchar(200)  not null,
    semester_id            uuid          not null,
    session_id             uuid          not null,
    session_name           varchar(40)   not null,
    kind                   varchar(12)   not null,
    title                  varchar(200)  not null,
    instructions           text,
    status                 varchar(12)   not null,
    opens_at               timestamptz   not null,
    closes_at              timestamptz   not null,
    weight                 numeric(5,2),
    total_marks            numeric(6,2)  not null default 0,
    time_limit_minutes     int,
    attempt_limit          int,
    show_results           varchar(14),
    late_rule              varchar(8),
    late_penalty_percent   int,
    late_closes_at         timestamptz,
    max_file_mb            int,
    allowed_types          varchar(100),
    marking_due_on         date,
    brief_key              varchar(300),
    brief_file_name        varchar(200),
    short_answers_done_at  timestamptz,
    published_at           timestamptz,
    closed_at              timestamptz,
    created_by_id          uuid,
    created_by_name        varchar(200),
    created_at             timestamptz   not null,
    updated_at             timestamptz   not null
);
create index assessments_course on assessments (tenant_id, course_id, semester_id, closes_at);
create index assessments_semester on assessments (tenant_id, semester_id, status, closes_at);

create table questions (
    id                uuid primary key,
    tenant_id         uuid          not null,
    course_id         uuid          not null,
    type              varchar(14)   not null,
    text              text          not null,
    options           text,
    answer            varchar(500),
    accepted_answers  text,
    model_answer      text,
    marks             numeric(5,2)  not null,
    topic             varchar(100),
    deleted           boolean       not null default false,
    created_by_id     uuid,
    created_at        timestamptz   not null,
    updated_at        timestamptz   not null
);
create index questions_course on questions (tenant_id, course_id, deleted, created_at);

create table quiz_questions (
    id             uuid primary key,
    tenant_id      uuid  not null,
    assessment_id  uuid  not null references assessments (id),
    question_id    uuid  not null references questions (id),
    position       int   not null,
    unique (assessment_id, question_id)
);
create index quiz_questions_question on quiz_questions (tenant_id, question_id);

create table rubric_criteria (
    id             uuid primary key,
    tenant_id      uuid          not null,
    assessment_id  uuid          not null references assessments (id),
    position       int           not null,
    title          varchar(200)  not null,
    max_marks      numeric(5,2)  not null
);
create index rubric_criteria_assessment on rubric_criteria (tenant_id, assessment_id, position);

create table rubric_levels (
    id             uuid primary key,
    tenant_id      uuid          not null,
    assessment_id  uuid          not null references assessments (id),
    criterion_id   uuid          not null references rubric_criteria (id),
    position       int           not null,
    label          varchar(100)  not null,
    marks          numeric(5,2)  not null
);
create index rubric_levels_assessment on rubric_levels (tenant_id, assessment_id);

create table attempts (
    id              uuid primary key,
    tenant_id       uuid          not null,
    assessment_id   uuid          not null references assessments (id),
    student_id      uuid          not null,
    user_id         uuid          not null,
    matric_number   varchar(40)   not null,
    full_name       varchar(200)  not null,
    centre_id       uuid,
    centre_name     varchar(200),
    number          int           not null,
    status          varchar(12)   not null,
    token           varchar(64)   not null,
    started_at      timestamptz   not null,
    ends_at         timestamptz   not null,
    submitted_at    timestamptz,
    auto_submitted  boolean       not null default false,
    score           numeric(6,2),
    to_mark         int           not null default 0,
    unique (assessment_id, student_id, number)
);
create index attempts_student on attempts (tenant_id, assessment_id, student_id);
create index attempts_running on attempts (ends_at) where status = 'IN_PROGRESS';

create table attempt_answers (
    id              uuid primary key,
    tenant_id       uuid          not null,
    attempt_id      uuid          not null references attempts (id),
    assessment_id   uuid          not null,
    question_id     uuid          not null,
    answer          text,
    saved_at        timestamptz   not null,
    awarded         numeric(5,2),
    right_answer    boolean,
    feedback        text,
    marked_by_name  varchar(200),
    marked_at       timestamptz,
    unique (attempt_id, question_id)
);
create index attempt_answers_question on attempt_answers (tenant_id, assessment_id, question_id);

create table submissions (
    id                    uuid primary key,
    tenant_id             uuid          not null,
    assessment_id         uuid          not null references assessments (id),
    course_id             uuid          not null,
    student_id            uuid          not null,
    user_id               uuid          not null,
    matric_number         varchar(40)   not null,
    full_name             varchar(200)  not null,
    centre_id             uuid,
    centre_name           varchar(200),
    file_key              varchar(300)  not null,
    file_name             varchar(200)  not null,
    size_bytes            bigint        not null,
    version               int           not null,
    receipt_code          varchar(20)   not null,
    submitted_at          timestamptz   not null,
    late                  boolean       not null default false,
    status                varchar(12)   not null,
    mark                  numeric(6,2),
    penalty               numeric(6,2),
    final_mark            numeric(6,2),
    feedback              text,
    marked_by_id          uuid,
    marked_by_name        varchar(200),
    marked_at             timestamptz,
    released_at           timestamptz,
    originality_status    varchar(10)   not null,
    similarity_percent    int,
    flagged               boolean       not null default false,
    originality_decision  varchar(10),
    originality_note      text,
    checked_at            timestamptz,
    unique (assessment_id, student_id)
);
create index submissions_assessment on submissions (tenant_id, assessment_id, status);
create index submissions_course_flagged on submissions (tenant_id, course_id) where flagged;
create index submissions_to_check on submissions (submitted_at) where originality_status = 'PENDING';

create table submission_marks (
    id             uuid primary key,
    tenant_id      uuid          not null,
    submission_id  uuid          not null references submissions (id),
    criterion_id   uuid          not null,
    level_id       uuid          not null,
    marks          numeric(5,2)  not null,
    comment        text,
    unique (submission_id, criterion_id)
);

create table submission_texts (
    submission_id  uuid primary key references submissions (id),
    tenant_id      uuid  not null,
    body           text  not null
);

create table submission_shingles (
    tenant_id      uuid    not null,
    course_id      uuid    not null,
    submission_id  uuid    not null,
    student_id     uuid    not null,
    hash           bigint  not null
);
create index submission_shingles_hash on submission_shingles (tenant_id, course_id, hash);
create index submission_shingles_submission on submission_shingles (submission_id);

create table submission_sources (
    id                    uuid primary key,
    tenant_id             uuid          not null,
    submission_id         uuid          not null references submissions (id),
    source_submission_id  uuid          not null,
    label                 varchar(300)  not null,
    session_name          varchar(40),
    percent               int           not null,
    position              int           not null
);
create index submission_sources_submission on submission_sources (tenant_id, submission_id);

create table extensions (
    id              uuid primary key,
    tenant_id       uuid          not null,
    assessment_id   uuid          not null references assessments (id),
    student_id      uuid          not null,
    user_id         uuid,
    matric_number   varchar(40)   not null,
    full_name       varchar(200)  not null,
    reason          text          not null,
    asked_for       date,
    asked_at        timestamptz   not null,
    status          varchar(10)   not null,
    new_due_at      timestamptz,
    decided_by_name varchar(200),
    decided_at      timestamptz,
    note            text
);
create index extensions_assessment on extensions (tenant_id, assessment_id, student_id);

create table extra_attempts (
    id              uuid primary key,
    tenant_id       uuid          not null,
    assessment_id   uuid          not null references assessments (id),
    student_id      uuid          not null,
    extra           int           not null,
    closes_at       timestamptz   not null,
    reason          text          not null,
    given_by_name   varchar(200),
    given_at        timestamptz   not null,
    unique (assessment_id, student_id)
);

create table coursework_sent (
    id           uuid primary key,
    tenant_id    uuid          not null,
    course_id    uuid          not null,
    semester_id  uuid          not null,
    student_id   uuid          not null,
    ca           numeric(5,2)  not null,
    sent_at      timestamptz   not null,
    unique (course_id, semester_id, student_id)
);
create index coursework_sent_course on coursework_sent (tenant_id, course_id, semester_id);
