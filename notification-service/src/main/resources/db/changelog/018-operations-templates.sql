--liquibase formatted sql

--changeset odel:018-operations-templates
-- B10 full operations. Email and the in-app bell only (no SMS, no WhatsApp).
-- The exam officer's decision on a flagged online exam (PX-07), transcript requests (signed, held, rejected; the receiver's email with
-- the verification code), and centre issues (logged for the ODeL office and the exam officers; an update for the coordinator).
insert into message_templates (id, tenant_id, key, channel, subject, body, updated_at) values
('10000000-0000-0000-0000-0000000b1001', '00000000-0000-0000-0000-000000000001', 'exam.review_decided', 'EMAIL',
 '{{course}} online exam · {{decision}}',
 'Dear {{name}},

The exam officer has reviewed your {{course}} online exam.

Decision: {{decision}}
Reason in short: {{note}}

If you disagree, you can appeal within 7 days. See the details:
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b1002', '00000000-0000-0000-0000-000000000001', 'exam.review_decided', 'IN_APP',
 '{{course}} online exam · {{decision}}',
 '{{note}}', now()),

('10000000-0000-0000-0000-0000000b1003', '00000000-0000-0000-0000-000000000001', 'results.transcript_signed', 'EMAIL',
 'Transcript {{number}} · {{status}}',
 'Dear {{name}},

The Registry has signed your transcript {{number}} ({{type}}). {{delivery}}

Verification code: {{code}}
Anyone can check it at {{checkAt}}

Track it in the portal:
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b1004', '00000000-0000-0000-0000-000000000001', 'results.transcript_signed', 'IN_APP',
 'Transcript {{number}} · {{status}}',
 '{{delivery}} Verification code {{code}}.', now()),

('10000000-0000-0000-0000-0000000b1005', '00000000-0000-0000-0000-000000000001', 'results.transcript_held', 'EMAIL',
 'Transcript {{number}} is on hold',
 'Dear {{name}},

The Registry has put your transcript request {{number}} on hold.

Why: {{reason}}
{{message}}

Reply to the Registry from the request in the portal:
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b1006', '00000000-0000-0000-0000-000000000001', 'results.transcript_held', 'IN_APP',
 'Transcript {{number}} is on hold',
 '{{reason}}. {{message}}', now()),

('10000000-0000-0000-0000-0000000b1007', '00000000-0000-0000-0000-000000000001', 'results.transcript_rejected', 'EMAIL',
 'Transcript {{number}} was not issued',
 'Dear {{name}},

The Registry could not issue your transcript {{number}}.

Why: {{reason}}

If you paid for it, the Registry arranges the refund. See the request:
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b1008', '00000000-0000-0000-0000-000000000001', 'results.transcript_rejected', 'IN_APP',
 'Transcript {{number}} was not issued',
 '{{reason}}', now()),

('10000000-0000-0000-0000-0000000b1009', '00000000-0000-0000-0000-000000000001', 'results.transcript_sent', 'EMAIL',
 'Official transcript of {{student}} from {{universityName}}',
 'Dear {{receiver}},

{{student}} ({{matric}}) asked {{universityName}} to send you their official transcript{{purpose}}.

Open the signed transcript (PDF):
{{downloadUrl}}

Check that it is genuine with the verification code {{code}} at {{checkAt}}

Signed for the Registrar by {{signedBy}} on {{signedOn}}.

{{universityName}} Registry', now()),

('10000000-0000-0000-0000-0000000b1010', '00000000-0000-0000-0000-000000000001', 'centre.issue_logged', 'EMAIL',
 '{{centre}} · {{issue}}',
 'Dear {{name}},

{{loggedBy}} logged an issue at {{centre}}: {{issue}} ({{type}}).
{{affects}}

{{description}}

Open it:
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b1011', '00000000-0000-0000-0000-000000000001', 'centre.issue_logged', 'IN_APP',
 '{{centre}} · {{issue}}',
 '{{type}} · {{affects}}', now()),

('10000000-0000-0000-0000-0000000b1012', '00000000-0000-0000-0000-000000000001', 'centre.issue_updated', 'EMAIL',
 '{{issue}} · {{status}}',
 'Dear {{name}},

{{by}} updated the issue "{{issue}}" at {{centre}}: {{status}}.

{{note}}

Open it:
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b1013', '00000000-0000-0000-0000-000000000001', 'centre.issue_updated', 'IN_APP',
 '{{issue}} · {{status}}',
 '{{by}}: {{note}}', now());

-- B10 platform health counts emails sent and failed in the last 24 hours across every university.
create index if not exists outbound_messages_created on outbound_messages (created_at);
