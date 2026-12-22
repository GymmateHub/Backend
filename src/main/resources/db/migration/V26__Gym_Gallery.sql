-- V26: a photo gallery per gym (image URLs in display order), set by owners and managers with
-- PUT /api/gyms/{id}/gallery and returned to every reader of GymResponse, members included.
-- The rules (at most 12 https URLs of up to 500 characters) are enforced by the application.
ALTER TABLE gyms ADD COLUMN IF NOT EXISTS gallery_urls TEXT[] NOT NULL DEFAULT '{}';
