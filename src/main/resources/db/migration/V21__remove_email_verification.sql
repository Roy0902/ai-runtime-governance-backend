-- Email verification is no longer part of registration. Accounts created before
-- this change become eligible immediately and move to authenticator enrollment.
UPDATE account
SET email_verified_at = COALESCE(email_verified_at, created_at),
    status = CASE WHEN status = 'PENDING' THEN 'VERIFIED' ELSE status END,
    mfa_state = CASE WHEN mfa_state = 'NONE' THEN 'PENDING' ELSE mfa_state END,
    updated_at = now(),
    version = version + 1
WHERE email_verified_at IS NULL
  AND status <> 'DISABLED';

-- Verification links can no longer be consumed. Retire the current ones so they
-- stay invalid and queued verification mail is cancelled by the mail worker.
UPDATE confirmation_link
SET superseded_at = now()
WHERE purpose = 'VERIFY'
  AND consumed_at IS NULL
  AND superseded_at IS NULL;

UPDATE mail_request
SET state = 'CANCELLED',
    last_error_class = 'verification-removed',
    updated_at = now()
WHERE purpose = 'VERIFY'
  AND state IN ('PENDING', 'DELAYED');
