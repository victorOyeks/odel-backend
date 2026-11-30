--liquibase formatted sql

--changeset odel:003-webhook-received-index
-- B10 platform health shows when the last Paystack webhook arrived.
create index if not exists webhook_events_received on webhook_events (received_at desc);
