-- Security hardening migration:
-- 1. Track when user credentials last changed so previously issued access/refresh tokens
--    can be rejected on password reset or password change.
ALTER TABLE users
    ADD COLUMN IF NOT EXISTS credentials_changed_at TIMESTAMPTZ;
