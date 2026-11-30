--liquibase formatted sql

--changeset odel:004-removed-computer-changes
-- A computer removed during an exam (owner decision of 30 Nov 2026): the changes it made BEFORE the removal are kept when it sends
-- them, anything typed after is refused (changes_after_removal). Removal is usually a fault (a frozen computer, a candidate moved),
-- so throwing away what was typed there loses real work.
--
-- computer_removals: one row per attempt stopped by a removal, keyed by the token the removed computer still holds (only its
-- SHA-256, like attempts.token_hash). seq_at_removal is the highest seq stored for the attempt at that moment: every change made on
-- the candidate's next computer has a higher seq (it numbers from lastSeq + 1 at sign-in), which is how "a later answer on the new
-- computer" is told apart without trusting any client clock.
create table computer_removals (
    token_hash      varchar(64)  primary key,
    tenant_id       uuid         not null,
    attempt_id      uuid         not null references attempts (id) on delete cascade,
    computer_id     uuid         not null references hall_computers (id) on delete cascade,
    removed_at      timestamptz  not null,
    seq_at_removal  int          not null
);
create index computer_removals_attempt on computer_removals (attempt_id);

-- Every change that arrived from a removed computer after its removal, stored once per (attempt, computer, seq) so a replay is never
-- counted twice. outcome: KEPT (applied to her answers), LATER_ANSWER (kept on record, but she answered that question again later on
-- her new computer, so that answer stands), changes_after_removal, or another sync refusal (not_on_paper, submitted, ...).
-- counted_at: the client's time clamped to the attempt window and the removal time.
create table removed_computer_changes (
    attempt_id   uuid          not null references attempts (id) on delete cascade,
    computer_id  uuid          not null,
    seq          int           not null,
    tenant_id    uuid          not null,
    question_id  varchar(100)  not null,
    answer       text,
    flag         boolean,
    client_at    timestamptz,
    counted_at   timestamptz,
    received_at  timestamptz   not null,
    outcome      varchar(30)   not null,
    primary key (attempt_id, computer_id, seq)
);

-- An answer (or flag) that came from a removed computer: which computer and its seq there. Main-stream changes leave these null (and
-- clear them when they overwrite such an answer).
alter table answers add column removed_computer_id uuid;
alter table answers add column removed_seq int;
alter table flags add column removed_computer_id uuid;
alter table flags add column removed_seq int;
