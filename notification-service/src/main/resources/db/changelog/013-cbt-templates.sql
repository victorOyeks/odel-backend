--liquibase formatted sql

--changeset odel:013-cbt-templates
-- B5 CBT (cbt-service): to students, the timetable is out (seat to follow), pay to sit (E-22), the seat and slip (with the slip code and the
-- slip PDF attached), a moved or cancelled exam, a make-up or a move to another centre, and the receipt of a submitted exam; to coordinators,
-- seats to give; to coordinators and exam officers, the session report. Email, bell and push only (owner: no SMS).
insert into message_templates (id, tenant_id, key, channel, subject, body, updated_at) values
('10000000-0000-0000-0000-0000000b5c01', '00000000-0000-0000-0000-000000000001', 'cbt.timetable_published', 'EMAIL',
 'Exam timetable: {{courseCode}} on {{when}}',
 'Dear {{firstName}},

Your {{courseCode}} {{courseTitle}} exam is on the timetable:

{{when}} · {{mode}} · {{duration}}
{{centre}}

Your seat follows: your study centre gives seats before the exam, and we will send your exam slip with your seat and slip code then.
{{examsUrl}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b5c02', '00000000-0000-0000-0000-000000000001', 'cbt.timetable_published', 'IN_APP',
 'Exam timetabled · {{courseCode}}',
 '{{when}} at {{centre}}. Your seat and slip follow.', now()),
('10000000-0000-0000-0000-0000000b5c03', '00000000-0000-0000-0000-000000000001', 'cbt.timetable_published', 'PUSH',
 '{{courseCode}} exam: {{when}}',
 'At {{centre}}. Your seat and slip follow.', now()),
('10000000-0000-0000-0000-0000000b5c04', '00000000-0000-0000-0000-000000000001', 'cbt.not_eligible', 'EMAIL',
 'Pay your fee to sit {{courseCode}} on {{day}}',
 'Dear {{firstName}},

Your {{courseCode}} {{courseTitle}} exam is on {{when}} at {{centre}}.

You cannot be given a seat or an exam slip until your {{semesterLabel}} fee is paid. Pay it from Home in the portal; your seat and slip follow within a day.
{{examsUrl}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b5c05', '00000000-0000-0000-0000-000000000001', 'cbt.not_eligible', 'IN_APP',
 'Fee not paid · {{courseCode}} exam',
 'Pay your {{semesterLabel}} fee to get a seat and your exam slip for {{when}}.', now()),
('10000000-0000-0000-0000-0000000b5c06', '00000000-0000-0000-0000-000000000001', 'cbt.not_eligible', 'PUSH',
 'Pay your fee to sit {{courseCode}}',
 'Your exam is {{when}}. Pay to get your seat and slip.', now()),
('10000000-0000-0000-0000-0000000b5c07', '00000000-0000-0000-0000-000000000001', 'cbt.allocate_seats', 'EMAIL',
 'Give seats: {{courseCode}} on {{when}} at {{centre}}',
 'Dear {{name}},

{{courseCode}} {{courseTitle}} is timetabled at {{centre}} on {{when}} ({{mode}}) for {{candidates}} candidates.

Please allocate the seats and confirm them, so the candidates get their slips:
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b5c08', '00000000-0000-0000-0000-000000000001', 'cbt.allocate_seats', 'IN_APP',
 'Give seats · {{courseCode}}',
 '{{candidates}} candidates at {{centre}} on {{when}}.', now()),
('10000000-0000-0000-0000-0000000b5c09', '00000000-0000-0000-0000-000000000001', 'cbt.seats_ready', 'EMAIL',
 'Your exam slip: {{courseCode}}, {{when}}, seat {{seat}}',
 'Dear {{firstName}},

{{changed|}}Your seat for {{courseCode}} {{courseTitle}}:

{{when}} · {{centre}} · {{room}} · Seat {{seat}}
Slip code: {{slipCode}}

Your exam slip is attached; you can also download it from the portal. Bring it and a photo ID, and arrive 30 minutes early. Sign in at your seat with your matric number and the slip code. Keep the slip code private.
{{examsUrl}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b5c0a', '00000000-0000-0000-0000-000000000001', 'cbt.seats_ready', 'IN_APP',
 'Your seat · {{courseCode}} · {{seat}}',
 '{{when}} at {{centre}}, {{room}}. Your exam slip is ready.', now()),
('10000000-0000-0000-0000-0000000b5c0b', '00000000-0000-0000-0000-000000000001', 'cbt.seats_ready', 'PUSH',
 'Seat {{seat}} for {{courseCode}}',
 '{{when}} at {{centre}}. Your slip is ready.', now()),
('10000000-0000-0000-0000-0000000b5c0c', '00000000-0000-0000-0000-000000000001', 'cbt.slot_moved', 'EMAIL',
 '{{courseCode}} exam moved to {{when}}',
 'Dear {{firstName}},

Your {{courseCode}} {{courseTitle}} exam has moved.

Was: {{was}}
Now: {{when}} at {{centre}}
{{message|}}

{{examsUrl}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b5c0d', '00000000-0000-0000-0000-000000000001', 'cbt.slot_moved', 'IN_APP',
 'Exam moved · {{courseCode}}',
 'Now {{when}} (was {{was}}).', now()),
('10000000-0000-0000-0000-0000000b5c0e', '00000000-0000-0000-0000-000000000001', 'cbt.slot_moved', 'PUSH',
 '{{courseCode}} exam moved',
 'Now {{when}}.', now()),
('10000000-0000-0000-0000-0000000b5c0f', '00000000-0000-0000-0000-000000000001', 'cbt.slot_cancelled', 'EMAIL',
 '{{courseCode}} exam on {{day}} is cancelled',
 'Dear {{firstName}},

Your {{courseCode}} {{courseTitle}} exam on {{when}} is cancelled. A new date will be sent to you.
{{message|}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b5c10', '00000000-0000-0000-0000-000000000001', 'cbt.slot_cancelled', 'IN_APP',
 'Exam cancelled · {{courseCode}}',
 '{{when}} is cancelled. A new date follows.', now()),
('10000000-0000-0000-0000-0000000b5c11', '00000000-0000-0000-0000-000000000001', 'cbt.slot_cancelled', 'PUSH',
 '{{courseCode}} exam cancelled',
 '{{when}} is cancelled. A new date follows.', now()),
('10000000-0000-0000-0000-0000000b5c12', '00000000-0000-0000-0000-000000000001', 'cbt.makeup_booked', 'EMAIL',
 'Make-up exam: {{courseCode}}, {{when}}, seat {{seat}}',
 'Dear {{firstName}},

You have been booked into a make-up exam for {{courseCode}} {{courseTitle}}:

{{when}} · {{centre}} · {{room}} · Seat {{seat}}
Slip code: {{slipCode}}

Your new exam slip is attached. Your old slip code no longer works.
{{examsUrl}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b5c13', '00000000-0000-0000-0000-000000000001', 'cbt.makeup_booked', 'IN_APP',
 'Make-up exam · {{courseCode}}',
 '{{when}} at {{centre}}, seat {{seat}}. Your new slip is ready.', now()),
('10000000-0000-0000-0000-0000000b5c14', '00000000-0000-0000-0000-000000000001', 'cbt.makeup_booked', 'PUSH',
 'Make-up exam: {{courseCode}}',
 '{{when}} at {{centre}}.', now()),
('10000000-0000-0000-0000-0000000b5c15', '00000000-0000-0000-0000-000000000001', 'cbt.rebooked', 'EMAIL',
 '{{courseCode}} exam: you have been moved',
 'Dear {{firstName}},

The exams unit has moved your {{courseCode}} {{courseTitle}} exam to:

{{when}} at {{centre}}

Your seat and a new slip code follow when the centre gives seats. Your old slip code no longer works.
{{examsUrl}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b5c16', '00000000-0000-0000-0000-000000000001', 'cbt.rebooked', 'IN_APP',
 'Exam moved · {{courseCode}}',
 'Now {{when}} at {{centre}}. Your seat and slip follow.', now()),
('10000000-0000-0000-0000-0000000b5c17', '00000000-0000-0000-0000-000000000001', 'cbt.rebooked', 'PUSH',
 '{{courseCode}} exam moved',
 'Now {{when}} at {{centre}}.', now()),
('10000000-0000-0000-0000-0000000b5c18', '00000000-0000-0000-0000-000000000001', 'cbt.submitted', 'EMAIL',
 'Exam received: {{courseCode}} · receipt {{receiptCode}}',
 'Dear {{firstName}},

We have your {{courseCode}} {{courseTitle}} exam.

Receipt: {{receiptCode}}
Submitted: {{submittedAt}}
Answered: {{answered}} of {{questions}} questions
{{late|}}

Keep this email. Results are published after approval.

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b5c19', '00000000-0000-0000-0000-000000000001', 'cbt.submitted', 'IN_APP',
 'Exam received · {{courseCode}}',
 'Receipt {{receiptCode}}. {{answered}} of {{questions}} answered.', now()),
('10000000-0000-0000-0000-0000000b5c1a', '00000000-0000-0000-0000-000000000001', 'cbt.submitted', 'PUSH',
 '{{courseCode}} exam received',
 'Receipt {{receiptCode}}.', now()),
('10000000-0000-0000-0000-0000000b5c1b', '00000000-0000-0000-0000-000000000001', 'cbt.session_report', 'EMAIL',
 'Session report: {{courseCode}} at {{centre}} · {{room}}',
 'Dear {{name}},

{{courseCode}} {{courseTitle}} has ended at {{centre}}, {{room}} ({{when}}).

Sat: {{sat}} of {{expected}} · Submitted: {{submitted}} · Absent: {{absent}} · Incidents: {{incidents}}
{{syncNote}}

The full report, with the seats, incidents and absentees:
{{url}}

{{universityName}} ODeL', now()),
('10000000-0000-0000-0000-0000000b5c1c', '00000000-0000-0000-0000-000000000001', 'cbt.session_report', 'IN_APP',
 'Session ended · {{courseCode}} at {{centre}}',
 '{{sat}} of {{expected}} sat · {{absent}} absent · {{incidents}} incidents. {{syncNote}}', now());
