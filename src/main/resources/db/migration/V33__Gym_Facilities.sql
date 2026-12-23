-- V33: the facilities each gym lists for members (keys from the GymFacility catalog, such as
-- 'sauna' or 'parking', in catalog order), set by owners and managers with
-- PUT /api/gyms/{id}/facilities and returned in every GymResponse, members' /api/gyms/active
-- included. The application checks the keys.
ALTER TABLE gyms ADD COLUMN IF NOT EXISTS facilities TEXT[] NOT NULL DEFAULT '{}';
