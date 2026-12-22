-- V27: temporary passwords for members added by staff. POST /api/members/{id}/invite emails the
-- member a temporary password; signing in with it returns passwordChangeRequired instead of
-- tokens until the member chooses their own password in the app. The password itself lives in
-- password_hash as usual; these columns only mark it as temporary and say when it stops working.
ALTER TABLE users ADD COLUMN IF NOT EXISTS must_change_password BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE users ADD COLUMN IF NOT EXISTS temporary_password_expires_at TIMESTAMP WITH TIME ZONE;
