-- The gym a trainer was invited to: where they land when they sign in. They may teach at the
-- organisation's other gyms too. Existing trainers get it from the invite they accepted.
ALTER TABLE trainers
    ADD COLUMN home_gym_id UUID REFERENCES gyms (id) ON DELETE SET NULL;

UPDATE trainers t
SET home_gym_id = (SELECT i.gym_id
                     FROM user_invites i
                     JOIN users u ON LOWER(u.email) = LOWER(i.email)
                    WHERE u.id = t.user_id
                      AND i.organisation_id = u.organisation_id
                      AND i.role = 'TRAINER'
                      AND i.status = 'ACCEPTED'
                    ORDER BY i.accepted_at DESC NULLS LAST
                    LIMIT 1);

-- A trainer's own sessions, and the check that two of them don't overlap.
CREATE INDEX IF NOT EXISTS idx_class_schedules_trainer_start ON class_schedules (trainer_id, start_time);
