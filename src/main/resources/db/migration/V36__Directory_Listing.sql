-- V36: whether an organisation's gyms appear in the member app's public directory, which anyone can
-- read without an account. Off until the owner turns it on (PUT /api/organisations/current/directory-listing).
ALTER TABLE organisations ADD COLUMN IF NOT EXISTS directory_listed BOOLEAN NOT NULL DEFAULT FALSE;
CREATE INDEX IF NOT EXISTS idx_organisations_directory ON organisations (id) WHERE directory_listed;
