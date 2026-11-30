--liquibase formatted sql

--changeset odel:003-semester-fees
-- B11: each semester's own platform fee, set by the ODeL director when the semester is opened (defaults to the previous one).
-- No row = the university's fee from fee_settings. Fees nobody has started paying follow a changed amount.
create table semester_fees (
    tenant_id   uuid         not null,
    semester_id uuid         not null,
    amount_kobo bigint       not null,
    set_at      timestamptz  not null,
    set_by_name varchar(200),
    primary key (tenant_id, semester_id)
);
