--liquibase formatted sql

--changeset odel:002-nuc-packs
-- B10 NUC-ready report pack: one zip of PDFs and Excel files per session, kept so "Past packs" (RP-06) downloads exactly what was built.
create table nuc_packs (
    id              uuid primary key,
    tenant_id       uuid          not null,
    session_label   varchar(40),
    semester_label  varchar(80),
    files           int           not null,
    size_bytes      bigint        not null,
    content         bytea         not null,
    built_by_name   varchar(200)  not null,
    built_at        timestamptz   not null
);
create index nuc_packs_tenant on nuc_packs (tenant_id, built_at desc);
