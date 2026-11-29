--liquibase formatted sql

--changeset odel:001-exam
-- Exams (B5): a question bank per course (topics, questions with review and versions, file imports with their row report, the lock),
-- exams per course and semester (CBT draw rules or a paper exam's question paper), the questions snapshot taken at publishing, each
-- candidate's paper (drawn once, then the same), the submissions cbt-service hands over (idempotent by attempt), theory answers and
-- their marks, paper score batches with their row report, and one result per student per exam for B6. Every row carries the university.
-- JSON is kept in text columns (the service reads and writes it).

create table banks (
    id               uuid primary key,
    tenant_id        uuid          not null,
    course_id        uuid          not null,
    course_code      varchar(20)   not null,
    course_title     varchar(200)  not null,
    status           varchar(10)   not null check (status in ('OPEN', 'LOCKED')),
    version          int           not null default 1,
    review_required  boolean       not null default true,
    next_number      int           not null default 1,
    locked_at        timestamptz,
    locked_by_name   varchar(200),
    locked_until     date,
    created_by       uuid          not null,
    created_by_name  varchar(200)  not null,
    created_at       timestamptz   not null,
    changed_by_name  varchar(200),
    changed_at       timestamptz   not null,
    unique (tenant_id, course_id)
);

create table bank_topics (
    id         uuid primary key,
    tenant_id  uuid          not null,
    bank_id    uuid          not null references banks (id),
    name       varchar(60)   not null,
    position   int           not null
);
create index bank_topics_bank on bank_topics (bank_id);

create table questions (
    id               uuid primary key,
    tenant_id        uuid           not null,
    bank_id          uuid           not null references banks (id),
    number           int            not null,
    version          int            not null default 1,
    type             varchar(12)    not null check (type in ('SINGLE', 'MULTIPLE', 'TRUE_FALSE', 'THEORY')),
    text             text           not null,
    norm_text        varchar(4000)  not null,   -- lower case, letters and digits only: duplicate check
    options          text,                       -- [{"id":"o1","text":"…","correct":true}]
    next_option      int            not null default 1,
    marks            double precision not null,
    topic_id         uuid           not null references bank_topics (id),
    difficulty       varchar(6)     not null check (difficulty in ('EASY', 'MEDIUM', 'HARD')),
    marking_guide    text,                       -- [{"point":"…","marks":3}]
    guide_note       varchar(2000),
    status           varchar(16)    not null check (status in ('AWAITING_REVIEW', 'APPROVED', 'RETURNED', 'RETIRED')),
    review_comment   varchar(1000),
    reviewed_by_name varchar(200),
    reviewed_at      timestamptz,
    author_id        uuid           not null,
    author_name      varchar(200)   not null,
    used_in_exams    int            not null default 0,
    created_at       timestamptz    not null,
    updated_at       timestamptz    not null,
    unique (bank_id, number)
);
create index questions_bank on questions (bank_id, status);

create table question_imports (
    id              uuid primary key,
    tenant_id       uuid          not null,
    bank_id         uuid          not null references banks (id),
    file_name       varchar(300)  not null,
    file_key        varchar(500)  not null,
    status          varchar(10)   not null check (status in ('CHECKED', 'ADDED')),
    rows            text          not null,
    added           int           not null default 0,
    checked_at      timestamptz   not null,
    checked_by_name varchar(200)  not null,
    added_at        timestamptz
);
create index question_imports_bank on question_imports (bank_id);

create table exams (
    id                     uuid primary key,
    tenant_id              uuid          not null,
    course_id              uuid          not null,
    course_code            varchar(20)   not null,
    course_title           varchar(200)  not null,
    semester_id            uuid          not null,
    session_id             uuid          not null,
    semester_label         varchar(100)  not null,
    mode                   varchar(6)    not null check (mode in ('CBT', 'PAPER')),
    status                 varchar(10)   not null check (status in ('DRAFT', 'PUBLISHED', 'MARKING', 'MARKED')),
    title                  varchar(120)  not null,
    duration_minutes       int           not null,
    shuffle_questions      boolean       not null default true,
    shuffle_options        boolean       not null default true,
    instructions           varchar(2000),
    rules                  text          not null default '[]',
    theory_ids             text          not null default '[]',
    theory_answer_count    int           not null default 0,
    total_marks            double precision not null default 0,
    seed                   bigint        not null,
    paper_version          int           not null default 0,
    bank_id                uuid,
    bank_version           int,
    paper_file_key         varchar(500),
    paper_file_name        varchar(300),
    paper_size             bigint,
    paper_uploaded_at      timestamptz,
    paper_uploaded_by_name varchar(200),
    print_at               timestamptz,
    scores_due_on          date,
    published_at           timestamptz,
    published_by_name      varchar(200),
    created_by             uuid          not null,
    created_by_name        varchar(200)  not null,
    created_at             timestamptz   not null,
    updated_at             timestamptz   not null,
    last_submission_at     timestamptz,
    scripts_told_at        timestamptz,
    reminded_at            timestamptz,
    marked_at              timestamptz,
    marked_by_name         varchar(200),
    unique (tenant_id, course_id, semester_id)
);
create index exams_semester on exams (tenant_id, semester_id);

-- The questions a published exam can draw, frozen at publishing (a later change in the bank never reaches it).
create table exam_pool (
    id            uuid primary key,
    tenant_id     uuid          not null,
    exam_id       uuid          not null references exams (id),
    question_id   uuid          not null,
    number        int           not null,
    version       int           not null,
    type          varchar(12)   not null,
    topic_id      uuid          not null,
    topic_name    varchar(60)   not null,
    difficulty    varchar(6)    not null,
    marks         double precision not null,
    text          text          not null,
    options       text,
    marking_guide text,
    unique (exam_id, question_id)
);

create table papers (
    id          uuid primary key,
    tenant_id   uuid          not null,
    exam_id     uuid          not null references exams (id),
    student_id  uuid          not null,
    variant     int           not null default 0,
    version     int           not null,
    content     text          not null,   -- [{"q":"uuid","n":1,"s":"A","o":["o3","o1",…]}]
    checksum    varchar(64)   not null,
    attempt_id  uuid,
    created_at  timestamptz   not null,
    unique (exam_id, student_id, variant)
);

create table submissions (
    id              uuid primary key,
    tenant_id       uuid          not null,
    exam_id         uuid          not null references exams (id),
    student_id      uuid          not null,
    paper_id        uuid          not null references papers (id),
    attempt_id      uuid          not null,
    answers         text          not null,
    answers_hash    varchar(64)   not null,
    answer_count    int           not null,
    submitted_at    timestamptz   not null,
    received_at     timestamptz   not null,
    revised_at      timestamptz,
    late            boolean       not null default false,
    reason          varchar(30),
    objective_score double precision not null,
    objective_max   double precision not null,
    theory_answered int           not null,
    candidate_code  varchar(10)   not null,
    unique (tenant_id, attempt_id),
    unique (exam_id, student_id),
    unique (exam_id, candidate_code)
);

create table theory_answers (
    id             uuid primary key,
    tenant_id      uuid          not null,
    exam_id        uuid          not null references exams (id),
    submission_id  uuid          not null references submissions (id),
    question_id    uuid          not null,
    candidate_code varchar(10)   not null,
    text           text          not null,
    word_count     int           not null,
    marks          double precision,
    points         varchar(500),
    comment        varchar(1000),
    marked_by      uuid,
    marked_by_name varchar(200),
    marked_at      timestamptz,
    unique (submission_id, question_id)
);
create index theory_answers_exam on theory_answers (exam_id, question_id);

create table score_batches (
    id              uuid primary key,
    tenant_id       uuid          not null,
    exam_id         uuid          not null references exams (id),
    source          varchar(6)    not null check (source in ('FILE', 'TYPED')),
    file_name       varchar(300),
    file_key        varchar(500),
    status          varchar(10)   not null check (status in ('CHECKED', 'CONFIRMED')),
    rows            text          not null,
    missing         text          not null,
    checked_at      timestamptz   not null,
    checked_by_name varchar(200)  not null,
    confirmed_at    timestamptz
);
create index score_batches_exam on score_batches (exam_id);

-- One result per student per exam (B6 reads it).
create table results (
    id             uuid primary key,
    tenant_id      uuid          not null,
    exam_id        uuid          not null references exams (id),
    course_id      uuid          not null,
    course_code    varchar(20)   not null,
    semester_id    uuid          not null,
    student_id     uuid          not null,
    matric_number  varchar(40),
    full_name      varchar(200),
    centre_name    varchar(200),
    source         varchar(6)    not null check (source in ('CBT', 'PAPER')),
    status         varchar(16)   not null check (status in ('SCORED', 'ABSENT', 'INCOMPLETE', 'AWAITING_THEORY')),
    objective      double precision,
    theory         double precision,
    score          double precision,
    max_score      double precision not null,
    final          boolean       not null default false,
    updated_at     timestamptz   not null,
    unique (exam_id, student_id)
);
create index results_course on results (tenant_id, course_id, semester_id);
create index results_student on results (tenant_id, student_id);
