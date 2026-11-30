--liquibase formatted sql

--changeset odel:005-operations
-- B10 provider console: feature switches per university (a feature with no row is on) and platform health, kept as one row per
-- service per hour (checks made, checks up, the last answer), so uptime over a day or a month is a sum over a few hundred rows.
create table feature_switches (
    tenant_id        uuid          not null,
    feature          varchar(40)   not null,
    enabled          boolean       not null,
    reason           varchar(500),
    changed_by_name  varchar(200),
    changed_at       timestamptz   not null,
    primary key (tenant_id, feature)
);

create table health_hours (
    service          varchar(40)   not null,
    hour             timestamptz   not null,
    checks           int           not null,
    up               int           not null,
    last_up          boolean       not null,
    last_ms          int,
    last_checked_at  timestamptz   not null,
    primary key (service, hour)
);
create index health_hours_hour on health_hours (hour);

create index tenants_kind_status on tenants (kind, status, created_at desc);
