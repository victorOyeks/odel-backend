--liquibase formatted sql

--changeset odel:011-live-templates
-- B4 live classes (live-service): to students, a new class, the day-before and 30-minute reminders, a moved, changed, cancelled or
-- restored class (sent at once) and a published recording; to the lecturer, Google needs reconnecting and no recording was found.
-- Email, bell and push only (owner: no SMS, no WhatsApp). {{joinAs}} is the name to join with ("Adeola Okafor 24/0153").
insert into message_templates (id, tenant_id, key, channel, subject, body, updated_at) values
('10000000-0000-0000-0000-0000000b4a01', '00000000-0000-0000-0000-000000000001', 'live.class_new', 'EMAIL',
 'New live class: {{courseCode}} · {{title}}, {{when}}',
 'Dear {{firstName}},

{{lecturer}} has scheduled a live class for {{courseCode}} {{courseTitle}}:

{{title}}
{{when}}
{{repeat|}}
{{note|}}

Join from the portal: Join opens 10 minutes before the class. Join as "{{joinAs}}" so your attendance is counted, and stay 30 minutes or more to be marked present.
{{classUrl}}

We will remind you 1 day before and 30 minutes before.

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b4a02', '00000000-0000-0000-0000-000000000001', 'live.class_new', 'IN_APP',
 'New live class · {{courseCode}}',
 '{{title}}, {{when}}. {{repeat|}}Join as "{{joinAs}}".', now()),
('10000000-0000-0000-0000-0000000b4a03', '00000000-0000-0000-0000-000000000001', 'live.class_new', 'PUSH',
 '{{courseCode}} live class: {{when}}',
 '{{title}}. Tap to see the class.', now()),

