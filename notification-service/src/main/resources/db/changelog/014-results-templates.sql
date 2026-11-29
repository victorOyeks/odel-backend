--liquibase formatted sql

--changeset odel:014-results-templates
-- B6 results (results-service). To staff (email and bell): results waiting at your approval step, a sheet returned to the lecturer with
-- the comment, a change request waiting (HOD, then the ODeL director), a change decided. To students (email, bell and push): results
-- published (E-32), on probation (E-33), a result corrected (E-34), results held (G-01b/c). Owner: no SMS, no WhatsApp.
insert into message_templates (id, tenant_id, key, channel, subject, body, updated_at) values
('10000000-0000-0000-0000-0000000b6001', '00000000-0000-0000-0000-000000000001', 'results.step_waiting', 'EMAIL',
 'Results waiting for you: {{courseCode}}',
 'Dear {{name}},

{{courseCode}} {{courseTitle}} ({{semesterLabel}}) from {{lecturer}} is waiting for you ({{step}}).

Open Approvals to review the sheet and approve it or return it to the lecturer with a comment.
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b6002', '00000000-0000-0000-0000-000000000001', 'results.step_waiting', 'IN_APP',
 'Results waiting · {{courseCode}}',
 '{{courseCode}} from {{lecturer}} waits for you ({{step}}).', now()),

('10000000-0000-0000-0000-0000000b6003', '00000000-0000-0000-0000-000000000001', 'results.returned', 'EMAIL',
 '{{courseCode}} results returned to you',
 'Dear {{name}},

{{by}} ({{step}}) returned your {{courseCode}} {{courseTitle}} score sheet:

"{{comment}}"

The sheet is open again. Fix what is asked, answer in the box under the comment and resubmit.
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b6004', '00000000-0000-0000-0000-000000000001', 'results.returned', 'IN_APP',
 '{{courseCode}} results returned',
 '{{by}}: {{comment}}', now()),

('10000000-0000-0000-0000-0000000b6005', '00000000-0000-0000-0000-000000000001', 'results.change_waiting', 'EMAIL',
 'Score change for {{courseCode}} waits for you',
 'Dear {{name}},

{{lecturer}} asks to change a {{courseCode}} score for {{student}}:

{{change}}
Reason: {{reason}}

It needs {{step}}. Open the request to approve or decline it.
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b6006', '00000000-0000-0000-0000-000000000001', 'results.change_waiting', 'IN_APP',
 'Score change waiting · {{courseCode}}',
 '{{student}}: {{change}}.', now()),

('10000000-0000-0000-0000-0000000b6007', '00000000-0000-0000-0000-000000000001', 'results.change_decided', 'EMAIL',
 'Score change for {{courseCode}} {{outcome}}',
 'Dear {{name}},

The change to {{student}}''s {{courseCode}} score was {{outcome}}. {{detail}}
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b6008', '00000000-0000-0000-0000-000000000001', 'results.change_decided', 'IN_APP',
 'Score change {{outcome}} · {{courseCode}}',
 '{{student}}. {{detail}}', now()),

('10000000-0000-0000-0000-0000000b6009', '00000000-0000-0000-0000-000000000001', 'results.published', 'EMAIL',
 'Your {{semesterLabel}} results are out',
 'Dear {{firstName}},

Your results for {{semesterLabel}} are published.

GPA {{gpa}} · CGPA {{cgpa}}

See each course, your CGPA history and download your statement of result in the portal:
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b6010', '00000000-0000-0000-0000-000000000001', 'results.published', 'IN_APP',
 'Your results are out',
 '{{semesterLabel}}: GPA {{gpa}}, CGPA {{cgpa}}.', now()),
('10000000-0000-0000-0000-0000000b6011', '00000000-0000-0000-0000-000000000001', 'results.published', 'PUSH',
 'Your results are out',
 '{{semesterLabel}}: GPA {{gpa}}, CGPA {{cgpa}}. Tap to see them.', now()),

('10000000-0000-0000-0000-0000000b6012', '00000000-0000-0000-0000-000000000001', 'results.probation', 'EMAIL',
 'Academic probation after {{semesterLabel}}',
 'Dear {{firstName}},

Your CGPA after {{semesterLabel}} is {{cgpa}}, below the minimum for good standing, so you are on academic probation.

{{advice}}
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b6013', '00000000-0000-0000-0000-000000000001', 'results.probation', 'IN_APP',
 'Academic probation',
 'Your CGPA is {{cgpa}}. {{advice}}', now()),
('10000000-0000-0000-0000-0000000b6014', '00000000-0000-0000-0000-000000000001', 'results.probation', 'PUSH',
 'Academic probation',
 'Your CGPA is {{cgpa}}. Tap to see what to do next.', now()),

('10000000-0000-0000-0000-0000000b6015', '00000000-0000-0000-0000-000000000001', 'results.changed', 'EMAIL',
 'Your {{courseCode}} result was corrected',
 'Dear {{firstName}},

Your {{courseCode}} result for {{semesterLabel}} was corrected: {{oldGrade}} → {{newGrade}}.
Why: {{reason}}

GPA {{gpaBefore}} → {{gpaAfter}}
CGPA {{cgpaBefore}} → {{cgpaAfter}}

Your statement of result is amended with a new verification code. Download it again from the portal:
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b6016', '00000000-0000-0000-0000-000000000001', 'results.changed', 'IN_APP',
 'Result corrected · {{courseCode}}',
 '{{oldGrade}} → {{newGrade}}. GPA {{gpaAfter}}, CGPA {{cgpaAfter}}.', now()),
('10000000-0000-0000-0000-0000000b6017', '00000000-0000-0000-0000-000000000001', 'results.changed', 'PUSH',
 'Your {{courseCode}} result was corrected',
 'Now {{newGrade}}. GPA {{gpaAfter}}, CGPA {{cgpaAfter}}.', now()),

('10000000-0000-0000-0000-0000000b6018', '00000000-0000-0000-0000-000000000001', 'results.held', 'EMAIL',
 'Your {{semesterLabel}} results are held',
 'Dear {{firstName}},

Your results for {{semesterLabel}} are ready but held {{reason}}. Contact the ODeL office to find out what happens next.

Your earlier results are still under CGPA history in the portal:
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b6019', '00000000-0000-0000-0000-000000000001', 'results.held', 'IN_APP',
 'Results held',
 'Your {{semesterLabel}} results are held {{reason}}. Contact the ODeL office.', now()),
('10000000-0000-0000-0000-0000000b6020', '00000000-0000-0000-0000-000000000001', 'results.held', 'PUSH',
 'Your results are held',
 'Contact the ODeL office about your {{semesterLabel}} results.', now());
