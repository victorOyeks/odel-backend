--liquibase formatted sql

--changeset odel:002-content-recording-source
-- B4 live classes: a class recording that live-service copied from Meet (Drive) into a week is a VIDEO item with the class it came
-- from ("live:<classId>"), so asking again for the same class returns the same item.
alter table items add column source_ref varchar(80);
create unique index items_source_ref on items (tenant_id, source_ref) where source_ref is not null;
