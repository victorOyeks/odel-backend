--liquibase formatted sql

--changeset odel:016-assessment-templates
-- B8 assessments (assessment-service). Email and the in-app bell only (owner: no SMS, no WhatsApp; the design's "Push + SMS" is email
-- and bell). To students: a quiz or assignment opens, the receipt for an upload, marks released, a released mark changed, short
-- answers marked, another quiz attempt, more time decided. To the lecturer: a student asks for more time.
insert into message_templates (id, tenant_id, key, channel, subject, body, updated_at) values
('10000000-0000-0000-0000-0000000b8001', '00000000-0000-0000-0000-000000000001', 'assessment.published', 'EMAIL',
 '{{courseCode}}: {{title}} opens {{opens}}',
 'Dear {{firstName}},

Your lecturer has set a new {{kind}} for {{courseCode}}: {{title}}.
It opens {{opens}} and closes {{closes}}.

{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b8002', '00000000-0000-0000-0000-000000000001', 'assessment.published', 'IN_APP',
 '{{courseCode}} · {{title}}',
 'Opens {{opens}} · closes {{closes}}.', now()),

('10000000-0000-0000-0000-0000000b8003', '00000000-0000-0000-0000-000000000001', 'assessment.submitted', 'EMAIL',
 'Received: {{courseCode}} {{title}} ({{receiptCode}})',
 'Dear {{firstName}},

We received your work for {{courseCode}} {{title}} on {{submittedAt}}.
File: {{fileName}}
Receipt: {{receiptCode}}
{{lateLine}}

Keep this email as your proof of submission.
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b8004', '00000000-0000-0000-0000-000000000001', 'assessment.submitted', 'IN_APP',
 'Submitted · {{courseCode}} {{title}}',
 'Receipt {{receiptCode}} · {{submittedAt}}.', now()),

('10000000-0000-0000-0000-0000000b8005', '00000000-0000-0000-0000-000000000001', 'assessment.marks_released', 'EMAIL',
 'Your mark for {{courseCode}} {{title}}',
 'Dear {{firstName}},

Your work for {{courseCode}} {{title}} has been marked: {{mark}} out of {{totalMarks}}.
Open it to read your feedback.
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b8006', '00000000-0000-0000-0000-000000000001', 'assessment.marks_released', 'IN_APP',
 'Marked · {{courseCode}} {{title}}',
 '{{mark}} of {{totalMarks}}. Read your feedback.', now()),

('10000000-0000-0000-0000-0000000b8007', '00000000-0000-0000-0000-000000000001', 'assessment.mark_changed', 'EMAIL',
 'Your mark for {{courseCode}} {{title}} has changed',
 'Dear {{firstName}},

Your mark for {{courseCode}} {{title}} changed from {{oldMark}} to {{newMark}} out of {{totalMarks}}.
Reason: {{reason}}

{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b8008', '00000000-0000-0000-0000-000000000001', 'assessment.mark_changed', 'IN_APP',
 'Mark changed · {{courseCode}} {{title}}',
 '{{oldMark}} → {{newMark}} of {{totalMarks}}: {{reason}}', now()),

('10000000-0000-0000-0000-0000000b8009', '00000000-0000-0000-0000-000000000001', 'assessment.quiz_marked', 'EMAIL',
 '{{courseCode}} {{title}}: your score',
 'Dear {{firstName}},

Every answer of {{courseCode}} {{title}} is now marked. Your score is {{score}} out of {{totalMarks}}.
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b8010', '00000000-0000-0000-0000-000000000001', 'assessment.quiz_marked', 'IN_APP',
 'Quiz marked · {{courseCode}} {{title}}',
 'Your score: {{score}} of {{totalMarks}}.', now()),

('10000000-0000-0000-0000-0000000b8011', '00000000-0000-0000-0000-000000000001', 'assessment.extra_attempt', 'EMAIL',
 'Another attempt: {{courseCode}} {{title}}',
 'Dear {{firstName}},

Your lecturer has given you another attempt at {{courseCode}} {{title}}. It is open until {{closes}}.
Reason: {{reason}}

{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b8012', '00000000-0000-0000-0000-000000000001', 'assessment.extra_attempt', 'IN_APP',
 'Another attempt · {{courseCode}} {{title}}',
 'Open until {{closes}}.', now()),

('10000000-0000-0000-0000-0000000b8013', '00000000-0000-0000-0000-000000000001', 'assessment.extension_requested', 'EMAIL',
 '{{student}} asks for more time: {{courseCode}} {{title}}',
 'Dear {{name}},

{{student}} asks for more time on {{courseCode}} {{title}}, until {{askedFor}}.
Reason: "{{reason}}"

Approve, choose another date, or decline:
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b8014', '00000000-0000-0000-0000-000000000001', 'assessment.extension_requested', 'IN_APP',
 'More time asked · {{courseCode}} {{title}}',
 '{{student}} asks until {{askedFor}}.', now()),

('10000000-0000-0000-0000-0000000b8015', '00000000-0000-0000-0000-000000000001', 'assessment.extension_decided', 'EMAIL',
 'More time for {{courseCode}} {{title}}: your answer',
 'Dear {{firstName}},

{{outcome}}
{{note}}

{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b8016', '00000000-0000-0000-0000-000000000001', 'assessment.extension_decided', 'IN_APP',
 'More time · {{courseCode}} {{title}}',
 '{{outcome}}', now());
