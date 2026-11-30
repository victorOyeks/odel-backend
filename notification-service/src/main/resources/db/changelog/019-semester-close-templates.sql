--liquibase formatted sql

--changeset odel:019-semester-close-templates
-- B11 semester close and the next session (academic-service). Email and the in-app bell only (owner: no SMS, no WhatsApp).
-- To students: the semester is closed (what comes next), registration for the next semester opens, the new session has started (their new level, or why they stay), and
-- congratulations to a student who graduates. To staff: the semester is closed (registrations frozen, content read-only).
insert into message_templates (id, tenant_id, key, channel, subject, body, updated_at) values
('10000000-0000-0000-0000-0000000b1101', '00000000-0000-0000-0000-000000000001', 'semester.closed', 'EMAIL',
 '{{semesterLabel}} is closed',
 'Dear {{name}},

{{semesterLabel}} closed on {{closedOn}}. Your results for it are under Results, and the courses you took stay open to read.
{{cancelledNote}}
{{nextStep}}
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b1102', '00000000-0000-0000-0000-000000000001', 'semester.closed', 'IN_APP',
 '{{semesterLabel}} is closed',
 '{{nextStep}}', now()),

('10000000-0000-0000-0000-0000000b1103', '00000000-0000-0000-0000-000000000001', 'semester.closed_staff', 'EMAIL',
 '{{semesterLabel}} is closed',
 'Dear {{name}},

{{closedBy}} closed {{semesterLabel}} on {{closedOn}}. Registrations for it can no longer change, and its course content is kept
as a read-only archive for the students who took it.
{{cancelledNote}}
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b1104', '00000000-0000-0000-0000-000000000001', 'semester.closed_staff', 'IN_APP',
 '{{semesterLabel}} is closed',
 'Closed by {{closedBy}} on {{closedOn}}. Registrations are frozen and course content is read-only.', now()),

('10000000-0000-0000-0000-0000000b1109', '00000000-0000-0000-0000-000000000001', 'semester.opened', 'EMAIL',
 'Registration for {{semesterLabel}} opens {{opensOn}}',
 'Dear {{name}},

Registration for {{semesterLabel}} opens on {{opensOn}} and closes on {{closesOn}}. The platform fee for the semester is {{fee}}.
Any carry-over course that runs this semester is already on your list and cannot be removed.
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b1110', '00000000-0000-0000-0000-000000000001', 'semester.opened', 'IN_APP',
 'Registration opens {{opensOn}}',
 '{{semesterLabel}}: register between {{opensOn}} and {{closesOn}}. Fee {{fee}}.', now()),

('10000000-0000-0000-0000-0000000b1105', '00000000-0000-0000-0000-000000000001', 'session.started', 'EMAIL',
 '{{sessionName}} has started',
 'Dear {{name}},

{{sessionName}} has started. {{outcome}}

{{nextStep}}
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b1106', '00000000-0000-0000-0000-000000000001', 'session.started', 'IN_APP',
 '{{sessionName}} has started',
 '{{outcome}}', now()),

('10000000-0000-0000-0000-0000000b1107', '00000000-0000-0000-0000-000000000001', 'session.graduated', 'EMAIL',
 'Congratulations, {{name}}',
 'Dear {{name}},

Congratulations: you have met the requirements of {{programme}}{{degreeClass}}. The Registry confirms your graduation.

Your results and statements stay under Results, and you can download them at any time.
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b1108', '00000000-0000-0000-0000-000000000001', 'session.graduated', 'IN_APP',
 'Congratulations, {{name}}',
 'You have met the requirements of {{programme}}. Your results and statements stay under Results.', now());
