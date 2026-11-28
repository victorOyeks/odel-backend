--liquibase formatted sql

--changeset odel:010-console-password-templates
-- The provider console signs in with email and password, then the authenticator two-step (owner's decision, 28 Nov 2026).
-- console.password_code: "Set your password / Forgot password" ({{action}} = "set your password" or "set a new password").
-- console.password_changed: sent after the password was set, reset or changed ({{what}} = set | reset | changed).
-- console.invitation: a new platform team member (today only the first platform admin, created at start-up).
insert into message_templates (id, tenant_id, key, channel, subject, body, updated_at) values
('10000000-0000-0000-0000-0000000c0a01', '00000000-0000-0000-0000-000000000001', 'console.password_code', 'EMAIL',
 'Your ODeL console code: {{code}}',
 'Dear {{fullName}},

Use this code to {{action}} for the ODeL provider console:

{{code}}

It works for {{minutes}} minutes. After your password, you confirm it is you with the 6-digit code from your authenticator app as usual.

If you did not ask for this, you can ignore this email: your password has not changed. If it keeps happening, tell the platform team.

ODeL', now()),
('10000000-0000-0000-0000-0000000c0a02', '00000000-0000-0000-0000-000000000001', 'console.password_changed', 'EMAIL',
 'Your ODeL console password was {{what}}',
 'Dear {{fullName}},

Your password for the ODeL provider console was {{what}} on {{when}}. Any other browser signed in to the console has been signed out.

If this was you, there is nothing else to do. Sign in here:
{{signInUrl}}

If it was not you, choose "Forgot password?" on the console sign-in page now to set a new password, and tell the platform team.

ODeL', now()),
('10000000-0000-0000-0000-0000000c0a03', '00000000-0000-0000-0000-000000000001', 'console.invitation', 'EMAIL',
 'You have been added to the ODeL provider console',
 'Dear {{fullName}},

You have been added to the ODeL provider console as {{roleLabel}}.

To get started, set your password here (we will email a 6-digit code to this address first):
{{setPasswordUrl}}

Then you will set up two-step sign-in with an authenticator app, such as Google Authenticator or Microsoft Authenticator, and save your backup codes.

After that, sign in at {{signInUrl}} with this email, your password and the code from your authenticator app.

ODeL', now());