('10000000-0000-0000-0000-0000000b4a04', '00000000-0000-0000-0000-000000000001', 'live.reminder_day', 'EMAIL',
 'Tomorrow: {{courseCode}} live class at {{time}}',
 'Dear {{firstName}},

A reminder: {{courseCode}} {{title}} is on {{when}} with {{lecturer}}.
{{note|}}

Join opens at {{joinOpens}}. Join as "{{joinAs}}" so your attendance is counted.
{{classUrl}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b4a05', '00000000-0000-0000-0000-000000000001', 'live.reminder_day', 'IN_APP',
 'Tomorrow · {{courseCode}} live class',
 '{{title}}, {{when}}. Join opens at {{joinOpens}}.', now()),
('10000000-0000-0000-0000-0000000b4a06', '00000000-0000-0000-0000-000000000001', 'live.reminder_day', 'PUSH',
 'Tomorrow: {{courseCode}} class at {{time}}',
 '{{title}}. Join opens at {{joinOpens}}.', now()),

('10000000-0000-0000-0000-0000000b4a07', '00000000-0000-0000-0000-000000000001', 'live.reminder_soon', 'EMAIL',
 '{{courseCode}} class starts in 30 min ({{time}})',
 'Dear {{firstName}},

{{courseCode}} {{title}} starts at {{time}}. Join opens at {{joinOpens}}: join as "{{joinAs}}".
{{classUrl}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b4a08', '00000000-0000-0000-0000-000000000001', 'live.reminder_soon', 'IN_APP',
 '{{courseCode}} class starts in 30 min',
 '{{title}} at {{time}}. Join opens at {{joinOpens}}.', now()),
('10000000-0000-0000-0000-0000000b4a09', '00000000-0000-0000-0000-000000000001', 'live.reminder_soon', 'PUSH',
 '{{courseCode}} class starts in 30 min ({{time}})',
 'Join as "{{joinAs}}". Tap to open the class.', now()),

('10000000-0000-0000-0000-0000000b4a10', '00000000-0000-0000-0000-000000000001', 'live.class_moved', 'EMAIL',
 '{{courseCode}} class moved to {{when}}',
 'Dear {{firstName}},

{{lecturer}} has moved the {{courseCode}} live class "{{title}}".

Was: {{from}}
Now: {{when}}
{{later|}}

{{message|}}

The class page has the new time; your reminders are moved too.
{{classUrl}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b4a11', '00000000-0000-0000-0000-000000000001', 'live.class_moved', 'IN_APP',
 '{{courseCode}} class moved',
 '{{title}} is now {{when}} (was {{from}}).{{later|}} {{message|}}', now()),
('10000000-0000-0000-0000-0000000b4a12', '00000000-0000-0000-0000-000000000001', 'live.class_moved', 'PUSH',
 '{{courseCode}} class moved to {{when}}',
 'Was {{from}}. Tap for details.', now()),

('10000000-0000-0000-0000-0000000b4a13', '00000000-0000-0000-0000-000000000001', 'live.class_updated', 'IN_APP',
 '{{courseCode}} class updated',
 '{{title}}, {{when}}. {{note|}}', now()),
('10000000-0000-0000-0000-0000000b4a14', '00000000-0000-0000-0000-000000000001', 'live.class_updated', 'PUSH',
 '{{courseCode}} class updated',
 '{{title}}, {{when}}. Tap for details.', now()),

('10000000-0000-0000-0000-0000000b4a15', '00000000-0000-0000-0000-000000000001', 'live.class_cancelled', 'EMAIL',
 'Cancelled: {{courseCode}} class on {{when}}',
 'Dear {{firstName}},

{{by}} has cancelled the {{courseCode}} live class "{{title}}" on {{when}}.{{later|}}

"{{message}}"

You do not need to join. Any reminders for it are stopped.
{{classUrl}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b4a16', '00000000-0000-0000-0000-000000000001', 'live.class_cancelled', 'IN_APP',
 '{{courseCode}} class cancelled',
 '{{title}}, {{when}} is cancelled.{{later|}} "{{message}}"', now()),
('10000000-0000-0000-0000-0000000b4a17', '00000000-0000-0000-0000-000000000001', 'live.class_cancelled', 'PUSH',
 'Cancelled: {{courseCode}} class {{when}}',
 '{{message}}', now()),

('10000000-0000-0000-0000-0000000b4a18', '00000000-0000-0000-0000-000000000001', 'live.class_restored', 'EMAIL',
 '{{courseCode}} class is back on: {{when}}',
 'Dear {{firstName}},

The {{courseCode}} live class "{{title}}" on {{when}} is back on. Join opens 10 minutes before the class; join as "{{joinAs}}".
{{classUrl}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b4a19', '00000000-0000-0000-0000-000000000001', 'live.class_restored', 'IN_APP',
 '{{courseCode}} class back on',
 '{{title}}, {{when}} is back on.', now()),
('10000000-0000-0000-0000-0000000b4a20', '00000000-0000-0000-0000-000000000001', 'live.class_restored', 'PUSH',
 '{{courseCode}} class is back on',
 '{{title}}, {{when}}.', now()),

('10000000-0000-0000-0000-0000000b4a21', '00000000-0000-0000-0000-000000000001', 'live.recording_ready', 'EMAIL',
 'Recording ready: {{courseCode}} · {{title}}',
 'Dear {{firstName}},

The recording of {{courseCode}} "{{title}}" ({{when}}) is on the course page, week {{weekNumber}}. {{length|}} {{size|}}

Watch it at 360p to save data, or listen to the audio only:
{{classUrl}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b4a22', '00000000-0000-0000-0000-000000000001', 'live.recording_ready', 'IN_APP',
 'Recording ready · {{courseCode}}',
 '{{title}} ({{day}}) is on week {{weekNumber}}. {{length|}}', now()),
('10000000-0000-0000-0000-0000000b4a23', '00000000-0000-0000-0000-000000000001', 'live.recording_ready', 'PUSH',
 '{{courseCode}} recording ready',
 '{{title}} · {{length|}} {{size|}}', now()),

('10000000-0000-0000-0000-0000000b4a24', '00000000-0000-0000-0000-000000000001', 'live.google_reconnect', 'EMAIL',
 'Reconnect your Google account for live classes',
 'Hello {{name|}},

Google no longer accepts ODeL''s permission for {{email|your Google account}}, so we cannot create Meet links or collect attendance and
recordings for your classes. Open Live classes and press Reconnect Google: it takes a minute.
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b4a25', '00000000-0000-0000-0000-000000000001', 'live.google_reconnect', 'IN_APP',
 'Reconnect your Google account',
 'We cannot create Meet links until you reconnect Google on Live classes.', now()),

('10000000-0000-0000-0000-0000000b4a26', '00000000-0000-0000-0000-000000000001', 'live.recording_missing', 'EMAIL',
 'No recording for {{courseCode}} · {{title}}',
 'Hello {{name|}},

We could not find a Meet recording of {{courseCode}} "{{title}}" ({{when}}) 24 hours after the class, or it could not be copied.
Upload the recording file to the course week, or mark the class as not recorded:
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b4a27', '00000000-0000-0000-0000-000000000001', 'live.recording_missing', 'IN_APP',
 'No recording · {{courseCode}}',
 '{{title}} ({{when}}): upload the recording or mark it as not recorded.', now());
