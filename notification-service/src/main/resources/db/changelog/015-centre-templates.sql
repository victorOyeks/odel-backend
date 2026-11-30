--liquibase formatted sql

--changeset odel:015-centre-templates
-- B7 centres (centre-service). Email and the in-app bell only (owner, 30 Nov 2026: no SMS, no WhatsApp; no push for these).
-- A message from the coordinator, the ODeL office or the director (CD-08, CD-08b, DR-05/05b/05c): subject and body as written, signed.
-- In-person sessions added, moved or cancelled (CD-05b, CD-05c). Centre profile change requests (CD-07b) and their outcome (B17).
insert into message_templates (id, tenant_id, key, channel, subject, body, updated_at) values
('10000000-0000-0000-0000-0000000b7001', '00000000-0000-0000-0000-000000000001', 'centre.message', 'EMAIL',
 '{{subject}}',
 'Dear {{name}},

{{body}}

{{sender}}
{{senderRole}} · {{centre}}

You can also read this message in the portal:
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b7002', '00000000-0000-0000-0000-000000000001', 'centre.message', 'IN_APP',
 '{{subject}}',
 '{{sender}} ({{senderRole}}): {{body}}', now()),

('10000000-0000-0000-0000-0000000b7003', '00000000-0000-0000-0000-000000000001', 'centre.session_added', 'EMAIL',
 '{{session}} at {{centre}} · {{when}}',
 'Dear {{name}},

{{centre}} has added {{session}} for you: {{when}}, {{room}}.

On the day, check in by scanning the QR the coordinator shows, or by typing the code under it.
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b7004', '00000000-0000-0000-0000-000000000001', 'centre.session_added', 'IN_APP',
 '{{session}} · {{when}}',
 '{{room}}, {{centre}}.', now()),

('10000000-0000-0000-0000-0000000b7005', '00000000-0000-0000-0000-000000000001', 'centre.session_changed', 'EMAIL',
 '{{session}} has changed · now {{when}}',
 'Dear {{name}},

{{session}} at {{centre}} has changed. It is now {{when}}, {{room}}.
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b7006', '00000000-0000-0000-0000-000000000001', 'centre.session_changed', 'IN_APP',
 '{{session}} moved',
 'Now {{when}}, {{room}}.', now()),

('10000000-0000-0000-0000-0000000b7007', '00000000-0000-0000-0000-000000000001', 'centre.session_cancelled', 'EMAIL',
 '{{session}} is cancelled',
 'Dear {{name}},

{{session}} at {{centre}} ({{when}}) is cancelled.

Reason: {{reason}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b7008', '00000000-0000-0000-0000-000000000001', 'centre.session_cancelled', 'IN_APP',
 '{{session}} cancelled',
 '{{when}}. {{reason}}', now()),

('10000000-0000-0000-0000-0000000b7009', '00000000-0000-0000-0000-000000000001', 'centre.change_requested', 'EMAIL',
 '{{centre}}: change to {{field}} asked for',
 'Dear {{name}},

{{by}} asks to change the {{field}} of {{centre}}:

Now: {{current}}
Asked for: {{proposed}}
{{reason}}

Open the centre to approve or decline it.
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b7010', '00000000-0000-0000-0000-000000000001', 'centre.change_requested', 'IN_APP',
 'Centre change asked for · {{centre}}',
 '{{field}}: {{proposed}} ({{by}}).', now()),

('10000000-0000-0000-0000-0000000b7011', '00000000-0000-0000-0000-000000000001', 'centre.change_decided', 'EMAIL',
 '{{centre}}: your {{field}} change was {{outcome}}',
 'Dear {{name}},

Your request to change the {{field}} of {{centre}} to "{{proposed}}" was {{outcome}}. {{detail}}
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b7012', '00000000-0000-0000-0000-000000000001', 'centre.change_decided', 'IN_APP',
 '{{field}} change {{outcome}}',
 '{{centre}}: {{detail}}', now());
