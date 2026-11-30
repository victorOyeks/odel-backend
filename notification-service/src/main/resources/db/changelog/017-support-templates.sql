--liquibase formatted sql

--changeset odel:017-support-templates
-- B9 support and community (support-service). Email and the in-app bell only (owner: no SMS, no WhatsApp, no push for these).
-- Tickets: received, a new ticket for a level, replies, questions (the clock waits), moved up or sent back, the 48 hours ran out,
-- 6 hours left, marked fixed, reopened, the person answered. Forums: a reply in a thread you follow, your post hidden (bell only),
-- a moderator's warning, a post reported to the moderators (bell only).
insert into message_templates (id, tenant_id, key, channel, subject, body, updated_at) values
('10000000-0000-0000-0000-0000000b9001', '00000000-0000-0000-0000-000000000001', 'support.ticket_received', 'EMAIL',
 'We have your ticket {{ticket}}',
 'Dear {{name}},

We have your ticket {{ticket}}: "{{subject}}".

It is with {{who}}. Each level of support has 48 hours to answer; if they cannot fix it, it moves up on its own.
Follow it here:
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b9002', '00000000-0000-0000-0000-000000000001', 'support.ticket_received', 'IN_APP',
 'Ticket {{ticket}} sent',
 'It is with {{who}}. We will tell you when someone answers.', now()),

('10000000-0000-0000-0000-0000000b9003', '00000000-0000-0000-0000-000000000001', 'support.ticket_new', 'EMAIL',
 '{{ticket}}: {{subject}}',
 'Dear {{name}},

{{reason}}

{{ticket}} · {{subject}}
From {{raisedBy}}

Answer within 48 hours, or it moves up on its own:
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b9004', '00000000-0000-0000-0000-000000000001', 'support.ticket_new', 'IN_APP',
 '{{ticket}} · {{subject}}',
 '{{reason}} From {{raisedBy}}.', now()),

('10000000-0000-0000-0000-0000000b9005', '00000000-0000-0000-0000-000000000001', 'support.ticket_reply', 'EMAIL',
 'New reply on {{ticket}}',
 'Dear {{name}},

{{author}} replied to your ticket {{ticket}} ("{{subject}}"):

{{body}}

Read it and reply here:
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b9006', '00000000-0000-0000-0000-000000000001', 'support.ticket_reply', 'IN_APP',
 'New reply on {{ticket}}',
 '{{author}}: {{body}}', now()),

('10000000-0000-0000-0000-0000000b9007', '00000000-0000-0000-0000-000000000001', 'support.ticket_question', 'EMAIL',
 'We need your answer on {{ticket}}',
 'Dear {{name}},

{{author}} needs your answer to go on with your ticket {{ticket}} ("{{subject}}"):

{{body}}

Reply by {{replyBy}}, or the ticket closes on its own:
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b9008', '00000000-0000-0000-0000-000000000001', 'support.ticket_question', 'IN_APP',
 'We need your answer on {{ticket}}',
 '{{author}}: {{body}} Reply by {{replyBy}}.', now()),

('10000000-0000-0000-0000-0000000b9009', '00000000-0000-0000-0000-000000000001', 'support.ticket_moved', 'EMAIL',
 'Your ticket {{ticket}} is now with {{who}}',
 'Dear {{name}},

Your ticket {{ticket}} ("{{subject}}") is now with {{who}}. You do not need to do anything; we will tell you when they answer.
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b9010', '00000000-0000-0000-0000-000000000001', 'support.ticket_moved', 'IN_APP',
 '{{ticket}} moved',
 'Now with {{who}}.', now()),

('10000000-0000-0000-0000-0000000b9011', '00000000-0000-0000-0000-000000000001', 'support.ticket_sent_back', 'EMAIL',
 '{{ticket}} was sent back to you',
 'Dear {{name}},

{{by}} sent ticket {{ticket}} ("{{subject}}") back to you with this note:

{{note}}

The 48 hours start again:
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b9012', '00000000-0000-0000-0000-000000000001', 'support.ticket_sent_back', 'IN_APP',
 '{{ticket}} sent back to you',
 '{{by}}: {{note}}', now()),

