--liquibase formatted sql

--changeset odel:004-support-views
-- B10 provider console: a support view of any account (SA-08). Read-only, started with a reason and a linked ticket, ends by itself
-- after its time limit; every view, read and end is also written to the audit log under the account's university.
create table support_views (
    id                uuid primary key,
    user_id           uuid          not null,
    user_tenant_id    uuid          not null,
    user_name         varchar(200)  not null,
    reason            varchar(500)  not null,
    ticket            varchar(60)   not null,
    started_by        uuid          not null,
    started_by_name   varchar(200)  not null,
    started_at        timestamptz   not null,
    expires_at        timestamptz   not null,
    ended_at          timestamptz
);
create index support_views_started on support_views (started_at desc);
create index support_views_user on support_views (user_id, started_at desc);

-- The account's recent activity in a support view: audit entries by that person.
create index if not exists audit_log_actor_user_idx on app.audit_log (actor_user_id, created_at desc);
