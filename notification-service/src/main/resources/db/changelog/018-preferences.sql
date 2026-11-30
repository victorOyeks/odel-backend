--liquibase formatted sql

--changeset odel:018-preferences
-- B9 notification settings (N-01): a person's choice of email per category. No row = the email is on; the bell is always on.
-- Payments and sign-in/security emails cannot be turned off (enforced by the service). Read once per batch before sending.
create table notification_preferences (
    tenant_id  uuid        not null,
    user_id    uuid        not null,
    category   varchar(30) not null,
    email      boolean     not null,
    updated_at timestamptz not null,
    primary key (tenant_id, user_id, category)
);

-- The template editor lists a university's own copies by key.
create index message_templates_key_idx on message_templates (tenant_id, key);