('10000000-0000-0000-0000-0000000b9013', '00000000-0000-0000-0000-000000000001', 'support.ticket_overdue', 'EMAIL',
 '{{ticket}} passed 48 hours and moved to {{to}}',
 'Dear {{name}},

Ticket {{ticket}} ("{{subject}}") was not answered within 48 hours at {{from}}, so it has moved up to {{to}} on its own.
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b9014', '00000000-0000-0000-0000-000000000001', 'support.ticket_overdue', 'IN_APP',
 '{{ticket}} moved to {{to}}',
 'It passed 48 hours at {{from}}.', now()),

('10000000-0000-0000-0000-0000000b9015', '00000000-0000-0000-0000-000000000001', 'support.ticket_due_soon', 'EMAIL',
 '{{ticket}}: {{hoursLeft}} h left',
 'Dear {{name}},

Ticket {{ticket}} ("{{subject}}") has {{hoursLeft}} hours left. After that it moves up on its own.
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b9016', '00000000-0000-0000-0000-000000000001', 'support.ticket_due_soon', 'IN_APP',
 '{{ticket}}: {{hoursLeft}} h left',
 '{{subject}}', now()),

('10000000-0000-0000-0000-0000000b9017', '00000000-0000-0000-0000-000000000001', 'support.ticket_resolved', 'EMAIL',
 'Is it working now? ({{ticket}})',
 'Dear {{name}},

{{author}} says your ticket {{ticket}} ("{{subject}}") is fixed:

{{body}}

Tell us if it is working now. If it is not, reopen the ticket and say what still goes wrong:
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b9018', '00000000-0000-0000-0000-000000000001', 'support.ticket_resolved', 'IN_APP',
 'Is it working now? ({{ticket}})',
 '{{author}} says it is fixed. Tell us.', now()),

('10000000-0000-0000-0000-0000000b9019', '00000000-0000-0000-0000-000000000001', 'support.ticket_reopened', 'EMAIL',
 '{{ticket}} was reopened',
 'Dear {{name}},

{{raisedBy}} reopened ticket {{ticket}} ("{{subject}}"):

{{body}}

It is back with you for 48 hours:
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b9020', '00000000-0000-0000-0000-000000000001', 'support.ticket_reopened', 'IN_APP',
 '{{ticket}} reopened',
 '{{raisedBy}}: {{body}}', now()),

('10000000-0000-0000-0000-0000000b9021', '00000000-0000-0000-0000-000000000001', 'support.ticket_answered', 'EMAIL',
 '{{raisedBy}} answered on {{ticket}}',
 'Dear {{name}},

{{raisedBy}} answered on ticket {{ticket}} ("{{subject}}"):

{{body}}

{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b9022', '00000000-0000-0000-0000-000000000001', 'support.ticket_answered', 'IN_APP',
 '{{raisedBy}} answered on {{ticket}}',
 '{{body}}', now()),

('10000000-0000-0000-0000-0000000b9023', '00000000-0000-0000-0000-000000000001', 'forum.reply', 'EMAIL',
 'New reply in {{course}}: {{thread}}',
 'Dear {{name}},

{{author}} replied in "{{thread}}" ({{course}} forum):

{{body}}

Read the thread:
{{url}}

You get this because you follow the thread. Turn these emails off in Notifications.

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b9024', '00000000-0000-0000-0000-000000000001', 'forum.reply', 'IN_APP',
 'New reply · {{thread}}',
 '{{author}} in the {{course}} forum: {{body}}', now()),

('10000000-0000-0000-0000-0000000b9025', '00000000-0000-0000-0000-000000000001', 'forum.post_hidden', 'IN_APP',
 'Your post was removed',
 'A moderator removed your post in "{{thread}}" ({{course}} forum): {{reason}}. Read the forum rules before you post again.', now()),

('10000000-0000-0000-0000-0000000b9026', '00000000-0000-0000-0000-000000000001', 'forum.warning', 'EMAIL',
 'A note from the {{course}} forum moderator',
 'Dear {{name}},

{{sender}}, who looks after the {{course}} forum, wrote to you:

{{body}}

Please read the forum rules:
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b9027', '00000000-0000-0000-0000-000000000001', 'forum.warning', 'IN_APP',
 'A note from the {{course}} moderator',
 '{{sender}}: {{body}}', now()),

('10000000-0000-0000-0000-0000000b9028', '00000000-0000-0000-0000-000000000001', 'forum.post_reported', 'IN_APP',
 'A post was reported in {{course}}',
 '"{{thread}}": {{reason}}', now());
