--liquibase formatted sql

--changeset odel:001-support
-- B9 support and community (support-service). Every row carries the university (tenant_id); platform-wide help articles carry the
-- platform tenant. Tickets go COORDINATOR -> ODEL_OFFICE -> PROVIDER with a clock per level (due_at); a job reads overdue tickets in
-- one query per run. Forums are one per course offering (course x semester).

-- Ticket numbers per university: TK-1001, TK-1002 ...
create table ticket_counters (
    tenant_id   uuid primary key,
    last_number int  not null
);

create table tickets (
    id                   uuid primary key,
    tenant_id            uuid          not null,
    number               int           not null,
    raised_by_id         uuid          not null,
    raised_by_name       varchar(200)  not null,
    raised_by_role       varchar(40)   not null,
    raised_by_email      varchar(300),
    student_id           uuid,
    matric_number        varchar(40),
    centre_id            uuid,
    centre_name          varchar(200),
    course_id            uuid,
    course_code          varchar(20),
    category             varchar(30)   not null,
    subject              varchar(150)  not null,
    level                varchar(20)   not null,
    status               varchar(20)   not null,
    last_action          varchar(40),
    assigned_to_id       uuid,
    assigned_to_name     varchar(200),
    level_since          timestamptz   not null,
    due_at               timestamptz   not null,
    paused_at            timestamptz,
    due_warned           boolean       not null default false,
    resolved_at          timestamptz,
    resolved_level       varchar(20),
    resolved_by_name     varchar(200),
    closed_at            timestamptz,
    closed_automatically boolean       not null default false,
    rating               int,
    rating_comment       varchar(1000),
    created_at           timestamptz   not null,
    updated_at           timestamptz   not null,
    unique (tenant_id, number)
);
-- Queues: by level and status, oldest clock first; a coordinator's centres; the person's own tickets.
create index tickets_queue on tickets (tenant_id, level, status, due_at);
create index tickets_centre on tickets (tenant_id, centre_id, level, status, due_at);
create index tickets_raised_by on tickets (tenant_id, raised_by_id, created_at desc);
-- The clock job across universities: open tickets by due time, and the waiting / fixed ones that close on their own.
create index tickets_due on tickets (due_at) where status = 'OPEN';
create index tickets_waiting on tickets (paused_at) where status = 'WAITING';
create index tickets_resolved on tickets (resolved_at) where status = 'RESOLVED';
-- The platform team's queue across universities.
create index tickets_provider on tickets (level, status, due_at);

-- The conversation: messages to and from the person, and staff-only notes.
create table ticket_messages (
    id            uuid primary key,
    tenant_id     uuid          not null,
    ticket_id     uuid          not null references tickets (id),
    internal_note boolean       not null,
    author_id     uuid,
    author_name   varchar(200)  not null,
    author_role   varchar(200)  not null,
    body          text          not null,
    created_at    timestamptz   not null
);
create index ticket_messages_ticket on ticket_messages (tenant_id, ticket_id, created_at);

create table ticket_attachments (
    id           uuid primary key,
    tenant_id    uuid          not null,
    ticket_id    uuid          not null references tickets (id),
    message_id   uuid          not null references ticket_messages (id),
    file_name    varchar(200)  not null,
    storage_key  varchar(300)  not null,
    size_bytes   bigint        not null,
    created_at   timestamptz   not null
);
create index ticket_attachments_ticket on ticket_attachments (tenant_id, ticket_id);

-- Status and level history (who, when, a note).
create table ticket_events (
    id         uuid primary key,
    tenant_id  uuid          not null,
    ticket_id  uuid          not null references tickets (id),
    action     varchar(40)   not null,
    label      varchar(300)  not null,
    by_name    varchar(200)  not null,
    note       varchar(2000),
    created_at timestamptz   not null
);
create index ticket_events_ticket on ticket_events (tenant_id, ticket_id, created_at);

-- Help articles. Postgres full-text search over the title, text and search words.
create table articles (
    id               uuid primary key,
    tenant_id        uuid          not null,
    title            varchar(150)  not null,
    body             text          not null,
    category         varchar(30)   not null,
    audience         varchar(20)   not null,
    search_words     varchar(500),
    status           varchar(20)   not null,
    created_by_name  varchar(200)  not null,
    updated_by_name  varchar(200)  not null,
    created_at       timestamptz   not null,
    updated_at       timestamptz   not null,
    search_vector    tsvector generated always as (
        setweight(to_tsvector('english', coalesce(title, '')), 'A') ||
        setweight(to_tsvector('english', coalesce(search_words, '')), 'B') ||
        setweight(to_tsvector('english', coalesce(body, '')), 'C')) stored
);
create index articles_search on articles using gin (search_vector);
create index articles_list on articles (tenant_id, status, updated_at desc);

