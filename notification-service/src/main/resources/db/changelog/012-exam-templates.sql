--liquibase formatted sql

--changeset odel:012-exam-templates
-- B5 exams (exam-service), to staff only: a question returned to its author with the reviewer's comment, theory scripts ready to mark
-- (and the exams unit's reminder), paper exam scores due (and the reminder), marking complete to the exam officer. Email and bell
-- (owner: no SMS, no WhatsApp). {{reminder}} is "A reminder from the exams unit. " or empty.
insert into message_templates (id, tenant_id, key, channel, subject, body, updated_at) values
('10000000-0000-0000-0000-0000000b5e01', '00000000-0000-0000-0000-000000000001', 'exam.question_returned', 'EMAIL',
 '{{courseCode}} question {{number}} returned for a change',
 'Dear {{name}},

{{reviewer}} returned question {{number}} in the {{courseCode}} question bank:

"{{excerpt}}"

What to change: {{comment}}

Open the question, change it and save: it goes back for review.
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b5e02', '00000000-0000-0000-0000-000000000001', 'exam.question_returned', 'IN_APP',
 '{{courseCode}} question {{number}} returned',
 '{{reviewer}}: {{comment}}', now()),

('10000000-0000-0000-0000-0000000b5e03', '00000000-0000-0000-0000-000000000001', 'exam.scripts_ready', 'EMAIL',
 '{{courseCode}} theory scripts ready to mark',
 'Dear {{name}},

{{reminder}}{{scripts}} scripts ({{registered}} registered, {{absent}} absent) of the {{courseCode}} {{courseTitle}} exam are in, and the
objective answers are marked. Mark {{questions}} {{due}} so the results can go to the HOD.

Answers show without names; each script has a candidate code.
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b5e04', '00000000-0000-0000-0000-000000000001', 'exam.scripts_ready', 'IN_APP',
 '{{courseCode}} theory scripts ready to mark',
 '{{reminder}}{{scripts}} scripts, objective answers marked. Mark {{questions}} {{due}}.', now()),

('10000000-0000-0000-0000-0000000b5e05', '00000000-0000-0000-0000-000000000001', 'exam.scores_due', 'EMAIL',
 'Upload {{courseCode}} paper scores',
 'Dear {{name}},

{{reminder}}{{candidates}} candidates are registered for the {{courseCode}} {{courseTitle}} paper exam. Download the score sheet, fill in
each score out of {{maxScore}} (or ABS for absent) and upload it {{due}}. You can also type the scores in, one centre at a time.
Nothing is saved until you confirm the check.
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b5e06', '00000000-0000-0000-0000-000000000001', 'exam.scores_due', 'IN_APP',
 'Upload {{courseCode}} paper scores',
 '{{reminder}}{{candidates}} candidates, scores out of {{maxScore}}, {{due}}.', now()),

('10000000-0000-0000-0000-0000000b5e07', '00000000-0000-0000-0000-000000000001', 'exam.marking_done', 'EMAIL',
 '{{courseCode}} marking complete',
 'Dear {{name}},

{{by}} has completed the marking of the {{courseCode}} {{courseTitle}} exam: {{results}} results are ready for the result sheet.
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b5e08', '00000000-0000-0000-0000-000000000001', 'exam.marking_done', 'IN_APP',
 '{{courseCode}} marking complete',
 '{{by}} completed the marking: {{results}} results ready.', now());
