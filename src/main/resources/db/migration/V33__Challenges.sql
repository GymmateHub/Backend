-- Fitness challenges a gym sets for its members: attend target_classes classes between two dates.
-- A member's progress is counted from their check-ins, so it is not stored here.
CREATE TABLE challenges (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    organisation_id UUID NOT NULL REFERENCES organisations (id) ON DELETE CASCADE,
    gym_id UUID NOT NULL REFERENCES gyms (id) ON DELETE CASCADE,
    title VARCHAR(150) NOT NULL,
    description TEXT,
    category VARCHAR(50),
    target_classes INTEGER NOT NULL CHECK (target_classes >= 1),
    start_date DATE NOT NULL,
    end_date DATE NOT NULL,
    points INTEGER NOT NULL DEFAULT 0 CHECK (points >= 0),
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT NOT NULL DEFAULT 0,
    created_by VARCHAR(255),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(255),
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_challenges_dates CHECK (end_date >= start_date)
);

CREATE INDEX idx_challenges_gym ON challenges (gym_id, start_date);
CREATE INDEX idx_challenges_organisation ON challenges (organisation_id);

CREATE TABLE challenge_participants (
    challenge_id UUID NOT NULL REFERENCES challenges (id) ON DELETE CASCADE,
    member_id UUID NOT NULL REFERENCES members (id) ON DELETE CASCADE,
    joined_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (challenge_id, member_id)
);

CREATE INDEX idx_challenge_participants_member ON challenge_participants (member_id);
