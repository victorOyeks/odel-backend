--liquibase formatted sql

--changeset odel:003-semester-fees
-- B11: a snapshot of the university's platform fee (set by the provider) taken when a semester is opened or a session started,
-- for the record. It never changes what a student pays: the fee always comes from fee_settings.
create table semester_fees (
    tenant_id   uuid         not null,
    semester_id uuid         not null,
    amount_kobo bigint       not null,
    set_at      timestamptz  not null,
    set_by_name varchar(200),
    primary key (tenant_id, semester_id)
);
