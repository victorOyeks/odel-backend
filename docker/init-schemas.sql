-- One database, one schema per service (Liquibase writes its changelog table into the service's schema).
create schema if not exists app;
create schema if not exists identity;
create schema if not exists tenant;
create schema if not exists notification;
create schema if not exists academic;
create schema if not exists student;
create schema if not exists payment;
create schema if not exists registration;
create schema if not exists content;
create schema if not exists live;
create schema if not exists exam;
create schema if not exists cbt;
create schema if not exists results;
create schema if not exists centre;
create schema if not exists reporting;
create schema if not exists assessment;
create schema if not exists support;
