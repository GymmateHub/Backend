-- What a member thought of a class they attended: stars and words for the gym, and for the trainer
-- when it had one. One per booking; the member can change it.
CREATE TABLE class_reviews (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    organisation_id UUID NOT NULL REFERENCES organisations (id) ON DELETE CASCADE,
    gym_id UUID NOT NULL REFERENCES gyms (id) ON DELETE CASCADE,
    booking_id UUID NOT NULL UNIQUE REFERENCES class_bookings (id) ON DELETE CASCADE,
    member_id UUID NOT NULL REFERENCES members (id) ON DELETE CASCADE,
    trainer_id UUID REFERENCES trainers (id) ON DELETE SET NULL,
    gym_rating INTEGER NOT NULL CHECK (gym_rating BETWEEN 1 AND 5),
    gym_comment VARCHAR(1000),
    trainer_rating INTEGER CHECK (trainer_rating BETWEEN 1 AND 5),
    trainer_comment VARCHAR(1000),
    comments_hidden BOOLEAN NOT NULL DEFAULT FALSE,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT NOT NULL DEFAULT 0,
    created_by VARCHAR(255),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(255),
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_class_reviews_gym ON class_reviews (gym_id, created_at DESC);
CREATE INDEX idx_class_reviews_trainer ON class_reviews (trainer_id, created_at DESC);
CREATE INDEX idx_class_reviews_organisation ON class_reviews (organisation_id);
CREATE INDEX idx_class_reviews_member ON class_reviews (member_id);