create table article_votes (
    article_id uuid        not null references articles (id) on delete cascade,
    user_id    uuid        not null,
    tenant_id  uuid        not null,
    helpful    boolean     not null,
    updated_at timestamptz not null,
    primary key (article_id, user_id)
);

-- Searches that found nothing ("Searches with no answer" on FQ-01).
create table help_searches (
    tenant_id uuid         not null,
    query     varchar(200) not null,
    searches  int          not null,
    last_at   timestamptz  not null,
    primary key (tenant_id, query)
);
create index help_searches_top on help_searches (tenant_id, searches desc);

-- Forums: one per course offering, made the first time anyone opens it.
create table forums (
    id             uuid primary key,
    tenant_id      uuid          not null,
    course_id      uuid          not null,
    semester_id    uuid          not null,
    course_code    varchar(20)   not null,
    course_title   varchar(200)  not null,
    semester_label varchar(100),
    created_at     timestamptz   not null,
    unique (tenant_id, course_id, semester_id)
);
create index forums_semester on forums (tenant_id, semester_id, course_code);

create table forum_threads (
    id            uuid primary key,
    tenant_id     uuid          not null,
    forum_id      uuid          not null references forums (id),
    title         varchar(200)  not null,
    author_id     uuid          not null,
    author_name   varchar(200)  not null,
    author_role   varchar(60)   not null,
    week          int,
    pinned        boolean       not null default false,
    locked        boolean       not null default false,
    hidden        boolean       not null default false,
    reply_count   int           not null default 0,
    last_post_at  timestamptz   not null,
    created_at    timestamptz   not null
);
create index forum_threads_list on forum_threads (tenant_id, forum_id, pinned desc, last_post_at desc);

create table forum_posts (
    id             uuid primary key,
    tenant_id      uuid          not null,
    forum_id       uuid          not null references forums (id),
    thread_id      uuid          not null references forum_threads (id),
    opening        boolean       not null,
    body           text          not null,
    author_id      uuid          not null,
    author_name    varchar(200)  not null,
    author_role    varchar(60)   not null,
    author_email   varchar(300),
    hidden         boolean       not null default false,
    hidden_reason  varchar(300),
    hidden_by_name varchar(200),
    hidden_at      timestamptz,
    created_at     timestamptz   not null
);
create index forum_posts_thread on forum_posts (tenant_id, thread_id, created_at);

create table forum_reports (
    id            uuid primary key,
    tenant_id     uuid          not null,
    forum_id      uuid          not null references forums (id),
    post_id       uuid          not null references forum_posts (id),
    reporter_id   uuid          not null,
    reporter_name varchar(200)  not null,
    reason        varchar(300)  not null,
    status        varchar(20)   not null,
    outcome       varchar(20),
    decided_by    varchar(200),
    decided_at    timestamptz,
    created_at    timestamptz   not null,
    unique (post_id, reporter_id)
);
create index forum_reports_queue on forum_reports (tenant_id, forum_id, status, created_at);

create table forum_follows (
    id         uuid primary key,
    tenant_id  uuid          not null,
    thread_id  uuid          not null references forum_threads (id),
    user_id    uuid          not null,
    name       varchar(200)  not null,
    email      varchar(300),
    created_at timestamptz   not null,
    unique (thread_id, user_id)
);
create index forum_follows_thread on forum_follows (tenant_id, thread_id);

-- Hides, restores and warnings (FM-04 forum conduct reports for the ODeL office).
create table forum_moderation (
    id          uuid primary key,
    tenant_id   uuid          not null,
    forum_id    uuid          not null references forums (id),
    course_code varchar(20)   not null,
    post_id     uuid          not null references forum_posts (id),
    author_id   uuid          not null,
    author_name varchar(200)  not null,
    action      varchar(20)   not null,
    reason      varchar(1000),
    by_name     varchar(200)  not null,
    created_at  timestamptz   not null
);
create index forum_moderation_recent on forum_moderation (tenant_id, created_at desc);
create index forum_moderation_author on forum_moderation (tenant_id, author_id, created_at);

-- A facilitator's messages to his group (FG-04). The message itself, its recipients and delivery live in centre-service.
create table group_messages (
    id                uuid primary key,
    tenant_id         uuid          not null,
    centre_message_id uuid          not null,
    course_id         uuid          not null,
    course_code       varchar(20)   not null,
    centre_id         uuid          not null,
    centre_name       varchar(200)  not null,
    subject           varchar(150)  not null,
    audience          varchar(300)  not null,
    recipient_count   int           not null,
    sender_id         uuid          not null,
    sender_name       varchar(200)  not null,
    sent_at           timestamptz   not null
);
create index group_messages_sender on group_messages (tenant_id, sender_id, sent_at desc);
create index group_messages_all on group_messages (tenant_id, sent_at desc);
