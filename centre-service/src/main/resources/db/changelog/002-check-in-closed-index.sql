--liquibase formatted sql

--changeset odel:002-check-in-closed-index
-- A code typed just after check-in closed is recognised as "closed": the recently closed check-ins are looked up by when they closed.
create index sessions_check_in_closed on sessions (tenant_id, check_in_closed_at) where check_in_closed_at is not null;
